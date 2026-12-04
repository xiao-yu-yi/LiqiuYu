package io.liuqiuyu.app;

import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetProviderInfo;
import android.content.res.Configuration;
import android.graphics.Outline;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class WidgetGlass {
    static final String LAUNCHER = "com.bbk.launcher2";
    private record Applied(WeakReference<View> plate, Drawable drawable, int alpha, WeakReference<View> cover, float coverAlpha, int style, int w, int h, DesktopLens optics, float tint) {}
    private final WeakHashMap<ViewGroup, Applied> hosts = new WeakHashMap<>();
    private static final String MONTH = "com.vivo.widget.calendar.newmonthwidget.MonthWidgetLayout";
    private final java.util.Set<Class<?>> calendarClasses = new java.util.HashSet<>();
    private XposedModule module;
    private Method force, region, clear, launcherInfo, setBlur, setRefraction;
    private DesktopLens optics;
    private boolean enabled, liquid;

    private void readOptions() {
        liquid = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
        enabled = "1".equals(Conf.get("widget_glass", "0"));
        optics = DesktopLens.read();
    }

    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        this.module = module;
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        clear = View.class.getMethod("clearMaterial");
        setBlur = View.class.getMethod("setMaterialBlurRadius", float.class);
        setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        readOptions();
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if ("widget_glass".equals(key) || key.startsWith("sysglass")) main.post(() -> {
                boolean wasEnabled = enabled, wasLiquid = liquid;
                DesktopLens previous = optics;
                readOptions();
                if (liquid == wasLiquid && enabled == wasEnabled && (!enabled || previous.equals(optics))) return;
                for (ViewGroup host : new ArrayList<>(hosts.keySet())) refresh(host);
            });
        });
        Class<?> outer = loader.loadClass("com.bbk.launcher2.widget.LauncherAppWidgetHostView");
        launcherInfo = outer.getDeclaredMethod("getAppWidgetInfo");
        launcherInfo.setAccessible(true);
        Method layout = AppWidgetHostView.class.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class);
        module.hook(layout).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            onHostLayout((AppWidgetHostView) chain.getThisObject());
            return result;
        });
        module.hook(outer.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    ViewGroup host = (ViewGroup) chain.getThisObject();
                    for (int i = 0; i < host.getChildCount(); i++) {
                        View child = host.getChildAt(i);
                        if (child instanceof ViewGroup group && !(child instanceof AppWidgetHostView)
                                && child.getClass().getName().equals("com.bbk.launcher2.widget.LauncherAppWidgetView")) onHostLayout(group);
                    }
                    return result;
                });
    }

    private void watchMonth(Class<?> type) {
        if (!calendarClasses.add(type)) return;
        for (String name : new String[]{"updateViewColorByLauncher", "updateViewColorByDefault"}) {
            try {
                module.hook(type.getDeclaredMethod(name, int.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    View month = (View) chain.getThisObject();
                    if (enabled && month.getParent() instanceof ViewGroup host && hosts.containsKey(host)) refresh(host, true);
                    return result;
                });
            } catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", name, e); }
        }
        try {
            Class<?> blur = Class.forName("com.originui.core.utils.VBlurUtils", false, type.getClassLoader());
            module.hook(blur.getDeclaredMethod("clearMaterial", View.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object view = chain.getArg(0);
                if (enabled && view instanceof View month && month.getClass() == type && month.getParent() instanceof ViewGroup host) {
                    Applied applied = hosts.get(host);
                    if (applied != null && applied.plate.get() == month) return null;
                }
                return chain.proceed();
            });
        } catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "month material cleanup unavailable", e); }
    }

    private void onHostLayout(ViewGroup host) {
        if (enabled) refresh(host);
        else if (!hosts.containsKey(host)) hosts.put(host, null);
    }

    private View plate(ViewGroup host) throws ReflectiveOperationException {
        if (host.getChildCount() != 1) return null;
        AppWidgetProviderInfo info = null;
        if (host instanceof AppWidgetHostView widget) info = widget.getAppWidgetInfo();
        if (info == null && launcherInfo.getDeclaringClass().isInstance(host.getParent()))
            info = (AppWidgetProviderInfo) launcherInfo.invoke(host.getParent());
        View root = host.getChildAt(0);
        if (MONTH.equals(root.getClass().getName())) {
            watchMonth(root.getClass());
            return root;
        }
        if (info == null || info.provider == null) return null;
        String provider = info.provider.getPackageName();
        if (provider.equals("com.vivo.devicepower")) {
            if (!(typed(root, POWER_LAYOUT) instanceof ViewGroup power)) return null;
            View cover = power.getChildAt(0);
            if (!(cover instanceof ImageView) || cover.getId() == View.NO_ID) return null;
            try {
                return "background".equals(cover.getResources().getResourceEntryName(cover.getId())) ? cover : null;
            } catch (android.content.res.Resources.NotFoundException ignored) { return null; }
        }
        if (provider.equals("com.vivo.musicwidgetmix")) return typed(root, MUSIC_BACK);
        if (provider.equals("com.vivo.timerwidget") && info.provider.getClassName().endsWith(".alarmwidget.TimerWidgetProvider")) {
            View alarm = typed(root, ALARM);
            return alarm != null && alarm.getBackground() instanceof GradientDrawable ? alarm : null;
        }
        if (provider.equals("com.vivo.widget.gallery")
                || provider.startsWith("com.vivo.desktopstickers")) return null;
        // RemoteViews can replace its photo, gauge or text in place at any time.
        // Only accept a plain, explicitly identified background layer.
        View bg = root.findViewById(android.R.id.background);
        if (bg == null || bg instanceof android.widget.ImageView || bg instanceof android.widget.TextView
                || bg.getWidth() < root.getWidth() * .8f || bg.getHeight() < root.getHeight() * .8f) return null;
        return bg.getBackground() instanceof ColorDrawable || bg.getBackground() instanceof GradientDrawable ? bg : null;
    }

    private static final String MUSIC_BACK = "com.vivo.musicwidgetmix.view.doubleview.MusicDoublePanBackgroundView";
    private static final String POWER_LAYOUT = "com.vivo.devicepower.ui.DevicePowerWidgetLayout";
    private static final String ALARM = "com.vivo.timerwidget.alarmwidget.WidgetViewFlipper";

    private static View typed(View root, String name) {
        if (name.equals(root.getClass().getName())) return root;
        if (root instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = typed(group.getChildAt(i), name);
                if (match != null) return match;
            }
        }
        return null;
    }

    // These two layouts put their artwork and controls in siblings above a full-size background.
    private static boolean isCover(View v) {
        return MUSIC_BACK.equals(v.getClass().getName()) || v instanceof ImageView && v.getParent() instanceof View parent
                && POWER_LAYOUT.equals(parent.getClass().getName());
    }

    private void refresh(ViewGroup host) { refresh(host, false); }

    private void refresh(ViewGroup host, boolean rebound) {
        if (host == null) return;
        Applied old = hosts.get(host);
        View target;
        try { target = enabled ? plate(host) : null; }
        catch (ReflectiveOperationException e) { target = null; }
        if (target == null && old == null) {
            if (!hosts.containsKey(host)) hosts.put(host, null);
            return;
        }
        View cover = target != null && isCover(target) ? target : null;
        if (cover != null) {
            target = cover.getParent() instanceof View parent && parent.getWidth() == cover.getWidth()
                    && parent.getHeight() == cover.getHeight() ? parent : null;
        }
        int style = (host.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ? 411 : 409;
        float tintRatio = optics.backdropTint();
        if (!rebound && old != null && target != null && old.plate.get() == target && old.cover.get() == cover
                && (cover != null || old.drawable == target.getBackground())
                && old.tint == tintRatio && old.style == style && old.optics.equals(optics) && old.w == target.getWidth() && old.h == target.getHeight()) {
            if (old.drawable != null && MONTH.equals(target.getClass().getName())) {
                int tint = Math.round(old.alpha * old.tint);
                if (old.drawable.getAlpha() != tint) old.drawable.setAlpha(tint);
            }
            return;
        }
        hosts.put(host, null);
        try {
            if (old != null) {
                View previous = old.plate.get();
                View previousCover = old.cover.get();
                if (previousCover != null && previousCover.getAlpha() == old.coverAlpha * old.tint)
                    previousCover.setAlpha(old.coverAlpha);
                if (old.drawable != null && previous != null && previous.getBackground() == old.drawable
                        && old.drawable.getAlpha() == Math.round(old.alpha * old.tint)) old.drawable.setAlpha(old.alpha);
                if (previous != null) clear.invoke(previous);
            }
            if (target == null || target.getWidth() <= 0 || target.getHeight() <= 0) return;
            Drawable bg = cover == null ? target.getBackground() : null;
            if (bg != null) bg = bg.mutate();
            Outline outline = new Outline();
            if (bg != null) bg.getOutline(outline);
            else if (target.getOutlineProvider() != null) target.getOutlineProvider().getOutline(target, outline);
            float r = outline.getRadius();
            if (r <= 0 && !liquid && cover != null && MUSIC_BACK.equals(cover.getClass().getName())) r = target.getHeight() / 2f;
            if (r <= 0) r = host.getResources().getDimension(android.R.dimen.system_app_widget_background_radius);
            r = optics.cardRadius(target.getWidth(), target.getHeight(), r);
            try {
                if (!optics.apply(target, force, setRefraction, target.getWidth(), target.getHeight(), r)) {
                    clear.invoke(target); return;
                }
                region.invoke(target, new RectF(0, 0, target.getWidth(), target.getHeight()), r);
            } catch (ReflectiveOperationException e) { clear.invoke(target); throw e; }
            int alpha = bg != null ? bg.getAlpha() : 0;
            float coverAlpha = cover != null ? cover.getAlpha() : 0;
            hosts.put(host, new Applied(new WeakReference<>(target), bg, alpha, new WeakReference<>(cover), coverAlpha, style, target.getWidth(), target.getHeight(), optics, tintRatio));
            if (cover != null) cover.setAlpha(coverAlpha * tintRatio);
            else if (bg != null) bg.setAlpha(Math.round(alpha * tintRatio));
        } catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "widget glass", e); }
    }
}