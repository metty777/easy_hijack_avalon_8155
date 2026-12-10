package cn.metty.avalon;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 视觉语言（完整版 NativeUi 的裁剪版）：深/浅两套色板、DP 单位换算、卡片与按钮工厂。 */
final class UiKit {
    final Context context;
    final boolean night;
    final int bg, panel, panelAlt, ink, muted, line, accent, accentSoft, warn, ok;
    final float unit;

    UiKit(Context c) {
        context = c;
        night = isNight(c);
        bg = night ? 0xff12232b : 0xffefefed;
        panel = night ? 0xff1c3039 : 0xfffafaf8;
        panelAlt = night ? 0xff233c43 : 0xffe3e8e5;
        ink = night ? 0xffeef5f3 : 0xff152a2c;
        muted = night ? 0xffb1c4c7 : 0xff526466;
        line = night ? 0xff344b53 : 0xffcbd3ce;
        accent = night ? 0xffa9dfcf : 0xff205e57;
        accentSoft = night ? 0xff31524f : 0xffcfe5dc;
        warn = night ? 0xffeed09b : 0xff805112;
        ok = night ? 0xff9ad7b0 : 0xff2e7d4f;
        android.util.DisplayMetrics m = c.getResources().getDisplayMetrics();
        float longSide = Math.max(m.widthPixels, m.heightPixels);
        float shortSide = Math.min(m.widthPixels, m.heightPixels);
        // 物理很宽的车机可能报 mdpi；保证一臂距离仍可读（与完整版同一算法）。
        float cockpit = Math.min(longSide / 1370f, shortSide / 520f);
        float available = Math.min(longSide / 920f, shortSide / 370f);
        unit = Math.max(.65f, Math.min(Math.max(m.density, cockpit), available));
    }

    static boolean isNight(Context c) {
        try {
            String value = Settings.Global.getString(c.getContentResolver(), "desaysv_display_theme_color");
            if ("light".equalsIgnoreCase(value)) return false;
            if ("dark".equalsIgnoreCase(value) || "night".equalsIgnoreCase(value)) return true;
        } catch (RuntimeException ignored) { }
        return (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    int dp(float v) { return Math.round(v * unit); }

    TextView text(String s, float size, int color) {
        TextView v = new TextView(context);
        v.setText(s);
        v.setTextColor(color);
        v.setIncludeFontPadding(false);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * unit);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    TextView bold(String s, float size, int color) {
        TextView v = text(s, size, color);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    LinearLayout col() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    GradientDrawable round(int fill, int stroke, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }

    Drawable surface(int fill, int stroke, float radius) {
        ColorStateList colors = ColorStateList.valueOf(night ? 0x306ee4c9 : 0x2524695b);
        return new RippleDrawable(colors, round(fill, stroke, radius), round(0xffffffff, 0, radius));
    }

    void press(View v) {
        v.setFocusable(true);
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                v.setForeground(new RippleDrawable(ColorStateList.valueOf(night ? 0x306ee4c9 : 0x2524695b),
                        null, round(0xffffffff, 0, 12)));
            } else {
                v.setBackground(new RippleDrawable(ColorStateList.valueOf(night ? 0x306ee4c9 : 0x2524695b),
                        v.getBackground(), round(0xffffffff, 0, 12)));
            }
        } catch (RuntimeException ignored) { }
    }

    void pad(View v, int l, int t, int r, int b) { v.setPadding(dp(l), dp(t), dp(r), dp(b)); }

    void space(LinearLayout p, int h) { p.addView(new View(context), new LinearLayout.LayoutParams(1, dp(h))); }

    void gap(LinearLayout p, int w) { p.addView(new View(context), new LinearLayout.LayoutParams(dp(w), 1)); }

    LinearLayout card() {
        LinearLayout l = col();
        l.setBackground(round(panel, line, 18));
        l.setClipToOutline(true);
        return l;
    }

    LinearLayout scroller(android.view.ViewGroup parent) {
        ScrollView s = new ScrollView(context);
        s.setId(android.R.id.list);
        s.setFillViewport(false);
        s.setVerticalScrollBarEnabled(false);
        LinearLayout inner = col();
        s.addView(inner);
        parent.addView(s, new LinearLayout.LayoutParams(-1, 0, 1));
        return inner;
    }
}
