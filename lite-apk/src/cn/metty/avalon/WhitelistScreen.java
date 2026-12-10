package cn.metty.avalon;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 白名单页：原厂服务状态 / 自动开关 / 已确认数 / 手动多选提交。
 *
 * 这一页不做「自建名单」——只调原厂 com.desaysv.vehiclemonitor 的 WhiteAppsRemote，
 * 语义是「登记给原厂管家：别清我、放我网」，与防火墙（关 sviptables 总闸）是两条独立的腿。
 */
final class WhitelistScreen {
    private final MainActivity a;
    private final UiKit ui;
    private final Runnable onBack;
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();

    private TextView serviceState, countState, feedback;
    private LinearLayout list;
    private boolean writing;

    WhitelistScreen(MainActivity activity, UiKit kit, Runnable onBack) {
        this.a = activity;
        this.ui = kit;
        this.onBack = onBack;
    }

    View build() {
        LinearLayout root = ui.col();
        root.setBackgroundColor(ui.bg);
        root.setFocusableInTouchMode(true);

        // 头部
        LinearLayout header = ui.row();
        ui.pad(header, 24, 12, 24, 6);
        TextView back = ui.bold("‹", 28, ui.ink);
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("返回");
        back.setBackground(ui.round(ui.panelAlt, ui.line, 12));
        ui.press(back);
        back.setOnClickListener(v -> onBack.run());
        header.addView(back, new LinearLayout.LayoutParams(ui.dp(48), ui.dp(44)));
        ui.gap(header, 14);
        header.addView(ui.bold("应用白名单", 26, ui.ink));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // 状态卡
        LinearLayout card = ui.card();
        ui.pad(card, 18, 14, 18, 12);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.leftMargin = ui.dp(24);
        cardParams.rightMargin = ui.dp(24);
        root.addView(card, cardParams);

        LinearLayout line1 = ui.row();
        ui.pad(line1, 0, 6, 0, 6);
        line1.addView(ui.text("原厂白名单服务", 16, ui.muted), new LinearLayout.LayoutParams(0, -2, 1));
        serviceState = ui.bold("—", 16, ui.ink);
        line1.addView(serviceState);
        card.addView(line1, new LinearLayout.LayoutParams(-1, -2));

        divider(card);

        LinearLayout line2 = ui.row();
        ui.pad(line2, 0, 6, 0, 6);
        LinearLayout labels = ui.col();
        labels.addView(ui.text("自动白名单", 16, ui.muted));
        labels.addView(ui.text("每 15 分钟全量重放 + 新装即入", 13, ui.muted));
        line2.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        Switch auto = new Switch(a);
        auto.setChecked(GuardianService.auto(a));
        auto.setContentDescription("自动白名单");
        auto.setOnClickListener(v -> {
            boolean on = auto.isChecked();
            a.getSharedPreferences("avalon", 0).edit().putBoolean("guardian", on).apply();
            GuardianService.sync(a);
            toast(on ? "自动白名单已开启" : "自动白名单已关闭");
            refresh();
        });
        line2.addView(auto);
        card.addView(line2, new LinearLayout.LayoutParams(-1, -2));

        divider(card);

        LinearLayout line3 = ui.row();
        ui.pad(line3, 0, 6, 0, 6);
        line3.addView(ui.text("已确认", 16, ui.muted), new LinearLayout.LayoutParams(0, -2, 1));
        countState = ui.bold("0 项", 16, ui.ink);
        line3.addView(countState);
        card.addView(line3, new LinearLayout.LayoutParams(-1, -2));

        feedback = ui.text("", 14, ui.muted);
        ui.pad(feedback, 24, 10, 24, 0);
        root.addView(feedback, new LinearLayout.LayoutParams(-1, -2));

        // 操作行
        LinearLayout actions = ui.row();
        ui.pad(actions, 24, 10, 24, 6);
        TextView all = ui.bold("全选第三方", 16, ui.accent);
        all.setGravity(Gravity.CENTER);
        all.setBackground(ui.round(ui.accentSoft, ui.line, 12));
        ui.press(all);
        all.setOnClickListener(v -> { selectAll(); toast("已全选待提交"); });
        actions.addView(all, new LinearLayout.LayoutParams(0, ui.dp(46), 1));
        ui.gap(actions, 12);
        TextView submit = ui.bold("提交所选", 16, ui.ink);
        submit.setGravity(Gravity.CENTER);
        submit.setBackground(ui.round(ui.panelAlt, ui.line, 12));
        ui.press(submit);
        submit.setOnClickListener(v -> submit());
        actions.addView(submit, new LinearLayout.LayoutParams(0, ui.dp(46), 1));
        root.addView(actions, new LinearLayout.LayoutParams(-1, -2));

        // 应用列表
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(false);
        ui.pad(scroll, 24, 6, 24, 16);
        list = ui.col();
        scroll.addView(list, new LinearLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        fillList();
        refresh();
        return root;
    }

    private void divider(LinearLayout parent) {
        View line = new View(a);
        line.setBackgroundColor(ui.line);
        parent.addView(line, new LinearLayout.LayoutParams(-1, 1));
    }

    private void fillList() {
        list.removeAllViews();
        List<ApplicationInfo> apps = new ArrayList<>();
        PackageManager pm = a.getPackageManager();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) continue;
            apps.add(info);
        }
        if (apps.isEmpty()) {
            list.addView(ui.text("还没有第三方应用。装应用后这里会自动出现。", 15, ui.muted),
                    new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        for (ApplicationInfo info : apps) {
            LinearLayout row = ui.row();
            ui.pad(row, 14, 10, 14, 10);
            row.setBackground(ui.round(ui.panel, ui.line, 12));
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
            rowParams.bottomMargin = ui.dp(8);
            list.addView(row, rowParams);

            CheckBox box = new CheckBox(a);
            box.setChecked(selected.contains(info.packageName));
            box.setClickable(false);
            box.setFocusable(false);
            row.addView(box, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));

            LinearLayout words = ui.col();
            String label;
            try { label = String.valueOf(info.loadLabel(pm)); } catch (RuntimeException broken) { label = info.packageName; }
            words.addView(ui.bold(label, 17, ui.ink));
            words.addView(ui.text(info.packageName, 13, ui.muted));
            row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));

            ui.press(row);
            row.setOnClickListener(v -> {
                if (!selected.remove(info.packageName)) selected.add(info.packageName);
                box.setChecked(selected.contains(info.packageName));
                refresh();
            });
        }
    }

    private void selectAll() {
        selected.clear();
        PackageManager pm = a.getPackageManager();
        for (ApplicationInfo info : pm.getInstalledApplications(0)) {
            if ((info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) == 0) {
                selected.add(info.packageName);
            }
        }
        fillList();
        refresh();
    }

    void refresh() {
        if (serviceState == null) return;
        boolean present = WhitelistClient.managerPresent(a);
        serviceState.setText(present ? "可用" : "不可用");
        serviceState.setTextColor(present ? ui.ok : ui.warn);
        countState.setText(GuardianService.confirmedCount(a) + " 项");
        if (!writing) {
            feedback.setText(selected.isEmpty()
                    ? (present ? "勾选要加入原厂白名单的应用，或直接依赖自动白名单。" : "此设备未提供原厂白名单服务（不是 SWX157 固件？）")
                    : "已选 " + selected.size() + " 项待提交");
        }
    }

    private void submit() {
        if (writing) return;
        if (!WhitelistClient.managerPresent(a)) { toast("此设备没有可用的原厂白名单服务"); return; }
        List<String> names = new ArrayList<>(selected);
        if (names.isEmpty()) { toast("先在列表里勾选应用"); return; }
        writing = true;
        feedback.setText("正在提交给原厂管家…");
        WhitelistClient.addManual(a, names, result -> a.report(result.optString("message", "原厂服务未返回结果")));
        a.main.postDelayed(() -> {
            writing = false;
            refresh();
        }, 1500);
    }

    private void toast(String text) { a.report(text); }
}
