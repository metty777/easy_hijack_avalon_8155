package cn.metty.avalon;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.RemoteException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 原厂白名单服务（com.desaysv.vehiclemonitor / WhiteAppsRemote）的客户端。
 *
 * 权限门 = com.desaysv.vehiclemonitor.WHITE_APPS_SERVICE（normal 级，安装即授）——
 * 这就是「普通第三方 app 也能登记白名单」的全部秘密：不需要 root、不需要 daemon。
 *
 * 协议照 fw157 jadx 实证：
 *   DESCRIPTOR = com.desaysv.vehiclemonitor.aidl.WhiteAppsRemote
 *   transact(FIRST_CALL_TRANSACTION, [StringList]) → readException() → readInt()，1 = 原厂管家已确认添加
 *
 * 安全前提（四要素任一不符就不 bind，防冒名服务）：
 *   package=com.desaysv.vehiclemonitor / exported / enabled / FLAG_SYSTEM / service.permission==该权限名
 */
public final class WhitelistClient {
    static final String VM_PKG = "com.desaysv.vehiclemonitor";
    private static final String PERMISSION = VM_PKG + ".WHITE_APPS_SERVICE";
    private static final String ACTION = "vehiclemonitor.aidl.WHITE_APPS_SERVICE";
    private static final String DESCRIPTOR = VM_PKG + ".aidl.WhiteAppsRemote";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService IPC = Executors.newSingleThreadExecutor();
    private static final int BATCH = 100;

    public interface Report { void accept(JSONObject result); }

    private WhitelistClient() { }

    static boolean managerPresent(Context context) {
        try {
            return vendorService(context) != null;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static ServiceInfo vendorService(Context context) {
        PackageManager pm = context.getPackageManager();
        ResolveInfo found = pm.resolveService(new Intent(ACTION).setPackage(VM_PKG), 0);
        ServiceInfo service = found == null ? null : found.serviceInfo;
        if (service == null || !VM_PKG.equals(service.packageName) || !service.exported
                || !service.enabled || !service.applicationInfo.enabled
                || (service.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) == 0
                || !PERMISSION.equals(service.permission)) return null;
        return service;
    }

    /** 白名单目标集合：自己 + 全部第三方包（系统包排除）。 */
    static List<String> collectInstalled(Context context) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.add(context.getPackageName());
        for (ApplicationInfo info : context.getPackageManager().getInstalledApplications(0)) {
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) {
                names.add(info.packageName);
            }
        }
        return new ArrayList<>(names);
    }

    private static boolean valid(String name) {
        return name != null && ("android".equals(name)
                || name.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"));
    }

    static void addAutomatic(Context context, List<String> packages, Report report) {
        submit(context, packages, report, true);
    }

    /** manual=true 时允许用户在未开自动白名单的情况下点提交。 */
    static void addManual(Context context, List<String> packages, Report report) {
        submit(context, packages, report, false);
    }

    private static void submit(Context context, List<String> packages, Report report, boolean automatic) {
        Context app = context.getApplicationContext();
        LinkedHashSet<String> clean = new LinkedHashSet<>();
        if (packages != null) {
            for (String name : packages) {
                if (valid(name)) clean.add(name);
                else {
                    MAIN.post(() -> report.accept(result(false, "包名格式有误", new ArrayList<>())));
                    return;
                }
            }
        }
        MAIN.post(() -> new Request(app, new ArrayList<>(clean), report, automatic).start());
    }

    private static JSONObject result(boolean ok, String message, List<String> confirmed) {
        JSONObject out = new JSONObject();
        try {
            return out.put("state", ok ? "ok" : "unavailable").put("message", message)
                    .put("confirmed", new JSONArray(confirmed));
        } catch (JSONException broken) {
            throw new IllegalStateException(broken);
        }
    }

    private static final class Request {
        final Context app;
        final List<String> names;
        final ArrayList<String> confirmed = new ArrayList<>();
        final Report report;
        final boolean automatic;
        ComponentName component;

        Request(Context app, List<String> names, Report report, boolean automatic) {
            this.app = app;
            this.names = names;
            this.report = report;
            this.automatic = automatic;
        }

        boolean enabled() {
            return !automatic || (GuardianService.isRunning()
                    && app.getSharedPreferences("avalon", Context.MODE_PRIVATE).getBoolean("guardian", true));
        }

        void start() {
            if (names.isEmpty()) { finish(false, "没有需要添加的包名"); return; }
            try {
                ServiceInfo service = vendorService(app);
                if (service == null) { finish(false, "此设备没有可用的原厂白名单服务"); return; }
                if (app.getPackageManager().checkPermission(PERMISSION, app.getPackageName())
                        != PackageManager.PERMISSION_GRANTED) {
                    finish(false, "车机未授予助手原厂白名单权限");
                    return;
                }
                component = new ComponentName(service.packageName, service.name);
                next();
            } catch (RuntimeException broken) {
                finish(false, "无法查询原厂白名单服务");
            }
        }

        void next() {
            if (!enabled()) { finish(false, "自动白名单已关闭"); return; }
            int from = confirmed.size();
            if (from == names.size()) { finish(true, "原厂管家已确认添加 " + from + " 项"); return; }
            List<String> batch = new ArrayList<>(names.subList(from, Math.min(from + BATCH, names.size())));
            Connection connection = new Connection(this, batch);
            try {
                if (!app.bindService(new Intent(ACTION).setComponent(component), connection,
                        Context.BIND_AUTO_CREATE)) {
                    connection.done(false, "无法连接原厂白名单服务");
                    return;
                }
                connection.bound = true;
                MAIN.postDelayed(connection.timeout, 10000);
            } catch (RuntimeException refused) {
                connection.done(false, "原厂白名单服务拒绝连接");
            }
        }

        void finish(boolean ok, String message) {
            if (!ok && !confirmed.isEmpty()) message += "（已确认 " + confirmed.size() + " / " + names.size() + " 项）";
            report.accept(result(ok, message, confirmed));
        }
    }

    private static final class Connection implements ServiceConnection {
        final Request request;
        final List<String> batch;
        final Runnable timeout = () -> done(false, "等待原厂白名单服务超时");
        boolean bound, finished;

        Connection(Request request, List<String> batch) {
            this.request = request;
            this.batch = batch;
        }

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (finished) return;
            if (!request.enabled()) { done(false, "自动白名单已关闭"); return; }
            IPC.execute(() -> {
                Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                String error = null;
                try {
                    if (!DESCRIPTOR.equals(binder.getInterfaceDescriptor())) {
                        error = "原厂白名单接口不匹配";
                    } else {
                        data.writeInterfaceToken(DESCRIPTOR);
                        data.writeStringList(batch);
                        if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION, data, reply, 0)) {
                            error = "原厂白名单接口不支持添加";
                        } else {
                            reply.readException();
                            int status = reply.readInt();
                            if (status != 1) error = "原厂管家返回 " + status;
                        }
                    }
                } catch (RemoteException | RuntimeException broken) {
                    error = "原厂白名单调用失败 · " + broken.getClass().getSimpleName();
                } finally {
                    data.recycle();
                    reply.recycle();
                }
                final String message = error;
                MAIN.post(() -> done(message == null, message));
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) { done(false, "原厂白名单服务已断开"); }
        @Override public void onBindingDied(ComponentName name) { done(false, "原厂白名单服务连接失效"); }
        @Override public void onNullBinding(ComponentName name) { done(false, "原厂管家未提供白名单接口"); }

        void done(boolean ok, String error) {
            if (finished) return;
            finished = true;
            MAIN.removeCallbacks(timeout);
            if (bound) {
                try { request.app.unbindService(this); } catch (RuntimeException ignored) { }
            }
            if (!ok) { request.finish(false, error); return; }
            request.confirmed.addAll(batch);
            MAIN.postDelayed(request::next, 250);
        }
    }
}
