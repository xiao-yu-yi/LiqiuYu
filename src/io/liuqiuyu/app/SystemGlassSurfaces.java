package io.liuqiuyu.app;

import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class SystemGlassSurfaces {
    private static final String PLUGIN = "com.vivo.systemuiplugin.systemui.";
    private static final String TAG = "LiuqiuYu";

    static void installControlCenter(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        if (!enabled("sysglass_control_layout")) return;
        String base = PLUGIN + "vivoqscenter.mvvm.view.";
        Class<?> adapter = loader.loadClass(base + "VivoQSContainerAdapter");
        Class<?> itemClass = loader.loadClass(base + "LayoutItem");
        Field spec = field(itemClass, "spec");
        Method update = adapter.getDeclaredMethod("updateDisplayItems", List.class);
        module.hook(update).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            if (!(chain.getArg(0) instanceof List<?> items) || items.size() < 2) return chain.proceed();
            ArrayList<RankedItem> ordered = new ArrayList<>(items.size());
            for (Object item : items) {
                if (!itemClass.isInstance(item)) return chain.proceed();
                ordered.add(new RankedItem(item, tileRank((String) spec.get(item))));
            }
            ordered.sort(Comparator.comparingInt(RankedItem::rank));
            ArrayList<Object> result = new ArrayList<>(items.size());
            for (RankedItem item : ordered) result.add(item.tile());
            return result.equals(items) ? chain.proceed() : chain.proceed(new Object[]{result});
        });
        Log.i(TAG, "custom control center order installed");
    }

    private record RankedItem(Object tile, int rank) {}

    static int tileRank(String spec) {
        if (spec == null) return 2;
        return switch (spec) {
            case "connectivity", "wifi", "internet", "bt", "bluetooth" -> 0;
            case "brightness", "brightness_volume", "brightness_group_merged", "volume", "media_volume" -> 1;
            default -> 2;
        };
    }
private static final Paint VOLUME_CONTENT_FILTER = new Paint();
    static {
        ColorMatrix matrix = new ColorMatrix(new float[]{
                1, 0, 0, 0, 0,
                0, 1, 0, 0, 0,
                0, 0, 1, 0, 0,
                -0.55f, -0.55f, -0.55f, 0, 420.75f
        });
        VOLUME_CONTENT_FILTER.setColorFilter(new ColorMatrixColorFilter(matrix));
    }


    private static final ThreadLocal<Boolean> APPLYING_PANEL = new ThreadLocal<>();

    static boolean applyingPanel() {
        return Boolean.TRUE.equals(APPLYING_PANEL.get());
    }

    static boolean applyOwnedMaterial(Method force, View view) throws ReflectiveOperationException {
        APPLYING_PANEL.set(true);
        try { return Boolean.TRUE.equals(force.invoke(view, volumeStyle(view), 2)); }
        finally { APPLYING_PANEL.remove(); }
    }

    // Cache configuration outside onDraw; pref changes still refresh visible controls.
    private static volatile boolean volumeEnabled;
    private static volatile DesktopLens volumeLens;
    private static volatile float volumeFill;
    private static boolean volumeListening;

    static synchronized void watchVolumeSettings() {
        if (volumeListening) return;
        Conf.subscribe(key -> { if (key != null && key.startsWith("sysglass")) readVolumeSettings(); });
        readVolumeSettings();
        volumeListening = true;
    }

    private static void readVolumeSettings() {
        volumeEnabled = enabled("sysglass_volume_fallback");
        volumeLens = volumeEnabled && "1".equals(Conf.get("sysglass_liquid_edge", "0"))
                ? DesktopLens.readPanel() : null;
        volumeFill = SystemGlass.num("sysglass_control_fill", .25f, 1f);
    }

    private static int tintColor(int color, float opacity) {
        return (color & 0x00ffffff) | (Math.round(Color.alpha(color) * opacity) << 24);
    }

    static void installVolumePanel(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        String volume = PLUGIN + "volume.VivoVolumeDialogImpl$";
        Class<?> dialog = loader.loadClass(volume + "ExpandableDialog");
        Field dialogView = field(loader.loadClass(volume + "BaseDialog"), "mDialogView");
        Method blurView = dialog.getDeclaredMethod("getBlurView");
        blurView.setAccessible(true);
        Method force = View.class.getMethod("setMaterialForce", int.class, int.class);
        Method clear = View.class.getMethod("clearMaterial");
        Class<?> delegator = loader.loadClass("com.vivo.blur.VivoMaterialBlurDelegator");
        Method setRadius = delegator.getDeclaredMethod("setMaterialCornerSingleRadius", View.class, int.class);
        setRadius.setAccessible(true);
        WeakHashMap<View, PanelBackground> backgrounds = new WeakHashMap<>();
        WeakHashMap<Object, Boolean> dialogs = new WeakHashMap<>();
        Method update = dialog.getDeclaredMethod("changeVolumeBackground");
        update.setAccessible(true);
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key != null && key.startsWith("sysglass")) main.post(() -> {
                for (Object owner : new ArrayList<>(dialogs.keySet())) try {
                    View view = (View) dialogView.get(owner);
                    if (view != null && view.isAttachedToWindow()) update.invoke(owner);
                } catch (ReflectiveOperationException e) { Log.w(TAG, "volume panel refresh", e); }
            });
        });
        for (String name : List.of("changeVolumeBackground", "doExpand")) {
            boolean refresh = name.equals("changeVolumeBackground");
            module.hook(dialog.getDeclaredMethod(name)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object instance = chain.getThisObject();
                dialogs.put(instance, true);
                boolean active = volumeEnabled;
                View panel = (View) dialogView.get(instance);
                View blur = (View) blurView.invoke(instance);
                if (refresh || !active) {
                    restorePanel(panel, backgrounds, clear);
                    if (blur != panel) restorePanel(blur, backgrounds, clear);
                }
                Object result = chain.proceed();
                if (!active) return result;
                panel = (View) dialogView.get(instance);
                blur = (View) blurView.invoke(instance);
                View surface = solidPanel(panel) ? panel : blur != null && blur.getBackground() instanceof ColorDrawable color
                        && Color.alpha(color.getColor()) > 0 && !backgrounds.containsKey(blur) ? blur : null;
                if (surface == null) return result;
                ColorDrawable original = (ColorDrawable) surface.getBackground();
                boolean night = (surface.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                        == Configuration.UI_MODE_NIGHT_YES;
                APPLYING_PANEL.set(true);
                try {
                    if (Boolean.TRUE.equals(force.invoke(surface, night ? 411 : 409, 2))) {
                        Outline outline = new Outline();
                        if (surface.getOutlineProvider() != null) surface.getOutlineProvider().getOutline(surface, outline);
                        float radius = outline.getRadius();
                        if (radius <= 0f) radius = 32f * surface.getResources().getDisplayMetrics().density;
                        setRadius.invoke(null, surface, Math.round(radius));
                        ColorDrawable tint = new ColorDrawable(tintColor(original.getColor(), volumeFill * .64f));
                        surface.setBackground(tint);
                        backgrounds.put(surface, new PanelBackground(original, tint));
                        Log.i(TAG, "expanded volume glass applied");
                    }
                } catch (ReflectiveOperationException e) {
                    clear.invoke(surface);
                    Log.w(TAG, "expanded volume glass material update failed", e);
                } finally {
                    APPLYING_PANEL.remove();
                }
                return result;
            });
        }
    }

    static void installVolumeControls(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> progress = loader.loadClass(PLUGIN + "volume.VivoVolumeSeekbarProgress");
        Field current = field(progress, "mCurrentProgress"), max = field(progress, "mMaxProgress");
        Field paintField = field(progress, "mProgressPaint");
        Method force = View.class.getMethod("setMaterialForce", int.class, int.class);
        Method clear = View.class.getMethod("clearMaterial");
        Method region = View.class.getMethod("setMaterialRegion", android.graphics.RectF.class, float.class);
        Method refraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        Method resetProgress = progress.getDeclaredMethod("resetView");
        resetProgress.setAccessible(true);
        WeakHashMap<View, android.graphics.RectF> bounds = new WeakHashMap<>();
        // resetView replaces or clears the OEM material on row rebind, including on volume-key updates.
        module.hook(resetProgress).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View v = (View) chain.getThisObject();
            boolean owned = bounds.put(v, null) != null;
            if (owned) clear.invoke(v);
            Object result = chain.proceed();
            if (owned) v.invalidate();
            return result;
        });
        module.hook(progress.getDeclaredMethod("onDraw", Canvas.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View v = (View) chain.getThisObject();
            int level = current.getInt(v), maximum = max.getInt(v);
            int w = v.getWidth(), h = v.getHeight();
            DesktopLens lens = volumeLens;
            android.graphics.RectF rect = bounds.get(v);
            if (rect == null && !bounds.containsKey(v)) bounds.put(v, null);
            if (!volumeEnabled || maximum <= 0 || level <= 0 || w <= 0 || h <= 0) {
                if (rect != null) resetProgress.invoke(v);
                return chain.proceed();
            }
            float top = h * (1f - Math.min(1f, (float) level / maximum));
            int filled = Math.max(1, Math.round(h - top));
            try {
                if (rect == null || lens != null && Math.min(w, filled) != Math.round(Math.min(rect.width(), rect.height()))) {
                    boolean applied = lens != null ? lens.apply(v, force, refraction, w, filled) : applyOwnedMaterial(force, v);
                    if (!applied) {
                        if (rect != null) resetProgress.invoke(v);
                        return chain.proceed();
                    }
                    if (rect == null) bounds.put(v, rect = new android.graphics.RectF());
                }
                if (rect.top != top || rect.right != w || rect.bottom != h) {
                    rect.set(0, top, w, h);
                    region.invoke(v, rect, Math.min(w, rect.height()) / 2f);
                }
            } catch (ReflectiveOperationException e) {
                bounds.put(v, null);
                clear.invoke(v);
                resetProgress.invoke(v);
                Log.w(TAG, "volume progress material", e);
                return chain.proceed();
            }
            // The progress view paints only the solid rectangle; glyphs and input live on separate views.
            if (lens != null && volumeFill == 0f) return null;
            Paint paint = (Paint) paintField.get(v);
            int alpha = paint.getAlpha();
            paint.setAlpha(Math.round(alpha * volumeFill * (lens == null ? 1f : .18f)));
            try {
                float radius = Math.min(rect.width(), rect.height()) / 2f;
                ((Canvas) chain.getArg(0)).drawRoundRect(rect, radius, radius, paint);
                return null;
            } finally { paint.setAlpha(alpha); }
        });
        Class<?> frame = loader.loadClass(PLUGIN + "volume.VivoVolumeScaleFrameForNew");
        Field plate = field(frame, "mBottomRingIconBg");
        Method reset = frame.getDeclaredMethod("resetView");
        reset.setAccessible(true);
        WeakHashMap<View, PanelBackground> ringColors = new WeakHashMap<>();
        WeakHashMap<View, Boolean> frames = new WeakHashMap<>();
        module.hook(reset).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View owner = (View) chain.getThisObject();
            View old = (View) plate.get(owner);
            boolean oldApplied = Boolean.TRUE.equals(frames.get(owner));
            Object result = chain.proceed();
            View bg = (View) plate.get(owner);
            if (old != null && old != bg && oldApplied) {
                PanelBackground previous = ringColors.remove(old);
                if (previous != null && old.getBackground() == previous.tint()) old.setBackground(previous.original());
                clear.invoke(old);
            }
            if (bg == null || !volumeEnabled || !bg.isAttachedToWindow() || bg.getWidth() <= 0 || bg.getHeight() <= 0) {
                if (bg != null && old == bg && oldApplied) {
                    PanelBackground previous = ringColors.remove(bg);
                    if (previous != null && bg.getBackground() == previous.tint()) bg.setBackground(previous.original());
                    clear.invoke(bg);
                }
                frames.put(owner, false);
                return result;
            }
            try {
                PanelBackground saved = ringColors.get(bg);
                if (!applyOwnedMaterial(force, bg)) {
                    frames.put(owner, false);
                    return result;
                }
                region.invoke(bg, new android.graphics.RectF(0, 0, bg.getWidth(), bg.getHeight()), Math.min(bg.getWidth(), bg.getHeight()) / 2f);
                if (bg.getBackground() instanceof ColorDrawable currentBg && (saved == null || currentBg != saved.tint())) {
                    ColorDrawable tint = new ColorDrawable(tintColor(currentBg.getColor(), volumeFill * .88f));
                    bg.setBackground(tint);
                    ringColors.put(bg, new PanelBackground(currentBg, tint));
                }
                frames.put(owner, true);
            } catch (ReflectiveOperationException e) {
                frames.put(owner, false);
                Log.w(TAG, "ringer material", e);
            }
            return result;
        });
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key != null && key.startsWith("sysglass")) main.post(() -> {
                for (View v : new ArrayList<>(bounds.keySet())) {
                    if (v.isAttachedToWindow() && bounds.get(v) != null) try { resetProgress.invoke(v); }
                    catch (ReflectiveOperationException e) { Log.w(TAG, "progress refresh", e); }
                    v.invalidate();
                }
                for (View owner : new ArrayList<>(frames.keySet())) try { reset.invoke(owner); }
                catch (ReflectiveOperationException e) { Log.w(TAG, "ringer refresh", e); }
            });
        });
    }

    static int volumeStyle(View view) {
        return (view.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES ? 411 : 409;
    }

    private record PanelBackground(ColorDrawable original, ColorDrawable tint) {}

    private static boolean solidPanel(View view) {
        return view != null && view.getBackground() instanceof ColorDrawable background
                && Color.alpha(background.getColor()) >= 230;
    }

    private static void restorePanel(View view, WeakHashMap<View, PanelBackground> backgrounds, Method clear)
            throws ReflectiveOperationException {
        if (view == null) return;
        PanelBackground background = backgrounds.remove(view);
        if (background == null || !(view.getBackground() instanceof ColorDrawable current)
                || current != background.tint()) return;
        view.setBackground(background.original());
        clear.invoke(view);
    }

    static void installVolume(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> background = loader.loadClass(PLUGIN + "volume.VivoVolumeSeekbarBackground");
        Field controller = field(background, "mVolumeDialogController");
        Method nativeBlur = controller.getType().getDeclaredMethod("isEnableForGlassOrBlurForRow");
        nativeBlur.setAccessible(true);
        Method force = View.class.getMethod("setMaterialForce", int.class, int.class);
        Method clear = View.class.getMethod("clearMaterial");
        Method setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        Method radius = background.getDeclaredMethod("setMaterialCornerRadius");
        radius.setAccessible(true);
        WeakHashMap<View, VolumeState> states = new WeakHashMap<>();
        Method draw = background.getDeclaredMethod("onDraw", Canvas.class);
        module.hook(draw).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View view = (View) chain.getThisObject();
            Object current = controller.get(view);
            if (!view.isAttachedToWindow() || current == null) return chain.proceed();
            boolean useGlass = volumeEnabled;
            VolumeState state = states.get(view);
            if (state == null) {
                state = new VolumeState();
                states.put(view, state);
            }
            if (state.requested != useGlass) {
                state.requested = useGlass;
                VolumeState pending = state;
                view.post(() -> {
                    if (states.get(view) != pending || pending.requested != useGlass || !view.isAttachedToWindow()) return;
                    try {
                        Object activeController = controller.get(view);
                        boolean nativeActive = activeController != null && Boolean.TRUE.equals(nativeBlur.invoke(activeController));
                        if (useGlass) {
                            DesktopLens lens = volumeLens;
                            pending.applied = lens != null
                                    ? lens.apply(view, force, setRefraction, view.getWidth(), view.getHeight())
                                    : applyOwnedMaterial(force, view);
                            if (pending.applied) radius.invoke(view);
                        } else if (pending.applied) {
                            if (!nativeActive) clear.invoke(view);
                            pending.applied = false;
                        }
                        view.invalidate();
                    } catch (ReflectiveOperationException e) {
                        Log.w(TAG, "volume glass material update failed", e);
                    }
                });
            }
            if (!useGlass || !state.applied) return chain.proceed();
            // onDraw only paints the solid track over the native material.
            return null;
        });
        Method reset = background.getDeclaredMethod("resetView");
        reset.setAccessible(true);
        module.hook(reset).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View view = (View) chain.getThisObject();
            Object result = chain.proceed();
            VolumeState state = states.computeIfAbsent(view, ignored -> new VolumeState());
            boolean useGlass = volumeEnabled;
            state.requested = useGlass;
            if (!useGlass) {
                state.applied = false;
                return result;
            }
            if (!view.isAttachedToWindow() || view.getWidth() <= 0 || view.getHeight() <= 0) {
                state.requested = false;
                state.applied = false;
                return result;
            }
            try {
                Object activeController = controller.get(view);
                boolean nativeActive = activeController != null && Boolean.TRUE.equals(nativeBlur.invoke(activeController));
                DesktopLens lens = volumeLens;
                state.applied = lens != null
                        ? lens.apply(view, force, setRefraction, view.getWidth(), view.getHeight())
                        : applyOwnedMaterial(force, view);
                if (state.applied) radius.invoke(view);
                else if (!nativeActive) clear.invoke(view);
                if (!state.applied) state.requested = false;
                view.invalidate();
            } catch (ReflectiveOperationException e) {
                state.requested = false;
                state.applied = false;
                Log.w(TAG, "volume track material restore failed", e);
            }
            return result;
        });
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key == null || !key.startsWith("sysglass")) return;
            main.post(() -> {
                for (View view : new ArrayList<>(states.keySet())) try {
                    if (view.isAttachedToWindow()) reset.invoke(view);
                    view.invalidate();
                } catch (ReflectiveOperationException e) { Log.w(TAG, "volume track refresh", e); }
            });
        });
        Log.i(TAG, "volume slider glass fallback installed");
    }

    private static boolean isVolumeGlassTarget(View view) {
        if (!view.isAttachedToWindow() || view.getWidth() <= 0 || view.getHeight() <= 0) return false;
        View root = view.getRootView();
        if (!(root.getLayoutParams() instanceof WindowManager.LayoutParams lp)
                || lp.type != 2020) return false;
        float density = view.getResources().getDisplayMetrics().density;
        float w = view.getWidth(), h = view.getHeight();
        boolean slider = h > w * 1.45f && h > 48f * density;
        boolean button = Math.abs(w - h) < Math.max(w, h) * 0.32f && Math.min(w, h) > 32f * density;
        return slider || button;
    }

    private static final class VolumeState {
        boolean requested;
        boolean applied;
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static boolean enabled(String key) {
        return "1".equals(Conf.get("persist.land." + key, "0"))
                && "1".equals(Conf.get("persist.land.sysglass", "1"));
    }
}