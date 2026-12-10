package cn.metty.avalon;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/**
 * 无障碍通道（按需版）：平时无轮询、无看门狗、不参与任何自动流程；只有用户点「一键关闭防火墙」
 * 时才驱动 AutoDrive 跑一次。
 *
 * 四路自适应（kick）：
 *   ① 通道已挂载 → 直接跑；
 *   ② 有钥匙 → 自写无障碍列表；若「设置开了但系统没挂上」→ 强制 toggle 重挂；
 *   ③ 无钥匙 → 打开工程模式，引导用户手跑 install.sh（一次，之后全自动）；
 *   ④ 冷态同上（本车设置页没有可用的无障碍入口，去系统设置是死路）。
 */
public class AutoService extends AccessibilityService {
    static volatile AutoService inst = null;
    static volatile boolean running = false;
    static volatile boolean pendingKick = false;
    /** 最近一次自动执行的结果，供主页读取显示。 */
    static volatile String notice = "";
    static volatile long noticeAt = 0;

    private Handler handler;

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        inst = this;
        handler = new Handler(Looper.getMainLooper());
        if (pendingKick) {
            pendingKick = false;
            handler.postDelayed(() -> { if (inst != null && !running) startDrive(); }, 3000);
        }
    }

    @Override public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    @Override public boolean onUnbind(Intent i) { inst = null; return super.onUnbind(i); }
    @Override public void onDestroy() { inst = null; super.onDestroy(); }

    private static void startDrive() {
        running = true;
        notice = "正在自动执行…";
        noticeAt = System.currentTimeMillis();
        new Thread(new AutoDrive(inst)).start();
    }

    static void publish(String text) {
        notice = text == null ? "" : text;
        noticeAt = System.currentTimeMillis();
    }

    /** 工具页/主页入口。返回给 UI 的一句话（null 表示无需提示）。 */
    static String kick(Context context) {
        if (inst != null && running) return "上一次自动执行还在进行中，请稍候再点。";
        if (inst != null) {
            startDrive();
            return "已开始自动进入工程模式执行关闭防火墙，约十秒后自动回到助手。";
        }
        if (SelfEnable.secure(context)) {
            String done = SelfEnable.accessibility(context);
            String comp = context.getPackageName() + SelfEnable.COMP_SUFFIX;
            if (done == null) {
                openEngMode(context);
                return "钥匙在，但无障碍列表写入被系统拒绝：已打开工程模式，请手跑 sh /sdcard/c2/fw.sh。";
            }
            if (inst == null && done.contains(comp)) {
                // 设置已启用但系统没挂上（升级/重装后本 ROM 不自动 re-bind）→ toggle 重挂。
                pendingKick = true;
                SelfEnable.rebindAccessibility(context, comp);
                return "无障碍开关是开的但系统没挂上：已强制触发重挂，几秒后自动执行。";
            }
            pendingKick = true;
            return "已自行开启「守护自启」无障碍通道，几秒后自动执行。";
        }
        openEngMode(context);
        return "本机还没有「钥匙」：已打开工程模式，请在「以太网检测」里跑一次 "
                + "sh /sdcard/c2/install.sh（一次授权永久生效），回来再点。";
    }

    static void openEngMode(Context context) {
        Intent eng = context.getPackageManager().getLaunchIntentForPackage(AutoDrive.ENG_PKG);
        if (eng == null) {
            eng = new Intent();
            eng.setClassName(AutoDrive.ENG_PKG, AutoDrive.ENG_MAIN);
        }
        eng.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { context.startActivity(eng); } catch (RuntimeException ignored) { }
    }
}
