package cn.metty.avalon;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.autoai.appstore.R;

/**
 * 主页：三个按钮 + 状态卡。
 *
 * 1) 一键关闭防火墙 —— 走无障碍代敲工程模式控制台（uid1000）执行 sh /sdcard/c2/fw.sh；
 * 2) 打开沙发助手 —— 普通 startActivity；
 * 3) 打开工程模式 —— 普通 startActivity。
 *
 * 白纸车首装后：钥匙由 install.sh 预置 → 无障碍自开 → 按钮 1 全自动。
 */
public class MainActivity extends Activity {
    static volatile boolean visible;

    private final Handler main = new Handler(Looper.getMainLooper());
    private UiKit ui;
    private TextView keyState, a11yState, lastState, firewallTitle, firewallHint;
    private boolean ticking;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new UiKit(this);
        setContentView(shell());
        // 悬浮球常驻：app 一被打开就确保服务在跑（开机另有 StartupReceiver）。
        OverlayService.sync(this);
    }

    private View shell() {
        LinearLayout root = ui.col();
        root.setBackgroundColor(ui.bg);
        root.setFocusableInTouchMode(true);

        // ---- 头部 ----
        LinearLayout header = ui.row();
        ui.pad(header, 30, 14, 24, 8);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_avalon);
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));
        ui.gap(header, 12);
        LinearLayout titles = ui.col();
        titles.addView(ui.bold("Avalon 精简版", 24, ui.ink));
        titles.addView(ui.text("一键关防火墙 · 悬浮球 · 白名单", 14, ui.muted));
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView version = ui.text(versionName(), 13, ui.muted);
        version.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(version);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // ---- 内容 ----
        LinearLayout body = ui.col();
        ui.pad(body, 30, 6, 30, 18);
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        // 状态卡
        LinearLayout status = ui.card();
        ui.pad(status, 18, 14, 18, 14);
        body.addView(status, new LinearLayout.LayoutParams(-1, -2));
        keyState = statusRow(status, "钥匙（WRITE_SECURE_SETTINGS）");
        statusDivider(status);
        a11yState = statusRow(status, "无障碍通道");
        statusDivider(status);
        lastState = statusRow(status, "上一次执行");

        ui.space(body, 16);

        // 三个按钮
        action(body, "一键关闭防火墙", "自动进工程模式执行关防火墙，约十秒后回到这里",
                () -> {
                    String message = AutoService.kick(MainActivity.this);
                    if (message != null) report(message);
                    refresh();
                    tick();
                }, true);
        action(body, "打开沙发助手", "com.shafa.markethd，未安装时用 install.sh 装",
                () -> openPackage("com.shafa.markethd"), false);
        action(body, "打开工程模式", "dsvengmode：以太网检测控制台（手跑 install.sh 的入口）",
                () -> AutoService.openEngMode(this), false);

        ui.space(body, 12);
        TextView note = ui.text("请在驻车时操作。首次装机需要在工程模式控制台跑一次 install.sh。", 14, ui.muted);
        note.setGravity(Gravity.CENTER);
        body.addView(note, new LinearLayout.LayoutParams(-1, -2));
        return root;
    }

    private String versionName() {
        try {
            android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
            return (info.versionName == null ? "" : info.versionName) + " · 构建 " + info.versionCode;
        } catch (android.content.pm.PackageManager.NameNotFoundException absent) {
            return "";
        }
    }

    private TextView statusRow(LinearLayout parent, String label) {
        LinearLayout row = ui.row();
        ui.pad(row, 0, 7, 0, 7);
        row.addView(ui.text(label, 16, ui.muted), new LinearLayout.LayoutParams(0, -2, 1));
        TextView value = ui.bold("—", 16, ui.ink);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(value);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return value;
    }

    private void statusDivider(LinearLayout parent) {
        View line = new View(this);
        line.setBackgroundColor(ui.line);
        parent.addView(line, new LinearLayout.LayoutParams(-1, 1));
    }

    /** 一张可点的大卡：标题 + 一行说明 + 右侧箭头。 */
    private void action(LinearLayout parent, String title, String hint, Runnable run, boolean primary) {
        LinearLayout card = ui.col();
        card.setBackground(ui.round(primary ? ui.accentSoft : ui.panel,
                primary ? ui.accent : ui.line, 16));
        card.setClipToOutline(true);
        ui.pad(card, 20, 16, 18, 16);
        ui.press(card);
        card.setOnClickListener(v -> run.run());
        card.setFocusable(true);

        LinearLayout line = ui.row();
        TextView name = ui.bold(title, 21, ui.ink);
        line.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = ui.text("›", 24, ui.muted);
        line.addView(arrow);
        card.addView(line, new LinearLayout.LayoutParams(-1, -2));
        ui.space(card, 5);
        card.addView(ui.text(hint, 14, ui.muted), new LinearLayout.LayoutParams(-1, -2));

        parent.addView(card, new LinearLayout.LayoutParams(-1, -2));
        ui.space(parent, 12);
        if (primary) { firewallTitle = name; firewallHint = null; }
    }

    private void openPackage(String pkg) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            report("com.shafa.markethd".equals(pkg)
                    ? "没有找到沙发助手：用 install.sh 装好后再点"
                    : "系统未提供此应用的启动入口");
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(launch);
        } catch (RuntimeException refused) {
            report("系统拒绝打开此应用");
        }
    }

    void report(String message) {
        if (message == null || message.isEmpty()) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> report(message));
            return;
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        refresh();
    }

    private void refresh() {
        boolean key = SelfEnable.secure(this);
        keyState.setText(key ? "已授权" : "未授权（跑一次 install.sh）");
        keyState.setTextColor(key ? ui.ok : ui.warn);

        boolean mounted = AutoService.inst != null;
        a11yState.setText(mounted ? "已挂载" : (key ? "未挂载（点按钮 1 自动挂）" : "未挂载"));
        a11yState.setTextColor(mounted ? ui.ok : (key ? ui.warn : ui.muted));

        String notice = AutoService.notice;
        if (notice == null || notice.isEmpty()) {
            String code = FwScripts.readResult();
            notice = code.isEmpty() ? "尚未执行" : FwScripts.describe(code);
        }
        lastState.setText(notice);
        lastState.setTextColor(ui.ink);
        if (firewallTitle != null) {
            firewallTitle.setText(AutoService.running ? "正在执行…" : "一键关闭防火墙");
        }
    }

    /** 自动执行期间每秒刷一次状态（AutoDrive 最长约 20s）。 */
    private void tick() {
        if (ticking) return;
        ticking = true;
        main.post(new Runnable() {
            @Override public void run() {
                if (isDestroyed()) { ticking = false; return; }
                refresh();
                if (AutoService.running) {
                    main.postDelayed(this, 1000);
                } else {
                    ticking = false;
                    refresh();
                }
            }
        });
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        refresh();
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        OverlayService.sync(this);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
        if (AutoService.running) tick();
    }

    @Override protected void onStop() {
        visible = false;
        super.onStop();
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
