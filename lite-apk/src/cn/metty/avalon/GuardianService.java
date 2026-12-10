package cn.metty.avalon;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 自动白名单（完整版 GuardianService 的裁剪版；与 uid1000 shell daemon 无任何关系）。
 *
 * 三路触发，缺一不可：
 *   ① 服务创建/开机   → reconcile()
 *   ② 安装/卸载/替换  → reconcile()（装完沙发管家 60s 内自动入列）
 *   ③ 每 15 分钟      → 无条件全量重放
 *
 * 第 ③ 条为什么必须「无条件全量」而不是「只补缺的」：原厂服务端那份名单会被清零
 * （重启 / 管家自更新 / 用户清数据），而本地 whitelist.confirmedInstalls 记账仍写着
 * "我加过了" → 差集方案从此永不补，第三方应用直接没网（完整版 12-08 实车事故根因）。
 * add 幂等，重复提交零副作用，所以宁可按周期全量重放：清零后最坏 15 分钟自愈。
 */
public final class GuardianService extends Service {
    private static final String CHANNEL = "avalon_guardian";
    static final String SAVED = "whitelist.confirmedInstalls";
    private static final long REPLAY_MS = 15L * 60 * 1000;

    private static volatile boolean running;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private boolean started, busy, dirty, destroyed, registered;
    private SharedPreferences prefs;

    private final Runnable replay = this::reconcile;
    private final BroadcastReceiver installs = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { reconcile(); }
    };

    static boolean isRunning() { return running; }

    static boolean auto(Context context) {
        return context.getSharedPreferences("avalon", MODE_PRIVATE).getBoolean("guardian", true);
    }

    static int confirmedCount(Context context) {
        return context.getSharedPreferences("avalon", MODE_PRIVATE)
                .getStringSet(SAVED, java.util.Collections.emptySet()).size();
    }

    static void sync(Context context) {
        Context app = context.getApplicationContext();
        Intent service = new Intent(app, GuardianService.class);
        try {
            if (auto(app)) {
                if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(service);
                else app.startService(service);
            } else {
                app.stopService(service);
            }
        } catch (RuntimeException ignored) { }
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("avalon", MODE_PRIVATE);
        Notification.Builder notice;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "自动白名单", NotificationManager.IMPORTANCE_LOW));
            notice = new Notification.Builder(this, CHANNEL);
        } else {
            notice = new Notification.Builder(this);
        }
        notice.setContentTitle("Avalon 精简版").setContentText("自动白名单已开启")
                .setSmallIcon(getApplicationInfo().icon != 0 ? getApplicationInfo().icon : android.R.drawable.ic_dialog_info)
                .setOngoing(true).setShowWhen(false);
        startForeground(1052, notice.build());

        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        registerReceiver(installs, filter);
        registered = true;
        running = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!auto(this)) { stopSelf(); return START_NOT_STICKY; }
        if (!started) {
            started = true;
            reconcile();
        }
        return START_STICKY;
    }

    private void reconcile() {
        if (destroyed || !auto(this)) return;
        if (busy) { dirty = true; return; }
        busy = true;
        main.removeCallbacks(replay);
        worker.execute(() -> {
            Map<String, String> installed = new HashMap<>();
            try {
                for (PackageInfo item : getPackageManager().getInstalledPackages(0)) {
                    if (item.applicationInfo == null) continue;
                    if (!getPackageName().equals(item.packageName) && (item.applicationInfo.flags
                            & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) continue;
                    installed.put(item.packageName, item.packageName + "@" + item.firstInstallTime);
                }
                main.post(() -> applyReplay(installed));
            } catch (RuntimeException broken) {
                main.post(() -> finish(true));
            }
        });
    }

    private void applyReplay(Map<String, String> installed) {
        if (destroyed || !auto(this)) { finish(false); return; }
        Set<String> confirmed = new HashSet<>(prefs.getStringSet(SAVED, java.util.Collections.emptySet()));
        boolean pruned = confirmed.retainAll(new HashSet<>(installed.values()));
        ArrayList<String> targets = new ArrayList<>(installed.keySet());
        if (pruned) prefs.edit().putStringSet(SAVED, confirmed).apply();
        if (targets.isEmpty()) { finish(false); return; }
        WhitelistClient.addAutomatic(this, targets, outcome -> {
            if (destroyed) return;
            JSONArray added = outcome.optJSONArray("confirmed");
            for (int i = 0; added != null && i < added.length(); i++) {
                String stamp = installed.get(added.optString(i));
                if (stamp != null) confirmed.add(stamp);
            }
            if (added != null && added.length() > 0) prefs.edit().putStringSet(SAVED, confirmed).apply();
            finish(!"ok".equals(outcome.optString("state")));
        });
    }

    private void finish(boolean failed) {
        busy = false;
        if (destroyed || !auto(this)) return;
        if (dirty) {
            dirty = false;
            reconcile();
        } else {
            main.postDelayed(replay, REPLAY_MS);
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        destroyed = true;
        running = false;
        main.removeCallbacksAndMessages(null);
        if (registered) unregisterReceiver(installs);
        worker.shutdownNow();
        stopForeground(true);
        super.onDestroy();
    }
}
