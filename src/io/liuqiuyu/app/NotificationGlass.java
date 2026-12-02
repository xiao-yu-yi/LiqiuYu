package io.liuqiuyu.app;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class NotificationGlass {
    private boolean enabled;
    private int fill, revision;
    private final WeakHashMap<View, State> cards = new WeakHashMap<>();
    private final WeakHashMap<View, Boolean> hover = new WeakHashMap<>();
    private static final class State {
        int revision, style;
        float top, bottom;
        final RectF region = new RectF();
    }
    private void read() {
        enabled = "1".equals(Conf.get("sysglass", "1")) && "1".equals(Conf.get("sysglass_panel_optics", "0"));
        fill = Math.round(255 * SystemGlass.num("sysglass_control_fill", .25f, 1f));
        revision++;
    }
    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }
    void install(XposedModule module, ClassLoader loader) throws ReflectiveOperationException {
        Class<?> card = loader.loadClass("com.android.systemui.statusbar.notification.row.NotificationBackgroundView");
        Class<?> controller = loader.loadClass("com.vivo.blur.VivoNotificationBlurController");
        Field visible = field(card, "mBlurVisible"), aod = field(card, "mFullAodAmount");
        Field background = field(card, "mBackground"), radii = field(card, "mCornerRadii");
        Field dimming = field(card, "mHoverDimming");
        Method force = View.class.getMethod("setMaterialForce", int.class, int.class);
        Method clear = View.class.getMethod("clearMaterial");
        Method region = loader.loadClass("com.vivo.blur.VivoMaterialBlurDelegator").getDeclaredMethod("setMaterialRegion", View.class, RectF.class, float.class, float.class, float.class, float.class);
        region.setAccessible(true);
        read();
        // Let OriginOS choose visibility, content type and the AOD transition for its own blur.
        module.hook(controller.getDeclaredMethod("getGlassStyle", View.class, int.class, boolean.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object original = chain.proceed();
            if (enabled && card.isInstance(chain.getArg(0)) && ((Integer) original) > 0 && aod.getFloat(chain.getArg(0)) == 0f)
                return SystemGlassSurfaces.volumeStyle((View) chain.getArg(0));
            return original;
        });
        module.hook(card.getDeclaredMethod("onDraw", Canvas.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View v = (View) chain.getThisObject();
            State s = cards.computeIfAbsent(v, ignored -> new State());
            boolean nativeBlur = visible.getBoolean(v);
            Drawable drawable = (Drawable) background.get(v);
            boolean active = enabled && aod.getFloat(v) == 0f && drawable != null;
            if (nativeBlur || !active) {
                if (s.style != 0 && !nativeBlur) clear.invoke(v);
                s.style = 0;
            }
            View overlay = (View) dimming.get(v);
            if (overlay != null) hover.put(overlay, active);
            if (!active) return chain.proceed();
            if (nativeBlur) return drawTint(chain, v);
            // Opaque fallback cards acquire their exact bounds during the stock draw.
            Object result = s.style == 0 ? chain.proceed() : drawTint(chain, v);
            Rect r = drawable.getBounds();
            float[] corners = (float[]) radii.get(v);
            if (corners == null || corners.length < 5 || r.isEmpty()) {
                if (s.style != 0) { clear.invoke(v); s.style = 0; }
                return result;
            }
            int style = SystemGlassSurfaces.volumeStyle(v);
            boolean changed = s.revision != revision || style != s.style;
            if (changed && !SystemGlassSurfaces.applyOwnedMaterial(force, v)) return result;
            if (changed || s.region.left != r.left || s.region.top != r.top || s.region.right != r.right || s.region.bottom != r.bottom || s.top != corners[0] || s.bottom != corners[4]) {
                s.region.set(r);
                s.top = corners[0]; s.bottom = corners[4];
                region.invoke(null, v, s.region, s.top, s.top, s.bottom, s.bottom);
            }
            s.style = style; s.revision = revision;
            if (changed) v.postInvalidateOnAnimation();
            return result;
        });
        module.hook(dimming.getType().getDeclaredMethod("onDraw", Canvas.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            View v = (View) chain.getThisObject();
            return enabled && Boolean.TRUE.equals(hover.get(v)) ? drawTint(chain, v) : chain.proceed();
        });
        Method refresh = card.getDeclaredMethod("onUiModeChangedForBlur");
        refresh.setAccessible(true);
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> { if (key != null && key.startsWith("sysglass")) main.post(() -> {
            read();
            for (View v : new ArrayList<>(cards.keySet())) {
                if (!v.isAttachedToWindow()) continue;
                try { if (visible.getBoolean(v)) refresh.invoke(v); }
                catch (ReflectiveOperationException e) { android.util.Log.w("LiuqiuYu", "notification refresh", e); }
                v.invalidate();
            }
            hover.keySet().forEach(View::invalidate);
        }); });
    }
    private Object drawTint(Chain chain, View v) throws Throwable {
        if (fill == 255) return chain.proceed();
        Canvas canvas = (Canvas) chain.getArg(0);
        int save = canvas.saveLayerAlpha(0, 0, v.getWidth(), v.getHeight(), fill);
        try { return chain.proceed(); } finally { canvas.restoreToCount(save); }
    }
}
