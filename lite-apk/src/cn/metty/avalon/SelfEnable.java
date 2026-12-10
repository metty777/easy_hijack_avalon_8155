package cn.metty.avalon;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/**
 * WRITE_SECURE_SETTINGS 自开通道（完整版 code39 定案移植，删掉输入法与沙发保险丝两条腿）。
 *
 * 本车事实（完整版 12-06/12-08 实车实证）：
 *   1) 设置 ROM 没有可用的无障碍入口；
 *   2) uid1000 下 `settings put` 两种形态都抛 checkPackage NPE —— secure 设置只能由持钥 app 自己写；
 *   3) `pm grant` 的前提是 manifest 声明该权限；install.sh 在控制台（uid1000）授权一次即永久。
 *
 * 于是链路是：钥匙（install.sh 预置）→ 本类写 enabled_accessibility_services → 系统 bind AutoService
 * → onServiceConnected → pendingKick → AutoDrive 代敲工程模式。
 */
final class SelfEnable {
    static final String PERM = "android.permission.WRITE_SECURE_SETTINGS";
    static final String COMP_SUFFIX = "/cn.metty.avalon.AutoService";

    private SelfEnable() { }

    /** 是否持有钥匙（一次性 pm grant，跨重启永久）。 */
    static boolean secure(Context context) {
        return context.checkPermission(PERM, android.os.Process.myPid(), android.os.Process.myUid())
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * 幂等开启本应用无障碍服务，返回写入后的 enabled_accessibility_services（失败返回 null）。
     * 只 push 自己这一个组件，不碰列表里的其它服务。
     */
    static String accessibility(Context context) {
        try {
            String comp = context.getPackageName() + COMP_SUFFIX;
            String cur = Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
            if (cur == null || !cur.contains(comp)) {
                String val = (cur == null || cur.isEmpty() || "null".equals(cur)) ? comp : cur + ":" + comp;
                Settings.Secure.putString(context.getContentResolver(), "enabled_accessibility_services", val);
            }
            if (Settings.Secure.getInt(context.getContentResolver(), "accessibility_enabled", 0) != 1) {
                Settings.Secure.putInt(context.getContentResolver(), "accessibility_enabled", 1);
            }
            return Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
        } catch (Throwable broken) {
            return null;
        }
    }

    /**
     * 「设置已启用但系统没挂上」的强制重挂（完整版 code38 实证：pm install -r 升级杀进程后本 ROM
     * 不会自动 re-bind）。做法 = toggle：移除本组件（真实 REMOVE 事件）→ 600ms 后写回（真实 ADD 事件）。
     *
     * 摘除写可能触发本 ROM 杀本进程（appops 变更杀进程实证），所以摘除前先挂 +800ms 闹钟：
     * 进程死了由 RebindReceiver 在新进程里幂等写回；进程活着则 600ms 快路先写回并撤闹钟。
     */
    static void rebindAccessibility(Context context, String comp) {
        try {
            String cur = Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
            if (cur == null || !cur.contains(comp)) return;
            scheduleRebindAlarm(context);
            StringBuilder reduced = new StringBuilder();
            for (String item : cur.split(":")) {
                if (item.isEmpty() || item.equals(comp)) continue;
                if (reduced.length() > 0) reduced.append(':');
                reduced.append(item);
            }
            Settings.Secure.putString(context.getContentResolver(), "enabled_accessibility_services",
                    reduced.length() > 0 ? reduced.toString() : "null");
            new Handler(Looper.getMainLooper()).postDelayed(() -> writeBack(context, comp), 600);
        } catch (Throwable ignored) { }
    }

    /** 幂等写回本组件并确保 accessibility_enabled=1；已在列表则直接撤兜底闹钟。 */
    static void writeBack(Context context, String comp) {
        try {
            String now = Settings.Secure.getString(context.getContentResolver(), "enabled_accessibility_services");
            if (now != null && now.contains(comp)) {
                cancelRebindAlarm(context);
                return;
            }
            String back = (now == null || now.isEmpty() || "null".equals(now)) ? comp : now + ":" + comp;
            Settings.Secure.putString(context.getContentResolver(), "enabled_accessibility_services", back);
            if (Settings.Secure.getInt(context.getContentResolver(), "accessibility_enabled", 0) != 1) {
                Settings.Secure.putInt(context.getContentResolver(), "accessibility_enabled", 1);
            }
            cancelRebindAlarm(context);
        } catch (Throwable ignored) { }
    }

    private static void scheduleRebindAlarm(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            am.setExact(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 800, rebindAlarmIntent(context));
        } catch (Throwable ignored) { }
    }

    private static void cancelRebindAlarm(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            am.cancel(rebindAlarmIntent(context));
        } catch (Throwable ignored) { }
    }

    private static PendingIntent rebindAlarmIntent(Context context) {
        return PendingIntent.getBroadcast(context, 0,
                new Intent(context, RebindReceiver.class), PendingIntent.FLAG_UPDATE_CURRENT);
    }
}
