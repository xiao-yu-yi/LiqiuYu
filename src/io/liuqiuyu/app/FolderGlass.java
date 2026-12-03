package io.liuqiuyu.app;

import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class FolderGlass {
    private static final String PKG = "com.bbk.launcher2.folder.";
    private final WeakHashMap<View, State> views = new WeakHashMap<>();
    private final Outline outline = new Outline();
    private int cornerResId = -1;
    private final Rect iconBounds = new Rect();
    private Method iconRect, force, region, clear, setBlur, setRefraction, folderOwner, nativeBackboard;
    private boolean enabled;
    private float blur, refr;
    private int revision;

    private static final class State {
        final RectF rect = new RectF();
        int style, revision, originalAlpha, tintAlpha;
        float radius;
        boolean pending;
        Drawable background;
        WeakReference<View> hiddenBoard;
        float boardAlpha;
    }

    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> icon = loader.loadClass(PKG + "ContainerForIconInFolder");
        iconRect = icon.getMethod("getRoundRect");
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        clear = View.class.getMethod("clearMaterial");

        setBlur = View.class.getMethod("setMaterialBlurRadius", float.class);
        setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        folderOwner = icon.getMethod("getOriginFolderIcon");
        nativeBackboard = loader.loadClass(PKG + "OriginFolderIcon").getMethod("getNewBlurView");

        read();
        for (Method m : new Method[]{
                icon.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class),
                icon.getDeclaredMethod("setRoundRect", Rect.class),
                icon.getDeclaredMethod("L", Rect.class, float.class),
                icon.getDeclaredMethod("setBackgroundIconDrawable", Drawable.class)}) {
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                View v = (View) chain.getThisObject();
                State state = views.get(v);
                if (state == null) {
                    state = new State();
                    views.put(v, state);
                    v.addOnAttachStateChangeListener(attachment);
                }
                if (enabled) schedule(v, state);
                return result;
            });
        }

        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key.equals("folder_glass") || key.startsWith("sysglass_folder_") || key.equals(Pack.trigger("sysglass"))) {
                main.post(() -> {
                    if (read()) for (View v : new ArrayList<>(views.keySet())) refresh(v);
                });
            }
        });
    }

    private final View.OnAttachStateChangeListener attachment = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View v) {
            if (enabled) schedule(v, views.get(v));
        }
        @Override public void onViewDetachedFromWindow(View v) {
            State state = views.get(v);
            if (state != null) release(v, state);
        }
    };

    // Background binding and layout can both fire during the same traversal.
    private void schedule(View v, State state) {
        if (state.pending || !v.isAttachedToWindow()) return;
        state.pending = true;
        v.post(() -> {
            state.pending = false;
            if (enabled && v.isAttachedToWindow()) refresh(v);
        });
    }

    private boolean read() {
        boolean on = "1".equals(Conf.get("folder_glass", "0"));
        float b = SystemGlass.num("sysglass_folder_blur", .075f, .3f);
        float r = SystemGlass.num("sysglass_folder_refr", 160f, 300f);
        if (enabled == on && blur == b && refr == r) return false;
        enabled = on;
        blur = b;
        refr = r;
        revision++;
        return true;
    }

    private static void restoreTint(State s) {
        if (s.background != null && s.background.getAlpha() == s.tintAlpha) s.background.setAlpha(s.originalAlpha);
        s.background = null;
    }

    private void release(View v, State s) {
        if (s.style != 0) {
            try { clear.invoke(v); }
            catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "clear folder material", e); }
            s.style = 0;
        }
        restoreTint(s);
        replaceNativeBoard(s, null);
    }

    // Only suppress the separate blur view while our icon backboard owns the material.
    private static void replaceNativeBoard(State s, View next) {
        View old = s.hiddenBoard == null ? null : s.hiddenBoard.get();
        if (old == next) return;
        if (old != null && old.getTransitionAlpha() == 0f) old.setTransitionAlpha(s.boardAlpha);
        s.hiddenBoard = next == null ? null : new WeakReference<>(next);
        if (next != null) {
            s.boardAlpha = next.getTransitionAlpha();
            next.setTransitionAlpha(0f);
        }
    }

    private void refresh(View v) {
        State s = views.get(v);
        if (s == null) return;
        try {
            int width = v.getWidth(), height = v.getHeight();
            if (!enabled || !v.isAttachedToWindow() || width <= 0 || height <= 0) {
                release(v, s);
                return;
            }
            Rect bounds = (Rect) iconRect.invoke(v);
            if (bounds == null || bounds.isEmpty()) {
                // The launcher sets the icon backboard as this view's background before setRoundRect.
                if (v.getBackground() == null) { release(v, s); return; }
                iconBounds.set(0, 0, width, height);
            } else {
                iconBounds.set(bounds);
                if (!iconBounds.intersect(0, 0, width, height)) { release(v, s); return; }
            }
            bounds = iconBounds;

            float radius = 0;
            if (v.getOutlineProvider() != null) {
                outline.setEmpty();
                v.getOutlineProvider().getOutline(v, outline);
                radius = outline.getRadius();
            }
            if (radius <= 0) {
                if (cornerResId == -1) cornerResId = v.getResources().getIdentifier("folder_icon_backboard_corner", "dimen", WidgetGlass.LAUNCHER);
                radius = cornerResId == 0 ? 0 : v.getResources().getDimension(cornerResId);
            }

            int style = SystemGlassSurfaces.volumeStyle(v);
            boolean changed = style != s.style || revision != s.revision;
            if (s.style != style) {
                if (!Boolean.TRUE.equals(force.invoke(v, style, 2))) { release(v, s); return; }
                s.style = style;
            }
            if (changed) {
                setBlur.invoke(v, blur);
                setRefraction.invoke(v, refr, 32f);
                v.invalidate();
            }
            Object owner = folderOwner.invoke(v);
            View board = nativeBackboard.getDeclaringClass().isInstance(owner) ? (View) nativeBackboard.invoke(owner) : null;
            replaceNativeBoard(s, board);
            if (changed || s.rect.left != bounds.left || s.rect.top != bounds.top
                    || s.rect.right != bounds.right || s.rect.bottom != bounds.bottom || s.radius != radius) {
                s.rect.set(bounds);
                region.invoke(v, s.rect, radius);
                s.radius = radius;
                s.revision = revision;
            }
            if (s.background != v.getBackground()) {
                restoreTint(s);
                if (v.getBackground() != null) {
                    s.background = v.getBackground().mutate();
                    s.originalAlpha = s.background.getAlpha();
                    s.tintAlpha = Math.round(s.originalAlpha * .18f);
                    s.background.setAlpha(s.tintAlpha);
                }
            }
        } catch (ReflectiveOperationException e) {
            release(v, s);
            Log.w("LiuqiuYu", "folder material", e);
        }
    }
}