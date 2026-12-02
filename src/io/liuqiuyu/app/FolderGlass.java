package io.liuqiuyu.app;

import android.graphics.Outline;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class FolderGlass {
    private static final String PKG = "com.bbk.launcher2.folder.";
    private final WeakHashMap<View, State> views = new WeakHashMap<>();
    private final ThreadLocal<Boolean> applying = new ThreadLocal<>();
    private Method iconRect, panelRect, force, region, clear;
    private boolean enabled;
    private float blur, refr;
    private int revision;

    private static final class State {
        final RectF rect = new RectF();
        int style, revision, originalAlpha, tintAlpha;
        float radius;
        Drawable background;
    }

    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> icon = loader.loadClass(PKG + "ContainerForIconInFolder");
        Class<?> panel = loader.loadClass(PKG + "OriginFolderMain");
        iconRect = icon.getMethod("getRoundRect");
        panelRect = panel.getMethod("getFolderRect");
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        clear = View.class.getMethod("clearMaterial");
        Class<?> material = Class.forName("android.view.blur.BlurMaterial");
        Method resolve = null;
        for (Method m : material.getDeclaredMethods())
            if (m.getName().equals("resolveGlassEffectBlurGeometryByStyle") && m.getParameterCount() == 2) { resolve = m; break; }
        if (resolve == null) throw new NoSuchMethodException("resolveGlassEffectBlurGeometryByStyle");
        Field b = resolve.getParameterTypes()[0].getField("mBlurRadius");
        Field r = resolve.getParameterTypes()[0].getField("mRefractionIntensity");
        module.hook(resolve).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if (Boolean.TRUE.equals(applying.get()) && chain.getArg(0) != null) {
                b.setFloat(chain.getArg(0), blur);
                r.setFloat(chain.getArg(0), refr);
            }
            return result;
        });
        read();
        for (Method m : new Method[]{icon.getDeclaredMethod("onLayout", boolean.class, int.class, int.class, int.class, int.class),
                icon.getDeclaredMethod("setRoundRect", Rect.class), icon.getDeclaredMethod("L", Rect.class, float.class),
                icon.getDeclaredMethod("setBackgroundIconDrawable", Drawable.class),
                panel.getDeclaredMethod("c8"), panel.getDeclaredMethod("onAttachedToWindow")}) {
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object result = chain.proceed();
                View v = (View) chain.getThisObject();
                if (!views.containsKey(v)) {
                    views.put(v, new State());
                    if (panel.isInstance(v)) v.addOnLayoutChangeListener((p,l,t,rr,bb,ol,ot,or,ob) -> refresh(p));
                }
                if (enabled) refresh(v);
                return result;
            });
        }
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key.equals("folder_glass") || key.startsWith("sysglass_folder_") || key.equals(Pack.trigger("sysglass")))
                main.post(() -> { if (read()) for (View v : new ArrayList<>(views.keySet())) refresh(v); });
        });
    }

    private boolean read() {
        boolean on = "1".equals(Conf.get("folder_glass", "0"));
        float b = SystemGlass.num("sysglass_folder_blur", .075f, .3f);
        float r = SystemGlass.num("sysglass_folder_refr", 160f, 300f);
        if (enabled == on && blur == b && refr == r) return false;
        enabled = on; blur = b; refr = r; revision++;
        return true;
    }

    private static void restoreTint(State s) {
        if (s.background != null && s.background.getAlpha() == s.tintAlpha) s.background.setAlpha(s.originalAlpha);
        s.background = null;
    }

    private void refresh(View v) {
        State s = views.get(v);
        if (s == null) return;
        boolean icon = iconRect.getDeclaringClass().isInstance(v);
        try {
            Rect bounds = enabled ? (Rect) (icon ? iconRect : panelRect).invoke(v) : null;
            if (bounds == null || bounds.isEmpty() || v.getWidth() == 0 || v.getHeight() == 0
                    || bounds.left < 0 || bounds.top < 0 || bounds.right > v.getWidth() || bounds.bottom > v.getHeight()) {
                if (s.style != 0) { clear.invoke(v); s.style = 0; restoreTint(s); }
                return;
            }
            float radius = 0;
            if (icon && v.getOutlineProvider() != null) {
                Outline outline = new Outline();
                v.getOutlineProvider().getOutline(v, outline);
                radius = outline.getRadius();
            }
            if (radius <= 0) {
                int id = v.getResources().getIdentifier(icon ? "folder_icon_backboard_corner" : "folder_bg_round_rect_radius", "dimen", WidgetGlass.LAUNCHER);
                radius = id == 0 ? 0 : v.getResources().getDimension(id);
            }
            int style = SystemGlassSurfaces.volumeStyle(v);
            boolean changed = style != s.style || revision != s.revision;
            if (changed) {
                applying.set(true);
                try { if (!Boolean.TRUE.equals(force.invoke(v, style, 2))) return; }
                finally { applying.remove(); }
                s.style = style;
            }
            if (changed || s.rect.left != bounds.left || s.rect.top != bounds.top || s.rect.right != bounds.right
                    || s.rect.bottom != bounds.bottom || s.radius != radius) {
                s.rect.set(bounds);
                region.invoke(v, s.rect, radius);
                s.radius = radius; s.revision = revision;
            }
            if (icon && s.background != v.getBackground()) {
                restoreTint(s);
                if (v.getBackground() != null) {
                    s.background = v.getBackground().mutate();
                    s.originalAlpha = s.background.getAlpha();
                    s.tintAlpha = Math.round(s.originalAlpha * .18f);
                    s.background.setAlpha(s.tintAlpha);
                }
            }
        } catch (ReflectiveOperationException e) {
            restoreTint(s);
            if (s.style != 0) try { clear.invoke(v); s.style = 0; } catch (ReflectiveOperationException ignored) { }
            Log.w("LiuqiuYu", "folder material", e);
        }
    }
}
