package cn.metty.avalon;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * 一次「进工程模式 → 以太网检测 → 跑 sh /sdcard/c2/fw.sh → 回助手」的完整驾驶（后台线程，约 8-12 秒）。
 *
 * 结构与完整版 com.avalon.helper.AutoDrive 同源，视图 id 来自 fw157 反编译实证
 * （layout/activity_ethernet_check.xml：et_input / btn_run / tv_result）。
 *
 * 与完整版的两处差异：
 *   ① 敲的命令固定为 `sh /sdcard/c2/fw.sh`（单条、无分号、无引号 —— 这个控制台里实证可跑的形态）；
 *   ② 判定不读屏：结果由脚本写 /sdcard/c2d/fw_result，本类轮询该文件拿 HTTP 码。
 */
final class AutoDrive implements Runnable {
    static final String ENG_PKG = "com.desaysv.dsvengmode";
    static final String ENG_MAIN = "com.desaysv.dsvengmode.activity.MainActivity";
    static final String CMD = "sh /sdcard/c2/fw.sh";

    private final AutoService s;

    AutoDrive(AutoService service) { this.s = service; }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    static AccessibilityNodeInfo root(AutoService s) {
        try { return s.getRootInActiveWindow(); } catch (Throwable t) { return null; }
    }

    static AccessibilityNodeInfo byId(AutoService s, String id) {
        AccessibilityNodeInfo r = root(s);
        if (r == null) return null;
        try {
            List<AccessibilityNodeInfo> l = r.findAccessibilityNodeInfosByViewId(ENG_PKG + ":id/" + id);
            return (l == null || l.isEmpty()) ? null : l.get(0);
        } catch (Throwable t) { return null; }
    }

    static AccessibilityNodeInfo byText(AutoService s, String text) {
        AccessibilityNodeInfo r = root(s);
        if (r == null) return null;
        try {
            List<AccessibilityNodeInfo> l = r.findAccessibilityNodeInfosByText(text);
            if (l == null) return null;
            for (AccessibilityNodeInfo n : l) {
                if (n.getText() != null && text.equals(n.getText().toString())) return n;
            }
            return l.isEmpty() ? null : l.get(0);
        } catch (Throwable t) { return null; }
    }

    static AccessibilityNodeInfo firstOfClass(AccessibilityNodeInfo n, String cls) {
        if (n == null) return null;
        if (cls.equals(n.getClassName())) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = firstOfClass(n.getChild(i), cls);
            if (c != null) return c;
        }
        return null;
    }

    static AccessibilityNodeInfo firstScrollable(AccessibilityNodeInfo n) {
        if (n == null) return null;
        if (n.isScrollable() && n.getChildCount() > 0) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = firstScrollable(n.getChild(i));
            if (c != null) return c;
        }
        return null;
    }

    static boolean click(AccessibilityNodeInfo n) {
        if (n == null) return false;
        try {
            if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            AccessibilityNodeInfo p = n.getParent();
            if (p != null && p.isClickable()) return p.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            return false;
        } catch (Throwable t) { return false; }
    }

    static String textOf(AccessibilityNodeInfo n) {
        return n == null || n.getText() == null ? "" : n.getText().toString();
    }

    /** 等 MainActivity 真正回到前台（onStart 置 visible；volatile 跨线程可见）。 */
    static boolean awaitHome(long ms) {
        for (long waited = 0; waited < ms && !MainActivity.visible; waited += 150) sleep(150);
        return MainActivity.visible;
    }

    /**
     * BAL 兜底：无障碍服务上下文里 startActivity 回前台，若助手已在后台超过 ~10 秒，会被
     * Android 10+ 的后台启动限制静默丢弃（不抛异常）。按键走 GLOBAL_ACTION 不受 BAL 约束：
     * BACK 逐层退出工程模式，助手任务自然露头；仍不达则 HOME 兜底，绝不留在工程模式。
     */
    private String backByKeys() {
        for (int k = 0; k < 2 && !MainActivity.visible; k++) {
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            if (awaitHome(900)) return "已回到助手（返回键×" + (k + 1) + "）";
        }
        if (!MainActivity.visible) {
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME);
            return awaitHome(700) ? "已回到助手（桌面键）" : "未能自动返回：已按桌面键，请在桌面点助手图标";
        }
        return "已回到助手";
    }

    @Override public void run() {
        StringBuilder log = new StringBuilder();
        try {
            // 0. 先把脚本刷成随包那份（幂等），再清旧结果——否则读到的可能是上一次的码。
            boolean ready = FwScripts.ensure(s);
            if (!ready) log.append("脚本写入失败（检查存储权限）");
            FwScripts.clearResult();

            // 1. 打开工程模式主菜单
            s.startActivity(new Intent().setClassName(ENG_PKG, ENG_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            log.append("已打开工程模式");

            // 2. 找「以太网检测」，找不到就往下滚
            AccessibilityNodeInfo item = null;
            for (int k = 0; k < 24 && item == null; k++) {
                sleep(500);
                item = byText(s, "以太网检测");
                if (item == null) {
                    AccessibilityNodeInfo sc = firstScrollable(root(s));
                    if (sc != null) sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                }
            }
            if (item == null) throw new Exception("菜单里没找到「以太网检测」");
            if (!click(item)) throw new Exception("点「以太网检测」失败");
            log.append("；已点菜单项");

            // 3. 等控制台输入框
            AccessibilityNodeInfo et = null;
            for (int k = 0; k < 16 && et == null; k++) {
                sleep(500);
                et = byId(s, "et_input");
                if (et == null) et = firstOfClass(root(s), "android.widget.EditText");
            }
            if (et == null) throw new Exception("控制台没出现");
            Bundle b = new Bundle();
            b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, CMD);
            boolean setOk = et.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
            sleep(300);
            log.append("；填命令=").append(setOk).append(" 内容=").append(textOf(byId(s, "et_input")));

            // 4. 点「运行」（uid1000 执行 fw.sh）
            AccessibilityNodeInfo btn = byId(s, "btn_run");
            if (btn == null) btn = byText(s, "运行");
            boolean runOk = click(btn);
            log.append("；点运行=").append(runOk);

            // 5. 等脚本结果文件（脚本内含 1s 等待 + 最多 8s 探测，故给 20s 余量）
            String code = "";
            for (int k = 0; k < 40 && code.isEmpty(); k++) {
                sleep(500);
                code = FwScripts.readResult();
            }
            log.append("；结果=").append(code.isEmpty() ? "无回传" : code)
                    .append(" · ").append(FwScripts.describe(code));
            if (!runOk) log.append("（未点到运行按钮，结果可能来自上一次）");

            // 6. 回助手
            sleep(1200);
            Intent back = new Intent(s, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            String ending;
            try {
                s.startActivity(back);
                ending = awaitHome(900) ? "已回到助手" : backByKeys();
            } catch (Throwable t) {
                ending = backByKeys();
            }
            log.append("；").append(ending);
        } catch (Throwable t) {
            log.append("；异常: ").append(t);
        } finally {
            AutoService.running = false;
        }
        AutoService.publish(log.toString());
    }
}
