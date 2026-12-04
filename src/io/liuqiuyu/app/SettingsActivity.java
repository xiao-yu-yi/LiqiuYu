package io.liuqiuyu.app;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;

/**
 * LiuqiuYu 设置界面：iOS 大标题、分组设置与悬浮液态玻璃导航（纯代码，无 AndroidX）。
 * 页面与弹窗共用浅色 / 深色配色。
 */
public class SettingsActivity extends Activity {
    private static final String TAG = "LiuqiuYu";
    private static final PathInterpolator EASE_DOWN = new PathInterpolator(0.25f, 0.1f, 0.25f, 1f);
    private static final PathInterpolator EASE_UP = new PathInterpolator(0.33f, 0f, 0.67f, 1f);
    private static final PathInterpolator EASE_SWITCH = new PathInterpolator(0.2f, 0f, 0.1f, 1f);

    static final String EXTRA_PAGE = "page", PAGE_ISLAND = "island", PAGE_SYSGLASS = "sysglass", PAGE_NC = "nc",
            PAGE_ABOUT = "about";
    private boolean dark, island, sysglass, nc;
    private int cBg, cCard, cTitle, cSummary, cHeading, cDivider, cAccent, cTrackOff, cRingOff, cPress, cChevron, cCircle, cIcon;

    private FrameLayout frame;
    private LinearLayout root;
    private ScrollView scroll;
    private FrameLayout bar;
    private OvalGlassNavigation bottomNav;
    private TextView compactTitle;

    @Override protected void attachBaseContext(Context base) {
        var pref = base.getSharedPreferences("ui", MODE_PRIVATE);
        Configuration cfg = new Configuration(base.getResources().getConfiguration());
        int mode = pref.getInt("appearance",0);
        if (mode != 0) cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | (mode == 2 ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
        cfg.densityDpi = Math.round(base.getResources().getDisplayMetrics().densityDpi * (themeScale(pref) / 100f));
        super.attachBaseContext(base.createConfigurationContext(cfg));
    }

    static int themeScale(android.content.SharedPreferences prefs) {
        return prefs.getInt("scale_percent", 85 + 5 * prefs.getInt("scale", 3));
    }

    private void palette() {
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            cBg = 0xFF000000; cCard = 0xFF1C1C1E; cTitle = 0xFFF5F5F7; cSummary = 0xFF98989F;
            cHeading = 0xFF98989F; cDivider = 0xFF38383A; cAccent = 0xFF6BA6FF; cTrackOff = 0xFF39393D;
            cRingOff = 0xFF636366; cPress = 0x24FFFFFF; cChevron = 0xFF636366; cCircle = 0xFF2C2C2E; cIcon = cTitle;
        } else {
            cBg = 0xFFF2F2F7; cCard = 0xFFFFFFFF; cTitle = 0xFF1C1C1E; cSummary = 0xFF73737C;
            cHeading = 0xFF73737C; cDivider = 0xFFDCDCE1; cAccent = 0xFF007AFF; cTrackOff = 0xFFE5E5EA;
            cRingOff = 0xFFC7C7CC; cPress = 0x14000000; cChevron = 0xFFC7C7CC; cCircle = 0xFFE5E5EA; cIcon = cTitle;
        }
    int accent = ui().getInt("accent",0);
        if (ui().getBoolean("monet",false)) {
            int seed = ui().getInt("monet_accent", 0);
            cAccent = seed == 0 ? getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600) : ACCENTS[seed];
        }
        else if (accent != 0) cAccent = ACCENTS[accent];
    }

    @Override
    protected void onCreate(Bundle b) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(b);
        refreshStyleName();
        island = PAGE_ISLAND.equals(getIntent().getStringExtra(EXTRA_PAGE));
        sysglass = PAGE_SYSGLASS.equals(getIntent().getStringExtra(EXTRA_PAGE));
        nc = PAGE_NC.equals(getIntent().getStringExtra(EXTRA_PAGE));
        palette();
        if (android.os.Build.VERSION.SDK_INT >= 34) ThemeBack.install(this, ui().getBoolean("predictive_back", false), this::onBackPressed);
        else if (android.os.Build.VERSION.SDK_INT == 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::onBackPressed);
        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.setDecorFitsSystemWindows(false);
        w.getDecorView().setBackgroundColor(cBg);
        WindowInsetsController ic = w.getInsetsController();
        if (ic != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            ic.setSystemBarsAppearance(dark ? 0 : light, light);
        }
        // 等 LSPosed 服务绑定后再构建（读到远程偏好里的值）；800ms 内未绑定则显示激活指引，绑定后自动重建
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        Prop.listen(() -> h.post(this::onPrefsBound));
        h.postDelayed(this::buildOnce, 800);
    }

    private boolean built, builtRemote;

    /** 800ms 内没等到 LSPosed 服务时先显示激活指引；之后服务绑定（如框架启动较慢）再按真实设置重建一次。 */
    private void onPrefsBound() {
        if (isFinishing() || isDestroyed()) return;
        if (!built) {
            buildOnce();
            return;
        }
        if (builtRemote || !Prop.remote()) return;
        builtRemote = true;
        int y = scroll == null ? 0 : scroll.getScrollY();
        Log.i(TAG, "module UI rebuilt with remote prefs");
        build();
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private void buildOnce() {
        if (built || isFinishing() || isDestroyed()) return;
        built = true;
        builtRemote = Prop.remote();
        Log.i(TAG, "module UI mode=" + (Prop.remote() ? "remote-prefs" : "inactive"));
        build();
        maybeAutoCheck();
    }

    /** 从其他页面返回（如在「抄作业」里切换了开关）时按最新配置重建。 */
    @Override
    protected void onRestart() {
        super.onRestart();
        if (built && Prop.remote() && !isFinishing()) rebuild();
    }

    private void rebuild() {
        int y = scroll == null ? 0 : scroll.getScrollY();
        build();
        if (scroll != null) scroll.post(() -> scroll.scrollTo(0, y));
    }

    boolean setSetting(String key, String value) {
        if (!Prop.set(key, value)) return false;
        return true;
    }

    private boolean aboutPage() {
        return PAGE_ABOUT.equals(getIntent().getStringExtra(EXTRA_PAGE));
    }

    @Override
    protected void onDestroy() {
        Prop.listen(null);
        if (installRx != null) {
            try {
                unregisterReceiver(installRx);
            } catch (Throwable ignored) {
            }
            installRx = null;
        }
        super.onDestroy();
    }

    private void build() {
        frame = new FrameLayout(this);
        boolean subPage = currentPage().equals("theme") || aboutPage();
        int barHeight = subPage ? 52 : 44;
        boolean referencePage = currentPage().isEmpty() || subPage;
        frame.setBackgroundColor(referencePage && !dark ? 0xfff7f7f7 : cBg);
        updVer = null;
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root);
        frame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        buildBar(subPage, barHeight);
        buildBottomNav();
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            // 初始不占用紧凑栏高度；大标题上滑后再显示浮层。
            float progress = Math.max(0f, Math.min(1f, (y - dp(12)) / (float) dp(36)));
            if (!subPage) bar.setAlpha(progress);
            bottomNav.invalidate();
        });
        frame.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bar.getLayoutParams();
            lp.height = s.top + dp(barHeight);
            bar.setLayoutParams(lp);
            bar.setPadding(0, s.top, 0, 0);
            boolean floating = ui().getBoolean("floating_nav",true);
            int navSpace = floating ? 116 : 66;
            root.setPadding(s.left, s.top + dp(subPage ? barHeight + 3 : 8), s.right, s.bottom + dp(subPage ? 24 : navSpace));
            FrameLayout.LayoutParams navLp = (FrameLayout.LayoutParams) bottomNav.getLayoutParams();
            int available = frame.getWidth() - s.left - s.right;
            int side = Math.max(dp(16), (available - dp(480)) / 2);
            navLp.height = floating ? dp(104) : dp(66) + s.bottom;
            bottomNav.setPadding(0, 0, 0, floating ? 0 : s.bottom);
            navLp.leftMargin = s.left + (floating ? side : 0);
            navLp.rightMargin = s.right + (floating ? side : 0);
            navLp.bottomMargin = floating ? s.bottom + dp(12) : 0;
            bottomNav.setLayoutParams(navLp);
            bottomNav.invalidate();
            return WindowInsets.CONSUMED;
        });
        setContentView(frame);

        if (!subPage) buildPageHeader();
        if (aboutPage()) buildAboutPage();
        else if (currentPage().equals("settings")) buildManagerSettings();
        else if (currentPage().equals("theme")) buildThemeSettings();
        else if (currentPage().isEmpty()) buildModulePage();
        else if (!Prop.remote()) buildInactive();
        else if (island) buildIsland();
        else if (sysglass) buildSysGlass();
        else if (nc) buildNc();
        else buildModulePage();
    }

    private String currentPage() {
        String page = getIntent().getStringExtra(EXTRA_PAGE);
        return page == null ? "" : page;
    }

    private void navigate(String page) {
        if (page.equals(currentPage())) return;
        getIntent().putExtra(EXTRA_PAGE, page);
        island = PAGE_ISLAND.equals(page);
        sysglass = PAGE_SYSGLASS.equals(page);
        nc = PAGE_NC.equals(page);
        build();
    }

    private void buildBottomNav() {
        String[] pages = {"", PAGE_ISLAND, PAGE_SYSGLASS, PAGE_NC, "settings"};
        int selected = aboutPage() || currentPage().equals("theme") ? 4 : Math.max(0, java.util.Arrays.asList(pages).indexOf(currentPage()));
        boolean floating = ui().getBoolean("floating_nav",true);
        bottomNav = new OvalGlassNavigation(this, scroll, cBg, dark, floating, ui().getBoolean("toolbar_blur",true), selected, index -> navigate(pages[index]));
        if (ui().getBoolean("navigation_badge", true) && Prop.service() != null) {
            try { bottomNav.showScopeCount(Prop.service().getScope().size()); }
            catch (Exception e) { Log.w(TAG, "Cannot read module scope", e); }
        }
        if (currentPage().equals("theme") || aboutPage()) bottomNav.setVisibility(View.GONE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, dp(104),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.leftMargin = lp.rightMargin = dp(16);
        lp.bottomMargin = dp(12);
        frame.addView(bottomNav, lp);
    }

    private final class NavGlyph extends View {
        private final int kind;
        private final int tint;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        NavGlyph(Context context, int kind, int tint) {
            super(context);
            this.kind = kind;
            this.tint = tint;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.scale(getWidth() / 24f, getHeight() / 24f);
            paint.setColor(tint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            path.reset();
            if (kind == 0) {
                path.moveTo(3, 10.5f); path.lineTo(12, 3); path.lineTo(21, 10.5f);
                path.moveTo(5, 9); path.lineTo(5, 20); path.lineTo(10, 20); path.lineTo(10, 14);
                path.lineTo(14, 14); path.lineTo(14, 20); path.lineTo(19, 20); path.lineTo(19, 9);
                canvas.drawPath(path, paint);
            } else if (kind == 1) {
                canvas.drawRoundRect(2, 6, 22, 18, 6, 6, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(7, 12, 1.6f, paint);
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(12, 12, 17, 12, paint);
            } else if (kind == 2) {
                canvas.drawRoundRect(3, 3, 17, 17, 3, 3, paint);
                path.moveTo(8, 21); path.lineTo(18, 21);
                path.quadTo(21, 21, 21, 18); path.lineTo(21, 8);
                canvas.drawPath(path, paint);
                canvas.drawLine(7, 8, 10, 5, paint);
            } else if (kind == 3) {
                path.moveTo(5, 17); path.lineTo(6.5f, 14); path.lineTo(6.5f, 9);
                path.cubicTo(6.5f, 2, 17.5f, 2, 17.5f, 9);
                path.lineTo(17.5f, 14); path.lineTo(19, 17); path.close();
                canvas.drawPath(path, paint);
                canvas.drawArc(10, 18, 14, 22, 15, 150, false, paint);
            } else {
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawLine(12, 11, 12, 17, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(12, 7, 1.1f, paint);
            }
            canvas.restore();
        }
    }

    private String pageTitle() {
        return island ? "原子岛" : sysglass ? "液态玻璃" : nc ? "通知中心" : aboutPage() ? "关于" : currentPage().equals("settings") ? "设置" : currentPage().equals("theme") ? "主题" : "LiuqiuYu";
    }

    /** iOS 大标题随内容滚动，顶栏在滚动后显示紧凑标题。 */
    private void buildPageHeader() {
        boolean manager = currentPage().isEmpty();
        TextView title = text(pageTitle(), manager ? 30 : 34, cTitle, !manager);
        title.setLetterSpacing(0f);
        title.setAccessibilityHeading(true);
        title.setPadding(dp(22), dp(4), dp(22), dp(8));
        root.addView(title);
        if (island || sysglass || nc) {
            String description = island ? "让每次展开，都更自然。" : sysglass ? "光影与通透，恰到好处。"
                    : nc ? "重要信息，按你的习惯排列。" : "从细节开始，定制你的系统。";
            TextView subtitle = text(description, 14, cSummary, false);
            subtitle.setPadding(dp(22), 0, dp(22), dp(14));
            root.addView(subtitle);
        }
    }

    private android.widget.ImageView appArtwork(int size) {
        android.widget.ImageView image = new android.widget.ImageView(this);
        image.setImageResource(getResources().getIdentifier("app_artwork", "drawable", getPackageName()));
        image.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        image.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(size * 0.23f));
            }
        });
        image.setClipToOutline(true);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return image;
    }

    private void buildModulePage() {
        boolean active = Prop.remote();
        String framework = frameworkInfo();
        Card status = card();
        GradientDrawable surface = new GradientDrawable();
        surface.setCornerRadius(dp(18));
        surface.setColor(active ? (dark ? 0xff1e3d29 : 0xffdffae4) : cCard);
        status.setBackground(surface);
        FrameLayout hero = new FrameLayout(this);
        hero.setPadding(dp(16), dp(14), dp(16), dp(12));
        int ink = active ? (dark ? 0xffd6ebdd : 0xff1f4d2e) : cTitle;
        View mark = new View(this) {
            private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                canvas.save(); canvas.scale(getWidth()/24f,getHeight()/24f);
                pen.setStyle(Paint.Style.STROKE); pen.setStrokeWidth(2); pen.setStrokeCap(Paint.Cap.ROUND);
                pen.setColor(active ? 0xff36b96a : cSummary); canvas.drawCircle(12,12,9.5f,pen);
                if (active) { Path path = new Path(); path.moveTo(7,12); path.lineTo(10.5f,15.5f); path.lineTo(17,9); canvas.drawPath(path,pen); }
                else canvas.drawLine(8,12,16,12,pen);
                canvas.restore();
            }
        };
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        mark.setTranslationX(dp(43)); mark.setTranslationY(dp(43));
        hero.addView(mark, new FrameLayout.LayoutParams(dp(150),dp(150),Gravity.BOTTOM|Gravity.RIGHT));
        hero.setClipToPadding(false);
        LinearLayout caption = new LinearLayout(this);
        caption.setOrientation(LinearLayout.VERTICAL);
        caption.addView(text(active ? "模块已激活" : "模块未连接", 22, ink, true));
        caption.addView(text(active ? framework : "未连接 LSPosed 服务", 15, ink, false));
        hero.addView(caption);
        hero.addView(text(active ? "运行中" : "请在框架中启用模块", 15, ink, false), new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.LEFT));
        status.addView(hero, new LinearLayout.LayoutParams(-1, dp(150)));
        Card info = card();
        info.setPadding(dp(16),dp(16),dp(16),dp(16));
        String version = curVersion();
        try { version += " (" + getPackageManager().getPackageInfo(getPackageName(),0).getLongVersionCode() + ")"; } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                .format(new java.util.Date(BuildConfig.BUILD_TIME_MILLIS));
        String[][] items = {{"系统版本",android.os.Build.DISPLAY},{"应用版本",version},{"Android 版本",android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")"},{"LSPosed 版本",framework},{"构建时间",stamp},{"设备型号",android.os.Build.MODEL}};
        for (String[] item : items) {
            TextView label = text(item[0],17,cTitle,true); if (info.getChildCount() != 0) label.setPadding(0,dp(24),0,0);
            info.addView(label); TextView value = text(item[1],14,cSummary,false); value.setPadding(0,dp(2),0,0); info.addView(value);
        }
        card().link("重启系统界面", "重新加载 SystemUI，需要 root", this::confirmRestartSysui);
        if (!active) buildInactive();
    }

    private String frameworkInfo() {
        var s = Prop.service();
        if (s == null) return "未连接";
        try { return s.getFrameworkName() + " " + s.getFrameworkVersion() + " · API " + s.getApiVersion(); }
        catch (RuntimeException e) { return "框架信息不可用"; }
    }

    private void buildManagerSettings() {
        card().link("主题", "外观、配色与界面缩放", () -> navigate("theme"));
        Card tools = card();
        if (Prop.remote()) tools.toggle("调试日志", "记录模块诊断信息", "persist.land.island_glass_debug", "0");
        else tools.row("调试日志", "未连接 LSPosed", null, null);
        tools.link("发送日志", "分享或保存诊断报告", this::diagnosticOptions);
        tools.link("关于", "项目介绍、作者与开源引用", () -> navigate(PAGE_ABOUT));
        buildUpdateSettings();
        if (Prop.remote()) {
            buildSystemTools();
            buildCopy();
        } else {
            heading("参数分享与本机备份", true);
            card().row("未连接 LSPosed", "连接模块后即可导入、导出和备份参数", null, null);
            buildInactive();
        }
    }

    private void buildThemeSettings() {
        boolean floating = ui().getBoolean("floating_nav", true);
        boolean blur = ui().getBoolean("toolbar_blur", true);
        View preview = new View(this) {
            final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            void box(Canvas canvas, float left, float top, float right, float bottom, int radius, int color) {
                paint.setColor(color);
                canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
            }
            @Override protected void onDraw(Canvas canvas) {
                float unit = getResources().getDisplayMetrics().density;
                float w = getWidth() / unit, h = getHeight() / unit;
                canvas.save();
                canvas.scale(unit, unit);
                paint.setColor(cTitle);
                paint.setTextSize(12);
                canvas.drawText("LiuqiuYu", 10, 32, paint);
                box(canvas, 8, 40, w - 8, 80, 6, withAlpha(cAccent, 46));
                box(canvas, 8, 86, w - 8, h - 34, 6, cCard);
                int edge = floating ? 14 : 0;
                box(canvas, edge, h - 29, w - edge, h - 3, floating ? 13 : 0, blur ? cCircle : cCard);
                for (int i = 0; i < 5; i++) {
                    float x = edge + (i + .5f) * (w - 2 * edge) / 5;
                    box(canvas, x - 3, h - 19, x + 3, h - 12, 2, i == 0 ? cAccent : cSummary);
                }
                canvas.restore();
            }
        };
        GradientDrawable shell = new GradientDrawable();
        shell.setColor(cBg);
        shell.setCornerRadius(dp(20));
        shell.setStroke(dp(1), cDivider);
        preview.setBackground(shell);
        preview.setClipToOutline(true);
        preview.setContentDescription("主题预览");
        android.graphics.Rect bounds = getWindowManager().getCurrentWindowMetrics().getBounds();
        int width = Math.min(dp(200), Math.round((bounds.width() - dp(24)) * .4f));
        float ratio = Math.max(.4f, Math.min(.65f, (float) bounds.width() / bounds.height()));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(width, Math.round(width / ratio));
        pp.gravity = Gravity.CENTER_HORIZONTAL;
        pp.topMargin = dp(32);
        pp.bottomMargin = dp(48);
        root.addView(preview, pp);

        Segmented modes = new Segmented(this, new String[]{"跟随系统", "浅色", "深色"}, ui().getInt("appearance", 0));
        modes.onPick = mode -> saveThemeInt("appearance", mode);
        card().addView(modes, new LinearLayout.LayoutParams(-1, -2));
        Card colors = card();
        themeToggle(colors, "启用 Monet 颜色", null, "monet", false);
        boolean monet = ui().getBoolean("monet", false);
        if (monet || ui().getInt("accent", 0) != 0) {
            String key = monet ? "monet_accent" : "accent";
            int selected = ui().getInt(key, 0);
            colors.link("强调色", COLOR_NAMES[selected], () -> new android.app.AlertDialog.Builder(this)
                    .setTitle("强调色").setSingleChoiceItems(COLOR_NAMES, selected, (dialog, index) -> {
                        dialog.dismiss();
                        saveThemeInt(key, index);
                    }).show());
        }
        Card nav = card();
        themeToggle(nav, "模糊", "启用顶栏和底栏的模糊效果", "toolbar_blur", true);
        themeToggle(nav, "悬浮底栏", "使用 Apple 风格的悬浮底栏", "floating_nav", true);
        themeToggle(nav, "导航栏角标", "在模块页签显示已授权的作用域应用数量", "navigation_badge", true);
        Card controls = card();
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            themeToggle(controls, "预测性返回手势", "启用对预测性返回手势的支持", "predictive_back", false);
        }
        int percent = themeScale(ui());
        TextView value = valueText();
        value.setText(percent + "%");
        LinearLayout block = controls.block("界面缩放", "调整全局显示比例", value);
        Slider scale = new Slider(this);
        scale.max = 30;
        scale.setIndex(Math.max(0, Math.min(30, percent - 80)));
        scale.onChange = (index, finished) -> {
            value.setText((80 + index) + "%");
            if (finished) saveThemeInt("scale_percent", 80 + index);
        };
        block.addView(scale, new LinearLayout.LayoutParams(-1, -2));
        value.setOnClickListener(v -> {
            android.widget.EditText field = new android.widget.EditText(this);
            field.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
            field.setText(String.valueOf(percent));
            field.selectAll();
            new android.app.AlertDialog.Builder(this).setTitle("界面缩放（80%–110%）").setView(field)
                    .setNegativeButton("取消", null).setPositiveButton("确定", (dialog, button) -> {
                        try { saveThemeInt("scale_percent", Math.max(80, Math.min(110, Integer.parseInt(field.getText().toString())))); }
                        catch (NumberFormatException e) { toast("请输入有效百分比"); }
                    }).show();
        });
    }

    private void themeToggle(Card card, String title, String summary, String key, boolean fallback) {
        card.toggle(title, summary, () -> ui().getBoolean(key, fallback), checked -> {
            ui().edit().putBoolean(key, checked).apply();
            recreate();
            return true;
        });
    }

    private void saveThemeInt(String key, int value) {
        ui().edit().putInt(key, value).apply();
        recreate();
    }

    static final String[] COLOR_NAMES = {"默认", "红色", "紫色", "蓝色", "青色", "绿色", "橙色"};
    static final int[] ACCENTS = {0,0xffc44244,0xff8751bb,0xff3279cf,0xff008894,0xff38824e,0xffc96720};

    private void diagnosticOptions() {
        new android.app.AlertDialog.Builder(this).setTitle("诊断报告").setItems(new String[]{"分享报告", "保存到文件"}, (dialog,which) -> {
            if (which == 0) collectReport(null);
            else startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"LiuqiuYu-diagnostics.txt"), 4901);
        }).setNegativeButton("取消",null).show();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request,result,data);
        if (request == 4901 && result == RESULT_OK && data != null && data.getData() != null) collectReport(data.getData());
    }
    private void collectReport(android.net.Uri destination) {
        String header = "LiuqiuYu " + curVersion() + "\n" + android.os.Build.MODEL + " · " + android.os.Build.DISPLAY + "\n" + frameworkInfo() + "\n";
        new Thread(() -> {
            StringBuilder report = new StringBuilder(header);
            try {
                Process p = new ProcessBuilder("logcat","-d","-t","300","-s","LiuqiuYu:V").redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line; while (report.length() < 48000 && (line = r.readLine()) != null) report.append(line).append('\n');
                } finally { p.destroy(); }
            } catch (Exception e) { report.append("无法读取应用日志"); }
            try {
                if (destination != null) try (java.io.OutputStream out = getContentResolver().openOutputStream(destination,"wt")) {
                    out.write(report.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                }
                runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) {
                    if (destination == null) startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report.toString()),"分享诊断报告"));
                    else toast("诊断报告已保存");
                }});
            } catch (Exception e) { runOnUiThread(() -> toast("无法保存诊断报告")); }
        },"module-report").start();
    }

    private void buildSystemTools() {
        Card c = card();
        c.toggle("屏蔽系统升级检查", "关闭系统更新检查及红点提醒，需要升级时关闭本项",
                () -> "1".equals(Prop.get(K_NO_AUTOCHECK, "0").trim()), on -> {
                    if (!Prop.set(K_NO_AUTOCHECK, on ? "1" : "0")) return false;
                    if (on) ensureUpdaterScope();
                    return true;
                });
        footer("参数通过 LSPosed 模块通道保存。");
    }

    private void buildAboutPage() {
        Card profile = card();
        profile.setGravity(Gravity.CENTER_HORIZONTAL);
        profile.setPadding(dp(20), dp(20), dp(20), dp(20));
        profile.addView(appArtwork(64), new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView name = text("LiuqiuYu", 24, cTitle, true);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0, dp(12), 0, 0);
        profile.addView(name);
        TextView description = text("适用于 OriginOS 7 的 LSPosed 模块", 14, cSummary, false);
        description.setGravity(Gravity.CENTER);
        description.setPadding(0, dp(4), 0, 0);
        profile.addView(description);
        TextView version = text("版本 " + curVersion(), 13, cSummary, false);
        version.setGravity(Gravity.CENTER);
        version.setPadding(0, dp(6), 0, 0);
        profile.addView(version);

        Card intro = aboutSection("项目介绍");
        intro.setPadding(dp(18), dp(16), dp(18), dp(16));
        TextView detail = text("LiuqiuYu 是小忧鱼基于开源项目 FucSuperX 二次开发的 OriginOS 7 模块。它关注的是每天都会碰到的小细节。下拉时最先看到的那行日期，调音量时拇指旁的那束高光，还有消息浮现时，卡片背后透出的一点壁纸颜色，都值得慢慢打磨。\n\n"
                + "每次屏幕亮起，我都希望是你发来的一句「想你了」。", 15, cTitle, false);
        detail.setLineSpacing(dp(3), 1f);
        intro.addView(detail);
        TextView credits = text("原作者酷安@Dchigve\n二次开发　小忧鱼", 13, cSummary, false);
        credits.setPadding(0, dp(10), 0, 0);
        credits.setLineSpacing(dp(2), 1f);
        intro.addView(credits);

        Card features = aboutSection("功能特性");
        String[][] highlights = {{"原子岛", "调整玻璃材质、文字对比度与刷新率。"},
                {"系统液态玻璃", "调节系统面板的背景模糊、染色和透明度。"},
                {"通知中心", "自定义时钟字体、日期布局与横屏分栏。"}};
        for (String[] item : highlights) {
            TextView label = text(item[0], 17, cTitle, true);
            label.setPadding(dp(16), dp(10), dp(16), 0);
            features.addView(label);
            TextView summary = text(item[1], 14, cSummary, false);
            summary.setPadding(dp(16), dp(2), dp(16), dp(10));
            features.addView(summary);
        }
        Card libs = aboutSection("开源引用");
        for (String[] lib : new String[][]{{"libxposed", "102"}, {"DexKit", "2.3.0"}, {"FlatBuffers", "23.5.26"}, {"Kotlin", "2.4.10"}}) {
            LinearLayout row = new LinearLayout(this);
            row.setPadding(dp(16), dp(8), dp(16), dp(8));
            row.addView(text(lib[0], 16, cTitle, false), new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(text(lib[1], 16, cSummary, false));
            libs.addView(row);
        }
        Card links = aboutSection("项目链接");
        links.link("二次开发作者 · 小忧鱼（酷安）", null, () -> openCoolapk(AUTHOR_COOLAPK_UID));
        links.link("项目仓库", null, () -> openBrowser("https://github.com/" + REPO));
        links.link("原作者酷安@Dchigve", null, () -> openCoolapk(ORIGINAL_COOLAPK_UID));
        Card notes = aboutSection("免责声明");
        notes.setPadding(dp(18), dp(10), dp(18), dp(10));
        for (String line : new String[]{
                "本模块永久免费，官方发布渠道可免费下载。",
                "禁止冒充作者或官方渠道盗卖模块、收取授权费。项目依照 GNU GPL v3 许可证开源。",
                "本模块仅适配 OriginOS 7。请在使用前备份参数，自行承担修改系统界面的风险。遇到异常时，可在 LSPosed 中停用模块。"
        }) {
            TextView note = text(line, 14, cSummary, false);
            note.setPadding(0, dp(5), 0, dp(5));
            note.setLineSpacing(dp(2), 1f);
            notes.addView(note);
        }
    }

    private Card aboutSection(String title) {
        TextView label = text(title, 14, cAccent, false);
        label.setAccessibilityHeading(true);
        label.setPadding(dp(24), dp(20), dp(24), 0);
        root.addView(label);
        return card();
    }

    /** 重启系统界面前确认：状态栏、通知中心等会短暂消失。 */
    private void confirmRestartSysui() {
        new DialogBuilder()
                .setTitle("重启系统界面")
                .setMessage("状态栏、通知中心、原子岛等会短暂消失后自动恢复，正在进行的通话和应用不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重启", (d, w) -> restartSysui())
                .show();
    }

    /**
     * 经 su 结束 SystemUI 进程，由系统自动拉起。没有 su、被拒绝或超时未授权时弹窗提醒授权。
     * 返回码：0 成功；14 找不到 SystemUI 进程；其他（含 su 拒绝、非 root 身份）按未授权处理。
     */
    private void restartSysui() {
        new Thread(() -> {
            int r;
            Process p = null;
            try {
                p = Runtime.getRuntime().exec(new String[]{"su", "-c",
                        "[ \"$(id -u)\" = 0 ] || exit 13; P=$(pidof com.android.systemui) || exit 14; kill -9 $P"});
                r = p.waitFor(60, java.util.concurrent.TimeUnit.SECONDS) ? p.exitValue() : -1; // 等用户在 root 管理器里点授权
            } catch (Throwable t) {
                r = -2; // 没有 su
            } finally {
                if (p != null) p.destroy();
            }
            final int code = r;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || code == 0) return; // 成功时系统界面正在重启，toast 显示不出来
                if (code == 14) toast("未找到系统界面进程");
                else rootDenied();
            });
        }, "restart-sysui").start();
    }

    private void rootDenied() {
        new DialogBuilder()
                .setTitle("需要 root 权限")
                .setMessage("重启系统界面需要 root。请在 KernelSU 等 root 管理器中为LiuqiuYu授予超级用户权限，然后重试。")
                .setNegativeButton("知道了", null)
                .setPositiveButton("重试", (d, w) -> restartSysui())
                .show();
    }

    private void buildIsland() {
        boolean cp = copyBanner("island");
        heading("启用", cp);
        Card c = card();
        c.toggle("调节原子岛", "关闭后原子岛完全恢复系统原版，切换时原子岛会自动重启", "persist.land.island_glass_on", "1");
        heading("外观", true);
        c = card();
        c.segmented("材质强度", null, "persist.land.island_glass", "folder",
                new String[]{"strong", "medium", "folder", "rim"}, new String[]{"强", "中", "T0", "清边"});
        c.toggle("深浅色反相", "背景偏亮时反色文字、音乐按钮与进度条", "persist.land.island_glass_invert", "1");
        heading("动画与刷新", true);
        c = card();
        c.toggle("过渡动画保持玻璃", "应用打开/收回原子岛时也使用材质", "persist.land.island_glass_trans", "1");
        c.toggle("逐帧同步材质区域", "修正插值动画期间材质错位", "persist.land.island_glass_sync", "1");
        c.segmented("材质刷新率", "动画有撕裂感时可尝试固定为屏幕刷新率", "persist.land.island_glass_fps", "0",
                new String[]{"0", "60", "90", "120", "144"}, new String[]{"自动", "60", "90", "120", "144"});

        heading("光学调节", true);
        c = card();
        c.slider("模糊半径", "0 为不模糊", "persist.land.island_glass_blur", "0.06", 0f, 0.3f, 0.005f, false, 3);
        c.slider("折射强度", "拖到最左端为材质默认值", "persist.land.island_glass_refr", "220", 0f, 300f, 5f, true, 0);
        c.slider("折射范围", "拖到最左端为材质默认值", "persist.land.island_glass_refr_r", "48", 0f, 120f, 1f, true, 0);

        heading("开发选项", true);
        c = card();
        c.segmented("材质 contentType", null, "persist.land.island_glass_ct", "2",
                new String[]{"0", "1", "2"}, new String[]{"0", "1", "2"});
        c.toggle("诊断日志", "输出 [diag] 日志", "persist.land.island_glass_debug", "0");
        footer("点按滑块右侧数值恢复默认，修改即时生效。");
    }

    /** 系统液态玻璃：SystemUI 内除原子岛外的全部材质。全部为倍数，1.00 = 系统原值。 */
    private void buildStylePacks() {
        heading("玻璃预设", true);
        Card styles = card();
        for (Pack.Style style : Pack.Style.values()) {
            styles.link(style.title, style.description, () -> new DialogBuilder()
                    .setTitle(style.title)
                    .setMessage("全部支持场景会开启系统玻璃、原子岛、控制中心、消息通知卡、侧边栏与音量玻璃、通知时钟文字，以及桌面底栏、文件夹和支持的小组件，并取消其他系统弹窗排除。需在 LSPosed 勾选系统界面、系统界面插件、侧边栏和系统桌面。覆盖安装新版后请重启手机一次，让这几个进程都加载新版模块。")
                    .setPositiveButton("应用到全部支持场景", (dialog, w) -> selectStyle(style, true))
                    .setNeutralButton("仅应用预设外观", (dialog, w) -> selectStyle(style, false))
                    .setNegativeButton("取消", null).show());
        }
    }

    private void refreshStyleName() {
        int id = ui().getInt("glass_style_slot", -1);
        Pack.Style style = Pack.Style.byId(id);
        if (id >= 0 && id <= 2) {
            ui().edit().remove("glass_style_slot").putString(K_PACK_NAME, "自定义外观").apply();
        } else if (style != null && !style.title.equals(ui().getString(K_PACK_NAME, ""))) {
            ui().edit().putString(K_PACK_NAME, style.title).apply();
        }
    }

    private void selectStyle(Pack.Style style, boolean allScenes) {
        if (!Prop.remote()) { toast(WRITE_FAIL); return; }
        java.util.Map<String,String> values = currentValues();
        Pack.Style last = Pack.Style.byId(ui().getInt("glass_style_slot", -1));
        android.content.SharedPreferences.Editor cache = ui().edit();
        for (String[] row : Pack.STYLE_VALUES) {
            String key = row[0];
            if (last != null && Prop.using(Pack.section(key))
                    && !Prop.raw(Pack.PK + key, "").isEmpty())
                cache.putString("style_" + last.id + "_" + key, values.get(key));
        }
        cache.apply();
        boolean liquid = style == Pack.Style.LIQUID;
        boolean upgradeLiquid = liquid && !ui().getBoolean("ios27_edge_defaults", false);
        boolean upgradeCentre = liquid && !ui().getBoolean("ios27_clear_centre", false);
        boolean upgradeRim = liquid && !ui().getBoolean("ios27_visible_rim", false);
        String prefix = "style_" + style.id + "_";
        for (String[] row : Pack.STYLE_VALUES) {
            String def = row[1];
            String value = ui().getString(prefix + row[0], def);
            if (upgradeLiquid) value = Pack.upgradeLiquidEdge(row[0], value, def);
            if (upgradeCentre) value = Pack.upgradeClearCentre(row[0], value, def);
            if (upgradeRim) value = Pack.upgradeVisibleRim(row[0], value, def, !upgradeCentre);
            values.put(row[0], value);
        }
        if (!Prop.writePack(values, java.util.Arrays.asList(Pack.SECTIONS), allScenes)) { toast(WRITE_FAIL); return; }
        android.content.SharedPreferences.Editor selected = ui().edit();
        if (upgradeLiquid || upgradeCentre || upgradeRim) {
            selected.putBoolean("ios27_visible_rim", true);
            selected.putBoolean("ios27_clear_centre", true);
            for (String[] row : Pack.STYLE_VALUES) selected.putString(prefix + row[0], values.get(row[0]));
            selected.putBoolean("ios27_edge_defaults", true);
        }
        selected.putInt("glass_style_slot", style.id).putString(K_PACK_NAME, style.title).apply();
        toast("已使用「" + style.title + "」" + (allScenes ? "，已开启全部支持场景" : ""));
        rebuild();
    }

    private void buildSysGlass() {
        buildStylePacks();
        boolean cp = copyBanner("sysglass");
        heading("启用与范围", cp);
        Card c = card();
        c.toggle("调节系统液态玻璃", "关闭后完全使用系统原版参数", "persist.land.sysglass", "1");
        c.toggle("排除其他系统弹窗", "指纹验证、小窗菜单等保持系统原样；音量面板不受此项排除",
                "persist.land.sysglass_excl_other", "0");

        heading("玻璃外观与布局", true);
        c = card();
        c.toggle("面板光学调节", "通知卡使用下方折射和高光参数；侧边栏需勾选 com.vivo.upslide", "persist.land.sysglass_panel_optics", "0");
        c.toggle("控制中心自定义布局", "连接控件优先，其次是亮度与音量。重启系统界面后生效",
                "persist.land.sysglass_control_layout", "0");
        c.toggle("音量面板玻璃", "展开面板和滑块使用玻璃材质，重新展开面板后生效",
                "persist.land.sysglass_volume_fallback", "0");

        heading("桌面小组件", true);
        c = card();
        c.toggle("小组件液态玻璃", "支持的底板使用下方桌面模糊与折射 · 需要勾选系统桌面作用域", "persist.land.widget_glass", "0");

        heading("桌面底栏与文件夹", true);
        c = card();
        c.toggle("底栏液态玻璃", "作用于系统 Dock 底板，不改动图标", "persist.land.dock_glass", "0");
        c.toggle("文件夹液态玻璃", "仅修改收起时的图标底板 · 需要勾选系统桌面作用域", "persist.land.folder_glass", "0");
        c.slider("桌面底板模糊", "底栏、文件夹和已支持的小组件共用，越小越清晰", "persist.land.sysglass_folder_blur", "0.075", 0f, 0.3f, 0.005f, false, 3);
        c.slider("桌面底板折射强度", "底栏、文件夹和已支持的小组件共用", "persist.land.sysglass_folder_refr", "160", 0f, 300f, 5f, false, 0);

        heading("材质与通透", true);
        c = card();
        c.slider("材质强度", "染色层不透明度倍数，越小越通透", "persist.land.sysglass_tint", "1.15", 0f, 3f, 0.05f, false, 2);
        c.slider("模糊半径", "倍数", "persist.land.sysglass_blur", "1.35", 0f, 3f, 0.05f, false, 2);
        c.slider("饱和度", "倍数", "persist.land.sysglass_sat", "1.15", 0f, 3f, 0.05f, false, 2);
        c.slider("整体不透明度", "倍数", "persist.land.sysglass_alpha", "0.92", 0f, 1f, 0.05f, false, 2);

        heading("控制中心滑条与卡片", true);
        c = card();
        c.slider("状态色覆盖", "滑条、快捷开关、侧边栏和消息通知的底色保留比例", "persist.land.sysglass_control_fill", "0.25", 0f, 1f, 0.05f, false, 2);

        heading("背景", true);
        c = card();
        c.slider("背景模糊", "0 为透明，正数调节通知中心和控制中心的背景模糊", "persist.land.sysglass_bg_blur", "1.5", 0f, 5f, 0.05f, false, 2);

        heading("高级参数", true);
        c = card();
        c.slider("折射强度", "倍数", "persist.land.sysglass_refr", "1.35", 0f, 3f, 0.05f, false, 2);
        c.slider("折射范围", "倍数", "persist.land.sysglass_refr_r", "1.2", 0f, 3f, 0.05f, false, 2);
        c.slider("边缘高光强度", "倍数", "persist.land.sysglass_light", "1.5", 0f, 3f, 0.05f, false, 2);
        c.slider("边缘高光宽度", "倍数", "persist.land.sysglass_light_w", "1.1", 0f, 3f, 0.05f, false, 2);

        footer("每套预设均可单独微调。系统玻璃使用倍数；原子岛和时钟文字在各自页面调整。");
    }

    /** 通知中心：顶部时间 / 日期的大小与位置，控制中心不受影响。 */
    private void buildNc() {
        boolean cp = copyBanner("nc");
        heading("时间与日期", cp);
        Card c = card();
        c.toggle("大号居中", "日期在上、时间放大在下，均水平居中", "persist.land.nc_bigclock", "1");
        c.toggle("日期单行", "日期与星期显示在同一行", "persist.land.nc_date_oneline", "1");
        c.toggle("显示农历", "在公历日期后显示农历月日", "persist.land.nc_date_lunar", "0");
        heading("尺寸与间距", true);
        c = card();
        c.slider("时间字号", "相对系统原字号的倍数，超出屏幕宽度时自动缩小", "persist.land.nc_clock_scale", "2", 1f, 3f, 0.05f, false, 2);
        c.slider("下移距离", "整体向下移动，单位 dp（竖屏）", "persist.land.nc_clock_offset", "42", 0f, 200f, 1f, false, 0);
        c.slider("时钟与通知间距", "竖屏大号居中时微调间距（dp），0 为默认", "persist.land.nc_notify_gap", "0", -24f, 120f, 1f, false, 0);


        heading("字体", true);
        c = card();
        c.fontCards("时间字体", "跟随锁屏：时间和日期都使用锁屏当前的字体", "persist.land.nc_clock_font", "sys",
                new String[]{"sys", "lock", "vivoSansClockVF", "vivoSansClock-Bold", "vivoSansClock-Light",
                        "vivoSansClockHAVF-OS7", "vivoSansClockHASerifVF-OS7", "vivoSansClockHASquareVF",
                        "vivoSansClockRoundedVF", "vivoSansClockSerifVF", "vivoSansClockSlabVF",
                        "vivoSansClockStencilVF", "vivoSansClockInlineVF", "vivoSansClockSilkVF",
                        "vivoSansCondVF", "vivoSansCompVF"},
                new String[]{"系统默认", "跟随锁屏", "时钟 常规", "时钟 粗体", "时钟 细体",
                        "HA", "HA 衬线", "HA 方形", "圆体", "衬线", "粗衬线",
                        "镂空", "内线", "丝线", "窄体", "紧凑"});
        c.slider("字重", "仅对自选字体生效，点按数值恢复字体默认", "persist.land.nc_clock_wght", "-1", 100f, 900f, 50f, true, 0);
        heading("滚动与背景", true);
        c = card();
        c.toggle("上滑顶部模糊", "上滑通知时渐进模糊延长到时间下方，通知不再与时间重叠", "persist.land.nc_top_blur", "1");
        c.slider("模糊延伸", "模糊在时间下方再延伸的距离，单位 dp", "persist.land.nc_top_blur_ext", "40", 0f, 200f, 1f, false, 0);
        c.slider("模糊渐入", "上滑这段距离内模糊逐渐出现，单位 dp，0 为立即出现（系统原版）", "persist.land.nc_top_blur_fade", "60", 0f, 200f, 1f, false, 0);
        buildNcTextGlass();

        heading("横屏", true);
        c = card();
        c.toggle("横屏分栏", "时间日期与通知各占半屏", "persist.land.nc_land_split", "1");
        c.segmented("时间日期位置", "通知在另一侧", "persist.land.nc_land_side", "left",
                new String[]{"left", "right"}, new String[]{"左半屏", "右半屏"});

        footer("这些设置仅用于通知中心。点按滑块右侧数值可恢复默认。");
    }

    private void buildNcTextGlass() {
        heading("文字玻璃材质", true);
        Card c = card();
        c.toggle("时钟与日期使用通知卡材质", "玻璃仅渲染在文字笔画内，开启后时钟原位淡入淡出",
                "persist.land.nc_text_glass", "0");
        c.slider("染色强度", "玻璃染色的倍数", "persist.land.nc_text_glass_tint", "1", 0f, 3f, 0.05f, false, 2);
        c.slider("模糊半径", "笔画内背景模糊的倍数", "persist.land.nc_text_glass_blur", "1", 0f, 3f, 0.05f, false, 2);
        c.slider("饱和度", "笔画内背景色彩的倍数", "persist.land.nc_text_glass_sat", "1", 0f, 3f, 0.05f, false, 2);
        c.slider("整体不透明度", "含染色、折射和高光", "persist.land.nc_text_glass_alpha", "1", 0f, 1f, 0.05f, false, 2);

        c = card();
        c.slider("折射强度", "背景扭曲程度的倍数", "persist.land.nc_text_glass_refr", "1", 0f, 3f, 0.05f, false, 2);
        c.slider("折射范围", "折射向笔画内侧延伸的倍数", "persist.land.nc_text_glass_refr_r", "1", 0f, 3f, 0.05f, false, 2);

        c = card();
        c.slider("边缘高光强度", "笔画内沿亮度的倍数", "persist.land.nc_text_glass_light", "1", 0f, 3f, 0.05f, false, 2);
        c.slider("边缘高光宽度", "笔画内沿宽度的倍数", "persist.land.nc_text_glass_light_w", "1", 0f, 3f, 0.05f, false, 2);
    }

    static final String WRITE_FAIL = "写入失败：未连接 LSPosed 服务";
    private static final String K_NO_AUTOCHECK = "persist.land.updater_no_autocheck", UPDATER = "com.bbk.updater";

    /** 「禁止检查更新」需要系统升级在作用域里：旧版本升级上来的用户没有勾选时向 LSPosed 申请。 */
    private void ensureUpdaterScope() {
        io.github.libxposed.service.XposedService s = Prop.service();
        if (s == null) return;
        try {
            if (s.getScope().contains(UPDATER)) return;
            s.requestScope(java.util.Collections.singletonList(UPDATER),
                    new io.github.libxposed.service.XposedService.OnScopeEventListener() {
                        @Override
                        public void onScopeRequestApproved(java.util.List<String> approved) {
                            runOnUiThread(() -> toast("已将系统升级加入作用域，重启手机后生效"));
                        }

                        @Override
                        public void onScopeRequestFailed(String message) {
                            runOnUiThread(() -> toast("请在 LSPosed 中为LiuqiuYu勾选系统升级（" + UPDATER + "）后重启手机"));
                        }
                    });
        } catch (Throwable t) {
            Log.w(TAG, "request scope: " + t);
            toast("请在 LSPosed 中为LiuqiuYu勾选系统升级（" + UPDATER + "）后重启手机");
        }
    }

    /** 未连接 LSPosed 服务：配置只走 LSPosed 远程偏好，提示用户去框架里激活模块。 */
    private void buildInactive() {
        heading("模块未激活", false);
        Card c = card();
        c.row("未连接 LSPosed 服务", "LiuqiuYu通过 LSPosed 模块通道读写配置，需要先在 LSPosed 中激活模块", null, null);
        c.row("1. 启用模块", "打开 LSPosed 管理器 → 模块 → 打开LiuqiuYu的启用开关", null, null);
        c.row("2. 勾选作用域", "系统界面 com.android.systemui、com.vivo.systemuiplugin，"
                + "使用「禁止检查更新」时再勾选系统升级 com.bbk.updater", null, null);
        c.row("3. 软重启", "在 LSPosed 管理器右上角菜单选择「软重启」（或直接重启手机），之后重新进入本页", null, null);
        footer("已激活仍显示本页：确认 LSPosed 版本支持 libxposed API 101 及以上，且软重启后模块已加载。");
    }

    // ---------------- 抄作业：参数包导出 / 导入 / 备份 ----------------
    private static final String K_PACK_NAME = "pack_name"; // 当前参数包名称（模块界面本地）

    /** 该功能正在使用参数包时在页首提示；返回是否显示了提示（决定下一个分组标题的上边距）。 */
    private boolean copyBanner(String sec) {
        if (!Prop.using(sec)) return false;
        heading("参数包", false);
        Card c = card();
        c.link("正在使用参数包", "本页修改会存进参数包（总开关除外）", () ->
                navigate("settings"));
        return true;
    }

    private void buildCopy() {
        heading("参数分享", true);
        LinearLayout actions = new LinearLayout(this);
        String[] labels = {"导出分享码", "导入分享码"};
        for (int i = 0; i < 2; i++) {
            final boolean export = i == 0;
            TextView button = text(labels[i], 16, cAccent, true);
            button.setGravity(Gravity.CENTER);
            button.setMinHeight(dp(50));
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(cCard);
            surface.setCornerRadius(dp(16));
            button.setBackground(surface);
            button.setFocusable(true);
            button.setOnClickListener(v -> { if (export) exportPack(); else importPack(); });
            pressScale(button);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -1, 1f);
            if (i == 0) bp.rightMargin = dp(12);
            actions.addView(button, bp);
        }
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(-1, dp(54));
        ap.leftMargin = ap.rightMargin = dp(20);
        root.addView(actions, ap);
        Card c;

        buildStylePacks();
        heading("当前参数包", true);
        c = card();
        int[] cnt = packCounts();
        boolean loaded = java.util.Arrays.stream(cnt).sum() > 0;
        String name = ui().getString(K_PACK_NAME, "");
        TextView st = valueText();
        st.setText(!loaded ? "未导入" : name.isEmpty() ? "已导入" : name);
        c.row("当前参数包", loaded ? Pack.summary(cnt) : "导入或加载备份后使用", st, null);
        for (int i = 0; i < Pack.SECTIONS.length; i++) {
            final String sec = Pack.SECTIONS[i];
            c.toggle(Pack.NAMES[i], cnt[i] > 0 ? cnt[i] + " 项参数" : "参数包里没有这部分",
                    () -> Prop.using(sec), on -> on ? Prop.setUsing(sec) : stopUsing(sec));
        }
        if (loaded) c.link("清除参数包", "删除参数包并关闭以上开关", this::clearPack);

        heading("本机备份", true);
        c = card();
        c.link("备份当前参数", "存为备份，可命名", () ->
                askName("备份当前参数", "", n -> saveBackup(n, currentValues())));
        Backup def = defaultBackup();
        TextView dv = valueText();
        dv.setText(def == null ? "未设置" : def.name);
        c.row("默认参数包", "关闭参数包时恢复为它", withChevron(dv), v -> chooseDefault());
        for (Backup b : backups()) {
            Pack.Parsed p = parsedOf(b);
            TextView tag = null;
            if (def != null && def.id.equals(b.id)) {
                tag = valueText();
                tag.setText("默认");
            }
            c.row(b.name, fmtTime(b.time, "MM-dd HH:mm") + " · " + (p == null ? "已损坏" : Pack.summary(p.counts)),
                    withChevron(tag), v -> backupMenu(b));
        }
        footer("使用参数包时，功能页的修改存进参数包，不影响你自己的设置。关闭开关或清除参数包后，"
                + "恢复为默认参数包（会覆盖你自己的设置），未设置则恢复为你自己的设置。备份仅存本机。");
    }

    private int[] packCounts() {
        int[] n = new int[Pack.SECTIONS.length];
        for (int i = 0; i < Pack.SECTIONS.length; i++)
            for (String[] kd : Pack.KEYS[i]) if (!Prop.get("persist.land." + Pack.PK + kd[0], "").isEmpty()) n[i]++;
        return n;
    }

    /** 当前实际生效的全部可分享参数。 */
    private java.util.Map<String, String> currentValues() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        for (String[][] sec : Pack.KEYS) for (String[] kd : sec) m.put(kd[0], Prop.get("persist.land." + kd[0], kd[1]).trim());
        return m;
    }

    private void copyText(String s) {
        android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
        cm.setPrimaryClip(android.content.ClipData.newPlainText("LiuqiuYu参数包", s));
    }

    private void exportPack() {
        try {
            String code = Pack.encode(currentValues());
            copyText(code);
            toast(code.equals(Pack.MAGIC) ? "已复制分享码（全为默认参数）" : "已复制分享码");
        } catch (Throwable t) {
            Log.w(TAG, "export pack: " + t);
            toast("导出失败：" + t.getMessage());
        }
    }

    private String clipText() {
        try {
            android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
            android.content.ClipData d = cm == null ? null : cm.getPrimaryClip();
            if (d == null || d.getItemCount() == 0) return null;
            CharSequence t = d.getItemAt(0).coerceToText(this);
            return t == null ? null : t.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    private void importPack() {
        String clip = clipText();
        if (Pack.looksLike(clip)) {
            tryImport(clip);
            return;
        }
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("粘贴「" + Pack.MAGIC + "」开头的分享码");
        et.setTextSize(13);
        et.setMinLines(2);
        et.setMaxLines(6);
        FrameLayout box = new FrameLayout(this);
        styleInput(et);
        box.addView(et);
        new DialogBuilder()
                .setTitle("导入参数包")
                .setMessage("剪贴板里没有分享码")
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("下一步", (d, w) -> tryImport(et.getText().toString()))
                .show();
    }

    private void tryImport(String text) {
        Pack.Parsed p;
        try {
            p = Pack.parse(text);
        } catch (Throwable t) {
            toast("无效的分享码：" + t.getMessage());
            return;
        }
        StringBuilder msg = new StringBuilder();
        msg.append(p.changed == 0 ? "全为默认参数" : "包含 " + p.changed + " 项改动，其余为默认值");
        if (p.skipped > 0) msg.append("\n已忽略 ").append(p.skipped).append(" 项无法识别的参数");
        msg.append("\n\n「导入并使用」会替换当前参数包，「存为备份」不影响当前效果。");
        new DialogBuilder()
                .setTitle("导入参数包")
                .setMessage(msg)
                .setNegativeButton("取消", null)
                .setNeutralButton("存为备份", (d, w) -> askName("存为备份", "", n -> saveBackup(n, p.values)))
                .setPositiveButton("导入并使用", (d, w) -> usePack(p, "导入的参数包"))
                .show();
    }

    /** 把参数包载入为当前参数包，并打开包里含有的各分组的使用开关。 */
    private void usePack(Pack.Parsed p, String name) {
        if (!Prop.writePack(p.values, p.sections())) {
            toast(WRITE_FAIL);
            return;
        }
        ui().edit().remove("glass_style_slot").putString(K_PACK_NAME, name).apply();
        toast("已开始使用「" + name + "」");
        rebuild();
    }

    /** 关闭某分组的参数包：设置了默认参数包（且包含这部分）时用它的参数覆盖自己的设置。 */
    private boolean stopUsing(String sec) {
        Backup def = defaultBackup();
        Pack.Parsed p = parsedOf(def);
        int i = java.util.Arrays.asList(Pack.SECTIONS).indexOf(sec);
        boolean apply = p != null && i >= 0 && p.counts[i] > 0;
        if (!Prop.stopUsing(sec, apply ? p.values : null)) return false;
        if (apply) toast("已恢复为默认参数包「" + def.name + "」");
        return true;
    }

    private void clearPack() {
        Backup def = defaultBackup();
        Pack.Parsed p = parsedOf(def);
        String to = p != null ? "默认参数包「" + def.name + "」（会覆盖你自己的设置）" : "你自己的设置";
        new DialogBuilder()
                .setTitle("清除参数包")
                .setMessage("恢复为" + to + "，备份不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清除", (d, w) -> {
                    if (!Prop.clearPack(p == null ? null : p.values)) {
                        toast(WRITE_FAIL);
                    } else {
                        ui().edit().remove(K_PACK_NAME).remove("glass_style_slot").apply();
                        toast("已清除参数包");
                    }
                    rebuild();
                })
                .show();
    }

    // ----- 备份（只存在模块界面本地，不需要 LSPosed 服务） -----

    private static final class Backup {
        String id, name, code;
        long time;
    }

    /** 备份列表的存储键（分享码格式变过，旧开发版备份不再读取）。 */
    private static final String BACKUPS = "list_v2";

    private android.content.SharedPreferences packs() {
        return getSharedPreferences("packs", MODE_PRIVATE);
    }

    /** 全部备份，最新的在前。 */
    private java.util.List<Backup> backups() {
        java.util.List<Backup> r = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(packs().getString(BACKUPS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Backup b = new Backup();
                b.id = o.optString("id");
                b.name = o.optString("name");
                b.code = o.optString("code");
                b.time = o.optLong("time");
                if (!b.id.isEmpty() && !b.code.isEmpty()) r.add(b);
            }
        } catch (Throwable t) {
            Log.w(TAG, "backups: " + t);
        }
        return r;
    }

    private boolean saveBackups(java.util.List<Backup> list) {
        try {
            org.json.JSONArray a = new org.json.JSONArray();
            for (Backup b : list) {
                a.put(new org.json.JSONObject().put("id", b.id).put("name", b.name).put("code", b.code).put("time", b.time));
            }
            return packs().edit().putString(BACKUPS, a.toString()).commit();
        } catch (Throwable t) {
            Log.w(TAG, "save backups: " + t);
            return false;
        }
    }

    private Backup defaultBackup() {
        String id = packs().getString("default", "");
        if (id.isEmpty()) return null;
        for (Backup b : backups()) if (b.id.equals(id)) return b;
        return null;
    }

    private static Pack.Parsed parsedOf(Backup b) {
        if (b == null) return null;
        try {
            return Pack.parse(b.code);
        } catch (Throwable t) {
            return null;
        }
    }

    private void saveBackup(String name, java.util.Map<String, String> values) {
        java.util.List<Backup> list = backups();
        Backup b = new Backup();
        b.time = System.currentTimeMillis();
        b.id = Long.toString(b.time, 36);
        for (Backup x : list) if (x.id.equals(b.id)) b.id += "x"; // 同一毫秒内连续备份
        b.name = name;
        b.code = Pack.encode(values);
        list.add(0, b);
        if (!saveBackups(list)) {
            toast("备份失败");
            return;
        }
        toast("已备份「" + name + "」");
        rebuild();
    }

    /** 输入名称；留空时用当前时间命名。 */
    private void askName(String title, String preset, java.util.function.Consumer<String> done) {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setSingleLine(true);
        et.setHint("留空则用当前时间命名");
        et.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(24)});
        et.setText(preset);
        et.setSelection(et.getText().length());
        FrameLayout box = new FrameLayout(this);
        styleInput(et);
        box.addView(et);
        new DialogBuilder()
                .setTitle(title)
                .setView(box)
                .setNegativeButton("取消", null)
                .setPositiveButton("保存", (d, w) -> {
                    String n = et.getText().toString().trim().replaceAll("\\s+", " ");
                    done.accept(n.isEmpty() ? fmtTime(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss") : n);
                })
                .show();
    }

    private static String fmtTime(long t, String pattern) {
        return new java.text.SimpleDateFormat(pattern, java.util.Locale.CHINA).format(new java.util.Date(t));
    }

    private void backupMenu(Backup b) {
        Backup def = defaultBackup();
        boolean isDef = def != null && def.id.equals(b.id);
        String[] items = {"加载并使用", "复制分享码", isDef ? "取消默认参数包" : "设为默认参数包", "重命名", "删除"};
        new DialogBuilder()
                .setTitle(b.name)
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: {
                            Pack.Parsed p = parsedOf(b);
                            if (p == null) toast("备份已损坏");
                            else usePack(p, b.name);
                            break;
                        }
                        case 1:
                            copyText(b.code);
                            toast("已复制「" + b.name + "」的分享码");
                            break;
                        case 2:
                            packs().edit().putString("default", isDef ? "" : b.id).commit();
                            toast(isDef ? "已取消默认参数包" : "已设为默认参数包");
                            rebuild();
                            break;
                        case 3:
                            askName("重命名", b.name, n -> renameBackup(b.id, n));
                            break;
                        default:
                            deleteBackup(b, isDef);
                    }
                })
                .show();
    }

    private void renameBackup(String id, String name) {
        java.util.List<Backup> list = backups();
        for (Backup x : list) if (x.id.equals(id)) x.name = name;
        if (!saveBackups(list)) toast("重命名失败");
        rebuild();
    }

    private void deleteBackup(Backup b, boolean isDef) {
        new DialogBuilder()
                .setTitle("删除备份")
                .setMessage("删除「" + b.name + "」？" + (isDef ? "删除后将不再有默认参数包。" : ""))
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (d, w) -> {
                    java.util.List<Backup> list = backups();
                    list.removeIf(x -> x.id.equals(b.id));
                    saveBackups(list);
                    if (isDef) packs().edit().remove("default").commit();
                    toast("已删除");
                    rebuild();
                })
                .show();
    }

    private void chooseDefault() {
        java.util.List<Backup> list = backups();
        if (list.isEmpty()) {
            toast("还没有备份");
            return;
        }
        Backup def = defaultBackup();
        String[] items = new String[list.size() + 1];
        items[0] = "不设置";
        int sel = 0;
        for (int i = 0; i < list.size(); i++) {
            items[i + 1] = list.get(i).name;
            if (def != null && def.id.equals(list.get(i).id)) sel = i + 1;
        }
        new DialogBuilder()
                .setTitle("默认参数包")
                .setSingleChoiceItems(items, sel, (d, w) -> {
                    packs().edit().putString("default", w == 0 ? "" : list.get(w - 1).id).commit();
                    d.dismiss();
                    rebuild();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void footer(String s) {
        TextView foot = text(s, 12, cHeading, false);
        foot.setLineSpacing(dp(2), 1f);
        foot.setPadding(dp(24), dp(12), dp(24), 0);
        root.addView(foot);
    }

    // ---------------- 顶栏 ----------------

    private void buildBar(boolean subPage, int height) {
        bar = new FrameLayout(this);
        bar.setAlpha(subPage ? 1f : 0f);
        frame.addView(bar, new FrameLayout.LayoutParams(-1, dp(height), Gravity.TOP));
        FrameLayout content = new FrameLayout(this);
        bar.addView(content, new FrameLayout.LayoutParams(-1, dp(height), Gravity.BOTTOM));
        compactTitle = text(pageTitle(), 17, cTitle, true);
        compactTitle.setGravity(Gravity.CENTER);
        compactTitle.setAlpha(1f);
        content.addView(compactTitle, new FrameLayout.LayoutParams(-1, -1));
        if (subPage) {
            compactTitle.setAccessibilityHeading(true);
            android.widget.ImageButton back = new android.widget.ImageButton(this);
            back.setPadding(0, 0, 0, 0);
            back.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            back.setImageResource(R.drawable.ic_back_chevron);
            back.setColorFilter(dark ? Color.WHITE : Color.BLACK);
            back.setContentDescription("返回设置");
            back.setOnClickListener(v -> navigate("settings"));
            GradientDrawable tint = new GradientDrawable();
            tint.setShape(GradientDrawable.OVAL);
            tint.setColor(dark ? 0x20ffffff : 0x11858b96);
            back.setBackground(tint);
            back.setElevation(dp(1));
            android.graphics.drawable.Drawable rim = getDrawable(R.drawable.glass_back_rim).mutate();
            rim.setAlpha(dark ? 115 : 255);
            back.setForeground(rim);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.START | Gravity.CENTER_VERTICAL);
            lp.setMarginStart(dp(12));
            content.addView(back, lp);
            back.post(() -> applyRoundedGlass(back, back.getHeight() / 2f));
        }
        if (ui().getBoolean("toolbar_blur",true)) bar.post(this::applyBarMaterial);
        else bar.setBackgroundColor(cBg);
    }

    /** 复刻 VToolbar（AIOS）：setMaterial(0,1) → setMaterialCustomized → setMaterialGradientAdd（底部渐隐）。 */
    private void applyBarMaterial() {
        boolean ok = false;
        try {
            Method sm = View.class.getMethod("setMaterial", int.class, int.class);
            Object r = sm.invoke(bar, 0, 1);
            ok = !(r instanceof Boolean) || (Boolean) r;
            if (ok) ok = customize(bar);
            if (!ok) { // 回退：普通预设材质 type 2（浅 202 / 深 252）
                r = sm.invoke(bar, dark ? 252 : 202, 1);
                ok = !(r instanceof Boolean) || (Boolean) r;
            }
            if (ok) {
                Bundle g = new Bundle();
                String[] k = {"X0", "X1", "AlphaX0", "AlphaX1", "X2", "X3", "AlphaX2", "AlphaX3",
                        "Y0", "Y1", "AlphaY0", "AlphaY1", "Y2", "Y3", "AlphaY2", "AlphaY3"};
                float[] v = {0, 0, 0, 0, 0, 0, 0, 0, 0.74f, 0.9f, 1.0f, 0.6f, 0.9f, 1.0f, 0.6f, 0.02f};
                for (int i = 0; i < k.length; i++) g.putFloat(k[i].startsWith("Alpha") ? "gradientAdd" + k[i] : "gradientAdd" + k[i], v[i]);
                try {
                    View.class.getMethod("setMaterialGradientAdd", Bundle.class).invoke(bar, g);
                } catch (Throwable t) {
                    Log.w(TAG, "bar gradient: " + t);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "bar material unavailable: " + t);
            ok = false;
        }
        Log.i(TAG, "bar material " + (ok ? "on" : "fallback"));
        if (!ok) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{withAlpha(cBg, 0xF5), withAlpha(cBg, 0xE6), withAlpha(cBg, 0x00)});
            bar.setBackground(g);
        }
    }

    private static boolean customize(View v) {
        Class<?> f = float.class, i = int.class;
        try { // spaceFeatureVersion > 2
            Method m = View.class.getMethod("setMaterialCustomized", f, f, i, f, i, i, f, i, i, f, i, f, i);
            m.invoke(v, 0.05f, 0.4f, 0, 0f, 0, 0, 0f, 0, 0, 0f, 0, 1.0f, 0);
            return true;
        } catch (NoSuchMethodException ignored) {
        } catch (Throwable t) {
            Log.w(TAG, "customized13: " + t);
            return false;
        }
        try {
            Method m = View.class.getMethod("setMaterialCustomized", f, f, i, f, i, i, f, i, f, i);
            m.invoke(v, 0.05f, 0.4f, 0, 0f, 0, 0, 0f, 0, 1.0f, 0);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "customized10: " + t);
            return false;
        }
    }

    // ---------------- 组件 ----------------

    private void heading(String s, boolean gapAbove) {
        heading(root, s, gapAbove);
    }

    void heading(LinearLayout parent, String s, boolean gapAbove) {
        TextView t = text(s, 13, cHeading, true);
        t.setLetterSpacing(0.015f);
        t.setAccessibilityHeading(true);
        t.setPadding(dp(24), gapAbove ? dp(26) : dp(8), dp(24), dp(10));
        parent.addView(t);
    }

    private Card card() {
        return card(root);
    }

    Card card(LinearLayout parent) {
        Card c = new Card(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        boolean manager = parent == root && (aboutPage() || currentPage().isEmpty() || currentPage().equals("settings") || currentPage().equals("theme"));
        lp.leftMargin = lp.rightMargin = dp(manager ? 12 : 20);
        if (manager) lp.topMargin = dp(12);
        parent.addView(c, lp);
        return c;
    }

    /** 行：按下 200ms 淡入高亮、松开 350ms 淡出（OriginUI vclickdrawable 节奏）。 */
    private final class PressRow extends LinearLayout {
        private float a;
        private ValueAnimator an;
        private final Paint p = new Paint();

        PressRow(Context c) {
            super(c);
            setWillNotDraw(false);
        }

        @Override
        public void setPressed(boolean pressed) {
            boolean was = isPressed();
            super.setPressed(pressed);
            if (was == pressed) return;
            if (an != null) an.cancel();
            an = ValueAnimator.ofFloat(a, pressed ? 1f : 0f).setDuration(pressed ? 200 : 350);
            an.setInterpolator(pressed ? EASE_DOWN : EASE_UP);
            an.addUpdateListener(x -> {
                a = (float) x.getAnimatedValue();
                invalidate();
            });
            an.start();
        }

        @Override
        public void draw(Canvas c) {
            super.draw(c);
            if (a <= 0f) return;
            p.setColor(cPress);
            p.setAlpha(Math.round(Color.alpha(cPress) * a));
            c.drawRect(0, 0, getWidth(), getHeight(), p);
        }
    }

    final class Card extends LinearLayout {
        Card(Context ctx) {
            super(ctx);
            setOrientation(VERTICAL);
            GradientDrawable g = new GradientDrawable();
            g.setColor(cCard);
            g.setCornerRadius(dp(18));
            setBackground(g);
            setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            setClipToOutline(true);
        }

        Card group() {
            Card group = new Card(getContext());
            group.setBackground(null);
            group.setClipToOutline(false);
            addView(group, new LayoutParams(-1, -2));
            return group;
        }

        private void divider() {
            if (getChildCount() == 0) return;
            View d = new View(getContext());
            d.setBackgroundColor(cDivider);
            LayoutParams lp = new LayoutParams(-1, Math.max(1, dp(0.5f)));
            lp.leftMargin = dp(18);
            lp.rightMargin = 0;
            addView(d, lp);
        }

        /** 无按压态的块：标题（+ 摘要）+ 右侧可选控件，下方由调用方追加内容。 */
        LinearLayout block(String title, String summary, View right) {
            divider();
            LinearLayout box = new LinearLayout(getContext());
            box.setOrientation(VERTICAL);
            box.setPadding(dp(18), dp(16), dp(18), dp(16));
            LinearLayout top = new LinearLayout(getContext());
            top.setOrientation(HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout texts = new LinearLayout(getContext());
            texts.setOrientation(VERTICAL);
            texts.addView(text(title, 16, cTitle, false));
            if (summary != null) {
                TextView s = text(summary, 13, cSummary, false);
                s.setPadding(0, dp(5), 0, 0);
                s.setLineSpacing(dp(2), 1f);
                texts.addView(s);
            }
            top.addView(texts, new LayoutParams(0, -2, 1f));
            if (right != null) {
                LayoutParams rl = new LayoutParams(-2, -2);
                rl.leftMargin = dp(12);
                top.addView(right, rl);
            }
            box.addView(top, new LayoutParams(-1, -2));
            addView(box, new LayoutParams(-1, -2));
            return box;
        }

        private void row(String title, String summary, View widget, View.OnClickListener click) {
            divider();
            PressRow r = new PressRow(getContext());
            r.setOrientation(HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setMinimumHeight(dp(summary == null ? 54 : 76));
            r.setPadding(dp(18), dp(13), dp(18), dp(13));
            if (currentPage().isEmpty()) {
                int glyph = "原子岛".equals(title) ? 1 : "液态玻璃".equals(title) ? 2
                        : "通知中心".equals(title) ? 3 : "关于与参数分享".equals(title) ? 4 : -1;
                if (glyph >= 0) {
                    FrameLayout badge = new FrameLayout(getContext());
                    GradientDrawable bg = new GradientDrawable();
                    bg.setColor(glyph == 1 ? 0xFF5856D6 : glyph == 2 ? 0xFF007AFF : glyph == 3 ? 0xFFFF9500 : 0xFF8E8E93);
                    bg.setCornerRadius(dp(8));
                    badge.setBackground(bg);
                    badge.addView(new NavGlyph(getContext(), glyph, Color.WHITE),
                            new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER));
                    LayoutParams bp = new LayoutParams(dp(32), dp(32));
                    bp.rightMargin = dp(13);
                    r.addView(badge, bp);
                }
            }
            LinearLayout texts = new LinearLayout(getContext());
            texts.setOrientation(VERTICAL);
            texts.addView(text(title, 16, cTitle, false));
            if (summary != null) {
                TextView s = text(summary, 13, cSummary, false);
                s.setPadding(0, dp(5), 0, 0);
                s.setLineSpacing(dp(2), 1f);
                texts.addView(s);
            }
            r.addView(texts, new LayoutParams(0, -2, 1f));
            if (widget != null) {
                LayoutParams wl = new LayoutParams(-2, -2);
                wl.leftMargin = dp(12);
                r.addView(widget, wl);
            }
            r.setOnClickListener(click);
            addView(r, new LayoutParams(-1, -2));
        }

        void toggle(String title, String summary, String key, String def) {
            toggle(title, summary, () -> !"0".equals(Prop.get(key, def).trim()), on -> setSetting(key, on ? "1" : "0"));
        }

        /** 开关行：读写由调用方提供（如模块界面本地设置），写入失败时开关弹回。 */
        void toggle(String title, String summary, java.util.function.BooleanSupplier get,
                    java.util.function.Predicate<Boolean> set) {
            Switch sw = new Switch(getContext());
            sw.setChecked(get.getAsBoolean(), false);
            row(title, summary, sw, v -> {
                boolean on = !sw.checked;
                sw.setChecked(on, true); // 先动画，写入失败再弹回
                if (!set.test(on)) {
                    sw.setChecked(!on, true);
                    toast(WRITE_FAIL);
                }
            });
        }

        /** 分段滑动选择（参考 pd2425re「应用主题」）：点按或拖动色块切换，选中即写入。 */
        void segmented(String title, String summary, String key, String def, String[] vals, String[] labels) {
            LinearLayout box = block(title, summary, null);
            int i = indexOf(vals, Prop.get(key, def).trim());
            if (i < 0) i = Math.max(0, indexOf(vals, def)); // 已移除的旧值改显示默认项
            Segmented s = new Segmented(getContext(), labels, i);
            s.onPick = which -> {
                if (!setSetting(key, vals[which])) {
                    toast(WRITE_FAIL);
                    int current = indexOf(vals, Prop.get(key, def).trim());
                    s.select(current < 0 ? Math.max(0, indexOf(vals, def)) : current, true);
                }
            };
            LayoutParams lp = new LayoutParams(-1, -2);
            lp.topMargin = dp(12);
            box.addView(s, lp);
        }

        /**
         * 滑块：[min, max] 按 step 取值；allowDefault 时最左端额外一格表示「默认」（写入 -1）。
         * 拖动中节流写入（远程偏好模式），松手写入最终值；点按右侧数值恢复 def。
         */
        void slider(String title, String summary, String key, String def, float min, float max, float step,
                    boolean allowDefault, int decimals) {
            TextView val = valueText();
            LinearLayout box = block(title, summary, val);
            Slider s = new Slider(getContext());
            final int n = Math.round((max - min) / step), off = allowDefault ? 1 : 0;
            s.max = n + off;
            java.util.function.IntFunction<String> raw = idx -> {
                if (allowDefault && idx == 0) return "-1";
                float v = min + (idx - off) * step;
                return decimals == 0 ? String.valueOf(Math.round(v))
                        : String.format(java.util.Locale.US, "%." + decimals + "f", v);
            };
            java.util.function.ToIntFunction<String> toIdx = str -> {
                float v;
                try {
                    v = Float.parseFloat(str.trim());
                } catch (Throwable t) {
                    v = Float.parseFloat(def);
                }
                if (allowDefault && v < 0) return 0;
                return off + Math.max(0, Math.min(n, Math.round((v - min) / step)));
            };
            java.util.function.IntFunction<String> label = idx -> allowDefault && idx == 0 ? "默认" : raw.apply(idx);
            final String[] last = {null};
            final long[] lastAt = {0};
            s.setIndex(toIdx.applyAsInt(Prop.get(key, def)));
            last[0] = raw.apply(s.index);
            val.setText(label.apply(s.index));
            s.onChange = (idx, fin) -> {
                val.setText(label.apply(idx));
                String v = raw.apply(idx);
                long now = android.os.SystemClock.uptimeMillis();
                if (v.equals(last[0]) || (!fin && (!Prop.remote() || now - lastAt[0] < 100))) return;
                lastAt[0] = now;
                if (setSetting(key, v)) {
                    last[0] = v;
                } else if (fin) {
                    toast(WRITE_FAIL);
                }
            };
            val.setOnClickListener(v -> {
                s.setIndex(toIdx.applyAsInt(def));
                s.onChange.accept(s.index, true);
            });
            LayoutParams lp = new LayoutParams(-1, -2);
            lp.topMargin = dp(6);
            box.addView(s, lp);
        }

        /** 单选：右侧显示当前项，点按弹出列表。 */
        void choice(String title, String summary, String key, String def, String[] vals, String[] labels) {
            TextView val = valueText();
            int i = indexOf(vals, Prop.get(key, def).trim());
            if (i < 0) i = Math.max(0, indexOf(vals, def));
            final int[] sel = {i};
            val.setText(labels[i]);
            row(title, summary, withChevron(val), v -> new DialogBuilder()
                    .setTitle(title)
                    .setSingleChoiceItems(labels, sel[0], (dlg, which) -> {
                        if (setSetting(key, vals[which])) {
                            sel[0] = which;
                            val.setText(labels[which]);
                        } else {
                            toast(WRITE_FAIL);
                        }
                        dlg.dismiss();
                    })
                    .setNegativeButton("取消", null)
                    .show());
        }

        /** 字体卡片：横向滑动，每张用对应字体显示「09:41」，点按立即生效。 */
        void fontCards(String title, String summary, String key, String def, String[] vals, String[] labels) {
            LinearLayout box = block(title, summary, null);
            android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(getContext());
            hs.setHorizontalScrollBarEnabled(false);
            hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
            LinearLayout strip = new LinearLayout(getContext());
            strip.setOrientation(HORIZONTAL);
            hs.addView(strip);
            int sel = indexOf(vals, Prop.get(key, def).trim());
            if (sel < 0) sel = Math.max(0, indexOf(vals, def));
            final int[] cur = {sel};
            final View[] cards = new View[vals.length];
            for (int i = 0; i < vals.length; i++) {
                LinearLayout cd = new LinearLayout(getContext());
                cd.setOrientation(VERTICAL);
                cd.setGravity(Gravity.CENTER);
                cd.setPadding(dp(10), dp(8), dp(10), dp(8));
                cd.setMinimumWidth(dp(96));
                // 按数字实际轮廓居中绘制：HA 系列字体自带行高远大于数字，用 TextView 会把数字顶出卡片、名字被挤掉
                GlyphPreview pv = new GlyphPreview(getContext(), "09:41", previewFace(vals[i]), cTitle);
                cd.addView(pv, new LayoutParams(-2, dp(32)));
                TextView lb = text(labels[i], 12, cSummary, false);
                lb.setSingleLine(true);
                LayoutParams ll = new LayoutParams(-2, -2);
                ll.topMargin = dp(6);
                cd.addView(lb, ll);
                final int idx = i;
                cd.setOnClickListener(v -> {
                    if (cur[0] == idx) return;
                    if (!Prop.set(key, vals[idx])) {
                        toast(WRITE_FAIL);
                        return;
                    }
                    cur[0] = idx;
                    for (int j = 0; j < cards.length; j++) paintFontCard(cards[j], j == idx);
                });
                cards[i] = cd;
                paintFontCard(cd, i == sel);
                LayoutParams lp = new LayoutParams(-2, dp(84));
                if (i > 0) lp.leftMargin = dp(10);
                strip.addView(cd, lp);
            }
            LayoutParams lp = new LayoutParams(-1, -2);
            lp.topMargin = dp(12);
            box.addView(hs, lp);
            hs.post(() -> hs.scrollTo(Math.max(0, cards[cur[0]].getLeft() - dp(40)), 0));
        }

        /** 跳转行：标题 + 摘要 + 右箭头。 */
        void link(String title, String summary, Runnable go) {
            row(title, summary, withChevron(null), v -> go.run());
        }
    }

    /** 只按字形轮廓排版的预览文字，任何字体都在固定高度内居中。 */
    private final class GlyphPreview extends View {
        private final String s;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Rect b = new android.graphics.Rect();

        GlyphPreview(Context c, String s, Typeface tf, int color) {
            super(c);
            this.s = s;
            p.setColor(color);
            p.setTextSize(android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 26,
                    getResources().getDisplayMetrics()));
            if (tf != null) p.setTypeface(tf);
            p.getTextBounds(s, 0, s.length(), b);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int want = (int) Math.ceil(Math.max(p.measureText(s), b.width())) + dp(2);
            setMeasuredDimension(resolveSize(want, w), resolveSize(b.height() + dp(2), h));
        }

        @Override
        protected void onDraw(Canvas c) {
            float x = (getWidth() - p.measureText(s)) / 2f;
            float y = getHeight() / 2f - (b.top + b.bottom) / 2f;
            c.drawText(s, x, y, p);
        }
    }

    private void paintFontCard(View v, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(on ? withAlpha(cAccent, 0x1F) : cCircle);
        g.setCornerRadius(dp(12));
        g.setStroke(on ? dp(2) : Math.max(1, dp(0.5f)), on ? cAccent : cDivider);
        v.setBackground(g);
    }

    private static final java.util.Map<String, Typeface> PREVIEW = new java.util.HashMap<>();

    /** 预览用字体，直接读 /system/fonts；系统默认 / 跟随锁屏返回 null（用默认字体）。 */
    private static Typeface previewFace(String name) {
        if (name == null || !name.matches("[A-Za-z0-9_.-]+") || "sys".equals(name) || "lock".equals(name)) return null;
        if (PREVIEW.containsKey(name)) return PREVIEW.get(name);
        Typeface tf = null;
        java.io.File f = new java.io.File("/system/fonts/" + (name.endsWith(".ttf") ? name : name + ".ttf"));
        try {
            if (f.isFile()) tf = new Typeface.Builder(f).build();
        } catch (Throwable ignored) {
        }
        PREVIEW.put(name, tf);
        return tf;
    }

    private TextView valueText() {
        TextView value = text("", 14, cAccent, true);
        value.setPadding(dp(6), dp(4), dp(6), dp(4));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.TRANSPARENT);
        bg.setCornerRadius(dp(10));
        value.setBackground(bg);
        return value;
    }

    private View withChevron(View value) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        if (value != null) l.addView(value);
        View chev = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override
            protected void onDraw(Canvas c) {
                p.setColor(cChevron);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(1.5f));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                float w = getWidth(), h = getHeight(), s = dp(3.5f);
                float cx = w / 2f + s / 2f, cy = h / 2f;
                c.drawLine(cx - s, cy - s * 1.8f, cx, cy, p);
                c.drawLine(cx, cy, cx - s, cy + s * 1.8f, p);
            }
        };
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(10), dp(24));
        lp.leftMargin = dp(6);
        l.addView(chev, lp);
        return l;
    }

    private void pressScale(View v) {
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                x.animate().scaleX(0.9f).scaleY(0.9f).setDuration(200).setInterpolator(EASE_DOWN).start();
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                x.animate().scaleX(1f).scaleY(1f).setDuration(350).setInterpolator(EASE_UP).start();
            }
            return false;
        });
    }

    /** iOS 比例开关：绿色启用态与白色圆钮，保留现有读写和过渡。 */
    private final class Switch extends View {
        boolean checked;
        float pos;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private ValueAnimator anim;

        Switch(Context c) {
            super(c);
            setClickable(false);
            setFocusable(false);
            setLayerType(LAYER_TYPE_SOFTWARE, null); // 圆钮阴影
        }

        void setChecked(boolean on, boolean animate) {
            checked = on;
            if (anim != null) anim.cancel();
            if (!animate) {
                pos = on ? 1 : 0;
                invalidate();
                return;
            }
            anim = ValueAnimator.ofFloat(pos, on ? 1 : 0).setDuration(300);
            anim.setInterpolator(EASE_SWITCH);
            anim.addUpdateListener(a -> {
                pos = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(dp(51), dp(31));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            return false;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float cy = h / 2f, pad = dp(2);
            r.set(0, 0, w, h);
            p.setStyle(Paint.Style.FILL);
            p.setColor(blend(cTrackOff, dark ? 0xFF30D158 : 0xFF34C759, pos));
            c.drawRoundRect(r, h / 2f, h / 2f, p);
            float radius = h / 2f - pad;
            float x = pad + radius + (w - 2 * (pad + radius)) * pos;
            p.setColor(dark ? 0xFFF2F5FC : Color.WHITE);
            p.setShadowLayer(dp(1.5f), 0, dp(1), 0x22000000);
            c.drawCircle(x, cy, radius, p);
            p.clearShadowLayer();
        }
    }

    /** 分段选择：灰色圆角轨道 + 强调色圆角色块，色块可拖动，松手吸附到最近一段，切换带动画。 */
    private final class Segmented extends View {
        final String[] labels;
        int sel;
        float pos;
        java.util.function.IntConsumer onPick;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int slop;
        private ValueAnimator an;
        private float downX, grab;
        private boolean dragging;

        Segmented(Context c, String[] labels, int sel) {
            super(c);
            this.labels = labels;
            this.sel = sel;
            this.pos = sel;
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14, getResources().getDisplayMetrics()));
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), dp(36));
        }

        private float inset() {
            return dp(3);
        }

        private float segW() {
            return (getWidth() - inset() * 2) / labels.length;
        }

        void select(int i, boolean animate) {
            sel = i;
            if (an != null) an.cancel();
            if (!animate) {
                pos = i;
                invalidate();
                return;
            }
            an = ValueAnimator.ofFloat(pos, i).setDuration(320);
            an.setInterpolator(EASE_SWITCH);
            an.addUpdateListener(a -> {
                pos = (float) a.getAnimatedValue();
                invalidate();
            });
            an.start();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), in = inset(), sw = segW();
            p.setStyle(Paint.Style.FILL);
            r.set(0, 0, w, h);
            p.setColor(dark ? 0xFF2C2C2E : 0xFFE9E9EF);
            c.drawRoundRect(r, dp(9), dp(9), p);
            float l = in + sw * pos;
            r.set(l, in, l + sw, h - in);
            p.setColor(dark ? 0xFF636366 : Color.WHITE);
            c.drawRoundRect(r, dp(7), dp(7), p);
            Paint.FontMetrics fm = p.getFontMetrics();
            float base = h / 2f - (fm.ascent + fm.descent) / 2f;
            for (int i = 0; i < labels.length; i++) {
                float t = Math.max(0f, 1f - Math.abs(pos - i));
                p.setColor(cTitle);
                p.setFakeBoldText(t > 0.5f);
                c.drawText(labels[i], in + sw * (i + 0.5f), base, p);
            }
            p.setFakeBoldText(false);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), in = inset(), sw = segW();
            int n = labels.length;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    downX = x;
                    dragging = false;
                    float pl = in + sw * pos;
                    grab = (x >= pl && x <= pl + sw) ? x - pl : -1;
                    if (grab >= 0) {
                        if (an != null) an.cancel();
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    return true;
                }
                case MotionEvent.ACTION_MOVE:
                    if (grab >= 0 && (dragging || Math.abs(x - downX) > slop)) {
                        dragging = true;
                        pos = Math.max(0f, Math.min(n - 1, (x - grab - in) / sw));
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP: {
                    int i = dragging ? Math.round(pos) : Math.max(0, Math.min(n - 1, (int) ((x - in) / sw)));
                    dragging = false;
                    boolean changed = i != sel;
                    select(i, true);
                    if (changed) {
                        playSoundEffect(android.view.SoundEffectConstants.CLICK);
                        performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                        if (onPick != null) onPick.accept(i);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    select(sel, true);
                    return true;
            }
            return false;
        }
    }

    /** 滑块：圆角轨道 + 强调色进度 + 与开关同款圆钮；水平拖动时接管触摸，竖向滑动交给列表。 */
    private final class Slider extends View {
        int max = 100, index;
        java.util.function.BiConsumer<Integer, Boolean> onChange;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int slop;
        private float downX, downY;
        private boolean dragging;

        Slider(Context c) {
            super(c);
            slop = android.view.ViewConfiguration.get(c).getScaledTouchSlop();
            setLayerType(LAYER_TYPE_SOFTWARE, null); // 圆钮阴影
        }

        void setIndex(int i) {
            index = Math.max(0, Math.min(max, i));
            invalidate();
        }

        @Override
        protected void onMeasure(int w, int h) {
            setMeasuredDimension(MeasureSpec.getSize(w), dp(36));
        }

        private float left() {
            return dp(12);
        }

        private float right() {
            return getWidth() - dp(12);
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), cy = h / 2f, th = dp(6), l = left(), rt = right();
            float x = l + (rt - l) * (max == 0 ? 0 : index / (float) max);
            p.setStyle(Paint.Style.FILL);
            r.set(l, cy - th / 2f, rt, cy + th / 2f);
            p.setColor(cTrackOff);
            c.drawRoundRect(r, th / 2f, th / 2f, p);
            r.set(l, cy - th / 2f, Math.max(l + th, x), cy + th / 2f);
            p.setColor(cAccent);
            c.drawRoundRect(r, th / 2f, th / 2f, p);
            float knob = dp(22);
            p.setColor(0xFFFFFFFF);
            p.setShadowLayer(dp(2f), 0, dp(0.5f), 0x33000000);
            c.drawCircle(x, cy, knob / 2f, p);
            p.clearShadowLayer();
            p.setStyle(Paint.Style.STROKE);
            float ring = dp(2.5f);
            p.setStrokeWidth(ring);
            p.setColor(cAccent);
            c.drawCircle(x, cy, knob / 2f - ring / 2f, p);
        }

        private void update(float x, boolean fin) {
            float l = left(), rt = right();
            int i = Math.round(Math.max(0f, Math.min(1f, (x - l) / (rt - l))) * max);
            boolean changed = i != index;
            index = i;
            if (changed) {
                invalidate();
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            }
            if ((changed || fin) && onChange != null) onChange.accept(i, fin);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = x;
                    downY = y;
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!dragging) {
                        float dx = Math.abs(x - downX), dy = Math.abs(y - downY);
                        if (dx > slop && dx > dy) {
                            dragging = true;
                            getParent().requestDisallowInterceptTouchEvent(true);
                        } else {
                            return true; // 竖向滑动由 ScrollView 拦截
                        }
                    }
                    update(x, false);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging || Math.abs(x - downX) <= slop) update(x, true);
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    if (dragging && onChange != null) onChange.accept(index, true);
                    dragging = false;
                    return true;
            }
            return false;
        }
    }

    // ---------------- 工具 ----------------

    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.create(Typeface.DEFAULT, 700, false));
        return t;
    }

    int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ---------------- 关于 / 检查更新 ----------------
    static final String REPO = "xiao-yu-yi/LiqiuYu";
    private static final String ORIGINAL_COOLAPK_UID = "912067";
    private static final String AUTHOR_COOLAPK_UID = "25724006";
    /** 国内加速镜像，按顺序竞速，最后直连 GitHub。 */
    private static final String[] MIRRORS = {"https://gh-proxy.org/", "https://v4.gh-proxy.org/", "https://cdn.gh-proxy.org/", ""};
    private static final String ACTION_INSTALL = "io.liuqiuyu.app.INSTALL_STATUS";
    private volatile boolean checking;
    private TextView updVer; // 当前页面上「检查更新」右侧的版本号（重建页面后会换成新的 View）
    /** 模块界面本地设置（不需要 LSPosed 服务）：自动检查更新开关与上次自动检查时间。 */
    private static final String K_AUTO = "auto_update", K_LAST = "last_auto_check";
    private static final long AUTO_INTERVAL = 6 * 3600_000L;
    private android.content.BroadcastReceiver installRx;

    private void buildUpdateSettings() {
        heading("模块更新", true);
        Card c = card();
        TextView ver = valueText();
        ver.setText(checking ? "检查中…" : curVersion());
        updVer = ver;
        c.row("检查更新", "通过国内加速镜像下载 GitHub Release", withChevron(ver), v -> checkUpdate(false));
        c.toggle("自动检查更新", "进入模块主页时自动检查，每 6 小时最多一次，有新版本才提示",
                () -> ui().getBoolean(K_AUTO, true), on -> ui().edit().putBoolean(K_AUTO, on).commit());
    }

    private android.content.SharedPreferences ui() {
        return getSharedPreferences("ui", MODE_PRIVATE);
    }

    /** 进入模块主页时自动检查一次更新：距上次自动检查不足 6 小时则跳过；静默进行，只在有新版本时弹窗。 */
    private void maybeAutoCheck() {
        if (island || sysglass || nc || aboutPage()) return;
        android.content.SharedPreferences sp = ui();
        if (!sp.getBoolean(K_AUTO, true)) return;
        long now = System.currentTimeMillis(), last = sp.getLong(K_LAST, 0);
        if (last > 0 && now >= last && now - last < AUTO_INTERVAL) return; // now < last：系统时间被往回调过，照常检查
        sp.edit().putLong(K_LAST, now).apply();
        Log.i(TAG, "auto update check");
        checkUpdate(true);
    }

    // ---------------- 对话框：复刻 OriginUI（系统设置「关于手机 → 修改设备名称」）----------------

    /** 对话框卡片的圆角（系统实测 112px @ 560dpi）。 */
    private static final int DLG_RADIUS = 32;

    /**
     * OriginUI 对话框（VCustomRoundRectLayout）：居中圆角卡片 + 液态玻璃材质，标题居中，按钮为整行胶囊纵向排列，
     * 主按钮蓝底在上。卡片为液态玻璃材质 + 半透明底色（见 GlassCard）。
     * 系统不支持材质时退回实色圆角卡片。用法与 AlertDialog.Builder 相同。
     */
    private final class DialogBuilder {
        CharSequence title, message;
        View view;
        CharSequence[] items;
        boolean single;
        int checked = -1;
        android.content.DialogInterface.OnClickListener itemClick;
        final CharSequence[] btn = new CharSequence[3]; // 0 确定（主按钮）1 中性 2 取消
        final android.content.DialogInterface.OnClickListener[] btnClick = new android.content.DialogInterface.OnClickListener[3];
        boolean cancelable = true;

        DialogBuilder setTitle(CharSequence t) {
            title = t;
            return this;
        }

        DialogBuilder setMessage(CharSequence m) {
            message = m;
            return this;
        }

        DialogBuilder setView(View v) {
            view = v;
            return this;
        }

        DialogBuilder setItems(CharSequence[] it, android.content.DialogInterface.OnClickListener l) {
            items = it;
            itemClick = l;
            single = false;
            return this;
        }

        DialogBuilder setSingleChoiceItems(CharSequence[] it, int sel, android.content.DialogInterface.OnClickListener l) {
            items = it;
            checked = sel;
            itemClick = l;
            single = true;
            return this;
        }

        DialogBuilder setPositiveButton(CharSequence t, android.content.DialogInterface.OnClickListener l) {
            btn[0] = t;
            btnClick[0] = l;
            return this;
        }

        DialogBuilder setNeutralButton(CharSequence t, android.content.DialogInterface.OnClickListener l) {
            btn[1] = t;
            btnClick[1] = l;
            return this;
        }

        DialogBuilder setNegativeButton(CharSequence t, android.content.DialogInterface.OnClickListener l) {
            btn[2] = t;
            btnClick[2] = l;
            return this;
        }

        DialogBuilder setCancelable(boolean c) {
            cancelable = c;
            return this;
        }

        GlassDialog create() {
            return new GlassDialog(this);
        }

        GlassDialog show() {
            GlassDialog d = create();
            d.show();
            return d;
        }
    }

    /** 当前显示的对话框（后打开的在后面）；返回键先关闭最上面的。 */
    private final java.util.ArrayList<GlassDialog> openDialogs = new java.util.ArrayList<>();

    @Override
    public void onBackPressed() {
        if (!openDialogs.isEmpty()) {
            GlassDialog d = openDialogs.get(openDialogs.size() - 1);
            if (d.cancelable) d.cancel();
            return;
        }
        if (aboutPage() || currentPage().equals("theme")) { navigate("settings"); return; }
        if (!currentPage().isEmpty()) { navigate(""); return; }
        super.onBackPressed();
    }

    /**
     * 对话框画在本页窗口里（加到 DecorView 上的遮罩层 + 卡片），而不是单独的 Dialog 窗口：
     * 液态玻璃材质在独立的对话框窗口里采样不到下层内容（实测整张卡片透明），在本窗口内与顶栏、按钮一样正常。
     */
    private final class GlassDialog implements android.content.DialogInterface {
        final boolean cancelable;
        private final FrameLayout root;
        private final View scrim;
        private final GlassCard card;
        private final android.widget.EditText edit;
        private TextView msg;
        private boolean shown, gone;

        GlassDialog(DialogBuilder b) {
            cancelable = b.cancelable;
            Context c = SettingsActivity.this;
            boolean anyBtn = b.btn[0] != null || b.btn[1] != null || b.btn[2] != null;

            LinearLayout body = new LinearLayout(c);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(0, dp(30), 0, anyBtn ? 0 : dp(14));
            if (b.title != null) {
                TextView t = text(b.title.toString(), 19, cTitle, true);
                t.setGravity(Gravity.CENTER_HORIZONTAL);
                body.addView(t, margins(-1, dp(24), 0, dp(24), 0));
            }
            if (b.message != null) {
                msg = text(b.message.toString(), 16, cTitle, false);
                msg.setLineSpacing(dp(3), 1f);
                body.addView(msg, margins(-1, dp(24), b.title != null ? dp(20) : 0, dp(24), 0));
                msg.post(() -> { // 单行居中，多行左对齐（与 OriginUI 一致）
                    if (msg.getLineCount() <= 1) msg.setGravity(Gravity.CENTER_HORIZONTAL);
                });
            }
            if (b.view != null) {
                body.addView(b.view, margins(-1, dp(24), b.title != null || b.message != null ? dp(14) : 0, dp(24), 0));
            }
            if (b.items != null) addItems(body, b);

            final int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.6f);
            ScrollView sv = new ScrollView(c) {
                @Override
                protected void onMeasure(int w, int h) {
                    int lim = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? maxH : Math.min(maxH, MeasureSpec.getSize(h));
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(lim, MeasureSpec.AT_MOST));
                }
            };
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
            sv.addView(body);

            card = new GlassCard(c);
            card.addView(sv, new LinearLayout.LayoutParams(-1, -2, 1f)); // 空间不够（如弹出键盘）时内容区收缩、按钮保持可见
            if (anyBtn) {
                LinearLayout bar = new LinearLayout(c);
                bar.setOrientation(LinearLayout.VERTICAL);
                bar.setPadding(dp(20), dp(30), dp(20), dp(20));
                boolean first = true;
                for (int k = 0; k < 3; k++) {
                    if (b.btn[k] == null) continue;
                    final int which = k == 0 ? BUTTON_POSITIVE : k == 1 ? BUTTON_NEUTRAL : BUTTON_NEGATIVE;
                    final android.content.DialogInterface.OnClickListener l = b.btnClick[k];
                    TextView p = pill(b.btn[k], k == 0);
                    p.setOnClickListener(v -> {
                        if (gone) return;
                        if (l != null) l.onClick(this, which);
                        dismiss();
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(46));
                    if (!first) lp.topMargin = dp(12);
                    first = false;
                    bar.addView(p, lp);
                }
                card.addView(bar, new LinearLayout.LayoutParams(-1, -2));
            }
            card.setClickable(true);

            root = new FrameLayout(c);
            root.setClickable(true); // 对话框打开时吞掉下层页面的触摸
            scrim = new View(c);
            scrim.setBackgroundColor(dark ? 0x99000000 : 0x4D000000);
            scrim.setOnClickListener(v -> {
                if (cancelable) cancel();
            });
            root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
            cl.setMargins(dp(28), dp(24), dp(28), dp(24));
            root.addView(card, cl);
            root.setOnApplyWindowInsetsListener((v, in) -> { // 卡片避开状态栏、导航栏和键盘，遮罩铺满全屏
                android.graphics.Insets s = in.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
                lp.topMargin = s.top + dp(24);
                lp.bottomMargin = s.bottom + dp(24);
                card.setLayoutParams(lp);
                return in;
            });
            edit = findEdit(b.view);
        }

        void show() {
            if (shown || isFinishing() || isDestroyed()) return;
            shown = true;
            android.view.ViewGroup decor = (android.view.ViewGroup) getWindow().getDecorView();
            decor.addView(root, new FrameLayout.LayoutParams(-1, -1));
            openDialogs.add(this);
            root.requestApplyInsets();
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(250).start();
            card.setAlpha(0f);
            card.setScaleX(0.9f);
            card.setScaleY(0.9f);
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(EASE_SWITCH).start();
            if (edit != null) {
                getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                edit.requestFocus();
                edit.postDelayed(() -> {
                    android.view.inputmethod.InputMethodManager imm =
                            getSystemService(android.view.inputmethod.InputMethodManager.class);
                    if (imm != null && !gone) imm.showSoftInput(edit, 0);
                }, 200);
            }
        }

        @Override
        public void dismiss() {
            if (!shown || gone) return;
            gone = true;
            openDialogs.remove(this);
            if (edit != null) {
                android.view.inputmethod.InputMethodManager imm =
                        getSystemService(android.view.inputmethod.InputMethodManager.class);
                if (imm != null) imm.hideSoftInputFromWindow(edit.getWindowToken(), 0);
                edit.clearFocus();
            }
            scrim.animate().alpha(0f).setDuration(200).start();
            card.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(200).setInterpolator(EASE_UP)
                    .withEndAction(() -> {
                        android.view.ViewParent par = root.getParent();
                        if (par instanceof android.view.ViewGroup) ((android.view.ViewGroup) par).removeView(root);
                    }).start();
        }

        @Override
        public void cancel() {
            dismiss();
        }

        void setMessage(CharSequence m) {
            if (msg != null) msg.setText(m);
        }

        /** 列表项：整行可点，按下时圆角高亮；单选时选中项为强调色并带对勾。 */
        private void addItems(LinearLayout body, DialogBuilder b) {
            Context c = SettingsActivity.this;
            LinearLayout list = new LinearLayout(c);
            list.setOrientation(LinearLayout.VERTICAL);
            final TextView[] labels = new TextView[b.items.length];
            final TextView[] checks = new TextView[b.items.length];
            for (int i = 0; i < b.items.length; i++) {
                final int which = i;
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(54));
                row.setPadding(dp(16), dp(6), dp(16), dp(6));
                android.graphics.drawable.StateListDrawable sl = new android.graphics.drawable.StateListDrawable();
                GradientDrawable pressed = new GradientDrawable();
                pressed.setCornerRadius(dp(16));
                pressed.setColor(cPress);
                sl.addState(new int[]{android.R.attr.state_pressed}, pressed);
                sl.addState(new int[0], new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                row.setBackground(sl);
                TextView t = text(b.items[i].toString(), 16, cTitle, false);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
                labels[i] = t;
                if (b.single) {
                    TextView ck = text("✓", 17, cAccent, true);
                    row.addView(ck, new LinearLayout.LayoutParams(-2, -2));
                    checks[i] = ck;
                }
                row.setOnClickListener(v -> {
                    if (gone) return;
                    if (b.single) {
                        for (int k = 0; k < labels.length; k++) mark(labels[k], checks[k], k == which);
                        if (b.itemClick != null) b.itemClick.onClick(this, which);
                    } else {
                        if (b.itemClick != null) b.itemClick.onClick(this, which);
                        dismiss();
                    }
                });
                if (b.single) mark(t, checks[i], i == b.checked);
                list.addView(row, margins(-1, dp(12), 0, dp(12), 0));
            }
            body.addView(list, margins(-1, 0, b.title != null || b.message != null ? dp(14) : 0, 0, 0));
        }

        private void mark(TextView label, TextView check, boolean on) {
            label.setTextColor(on ? cAccent : cTitle);
            if (check != null) check.setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }

        /** 整行胶囊按钮；按下时轻微缩小变淡。 */
        private TextView pill(CharSequence s, boolean primary) {
            TextView t = text(s.toString(), 17, primary ? (dark ? cBg : Color.WHITE) : cTitle, true);
            t.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(23));
            g.setColor(primary ? cAccent : (dark ? 0x1FFFFFFF : 0x0F000000));
            t.setBackground(g);
            t.setOnTouchListener((v, e) -> {
                int a = e.getActionMasked();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(0.96f).scaleY(0.96f).alpha(0.8f).setDuration(120).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(220).start();
                }
                return false;
            });
            return t;
        }
    }

    /** 对话框背后毛玻璃的模糊半径（dp）。 */
    private static final int DLG_BLUR_DP = 30;
    /** 毛玻璃上叠的白 / 黑底色的不透明度：0x33 = 20%。 */
    private static final int DLG_TINT_ALPHA = 0x33;

    /**
     * 对话框卡片 = 下层页面的模糊副本 + 半透明底色 + 液态玻璃材质（409 / 411，contentType 2，提供边缘高光）。
     * 液态玻璃材质只采样本窗口之下的图层，同一窗口里的页面它模糊不到（实测模糊半径设多大都看得清背后文字），
     * 所以卡片自己把背后那块页面画进来，再用 RenderEffect 模糊。没有硬件加速时退回不透明底色。
     */
    private final class GlassCard extends LinearLayout {
        private final android.graphics.RenderNode node = new android.graphics.RenderNode("dialogBackdrop");
        private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] pos = new int[2], base = new int[2];
        private boolean tried;

        GlassCard(Context c) {
            super(c);
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(DLG_RADIUS));
                }
            });
            setClipToOutline(true);
            float r = dp(DLG_BLUR_DP);
            node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r, r, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (tried) return;
            tried = true;
            // 等首次布局完成（材质按 View 尺寸建立）后再套用
            getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
                @Override
                public void onGlobalLayout() {
                    if (getWidth() == 0) return;
                    getViewTreeObserver().removeOnGlobalLayoutListener(this);
                    applyGlass();
                }
            });
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            boolean blurred = drawBackdrop(c);
            tint.setColor(blurred ? withAlpha(cCard, DLG_TINT_ALPHA) : cCard);
            c.drawRect(0, 0, getWidth(), getHeight(), tint); // 圆角由 outline 裁剪
            super.dispatchDraw(c);
        }

        /** 把卡片背后那块页面画进 RenderNode 并模糊；卡片缩放动画期间按当前缩放换算，保持与背后对齐。 */
        private boolean drawBackdrop(Canvas c) {
            View page = frame;
            if (!c.isHardwareAccelerated() || page == null || !page.isAttachedToWindow() || getWidth() == 0) return false;
            page.getLocationInWindow(base);
            getLocationInWindow(pos);
            float sx = getScaleX() == 0f ? 1f : getScaleX(), sy = getScaleY() == 0f ? 1f : getScaleY();
            node.setPosition(0, 0, getWidth(), getHeight());
            Canvas rc = node.beginRecording();
            try {
                rc.drawColor(cBg); // 页面底色在 DecorView 上，单画页面时要补上
                rc.scale(1f / sx, 1f / sy);
                rc.translate(base[0] - pos[0], base[1] - pos[1]);
                page.draw(rc);
            } finally {
                node.endRecording();
            }
            c.drawRenderNode(node);
            return true;
        }

        private void applyGlass() {
            boolean ok = applyRoundedGlass(this, dp(DLG_RADIUS));
            Log.i(TAG, "dialog glass material " + ok + " (" + (dark ? 411 : 409) + ", ct 2), backdrop blur " + DLG_BLUR_DP + "dp");
        }
    }

    private boolean applyRoundedGlass(View view, float r) {
        if (!Boolean.TRUE.equals(viewCall(view, "setMaterial", dark ? 411 : 409, 2))) return false;
        viewCall(view, "setMaterialCornerRadius", r, r, r, r);
        viewCall(view, "setMaterialAlpha", 1f);
        viewCall(view, "setMaterialFPS", 60, true);
        viewCall(view, "setGlassEffectInnerStrokeLight", -1, dark ? 0.24f : 0.3f, 0.9f, -2f, 1f, 3, 0.64f);
        return true;
    }

    /** 按名称和参数个数反射调用 View 的方法，数字参数按目标类型转换；找不到或失败时返回 null。 */
    private static Object viewCall(View v, String name, Object... args) {
        for (Method m : View.class.getMethods()) {
            if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
            Class<?>[] ps = m.getParameterTypes();
            Object[] a = new Object[args.length];
            boolean match = true;
            for (int i = 0; i < args.length && match; i++) {
                Object x = args[i];
                if (ps[i] == float.class && x instanceof Number) a[i] = ((Number) x).floatValue();
                else if (ps[i] == int.class && x instanceof Number) a[i] = ((Number) x).intValue();
                else if (ps[i] == boolean.class && x instanceof Boolean) a[i] = x;
                else match = false;
            }
            if (!match) continue;
            try {
                return m.invoke(v, a);
            } catch (Throwable t) {
                Log.w(TAG, "View." + name + ": " + t);
                return null;
            }
        }
        return null;
    }

    private static LinearLayout.LayoutParams margins(int w, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, -2);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private static android.widget.EditText findEdit(View v) {
        if (v instanceof android.widget.EditText) return (android.widget.EditText) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                android.widget.EditText e = findEdit(g.getChildAt(i));
                if (e != null) return e;
            }
        }
        return null;
    }

    /** OriginUI 输入框：无边框，底部一条细线，强调色光标。 */
    private void styleInput(android.widget.EditText et) {
        et.setTextColor(cTitle);
        et.setHintTextColor(cSummary);
        et.setHighlightColor(withAlpha(cAccent, 0x40));
        et.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable line = new GradientDrawable();
        line.setColor(dark ? 0x33FFFFFF : 0x26000000);
        android.graphics.drawable.LayerDrawable bg = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{line});
        bg.setLayerGravity(0, Gravity.BOTTOM | Gravity.FILL_HORIZONTAL);
        bg.setLayerHeight(0, Math.max(1, dp(1) / 2 * 2 / 2));
        et.setBackground(bg);
        try {
            GradientDrawable cur = new GradientDrawable();
            cur.setColor(cAccent);
            cur.setSize(dp(2), 0);
            et.setTextCursorDrawable(cur);
        } catch (Throwable ignored) {
        }
    }

    /** 优先用酷安 App 打开主页，没装酷安时用浏览器。 */
    private void openCoolapk(String uid) {
        Intent i = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("coolmarket://u/" + uid))
                .setPackage("com.coolapk.market");
        try {
            startActivity(i);
        } catch (Throwable t) {
            openBrowser("https://www.coolapk.com/u/" + uid);
        }
    }

    /** 用浏览器打开：优先默认浏览器，其次任一已安装浏览器；直接指定包名，不弹「打开方式」、不被其他 App 截走。 */
    private void openBrowser(String url) {
        Intent view = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        String pkg = browserPkg();
        if (pkg != null) view.setPackage(pkg);
        try {
            startActivity(view);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Throwable t2) {
                toast("没有可用的浏览器");
            }
        }
    }

    private String browserPkg() {
        android.content.pm.PackageManager pm = getPackageManager();
        Intent probe = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://example.com"))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        java.util.List<android.content.pm.ResolveInfo> all = pm.queryIntentActivities(probe, 0);
        java.util.Set<String> browsers = new java.util.HashSet<>();
        for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(
                Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER), 0)) {
            browsers.add(r.activityInfo.packageName);
        }
        android.content.pm.ResolveInfo def = pm.resolveActivity(probe, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (def != null && def.activityInfo != null && browsers.contains(def.activityInfo.packageName)) {
            return def.activityInfo.packageName;
        }
        def = pm.resolveActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (def != null && def.activityInfo != null && browsers.contains(def.activityInfo.packageName)) {
            return def.activityInfo.packageName;
        }
        for (android.content.pm.ResolveInfo r : all) {
            if (browsers.contains(r.activityInfo.packageName)) return r.activityInfo.packageName;
        }
        return null;
    }

    private String curVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "?";
        }
    }

    /** 比较 "v3.2" / "3.10" 这类版本号。 */
    static int cmpVer(String a, String b) {
        String[] x = a.replaceAll("[^0-9.]", "").split("\\."), y = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return Integer.compare(p, q);
        }
        return 0;
    }

    private static String httpGet(String url, int timeout) throws java.io.IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setConnectTimeout(timeout);
        c.setReadTimeout(timeout);
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setRequestProperty("User-Agent", "LiuqiuYu");
        try {
            int code = c.getResponseCode();
            if (code == 404) throw new java.io.FileNotFoundException("HTTP 404");
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            try (java.io.InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    /** 所有节点同时请求最新 Release，用最先返回的；返回 {release, 下载节点顺序（最快的在前）}。 */
    private static Object[] fetchLatest() throws Exception {
        String api = "https://api.github.com/repos/" + REPO + "/releases/latest";
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(MIRRORS.length);
        java.util.concurrent.ExecutorCompletionService<Object[]> cs = new java.util.concurrent.ExecutorCompletionService<>(ex);
        for (String b : MIRRORS) {
            cs.submit(() -> {
                String json;
                try {
                    json = httpGet(b + api, 8000);
                } catch (java.io.FileNotFoundException missing) {
                    if (!b.isEmpty()) throw missing;
                    // GitHub also returns 404 for an inaccessible repository.
                    org.json.JSONObject repo = new org.json.JSONObject(httpGet("https://api.github.com/repos/" + REPO, 8000));
                    if (!REPO.equalsIgnoreCase(repo.optString("full_name"))) throw missing;
                    return new Object[]{b, null};
                }
                org.json.JSONObject o = new org.json.JSONObject(json);
                if (!o.has("tag_name")) throw new java.io.IOException("返回内容无效");
                return new Object[]{b, o};
            });
        }
        Throwable last = null;
        try {
            for (int i = 0; i < MIRRORS.length; i++) {
                java.util.concurrent.Future<Object[]> f = cs.poll(12, java.util.concurrent.TimeUnit.SECONDS);
                if (f == null) break;
                try {
                    Object[] r = f.get();
                    java.util.List<String> order = new java.util.ArrayList<>();
                    order.add((String) r[0]);
                    for (String b : MIRRORS) if (!b.equals(r[0])) order.add(b);
                    return new Object[]{r[1], order};
                } catch (java.util.concurrent.ExecutionException e) {
                    last = e.getCause();
                }
            }
        } finally {
            ex.shutdownNow();
        }
        throw new java.io.IOException(last == null ? "连接超时" : String.valueOf(last.getMessage()));
    }

    /** silent：自动检查，失败和已是最新都不提示。 */
    private void checkUpdate(boolean silent) {
        if (checking) return;
        checking = true;
        if (updVer != null) updVer.setText("检查中…");
        new Thread(() -> {
            Object[] r = null;
            String err = null;
            try {
                r = fetchLatest();
            } catch (Throwable t) {
                err = t.getMessage();
                Log.w(TAG, "update check: " + t);
            }
            final Object[] res = r;
            final String e = err;
            runOnUiThread(() -> {
                checking = false;
                if (updVer != null) updVer.setText(curVersion());
                if (isFinishing() || isDestroyed()) return;
                if (res == null) {
                    if (!silent) toast("检查更新失败：" + e);
                } else if (res[0] == null) {
                    if (!silent) toast("暂无已发布的正式版本");
                } else {
                    @SuppressWarnings("unchecked")
                    java.util.List<String> order = (java.util.List<String>) res[1];
                    onRelease((org.json.JSONObject) res[0], order, silent);
                }
            });
        }, "fsx-update").start();
    }

    private void onRelease(org.json.JSONObject rel, java.util.List<String> bases, boolean silent) {
        String tag = rel.optString("tag_name"), cur = curVersion();
        if (cmpVer(tag, cur) <= 0) {
            if (!silent) toast("已是最新版本 " + cur);
            return;
        }
        String apk = null;
        long size = -1;
        org.json.JSONArray as = rel.optJSONArray("assets");
        for (int i = 0; as != null && i < as.length(); i++) {
            org.json.JSONObject a = as.optJSONObject(i);
            if (a != null && a.optString("name").endsWith(".apk")) {
                apk = a.optString("browser_download_url");
                size = a.optLong("size", -1);
                break;
            }
        }
        String notes = rel.optString("body", "").trim();
        if (notes.length() > 1200) notes = notes.substring(0, 1200) + "…";
        String page = rel.optString("html_url", "https://github.com/" + REPO + "/releases/latest");
        DialogBuilder b = new DialogBuilder()
                .setTitle("发现新版本 " + tag)
                .setMessage("当前版本 " + cur + (notes.isEmpty() ? "" : "\n\n" + notes))
                .setNegativeButton("取消", null)
                .setNeutralButton("浏览器打开", (d, w) -> openBrowser(page));
        if (apk != null && !apk.isEmpty()) {
            final String url = apk;
            final long sz = size;
            b.setPositiveButton("下载并安装", (d, w) -> download(url, sz, tag, bases));
        }
        b.show();
    }

    private void download(String url, long size, String tag, java.util.List<String> bases) {
        final boolean[] cancel = {false};
        GlassDialog dlg = new DialogBuilder()
                .setTitle("下载 " + tag)
                .setMessage("连接中…")
                .setCancelable(false)
                .setNegativeButton("取消", (d, w) -> cancel[0] = true)
                .create();
        dlg.show();
        java.io.File f = new java.io.File(getCacheDir(), "update.apk");
        new Thread(() -> {
            String err = "没有可用节点";
            for (String b : bases) {
                if (cancel[0]) break;
                String host = b.isEmpty() ? "github.com" : android.net.Uri.parse(b).getHost();
                try {
                    fetchTo(b + url, f, size, host, dlg, cancel);
                    runOnUiThread(() -> {
                        dlg.dismiss();
                        if (!isFinishing() && !isDestroyed()) install(f);
                    });
                    return;
                } catch (Throwable t) {
                    err = host + "：" + t.getMessage();
                    Log.w(TAG, "update download via " + host + ": " + t);
                }
            }
            final String e = err;
            runOnUiThread(() -> {
                dlg.dismiss();
                if (!cancel[0]) toast("下载失败，" + e);
            });
        }, "fsx-download").start();
    }

    private void fetchTo(String url, java.io.File f, long size, String host, GlassDialog dlg, boolean[] cancel)
            throws java.io.IOException {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("User-Agent", "LiuqiuYu");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            long total = c.getContentLengthLong();
            if (total <= 0) total = size;
            long got = 0, lastUi = 0;
            try (java.io.InputStream in = c.getInputStream(); java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel[0]) throw new java.io.IOException("已取消");
                    out.write(buf, 0, n);
                    got += n;
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - lastUi > 150) {
                        lastUi = now;
                        String msg = "节点 " + host + "\n" + (total > 0 ? (got * 100 / total) + "%" : (got / 1024) + " KB");
                        runOnUiThread(() -> dlg.setMessage(msg));
                    }
                }
            }
        } finally {
            c.disconnect();
        }
        if (size > 0 && f.length() != size) throw new java.io.IOException("文件不完整");
        android.content.pm.PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        if (pi == null || !getPackageName().equals(pi.packageName)) throw new java.io.IOException("安装包无效");
    }

    /** 用系统安装器安装（PackageInstaller 会话，弹出系统确认页）。 */
    private void install(java.io.File f) {
        try {
            android.content.pm.PackageInstaller pi = getPackageManager().getPackageInstaller();
            android.content.pm.PackageInstaller.SessionParams sp = new android.content.pm.PackageInstaller.SessionParams(
                    android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            sp.setAppPackageName(getPackageName());
            sp.setSize(f.length());
            int id = pi.createSession(sp);
            try (android.content.pm.PackageInstaller.Session s = pi.openSession(id)) {
                try (java.io.OutputStream o = s.openWrite("base.apk", 0, f.length());
                     java.io.InputStream in = new java.io.FileInputStream(f)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    s.fsync(o);
                }
                registerInstallRx();
                Intent cb = new Intent(ACTION_INSTALL).setPackage(getPackageName());
                android.app.PendingIntent pin = android.app.PendingIntent.getBroadcast(this, id, cb,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE);
                s.commit(pin.getIntentSender());
            }
        } catch (Throwable t) {
            Log.w(TAG, "update install: " + t);
            toast("安装失败：" + t.getMessage());
        }
    }

    private void registerInstallRx() {
        if (installRx != null) return;
        installRx = new android.content.BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                int st = i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,
                        android.content.pm.PackageInstaller.STATUS_FAILURE);
                if (st == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(confirm);
                    }
                } else if (st == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                    toast("更新完成");
                } else if (st == android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT
                        || st == android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE) {
                    toast("安装失败：签名与当前版本不一致，需先卸载");
                } else if (st != android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED) {
                    toast("安装失败：" + i.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE));
                }
            }
        };
        android.content.IntentFilter flt = new android.content.IntentFilter(ACTION_INSTALL);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(installRx, flt, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(installRx, flt);
    }

    void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private static int indexOf(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equalsIgnoreCase(v)) return i;
        return -1;
    }

    private static int withAlpha(int c, int a) {
        return (c & 0x00FFFFFF) | (a << 24);
    }

    private static int blend(int a, int b, float t) {
        int aa = Color.alpha(a), ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a);
        int ba = Color.alpha(b), br = Color.red(b), bg = Color.green(b), bb = Color.blue(b);
        return Color.argb(Math.round(aa + (ba - aa) * t), Math.round(ar + (br - ar) * t),
                Math.round(ag + (bg - ag) * t), Math.round(ab + (bb - ab) * t));
    }

    /**
     * 配置读写：只走 LSPosed 远程偏好（框架同步给作用域进程，键名去掉 persist.land.）。
     * 可分享的键在对应分组使用参数包时读写参数包（pk_），见 Pack。
     * 未连接 LSPosed 服务时读到默认值、写入失败，页面显示激活指引。
     */
    static final class Prop {
        private static final String PREFIX = "persist.land.";
        private static volatile android.content.SharedPreferences prefs;
        private static volatile io.github.libxposed.service.XposedService service;
        private static volatile Runnable onBound;
        private static boolean listening;

        static synchronized void listen(Runnable cb) {
            onBound = cb;
            if (listening) {
                if (prefs != null && cb != null) cb.run();
                return;
            }
            listening = true;
            io.github.libxposed.service.XposedServiceHelper.registerListener(
                    new io.github.libxposed.service.XposedServiceHelper.OnServiceListener() {
                        @Override
                        public void onServiceBind(io.github.libxposed.service.XposedService s) {
                            service = s;
                            try {
                                prefs = s.getRemotePreferences("config");
                                Log.i(TAG, "remote prefs bound, framework=" + s.getFrameworkName() + " api=" + s.getApiVersion());
                            } catch (Throwable t) {
                                Log.w(TAG, "remote prefs: " + t);
                            }
                            Runnable r = onBound;
                            if (r != null) r.run();
                        }

                        @Override
                        public void onServiceDied(io.github.libxposed.service.XposedService s) {
                            prefs = null;
                            service = null;
                        }
                    });
        }

        static boolean remote() {
            return prefs != null;
        }

        static io.github.libxposed.service.XposedService service() {
            return service;
        }

        /** 该分组是否正在使用参数包。 */
        static boolean using(String sec) {
            return "1".equals(raw(PREFIX + "copy_" + sec, "0").trim());
        }

        /** 写入目标：分组正在使用参数包时写进参数包（pk_），否则写用户自己的设置。 */
        private static String target(String key) {
            String k = rk(key), sec = Pack.section(k);
            return sec != null && using(sec) ? Pack.PK + k : k;
        }

        static boolean setUsing(String sec) {
            return edit(e -> e.putString("copy_" + sec, "1"));
        }

        /** 替换参数包：清掉旧的 pk_*，写入新值，并打开 enable 里各分组的使用开关。 */
        static boolean writePack(java.util.Map<String, String> vals, java.util.List<String> enable) {
            return writePack(vals, enable, false);
        }

        static boolean writePack(java.util.Map<String, String> vals, java.util.List<String> enable, boolean allScenes) {
            return edit(e -> {
                for (String[][] sec : Pack.KEYS) for (String[] kd : sec) e.remove(Pack.PK + kd[0]);
                for (java.util.Map.Entry<String, String> x : vals.entrySet()) {
                    if (Pack.section(x.getKey()) != null && Pack.validValue(x.getValue()))
                        e.putString(Pack.PK + x.getKey(), x.getValue());
                }
                for (String s : enable) e.putString("copy_" + s, "1");
                if (allScenes) Pack.enableSceneSwitches((key, value) -> e.putString(key, value));
            });
        }

        /** 停止使用某分组的参数包；base 不为空时用它覆盖该分组自己的设置（默认参数包）。 */
        static boolean stopUsing(String sec, java.util.Map<String, String> base) {
            return edit(e -> {
                restore(e, sec, base);
                e.putString("copy_" + sec, "0");
            });
        }

        /** 清除参数包：正在使用的分组先按 base 覆盖自己的设置，再关闭开关、删掉参数包。 */
        static boolean clearPack(java.util.Map<String, String> base) {
            return edit(e -> {
                for (String s : Pack.SECTIONS) {
                    if (using(s)) restore(e, s, base);
                    e.putString("copy_" + s, "0");
                }
                for (String[][] sec : Pack.KEYS) for (String[] kd : sec) e.remove(Pack.PK + kd[0]);
                e.remove("pack_from");
            });
        }

        private static void restore(android.content.SharedPreferences.Editor e, String sec,
                                    java.util.Map<String, String> base) {
            if (base == null) return;
            for (int i = 0; i < Pack.SECTIONS.length; i++) {
                if (!Pack.SECTIONS[i].equals(sec)) continue;
                for (String[] kd : Pack.KEYS[i]) {
                    String v = base.get(kd[0]);
                    if (Pack.validValue(v)) e.putString(kd[0], v);
                }
            }
        }

        /** 一次提交多项修改。同步提交，页面随后重建能读到新值；不支持 commit 时退回 apply。 */
        private static boolean edit(java.util.function.Consumer<android.content.SharedPreferences.Editor> fn) {
            android.content.SharedPreferences p = prefs;
            if (p == null) return false;
            try {
                android.content.SharedPreferences.Editor e = p.edit();
                fn.accept(e);
                try {
                    return e.commit();
                } catch (UnsupportedOperationException u) {
                    e.apply();
                    return true;
                }
            } catch (Throwable t) {
                Log.w(TAG, "prefs edit: " + t);
                return false;
            }
        }

        private static String rk(String key) {
            return key.startsWith(PREFIX) ? key.substring(PREFIX.length()) : key;
        }

        /** 当前生效的值：分组正在使用参数包且包里有这个键时取参数包的值（与作用域进程 Conf.get 一致）。 */
        static String get(String key, String def) {
            String k = rk(key), sec = Pack.section(k);
            if (sec != null && using(sec)) {
                String v = raw(PREFIX + Pack.PK + k, "");
                if (!v.isEmpty()) return v;
            }
            return raw(key, def);
        }

        static String raw(String key, String def) {
            android.content.SharedPreferences p = prefs;
            if (p != null) {
                try {
                    String v = p.getString(rk(key), null);
                    if (v != null && !v.isEmpty()) return v;
                } catch (Throwable ignored) {
                }
            }
            return def;
        }

        static boolean set(String key, String value) {
            if (!key.matches("persist\\.land\\.[a-z_]+") || !value.matches("[A-Za-z0-9._-]{1,32}")) return false;
            android.content.SharedPreferences p = prefs;
            if (p != null) {
                try {
                    p.edit().putString(target(key), value).apply(); // 使用参数包时修改保存进参数包
                    return true;
                } catch (Throwable t) {
                    Log.w(TAG, "prefs write: " + t);
                }
            }
            return false;
        }
    }
}