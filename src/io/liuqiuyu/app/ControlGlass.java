package io.liuqiuyu.app;

import android.content.Context;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/** Volume material on individual QS plates, below their icons and state indicators. */
final class ControlGlass {
    private static final String QS = "com.vivo.systemuiplugin.systemui.qs.";
    private static final String OS7 = QS + "tileimpl.os7.";
    private static final String CENTER = "com.vivo.systemuiplugin.systemui.vivoqscenter.";
    private static final String PANEL_TILE = "com.vivo.systemuiplugin.android.systemui.qs.paneltile.";
    private final IdentityHashMap<View, Plate> plates = new IdentityHashMap<>();
    private Method force, region, clear, insert, remove;
    private float fillRatio;
    private boolean enabled, clearPlates;

    static final class Surface extends View {
        Surface(Context ctx) { super(ctx); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
    }

    void install(XposedModule module) throws ReflectiveOperationException {
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        clear = View.class.getMethod("clearMaterial");
        insert = ViewGroup.class.getMethod("addTransientView", View.class, int.class);
        remove = ViewGroup.class.getMethod("removeTransientView", View.class);
        enabled = isEnabled();
        clearPlates = SystemGlass.num("sysglass_alpha", .92f, 1f) == 0f;
        fillRatio = SystemGlass.num("sysglass_control_fill", .25f, 1f);
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key != null && key.startsWith("sysglass")) main.post(() -> {
                boolean next = isEnabled();
                float ratio = SystemGlass.num("sysglass_control_fill", .25f, 1f);
                boolean transparent = SystemGlass.num("sysglass_alpha", .92f, 1f) == 0f;
                if (ratio != fillRatio || transparent != clearPlates) {
                    clearPlates = transparent;
                    fillRatio = ratio;
                    for (Plate plate : plates.values()) plate.host.invalidate();
                }
                if (enabled == next) return;
                enabled = next;
                for (Plate plate : new ArrayList<>(plates.values())) plate.listen(next);
            });
        });
        module.hook(View.class.getDeclaredMethod("onAttachedToWindow")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            View owner = (View) chain.getThisObject();
            String n = owner.getClass().getName();
            if ((n.startsWith(QS) || n.startsWith(PANEL_TILE)) && (n.contains("Tile") || n.endsWith("SeekBar")))
                owner.post(() -> discover(owner));
            return result;
        });
    }

    private static boolean isEnabled() { return "1".equals(Conf.get("sysglass", "1")); }

    private void discover(View owner) {
        if (!owner.isAttachedToWindow()) return;
        boolean inPanel = false;
        for (View v = owner; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            String n = v.getClass().getName();
            // OriginOS draws the composite card on its own effect background.
            if (usesNativeCardBackground(n)) return;
            if (n.equals(CENTER + "mvvm.VivoSuperQSContainer") || n.equals(CENTER + "QSCenterWindowView") || n.equals(QS + "VivoQSContainerImpl")) {
                inPanel = true;
                break;
            }
        }
        if (!inPanel) return;
        String name = owner.getClass().getName();
        if (name.equals(QS + "tileimpl.os7.VivoSuperQSTileCustomViewImpl")) return;
        View host = null, progress = null;
        if (name.equals(QS + "ui.VivoQsBrightnessSeekBar") || name.equals(QS + "ui.VivoQsSeekBar") || name.equals(QS + "volume.VivoQsVolumeSeekBar")) {
            host = owner;
            progress = getter(owner, "getProgressView");
        } else if (name.equals(QS + "library.ui.view.TileView") || name.equals(QS + "library.ui.view.TileTextView")) {
            host = owner;
        } else {
            for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
                String getter = switch (c.getName()) {
                    case QS + "tileimpl.os7.VivoBaseQSTileViewImpl" -> "getEffectBackground";
                    case QS + "tileimpl.VivoQSTileBaseViewImpl" -> "getBg";
                    case PANEL_TILE + "VivoPanelTileViewImpl" -> "getMBg";
                    default -> null;
                };
                if (getter != null) { host = getter(owner, getter); break; }
            }
            if (host == null) return;
            View v = host;
            while (v != owner && v.getParent() instanceof View parent) v = parent;
            if (v != owner) return;
        }
        if (!host.isAttachedToWindow() || plates.containsKey(host)) return;
        Plate plate = new Plate(host, progress == host ? null : progress);
        plates.put(host, plate);
        host.addOnAttachStateChangeListener(plate);
        if (enabled) plate.listen(true);
    }

    private static boolean usesNativeCardBackground(String className) {
        return switch (className) {
            case OS7 + "VivoSuperQSConnectGroupTileViewImpl",
                 OS7 + "VivoSuperQSVolumeGroupTileViewImpl",
                 OS7 + "VivoSuperQSFocusModeViewImpl" -> true;
            default -> false;
        };
    }

    private static View getter(View v, String name) {
        try { return v.getClass().getMethod(name).invoke(v) instanceof View target ? target : null; }
        catch (ReflectiveOperationException ignored) { return null; }
    }

    private final class Plate implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final View host, progress;
        final Surface lens;
        final RectF rect = new RectF();
        final Matrix transform = new Matrix();
        final Outline outline = new Outline();
        ViewGroup parent;
        Drawable fill;
        int alpha, style;
        GradientDrawable rim;
        float radius, progressAlpha, lastRatio = -1;
        Plate(View host, View progress) {
            this.host = host; this.progress = progress; lens = new Surface(host.getContext());
        }
        void listen(boolean active) {
            ViewTreeObserver observer = host.getViewTreeObserver();
            if (active) { observer.addOnPreDrawListener(this); host.invalidate(); }
            else { if (observer.isAlive()) observer.removeOnPreDrawListener(this); reset(); }
        }
        @Override public boolean onPreDraw() {
            int w = host.getWidth(), h = host.getHeight();
            if (w <= 0 || h <= 0) return true;
            try {
                if (parent == null) {
                    ViewGroup dest = host instanceof ViewGroup group ? group : (ViewGroup)host.getParent();
                    if (dest == null) return true;
                    insert.invoke(dest, lens, dest == host ? 0 : dest.indexOfChild(host));
                    parent = dest;
                }
                int x = parent == host ? 0 : host.getLeft(), y = parent == host ? 0 : host.getTop();
                if (lens.getLeft() != x || lens.getTop() != y || lens.getWidth() != w || lens.getHeight() != h)
                    lens.layout(x, y, x + w, y + h);
                if (parent != host) {
                    if (!transform.equals(host.getMatrix())) {
                        transform.set(host.getMatrix()); lens.setAnimationMatrix(transform.isIdentity() ? null : transform);
                    }
                    lens.setAlpha(host.getAlpha()); lens.setVisibility(host.getVisibility());
                }
                int next = clearPlates ? -1 : SystemGlassSurfaces.volumeStyle(host);
                boolean changed = next != style;
                if (changed && clearPlates) {
                    if (style > 0) clear.invoke(lens);
                    rim = new GradientDrawable();
                    rim.setColor(0);
                    rim.setStroke(Math.max(1, Math.round(host.getResources().getDisplayMetrics().density * .5f)), 0x50ffffff);
                    lens.setBackground(rim);
                } else if (changed) {
                    rim = null;
                    lens.setBackground(null);
                    if (!Boolean.TRUE.equals(force.invoke(lens, next, 2))) { listen(false); return true; }
                }
                if (changed || rect.right != w || rect.bottom != h || fill != host.getBackground()) {
                    outline.setEmpty();
                    if (host.getOutlineProvider() != null) host.getOutlineProvider().getOutline(host, outline);
                    radius = outline.getRadius();
                    if (radius <= 0f) radius = Math.min(w, h) / 2f;
                    rect.set(0, 0, w, h);
                    if (rim != null) rim.setCornerRadius(radius);
                    else region.invoke(lens, rect, radius);
                }
                if (style == 0 && progress != null) progressAlpha = progress.getAlpha();
                if (progress != null && (style == 0 || lastRatio != fillRatio)) progress.setAlpha(progressAlpha * fillRatio);
                style = next;
                boolean newFill = fill != host.getBackground();
                if (newFill) {
                    restoreFill();
                    if (host.getBackground() != null) { fill = host.getBackground().mutate(); alpha = fill.getAlpha(); }
                }
                if (fill != null && (newFill || lastRatio != fillRatio)) fill.setAlpha(Math.round(alpha * fillRatio));
                lastRatio = fillRatio;
            } catch (ReflectiveOperationException | RuntimeException e) {
                listen(false); Log.w("LiuqiuYu", "QS plate material unavailable", e);
            }
            return true;
        }
        void restoreFill() {
            if (fill != null && fill.getAlpha() == Math.round(alpha * lastRatio)) fill.setAlpha(alpha);
            fill = null;
        }
        void reset() {
            restoreFill();
            if (style != 0 && progress != null && progress.getAlpha() == progressAlpha * lastRatio) progress.setAlpha(progressAlpha);
            if (parent != null) {
                try { clear.invoke(lens); } catch (ReflectiveOperationException ignored) {}
                try { remove.invoke(parent, lens); } catch (ReflectiveOperationException ignored) {}
            }
            parent = null; style = 0;
        }
        @Override public void onViewAttachedToWindow(View v) {}
        @Override public void onViewDetachedFromWindow(View v) {
            listen(false); v.removeOnAttachStateChangeListener(this); plates.remove(v);
        }
    }
}