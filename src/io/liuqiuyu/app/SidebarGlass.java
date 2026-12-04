package io.liuqiuyu.app;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.WeakHashMap;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

final class SidebarGlass {
    static final String PKG = "com.vivo.upslide";
    private static final ThreadLocal<Boolean> APPLYING = new ThreadLocal<>();
    static boolean applying() { return Boolean.TRUE.equals(APPLYING.get()); }
    private boolean enabled;
    private float fill;
    private void read() {
        enabled = "1".equals(Conf.get("sysglass", "1")) && "1".equals(Conf.get("sysglass_panel_optics", "0"));
        fill = SystemGlass.num("sysglass_control_fill", .25f, 1f);
    }

    void install(XposedModule module) throws ReflectiveOperationException {
        Method force = View.class.getMethod("setMaterialForce", int.class, int.class);
        Method clear = View.class.getMethod("clearMaterial");
        Method setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        Handler main = new Handler(Looper.getMainLooper());
        read();
        Conf.subscribe(key -> {
            if (key != null && key.startsWith("sysglass")) main.post(this::read);
        });
        // The edge gesture may stop drawing before its last frame. Style only the expanded dock.
        installDock(module, force, clear, setRefraction);
    }

    private static final String DOCK = "com.vivo.sidedockplugin.view.";
    private final WeakHashMap<ClassLoader, Boolean> dockLoaders = new WeakHashMap<>();

    private void installDock(XposedModule module, Method force, Method clear, Method setRefraction) throws ReflectiveOperationException {
        // SuperCard inflates the dock in UpSlide with its own loader.
        module.hook(View.class.getDeclaredMethod("onAttachedToWindow")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Class<?> viewClass = chain.getThisObject().getClass();
            String name = viewClass.getName();
            if ((name.equals(DOCK + "SideDockMainView") || name.equals(DOCK + "SideDockHotseatAppContainer")
                    || name.equals(DOCK + "SideDockAllBoxAppContainer")) && !dockLoaders.containsKey(viewClass.getClassLoader())) {
                hookDockController(module, viewClass.getClassLoader(), force, clear, setRefraction);
                dockLoaders.put(viewClass.getClassLoader(), true);
            }
            return chain.proceed();
        });
    }

    private void hookDockController(XposedModule module, ClassLoader loader, Method force, Method clear, Method setRefraction) throws ReflectiveOperationException {
        Class<?> c = loader.loadClass(DOCK + "SideDockBackgroundController");
        Field target = c.getDeclaredField("mView"), corners = c.getDeclaredField("mCornerRadius");
        target.setAccessible(true); corners.setAccessible(true);
        Method update = c.getDeclaredMethod("onStateChangeStart"), color = c.getDeclaredMethod("getBgColor");
        Method radii = c.getDeclaredMethod("getCornersFloatArray", corners.getType());
        Method setCorners = loader.loadClass("com.vivo.aospblur.extension.BlurMaterialExtensions").getDeclaredMethod("setMaterialCornerRadius", View.class, corners.getType());
        update.setAccessible(true); color.setAccessible(true); radii.setAccessible(true); setCorners.setAccessible(true);
        WeakHashMap<Object, Boolean> owners = new WeakHashMap<>();
        WeakHashMap<Object, View.OnLayoutChangeListener> layouts = new WeakHashMap<>();
        // Both containers construct the controller on attach. init() binds the first
        // background before a state transition is necessarily delivered.
        for (Method bind : new Method[]{c.getDeclaredMethod("init"), update}) {
            module.hook(bind).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object owner = chain.getThisObject();
                View v = (View) target.get(owner);
                if (v == null || Looper.myLooper() != Looper.getMainLooper() || !("app_area".equals(v.getTag()) || "sidedock_allbox_bg".equals(v.getTag())
                        || (DOCK + "SideDockAllBoxAppContainer").equals(v.getClass().getName()))) return chain.proceed();
                if (!layouts.containsKey(owner)) {
                    java.lang.ref.WeakReference<Object> ref = new java.lang.ref.WeakReference<>(owner);
                    View.OnLayoutChangeListener onSize = (view, l, t, r, b, ol, ot, or, ob) -> {
                        if (!enabled || r <= l || b <= t || r-l == or-ol && b-t == ob-ot) return;
                        view.post(() -> {
                            Object controller = ref.get();
                            if (controller == null || !owners.containsKey(controller) || !enabled || !view.isAttachedToWindow()) return;
                            try { update.invoke(controller); }
                            catch (ReflectiveOperationException e) { android.util.Log.w("LiuqiuYu", "sidebar layout refresh", e); }
                        });
                    };
                    layouts.put(owner, onSize);
                    v.addOnLayoutChangeListener(onSize);
                }
                if (Boolean.TRUE.equals(owners.put(owner, false))) { clear.invoke(v); v.setBackground(null); }
                Object result = chain.proceed();
                if (!enabled || v.getWidth() <= 0 || v.getHeight() <= 0) return result;
                Object corner = corners.get(owner);
                if (corner == null) return result;
                APPLYING.set(true);
                try {
                    if (!DesktopLens.readPanel().apply(v, force, setRefraction, v.getWidth(), v.getHeight())) return result;
                    owners.put(owner, true);
                    setCorners.invoke(null, v, corner);
                    int tint = (Integer) color.invoke(owner);
                    android.graphics.drawable.GradientDrawable plate = new android.graphics.drawable.GradientDrawable();
                    plate.setCornerRadii((float[]) radii.invoke(owner, corner));
                    plate.setColor((tint & 0xffffff) | (Math.round(255 * fill) << 24));
                    v.setBackground(plate);
                } finally { APPLYING.remove(); }
                return result;
            });
        }
        module.hook(c.getDeclaredMethod("onDestroy")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object owner = chain.getThisObject();
            View v = (View) target.get(owner);
            View.OnLayoutChangeListener onSize = layouts.remove(owner);
            if (v != null && onSize != null) v.removeOnLayoutChangeListener(onSize);
            if (Boolean.TRUE.equals(owners.remove(owner)) && v != null) clear.invoke(v);
            return chain.proceed();
        });
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> { if (key != null && key.startsWith("sysglass")) main.post(() -> {
            for (Object owner : new ArrayList<>(owners.keySet())) try {
                if (((View) target.get(owner)).isAttachedToWindow()) update.invoke(owner);
            } catch (ReflectiveOperationException e) { android.util.Log.w("LiuqiuYu", "sidebar refresh", e); }
        }); });
    }

}