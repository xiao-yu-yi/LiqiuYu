package io.liuqiuyu.app;

import android.graphics.RectF;
import android.graphics.Matrix;
import android.view.ViewTreeObserver;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/** A material lens on the stock dock backplate, below the separate icon layer. */
final class HotseatGlass {
    private final WeakHashMap<ViewGroup, WeakReference<Lens>> plates = new WeakHashMap<>();
    private Method force, region, radius, setBlur, setRefraction, insert, remove;
    private boolean enabled, liquid;
    private DesktopLens optics;
    private int plateId;

    private final class Lens extends View implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final ViewGroup plate;
        final boolean clearCentre;
        final Matrix transform = new Matrix();
        float originalTransition;
        int style, corner;
        DesktopLens applied;
        Lens(ViewGroup plate, boolean clearCentre) {
            super(plate.getContext()); this.plate = plate; this.clearCentre = clearCentre;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        void place() {
            int x = clearCentre ? plate.getLeft() : 0, y = clearCentre ? plate.getTop() : 0;
            if (getLeft() != x || getTop() != y || getWidth() != plate.getWidth() || getHeight() != plate.getHeight())
                layout(x, y, x + plate.getWidth(), y + plate.getHeight());
        }
        @Override public boolean onPreDraw() {
            place();
            if (!transform.equals(plate.getMatrix())) {
                transform.set(plate.getMatrix()); setAnimationMatrix(transform.isIdentity() ? null : transform);
            }
            if (plate.getTransitionAlpha() != 0f) {
                originalTransition = plate.getTransitionAlpha(); plate.setTransitionAlpha(0f);
            }
            setAlpha(plate.getAlpha() * originalTransition); setVisibility(plate.getVisibility());
            return true;
        }
        @Override public void onViewAttachedToWindow(View v) {}
        @Override public void onViewDetachedFromWindow(View v) {
            plates.remove(plate);
            try { release(); } catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "release dock", e); }
        }
        void release() throws ReflectiveOperationException {
            if (clearCentre) {
                plate.removeOnAttachStateChangeListener(this);
                if (getViewTreeObserver().isAlive()) getViewTreeObserver().removeOnPreDrawListener(this);
                if (style != 0 && plate.getTransitionAlpha() == 0f) plate.setTransitionAlpha(originalTransition);
                if (getParent() instanceof ViewGroup group) remove.invoke(group, this);
            } else plate.getOverlay().remove(this);
        }
    }

    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> plateType = loader.loadClass("com.bbk.launcher2.ui.hotseat.NinePatchInsideBlurView");
        Class<?> hotseat = loader.loadClass("com.bbk.launcher2.ui.hotseat.Hotseat");
        radius = plateType.getDeclaredMethod("getHotSeatBGCornerRadius");
        radius.setAccessible(true);
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        setBlur = View.class.getMethod("setMaterialBlurRadius", float.class);
        setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        insert = ViewGroup.class.getMethod("addTransientView", View.class, int.class);
        remove = ViewGroup.class.getMethod("removeTransientView", View.class);
        read();
        module.hook(hotseat.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    View host = (View) chain.getThisObject();
                    if (plateId == 0) plateId = host.getResources().getIdentifier("hotseat_background", "id", WidgetGlass.LAUNCHER);
                    View target = host.findViewById(plateId);
                    if (target instanceof ViewGroup plate && plateType.isInstance(plate)) refresh(plate);
                    return result;
                });
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if ("dock_glass".equals(key) || key.startsWith("sysglass")) main.post(() -> {
                read();
                for (ViewGroup plate : new ArrayList<>(plates.keySet())) if (plate != null) refresh(plate);
            });
        });
    }

    private void read() {
        liquid = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
        enabled = "1".equals(Conf.get("dock_glass", "0"));
        optics = DesktopLens.read();
    }

    private void refresh(ViewGroup plate) {
        WeakReference<Lens> ref = plates.get(plate);
        Lens lens = ref == null ? null : ref.get();
        int w = plate.getWidth(), h = plate.getHeight();
        try {
            if (lens != null && (!enabled || lens.clearCentre != liquid || w <= 0 || h <= 0)) {
                lens.release(); lens = null;
            }
            if (!enabled || w <= 0 || h <= 0 || !plate.isAttachedToWindow()) {
                plates.put(plate, lens == null ? null : new WeakReference<>(lens)); return;
            }
            int style = SystemGlassSurfaces.volumeStyle(plate);
            int corner = (int) radius.invoke(plate);
            if (lens != null && lens.style == style && lens.getWidth() == w && lens.getHeight() == h
                    && lens.corner == corner && optics.equals(lens.applied)) return;
            boolean fresh = lens == null;
            if (fresh) {
                lens = new Lens(plate, liquid);
                if (liquid) {
                    if (!(plate.getParent() instanceof ViewGroup parent)) return;
                    insert.invoke(parent, lens, parent.indexOfChild(plate));
                } else plate.getOverlay().add(lens);
            }
            lens.place();
            boolean ok = optics.apply(lens, force, setRefraction, w, h);
            if (!ok) { lens.release(); plates.put(plate, null); return; }
            region.invoke(lens, new RectF(0, 0, w, h), (float) corner);
            if (fresh && liquid) {
                // Sample the wallpaper, not a second copy of the stock frosted board.
                lens.originalTransition = plate.getTransitionAlpha();
                plate.setTransitionAlpha(0f);
                plate.addOnAttachStateChangeListener(lens);
                lens.getViewTreeObserver().addOnPreDrawListener(lens);
                lens.onPreDraw();
            }
            lens.style = style; lens.corner = corner; lens.applied = optics;
            plates.put(plate, new WeakReference<>(lens));
        } catch (ReflectiveOperationException e) {
            try { if (lens != null) lens.release(); } catch (ReflectiveOperationException ignored) {}
            plates.put(plate, null);
            Log.w("LiuqiuYu", "dock material unavailable", e);
        }
    }
}