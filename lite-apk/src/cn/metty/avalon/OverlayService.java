package cn.metty.avalon;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 悬浮球：单击弹全部应用（4×4 分页），长按弹环形菜单
 * （上=主页 / 左下=返回 / 右下=沙发助手 / 中央=所有应用）。
 *
 * 三块关键实现直接沿用完整版（颜色、几何、坐标测量都别再改）：
 *   ① measureUsableArea：先挂一个透明不可点窗口量出本显示的真实 WM 坐标空间，
 *      再 intersection 屏内可见区与 stable insets；SWX157 的 1920×720 会把常驻 dock 也算进来，
 *      所以额外 intersect(120,90,1920,720)；
 *   ② Orb：拖动夹紧 + 松手吸边 + 位置持久化（orb.right / orb.height）；
 *   ③ 环形几何：r=min(90dp,min((w-c)/2,(h-c)/2))，dx=r·0.866，dy=r·0.5。
 */
public final class OverlayService extends Service {
    private static final String CHANNEL = "avalon_overlay";
    private static final String THEME = "desaysv_display_theme_color";
    private static final int CLOSED = 0, RING = 1, GRID = 2;
    private static final DecelerateInterpolator EASE = new DecelerateInterpolator();
    private static volatile boolean windowAttached;
    static final String SHAFA = "com.shafa.markethd";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> appScan;
    private final Rect safe = new Rect();
    private final ArrayList<App> apps = new ArrayList<>();
    private SharedPreferences prefs;
    private WindowManager wm;
    private Orb orb;
    private WindowManager.LayoutParams orbPosition;
    private View probe;
    private FrameLayout stage, sheet;
    private PageStrip pages;
    private TextView pageCount, previous, next;
    private int mode, page, iconSize, margin, revision;
    private boolean dark, loaded, catalogError, closing, watchingPackages, watchingTheme, destroyed;
    private android.animation.ValueAnimator docking;

    /** 幂等拉起（开机、助手启动时各调一次）。 */
    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        Intent service = new Intent(app, OverlayService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(service);
            else app.startService(service);
        } catch (RuntimeException denied) {
            android.util.Log.w("AvalonOverlay", "overlay service unavailable", denied);
        }
    }

    private static boolean canDraw(Context c) {
        return Build.VERSION.SDK_INT >= 23 ? Settings.canDrawOverlays(c) :
                c.checkCallingOrSelfPermission(Manifest.permission.SYSTEM_ALERT_WINDOW) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("avalon", MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        iconSize = dp(58);
        margin = dp(10);
        dark = readDark();
        Notification.Builder notice;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "助手悬浮球", NotificationManager.IMPORTANCE_LOW));
            notice = new Notification.Builder(this, CHANNEL);
        } else {
            notice = new Notification.Builder(this);
        }
        notice.setContentTitle("Avalon 悬浮球").setContentText("轻点打开应用，长按打开快捷菜单")
                .setSmallIcon(getApplicationInfo().icon).setOngoing(true).setShowWhen(false)
                .setContentIntent(PendingIntent.getActivity(this, 0, assistant(),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        startForeground(1051, notice.build());
        try {
            getContentResolver().registerContentObserver(Settings.Global.getUriFor(THEME), false, themeWatcher);
            watchingTheme = true;
        } catch (RuntimeException ignored) { }
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        registerReceiver(packagesWatcher, packages);
        watchingPackages = true;
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!canDraw(this)) { stopSelf(); return START_NOT_STICKY; }
        if (orb == null && probe == null) measureUsableArea();
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private final ContentObserver themeWatcher = new ContentObserver(main) {
        @Override public void onChange(boolean self) {
            boolean next = readDark();
            if (dark != next) {
                dark = next;
                if (mode != CLOSED && !closing) present(mode, false);
            }
        }
    };

    private final BroadcastReceiver packagesWatcher = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { loadApps(); }
    };

    private boolean readDark() {
        try {
            String value = Settings.Global.getString(getContentResolver(), THEME);
            if ("light".equalsIgnoreCase(value)) return false;
            if ("dark".equalsIgnoreCase(value) || "night".equalsIgnoreCase(value)) return true;
        } catch (RuntimeException ignored) { }
        return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private WindowManager.LayoutParams layout(int w, int h, boolean focusable) {
        int type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams pos = new WindowManager.LayoutParams(w, h, type,
                focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        pos.gravity = Gravity.TOP | Gravity.LEFT;
        pos.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        return pos;
    }

    // 先量出本显示的 WM 坐标空间：已按 OEM 内缩过的窗口坐标不能再内缩第二次。
    private void measureUsableArea() {
        detach(probe);
        final View measuring = new View(this);
        probe = measuring;
        WindowManager.LayoutParams lp = layout(-1, -1, false);
        lp.alpha = 0f;
        lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        measuring.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (measuring == probe && r > l && b > t) main.post(() -> finishMeasure(measuring));
        });
        try {
            wm.addView(measuring, lp);
        } catch (RuntimeException denied) {
            unavailable();
        }
    }

    private void finishMeasure(View measuring) {
        if (probe != measuring || destroyed) return;
        int[] origin = new int[2];
        measuring.getLocationOnScreen(origin);
        Rect visible = new Rect();
        measuring.getWindowVisibleDisplayFrame(visible);
        Rect usable = new Rect(origin[0], origin[1], origin[0] + measuring.getWidth(), origin[1] + measuring.getHeight());
        if (!visible.isEmpty()) usable.intersect(visible);
        Point physical = new Point();
        wm.getDefaultDisplay().getRealSize(physical);
        if (Build.VERSION.SDK_INT >= 23) {
            WindowInsets in = measuring.getRootWindowInsets();
            if (in != null) {
                usable.intersect(in.getStableInsetLeft(), in.getStableInsetTop(),
                        physical.x - in.getStableInsetRight(), physical.y - in.getStableInsetBottom());
            }
        }
        // SWX157：overlay 会报整块物理屏（含常驻 dock）——排除左侧导航条与顶部状态栏。
        if (physical.x == 1920 && physical.y == 720 &&
                ("msmnile_au".equals(Build.PRODUCT) || getPackageManager().hasSystemFeature("android.hardware.type.automotive"))) {
            usable.intersect(120, 90, 1920, 720);
        }
        usable.offset(-origin[0], -origin[1]);
        safe.set(usable);
        detach(measuring);
        probe = null;
        if (!canDraw(this)) { stopSelf(); return; }
        if (orb == null) {
            orb = new Orb();
            orbPosition = layout(iconSize, iconSize, false);
            restorePosition();
            try {
                wm.addView(orb, orbPosition);
                windowAttached = true;
                loadApps();
            } catch (RuntimeException denied) {
                unavailable();
            }
        } else {
            restorePosition();
            moveBall();
            if (mode != CLOSED) present(mode, false);
        }
    }

    private void restorePosition() {
        boolean right = prefs.getBoolean("orb.right", false);
        orbPosition.x = right ? maxX() : minX();
        float y = Math.max(0f, Math.min(1f, prefs.getFloat("orb.height", .5f)));
        orbPosition.y = minY() + Math.round(y * (maxY() - minY()));
    }

    private int minX() { return safe.left + margin; }
    private int minY() { return safe.top + margin; }
    private int maxX() { return Math.max(minX(), safe.right - iconSize - margin); }
    private int maxY() { return Math.max(minY(), safe.bottom - iconSize - margin); }

    private void moveBall() {
        if (orb == null || orb.getParent() == null) return;
        try {
            wm.updateViewLayout(orb, orbPosition);
        } catch (RuntimeException denied) {
            unavailable();
        }
    }

    private void dock() {
        boolean right = orbPosition.x + iconSize / 2 > safe.centerX();
        float y = (float) (orbPosition.y - minY()) / Math.max(1, maxY() - minY());
        prefs.edit().putBoolean("orb.right", right).putFloat("orb.height", y).apply();
        stopDocking();
        docking = android.animation.ValueAnimator.ofInt(orbPosition.x, right ? maxX() : minX());
        docking.setDuration(160);
        docking.setInterpolator(EASE);
        docking.addUpdateListener(v -> { orbPosition.x = (Integer) v.getAnimatedValue(); moveBall(); });
        docking.start();
    }

    private void stopDocking() {
        if (docking != null) { docking.cancel(); docking = null; }
    }

    private Intent assistant() {
        return new Intent(this, MainActivity.class).setAction(Intent.ACTION_MAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    private void launch(Intent i) {
        if (closing) return;
        try {
            startActivity(i);
            close(true);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "此应用暂时无法打开", Toast.LENGTH_SHORT).show();
        }
    }

    private void openPackage(String pkg) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) {
            Toast.makeText(this, "没有找到沙发助手（用 install.sh 装）", Toast.LENGTH_SHORT).show();
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        launch(launch);
    }

    private void unavailable() {
        stopSelf();
    }

    // ---------------------------------------------------------------- 悬浮球

    private final class Orb extends ImageView {
        private float downX, downY;
        private int baseX, baseY;
        private boolean moved, held, pressed;
        private final int slop = ViewConfiguration.get(OverlayService.this).getScaledTouchSlop();
        private final Runnable hold = () -> {
            if (!pressed || moved || !isAttachedToWindow()) return;
            held = true;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            performLongClick();
        };

        Orb() {
            super(OverlayService.this);
            int skin = clamp(prefs.getInt("orb_skin", 4), 1, 4);
            try (InputStream file = getAssets().open("orbs/" + skin + ".png")) {
                setImageBitmap(BitmapFactory.decodeStream(file));
            } catch (java.io.IOException missing) {
                setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
            }
            setScaleType(ScaleType.FIT_CENTER);
            setContentDescription("Avalon 悬浮球，轻点打开应用，长按打开快捷菜单");
            setOnClickListener(v -> { page = 0; present(GRID, true); });
            setOnLongClickListener(v -> { present(RING, true); return true; });
        }

        private void pressScale(float target) {
            animate().cancel();
            animate().scaleX(target).scaleY(target).setDuration(95).setInterpolator(EASE).start();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    stopDocking();
                    pressed = true;
                    moved = held = false;
                    downX = e.getRawX();
                    downY = e.getRawY();
                    baseX = orbPosition.x;
                    baseY = orbPosition.y;
                    pressScale(.94f);
                    postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!pressed || held) return true;
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!moved && Math.hypot(dx, dy) > slop) {
                        moved = true;
                        removeCallbacks(hold);
                        pressScale(1);
                    }
                    if (moved) {
                        orbPosition.x = clamp(baseX + Math.round(dx), minX(), maxX());
                        orbPosition.y = clamp(baseY + Math.round(dy), minY(), maxY());
                        moveBall();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    pressScale(1);
                    if (pressed && moved) dock();
                    else if (pressed && !held) performClick();
                    pressed = false;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);
                    pressScale(1);
                    if (pressed && moved) dock();
                    pressed = false;
                    return true;
                default:
                    return true;
            }
        }

        @Override protected void onDetachedFromWindow() {
            pressed = false;
            removeCallbacks(hold);
            animate().cancel();
            super.onDetachedFromWindow();
        }
    }

    // ---------------------------------------------------------------- 应用清单

    private static final class App {
        final android.content.ComponentName component;
        final String label;
        Bitmap icon;

        App(android.content.ComponentName component, String label) {
            this.component = component;
            this.label = label;
        }
    }

    private void loadApps() {
        final int serial = ++revision;
        final int bitmapSize = Math.min(128, dp(48));
        if (appScan != null) appScan.cancel(true);
        appScan = worker.submit(() -> {
            List<App> found = new ArrayList<>();
            boolean failed = false;
            PackageManager pm = getPackageManager();
            try {
                Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                HashSet<String> packages = new HashSet<>();
                for (ResolveInfo result : pm.queryIntentActivities(query, 0)) {
                    if (Thread.currentThread().isInterrupted()) return;
                    if (result.activityInfo == null) continue;
                    ApplicationInfo info = result.activityInfo.applicationInfo;
                    if (getPackageName().equals(info.packageName) || !info.enabled ||
                            (info.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0 ||
                            !packages.add(info.packageName)) continue;
                    Intent launch = pm.getLaunchIntentForPackage(info.packageName);
                    if (launch == null || launch.getComponent() == null) continue;
                    App app = new App(launch.getComponent(), String.valueOf(info.loadLabel(pm)));
                    try {
                        Drawable icon = info.loadIcon(pm);
                        app.icon = Bitmap.createBitmap(bitmapSize, bitmapSize, Bitmap.Config.ARGB_8888);
                        icon.setBounds(0, 0, bitmapSize, bitmapSize);
                        icon.draw(new Canvas(app.icon));
                    } catch (RuntimeException removed) { }
                    found.add(app);
                }
                Collator order = Collator.getInstance();
                Collections.sort(found, (a, b) -> {
                    int compared = order.compare(a.label, b.label);
                    return compared != 0 ? compared : a.component.getPackageName().compareTo(b.component.getPackageName());
                });
            } catch (RuntimeException unavailable) {
                failed = true;
            }
            final boolean error = failed;
            main.post(() -> {
                if (destroyed || revision != serial) return;
                apps.clear();
                apps.addAll(found);
                loaded = true;
                catalogError = error;
                if (mode == GRID && !closing) present(GRID, false);
            });
        });
    }

    // ---------------------------------------------------------------- 弹出与收起

    private void present(int desired, boolean animated) {
        if (destroyed || orb == null || safe.isEmpty()) return;
        close(false);
        mode = desired;
        stage = new FrameLayout(this) {
            @Override public boolean dispatchKeyEvent(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (e.getAction() == KeyEvent.ACTION_UP) close(true);
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
        };
        stage.setFocusableInTouchMode(true);
        stage.setOnClickListener(v -> close(true));
        stage.setBackgroundColor(mode == GRID ? (dark ? 0x68061018 : 0x54343d40) : 0x16060a10);
        WindowManager.LayoutParams pos = layout(safe.width(), safe.height(), true);
        pos.x = safe.left;
        pos.y = safe.top;
        try {
            wm.addView(stage, pos);
        } catch (RuntimeException denied) {
            close(false);
            unavailable();
            return;
        }
        int ax = orbPosition.x - safe.left + iconSize / 2;
        int ay = orbPosition.y - safe.top + iconSize / 2;
        if (desired == RING) buildRing(ax, ay); else buildGrid(ax, ay);
        orb.setVisibility(View.INVISIBLE);
        stage.requestFocus();
        if (animated && sheet != null) {
            sheet.setAlpha(0f);
            sheet.setScaleX(.93f);
            sheet.setScaleY(.93f);
            sheet.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).setInterpolator(EASE).start();
        }
    }

    // 六边形排布：中央=所有应用 / 正上=主页 / 左下=返回 / 右下=沙发助手
    private void buildRing(int ax, int ay) {
        int width = safe.width(), height = safe.height();
        int cell = Math.min(dp(64), Math.max(dp(38), Math.min(width, height) / 4));
        int radius = Math.min(dp(90), Math.min((width - cell) / 2, (height - cell) / 2));
        radius = Math.max(0, radius);
        int dx = Math.round(radius * .8660254f), dy = Math.round(radius * .5f);
        int rw = 2 * dx + cell, rh = radius + dy + cell;
        int cx = clamp(ax, dx + cell / 2, width - dx - cell / 2);
        int cy = clamp(ay, radius + cell / 2, height - dy - cell / 2);
        sheet = new FrameLayout(this);
        put(stage, sheet, rw, rh, cx - dx - cell / 2, cy - radius - cell / 2);
        sheet.setPivotX(dx + cell / 2);
        sheet.setPivotY(radius + cell / 2);
        ringItem("所有应用", 0, dx, radius, cell, () -> { page = 0; present(GRID, true); });
        ringItem("主页", 1, dx, 0, cell, () -> launch(assistant()));
        ringItem("返回", 2, 0, radius + dy, cell, () -> close(true));
        ringItem("沙发助手", 3, dx * 2, radius + dy, cell, () -> openPackage(SHAFA));
    }

    private void ringItem(String label, int id, int x, int y, int size, Runnable action) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setBackground(surface(id == 0 ? accentSurface() : surfaceColor(), size / 2));
        item.setElevation(dp(3));
        item.setContentDescription(label);
        item.setFocusable(true);
        item.setOnClickListener(v -> action.run());
        int g = Math.min(size / 3, dp(22));
        item.addView(new Glyph(id), g, g);
        TextView title = text(label, Math.min(14, size / density() / 4), ink());
        title.setGravity(Gravity.CENTER);
        title.setIncludeFontPadding(false);
        item.addView(title, -2, -2);
        put(sheet, item, size, size, x, y);
    }

    private final class Glyph extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final int id;

        Glyph(int id) { super(OverlayService.this); this.id = id; }

        @Override protected void onDraw(Canvas c) {
            c.save();
            c.scale(getWidth() / 24f, getHeight() / 24f);
            p.setColor(ink());
            p.setStrokeWidth(1.8f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStyle(Paint.Style.STROKE);
            if (id == 0) {
                for (int y = 3; y <= 13; y += 10) for (int x = 3; x <= 13; x += 10)
                    c.drawRoundRect(x, y, x + 7, y + 7, 1.7f, 1.7f, p);
            } else if (id == 1) {
                Path path = new Path();
                path.moveTo(2, 11); path.lineTo(12, 3); path.lineTo(22, 11);
                path.moveTo(5, 10); path.lineTo(5, 21); path.lineTo(10, 21); path.lineTo(10, 15);
                path.lineTo(14, 15); path.lineTo(14, 21); path.lineTo(19, 21); path.lineTo(19, 10);
                c.drawPath(path, p);
            } else if (id == 2) {
                Path path = new Path();
                path.moveTo(12, 5); path.lineTo(5, 12); path.lineTo(12, 19);
                path.moveTo(6, 12); path.lineTo(21, 12);
                c.drawPath(path, p);
            } else {
                // 沙发助手：商店提袋
                c.drawRoundRect(4, 8, 20, 21, 2.4f, 2.4f, p);
                c.drawArc(8, 3, 16, 13, 180, 180, false, p);
            }
            c.restore();
        }
    }

    private void buildGrid(int ax, int ay) {
        int gap = dp(10);
        int width = Math.max(1, Math.min(safe.width() - 2 * gap, dp(570)));
        // 高度跟内容走：只有 4 个应用时不该给一个 455dp 的空面板
        int onPage = Math.max(1, Math.min(16, apps.size() - page * 16));
        int rows = Math.max(1, (onPage + 3) / 4);
        int rowH = dp(72);
        int headH = dp(48);
        int footH = pageTotal() > 1 ? dp(40) : dp(10);
        int height = Math.max(1, Math.min(safe.height() - 2 * gap,
                Math.min(dp(455), headH + rows * rowH + footH)));
        int x = clamp(ax + iconSize / 2 + gap, gap, safe.width() - width - gap);
        if (ax > safe.width() / 2) x = clamp(ax - iconSize / 2 - gap - width, gap, safe.width() - width - gap);
        int y = clamp(ay - height / 2, gap, safe.height() - height - gap);
        sheet = new FrameLayout(this);
        sheet.setBackground(surface(surfaceColor(), dp(26)));
        sheet.setClickable(true);
        sheet.setElevation(dp(4));
        sheet.setClipToOutline(true);
        put(stage, sheet, width, height, x, y);
        sheet.setPivotX(clamp(ax - x, 0, width));
        sheet.setPivotY(clamp(ay - y, 0, height));
        int pad = Math.min(dp(17), width / 12), head = Math.min(dp(48), Math.max(dp(36), height / 4));
        TextView title = text("所有应用", 20, ink());
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        put(sheet, title, width / 2, head, pad, 0);
        TextView done = button("关闭", "收起应用列表", () -> close(true));
        put(sheet, done, dp(54), Math.min(head, dp(44)), width - pad - dp(54), Math.max(0, (head - dp(44)) / 2));
        page = clamp(page, 0, pageTotal() - 1);
        if (apps.isEmpty()) {
            String status = !loaded ? "正在读取应用…" : catalogError ? "暂时无法读取应用" : "尚无可启动的第三方应用";
            TextView empty = text(status, 16, secondary());
            empty.setGravity(Gravity.CENTER);
            put(sheet, empty, width, Math.max(1, height - head), 0, head);
            return;
        }
        int foot = pageTotal() > 1 ? Math.min(dp(40), height / 7) : pad;
        int gridW = width - 2 * pad, gridH = Math.max(1, height - head - foot);
        int slotH = Math.max(1, gridH / 4);
        pages = new PageStrip(gridW, gridH);
        put(sheet, pages, gridW, gridH, pad, head);
        if (pageTotal() > 1) {
            int center = width / 2, hit = dp(48);
            previous = button("‹", "上一页", () -> selectPage(page - 1, true));
            next = button("›", "下一页", () -> selectPage(page + 1, true));
            pageCount = text("", 14, secondary());
            pageCount.setGravity(Gravity.CENTER);
            put(sheet, previous, hit, foot, center - hit * 3 / 2, height - foot);
            put(sheet, pageCount, hit, foot, center - hit / 2, height - foot);
            put(sheet, next, hit, foot, center + hit / 2, height - foot);
        }
        final PageStrip built = pages;
        built.post(() -> { if (pages == built) selectPage(page, false); });
    }

    private int pageTotal() { return Math.max(1, (apps.size() + 15) / 16); }

    private void selectPage(int target, boolean animate) {
        if (pages == null || mode != GRID) return;
        page = clamp(target, 0, pageTotal() - 1);
        pages.populate(page);
        if (animate) pages.smoothScrollTo(page * pages.pageWidth, 0);
        else pages.scrollTo(page * pages.pageWidth, 0);
        if (pageCount != null) {
            pageCount.setText((page + 1) + " / " + pageTotal());
            previous.setEnabled(page > 0);
            previous.setAlpha(page > 0 ? 1f : .3f);
            next.setEnabled(page + 1 < pageTotal());
            next.setAlpha(page + 1 < pageTotal() ? 1f : .3f);
        }
    }

    private final class PageStrip extends HorizontalScrollView {
        final int pageWidth, pageHeight;
        final LinearLayout track;
        final int slop = ViewConfiguration.get(OverlayService.this).getScaledTouchSlop();
        float down;
        int start;

        PageStrip(int w, int h) {
            super(OverlayService.this);
            pageWidth = w;
            pageHeight = h;
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            track = new LinearLayout(OverlayService.this);
            track.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < pageTotal(); i++) {
                FrameLayout slot = new FrameLayout(OverlayService.this);
                track.addView(slot, new LinearLayout.LayoutParams(w, h));
            }
            addView(track, new FrameLayout.LayoutParams(-2, h));
            populate(page);
        }

        void populate(int near) {
            for (int i = 0; i < track.getChildCount(); i++) {
                FrameLayout slot = (FrameLayout) track.getChildAt(i);
                if (Math.abs(i - near) > 1) {
                    if (slot.getChildCount() > 0) slot.removeAllViews();
                } else if (slot.getChildCount() == 0) {
                    slot.addView(appGrid(i, pageHeight), new FrameLayout.LayoutParams(-1, -1));
                }
            }
        }

        @Override public boolean dispatchTouchEvent(MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) { down = e.getX(); start = page; }
            boolean handled = super.dispatchTouchEvent(e);
            if (action == MotionEvent.ACTION_UP && pages == this) {
                float dx = e.getX() - down;
                if (Math.abs(dx) > slop) {
                    int target = Math.abs(dx) > Math.min(dp(36), pageWidth * .12f) ? start + (dx < 0 ? 1 : -1) : start;
                    selectPage(target, true);
                }
            } else if (action == MotionEvent.ACTION_CANCEL && pages == this) {
                selectPage(start, true);
            }
            return handled;
        }

        @Override public void fling(int velocity) { /* 翻页动画由 selectPage 接管 */ }
    }

    private View appGrid(int index, int height) {
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int count = Math.max(0, Math.min(16, apps.size() - index * 16));
        int rows = Math.max(1, Math.min(4, (count + 3) / 4));
        int slotH = Math.max(1, height / rows);
        int imageH = Math.max(1, Math.min(dp(43), (int) (slotH * .56f)));
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            grid.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
            for (int c = 0; c < 4; c++) {
                int idx = index * 16 + r * 4 + c;
                LinearLayout item = new LinearLayout(this);
                item.setGravity(Gravity.CENTER);
                item.setOrientation(LinearLayout.VERTICAL);
                row.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
                if (idx >= apps.size()) continue;
                App app = apps.get(idx);
                item.setBackground(surface(Color.TRANSPARENT, dp(12)));
                item.setContentDescription(app.label);
                item.setFocusable(true);
                item.setOnClickListener(v -> launch(Intent.makeMainActivity(app.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
                ImageView icon = new ImageView(this);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                if (app.icon != null) icon.setImageBitmap(app.icon);
                else icon.setImageResource(android.R.drawable.sym_def_app_icon);
                item.addView(icon, imageH, imageH);
                TextView label = text(app.label, Math.min(14, slotH / density() * .28f), ink());
                label.setGravity(Gravity.CENTER);
                label.setSingleLine();
                label.setIncludeFontPadding(false);
                label.setPadding(dp(2), dp(1), dp(2), 0);
                label.setEllipsize(TextUtils.TruncateAt.END);
                item.addView(label, -1, -2);
            }
        }
        return grid;
    }

    private void close(boolean animated) {
        FrameLayout oldStage = stage, oldSheet = sheet;
        if (oldStage == null) return;
        if (animated && closing) return;
        if (oldSheet != null) oldSheet.animate().cancel();
        if (animated && oldSheet != null) {
            closing = true;
            oldSheet.animate().alpha(0f).scaleX(.94f).scaleY(.94f).setDuration(115).setInterpolator(EASE)
                    .withEndAction(() -> { if (stage == oldStage) close(false); }).start();
            return;
        }
        stage = sheet = null;
        pages = null;
        pageCount = previous = next = null;
        closing = false;
        mode = CLOSED;
        detach(oldStage);
        if (orb != null) {
            orb.setScaleX(1);
            orb.setScaleY(1);
            orb.setVisibility(View.VISIBLE);
        }
    }

    // ---------------------------------------------------------------- 小工具

    private int surfaceColor() { return dark ? 0xf122343e : 0xf7f2f5f3; }
    private int accentSurface() { return dark ? 0xff3c635f : 0xffc2dfd7; }
    private int ink() { return dark ? 0xfff1f7f7 : 0xff1c3237; }
    private int secondary() { return dark ? 0xffb4c5c8 : 0xff53696b; }
    private float density() { return getResources().getDisplayMetrics().density; }
    private int dp(float v) { return Math.round(v * density()); }

    private static int clamp(int x, int min, int max) {
        return Math.max(min, Math.min(x, Math.max(min, max)));
    }

    private TextView text(String value, float sp, int color) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextSize(sp);
        v.setTextColor(color);
        return v;
    }

    private TextView button(String value, String label, Runnable action) {
        TextView v = text(value, 16, ink());
        v.setGravity(Gravity.CENTER);
        v.setContentDescription(label);
        v.setBackground(surface(Color.TRANSPARENT, dp(12)));
        v.setFocusable(true);
        v.setOnClickListener(view -> action.run());
        return v;
    }

    private Drawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        if (color != Color.TRANSPARENT) shape.setStroke(dp(1), dark ? 0xff526770 : 0xffbfcdcc);
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x427cbaac : 0x3272a798), shape, null);
    }

    private static void put(FrameLayout parent, View child, int w, int h, int x, int y) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.LEFT);
        p.leftMargin = x;
        p.topMargin = y;
        parent.addView(child, p);
    }

    private void detach(View view) {
        if (view != null && view.getParent() != null) {
            try { wm.removeViewImmediate(view); } catch (RuntimeException ignored) { }
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        dark = readDark();
        stopDocking();
        if (orb != null) measureUsableArea();
    }

    @Override public void onDestroy() {
        destroyed = true;
        stopDocking();
        worker.shutdownNow();
        main.removeCallbacksAndMessages(null);
        if (watchingTheme) getContentResolver().unregisterContentObserver(themeWatcher);
        if (watchingPackages) unregisterReceiver(packagesWatcher);
        detach(probe);
        probe = null;
        close(false);
        detach(orb);
        orb = null;
        windowAttached = false;
        stopForeground(true);
        super.onDestroy();
    }
}
