package io.liuqiuyu.app;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedModule;

/**
 * 系统液态玻璃调节：作用于 SystemUI / 插件主进程内除原子岛以外的全部材质
 * （控制中心、通知中心、通知、锁屏通知等）。原子岛跑在 :island 独立进程，不安装本 Hook。
 *
 * 1. BlurMaterial.resolveGlassEffectBlurGeometryByStyle(geometry, style)：液态玻璃预设 401~434
 *    解析后按倍数缩放模糊 / 饱和 / 染色层 / 折射 / 边缘高光。每个几何对象记住「原值」和「上次写出值」：
 *    解析器没重写的字段从原值重新计算，所以重复解析不会叠乘，倍数改回 1 也能恢复原样。
 * 2. VivoViewImpl.setMaterialCustomized(10 参 / 14 参)：所有自定义材质的汇合点（重载互相转调时只处理最外层）。
 *    style 401~434 用液态玻璃倍数，style 0（控制中心等三层材质）用「样式 0」倍数，其他预设不动。
 *    取不到当前 style 时用该位置最近一次 setMaterialForce 的 style 兜底。
 * 3. getGlassEffectParamsByStyle 内部解析不缩放：OriginUI 取这份参数后会走 setMaterialCustomized(Bundle)，
 *    由 2 统一缩放一次，避免双重生效。
 * 4. 实时生效：记录每个材质最近一次 setMaterialForce / setMaterialCustomized 的原始参数，
 *    配置变更后在 View 线程重放一遍，已显示的界面立即套用新倍数，无需重启 SystemUI。
 * 5. 默认覆盖通知栏 / 控制中心 / 锁屏 / 音量面板及其他系统弹窗；可通过 sysglass_excl_other 排除其他弹窗。
 * 6. 未挂到窗口的材质先按普通窗口处理，挂载后重放以应用分类保护 / 排除。
 * 7. 仅调节系统已有的液态玻璃 / 样式 0，普通实色背景不会自动转换为玻璃。
 *
 * 键（远程偏好 / persist.land.*），倍数 1 = 系统原值：
 *   sysglass             1 开 / 0 关（关闭即完全不干预）
 *   sysglass_excl_other  1=排除通知栏 / 控制中心 / 锁屏以外的系统弹窗（默认关闭），0=一并调节
 *   sysglass_tint        染色层不透明度（材质强度）     sysglass_blur     模糊半径
 *   sysglass_sat         饱和度                         sysglass_alpha    最终不透明度
 *   sysglass_refr        折射强度                       sysglass_refr_r   折射范围
 *   sysglass_light       边缘高光强度                   sysglass_light_w  边缘高光宽度
 *   sysglass_zero_tint   样式 0 染色层不透明度          sysglass_zero_blur 样式 0 模糊半径
 *   sysglass_bg_blur     下拉通知 / 控制中心背后的全屏背景模糊（VivoDynamicBlurBg.setBlurRadius，0~1 比例，结果上限 1）
 */
final class SystemGlass {
    private static final String TAG = "LiuqiuYu";
    private static final int GLASS_MIN = 401, GLASS_MAX = 434;
    private static final int MAX_POS = 8;
    // 与 factor() 下标一一对应
    private static final String[] GEO = {"mBlurRadius", "mSaturation", "mMaskOpacity_1", "mMaskOpacity_2",
            "mMaskOpacity_3", "mFinalOpacity", "mRefractionIntensity", "mRefractionRange", "mLight1Intensity",
            "mLight1StrokeWidth"};
    // VivoViewImpl 中各 materialPositionType 对应的几何字段（contentType 0 走窗口模糊缓存）
    private static final String[] POS_GEO = {"mBlurGeometry", "mForegroundBlurGeometry", "mBackgroundBlurGeometry",
            "mAfterBackgroundBlurGeometry", "mAfterForegroundBlurGeometry"};
    private static final ThreadLocal<Boolean> IN_PARAMS = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Integer> C_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> SKIP = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Boolean> NATIVE_GEOMETRY = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<ControlGlass.Surface> QS_RIM = new ThreadLocal<>();
    private static final int TYPE_VOLUME_OVERLAY = 2020; // WindowManager.LayoutParams.TYPE_VOLUME_OVERLAY
    private static final int TYPE_STATUS_BAR = 2000, TYPE_NOTIFICATION_SHADE = 2040;
    // 材质所在窗口的分类：普通（通知栏 / 控制中心 / 锁屏 / 状态栏）、音量面板、其他系统弹窗、尚未挂到窗口
    private static final int CAT_UNKNOWN = -1, CAT_NORMAL = 0, CAT_VOLUME = 1, CAT_OTHER = 2;

    /** 每个 VivoViewImpl 各位置最近一次的原始调用（缩放前）。 */
    private static final class Rec {
        final int[] style = new int[MAX_POS];
        final Object[][] force = new Object[MAX_POS][];
        final Method[] cm = new Method[MAX_POS];
        final Object[][] cargs = new Object[MAX_POS][];

        Rec() {
            Arrays.fill(style, -1);
        }
    }

    /** 几何对象各字段的原值与上次写出值。 */
    private static final class GeoState {
        final float[] orig, out;

        GeoState(int n) {
            orig = new float[n];
            out = new float[n];
        }
    }

    private final XposedModule module;
    private volatile boolean on = true;
    private volatile float tint = 1.15f, blur = 1.35f, sat = 1.15f, alpha = 0.92f, refr = 1.35f, refrR = 1.2f, light = 1.5f, lightW = 1.1f;
    private volatile float zTint = 1.1f, zBlur = 1.25f;

    private Field[] geo;
    private Field fStyle, fSfGeo, fContentType, fView;
    private final Field[] posGeo = new Field[POS_GEO.length];
    private Method mForce;

    private final Map<Object, Rec> recs = new WeakHashMap<>();
    private final java.util.Set<View> stockControls = java.util.Collections.synchronizedSet(
            java.util.Collections.newSetFromMap(new WeakHashMap<>()));
    private final Map<Object, Integer> cats = new WeakHashMap<>(); // 已挂到窗口的材质 -> 分类
    private final Map<View, Boolean> attachWatch = new WeakHashMap<>(); // 等待挂到窗口后再判定的 View
    private final java.util.Set<String> loggedExcl = java.util.Collections.synchronizedSet(new java.util.HashSet<>());
    private volatile boolean exclOther = false;
    private final Map<Object, GeoState> geoStates = new WeakHashMap<>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable replayAll = this::replayAll;

    // 下拉面板背景模糊：VivoDynamicBlurBg 实例 -> 最近一次系统传入的原始值
    private volatile boolean panelOptics, liquidEdge;
    private volatile float bgBlur = 1;
    // 背景模糊倍数下限：传给 VivoDynamicBlurBg.setBlurRadius 的值变成 0 会导致 SystemUI 崩溃
    private static final float BG_BLUR_MIN = 0.05f;
    private static final class Backdrop {
        Method update;
        final Method radius;
        float lastInput = Float.NaN, lastRadius = Float.NaN;
        float mix = 1f;
        boolean transparent;
        Backdrop(Method update, Method radius) { this.update = update; this.radius = radius; }
    }
    private final Map<Object, Backdrop> bgLast = new WeakHashMap<>();

    SystemGlass(XposedModule module) {
        this.module = module;
    }

    /** SystemUI 及插件的非原子岛进程。 */
    static boolean wants(String process) {
        if (process == null || process.endsWith(":island")) return false;
        return process.startsWith("com.android.systemui") || process.startsWith("com.vivo.systemuiplugin");
    }

    void install() throws Throwable { install(false); }

    void install(boolean sidebarOnly) throws Throwable {
        load();
        Conf.subscribe(k -> {
            if (k != null && k.startsWith("sysglass")) {
                load();
                Log.i(TAG, "system glass config changed: " + k);
                main.removeCallbacks(replayAll); // 连续拖动滑块时合并为一次重放
                main.postDelayed(replayAll, 80);
            }
        });

        Class<?> bm = Class.forName("android.view.blur.BlurMaterial");
        Method resolve = null, params = null;
        for (Method x : bm.getDeclaredMethods()) {
            if (!Modifier.isStatic(x.getModifiers())) continue;
            if (x.getName().equals("resolveGlassEffectBlurGeometryByStyle") && x.getParameterCount() == 2) resolve = x;
            else if (x.getName().equals("getGlassEffectParamsByStyle") && x.getParameterCount() == 1) params = x;
        }
        if (resolve == null) throw new NoSuchMethodException("resolveGlassEffectBlurGeometryByStyle");

        Class<?> gc = resolve.getParameterTypes()[0];
        geo = new Field[GEO.length];
        for (int i = 0; i < GEO.length; i++) {
            try {
                Field f = gc.getField(GEO[i]);
                if (f.getType() == float.class) geo[i] = f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        try {
            fStyle = gc.getField("mStyle");
        } catch (NoSuchFieldException ignored) {
        }

        module.hook(resolve).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object g = chain.getArg(0);
            Object s = chain.getArg(1);
            if (DesktopLens.applying() || (sidebarOnly && !SidebarGlass.applying()) || IN_PARAMS.get() || SKIP.get() || g == null || !(s instanceof Integer)) return chain.proceed();
            int style = (Integer) s;
            if (style < GLASS_MIN || style > GLASS_MAX) return chain.proceed();
            Object r = chain.proceed();
            Float textBlur = NcTextGlass.applyingBlur();
            if (textBlur == null) {
                scale(g);
            } else if (geo[0] != null && textBlur != 1f) {
                geo[0].setFloat(g, geo[0].getFloat(g) * textBlur);
            }
            return r;
        });

        if (sidebarOnly) return; // UpSlide: only resolve geometry for the explicitly marked sidebar surface.
        if (params != null) {
            module.hook(params).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                boolean prev = IN_PARAMS.get();
                IN_PARAMS.set(true);
                try {
                    return chain.proceed();
                } finally {
                    IN_PARAMS.set(prev);
                }
            });
        }

        Class<?> vi = Class.forName("android.view.VivoViewImpl");
        fSfGeo = findField(vi, "mSFBlurGeometryCache");
        fContentType = findField(vi, "mMaterialContentType");
        fView = findField(vi, "mView");
        for (int i = 0; i < POS_GEO.length; i++) posGeo[i] = findField(vi, POS_GEO[i]);
        int n = hookCustomized(vi);
        hookForce(vi);
        Log.i(TAG, "system glass hooks installed (customized x" + n + ", live reapply)");
    }

    private final ThreadLocal<View> updatingBackdrop = new ThreadLocal<>();
    private final java.util.Set<Class<?>> backdropOwners = new java.util.HashSet<>();
    private boolean scaleHooked;

    // The blurred layer should still pass some sharp detail through to the foreground lenses.
    private float backdropMix() {
        float k = bgBlur;
        return on && liquidEdge && k > 0f ? k / (1f + k) : 1f;
    }

    synchronized void installBackdropScale(ClassLoader cl) {
        for (String prefix : new String[]{"com.vivo.systemui", "com.vivo.systemuiplugin.systemui"}) {
            String name = prefix + ".statusbar.panel.background.VivoDynamicBlurBg";
            try {
                Class<?> owner = cl.loadClass(name);
                if (backdropOwners.contains(owner)) continue;
                Field container = findField(owner, "mContainer");
                if (container == null) continue;
                Method update = owner.getDeclaredMethod("updateBgViewAlpha", float.class);
                Method radius = owner.getDeclaredMethod("setBlurRadius", float.class);
                Method materialAlpha = View.class.getMethod("setMaterialAlpha", float.class);
                update.setAccessible(true);
                radius.setAccessible(true);
                if (!scaleHooked) {
                    Method scale = View.class.getDeclaredMethod("setMaterialScale", float.class);
                    module.hook(scale).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                        if (!on || updatingBackdrop.get() != chain.getThisObject()) return chain.proceed();
                        float value = (Float) chain.getArg(0);
                        return value > 0f && value != 1f && Float.isFinite(value)
                                ? chain.proceed(new Object[]{1f}) : chain.proceed();
                    });
                    Method darken = View.class.getMethod("setMaterialDarkenPercent", float.class);
                    module.hook(darken).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                        if (updatingBackdrop.get() != chain.getThisObject()) return chain.proceed();
                        float mix = backdropMix();
                        return mix == 1f ? chain.proceed() : chain.proceed(new Object[]{(Float) chain.getArg(0) * mix});
                    });
                    scaleHooked = true;
                }
                module.hook(radius).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    float raw = (Float) chain.getArg(0);
                    Backdrop bg;
                    synchronized (bgLast) {
                        bg = bgLast.computeIfAbsent(chain.getThisObject(), k -> new Backdrop(update, radius));
                        bg.lastRadius = raw;
                    }
                    float k = on ? bgBlur : 1f;
                    Object result = k == 1f || k == 0f || raw <= 0f ? chain.proceed()
                            : chain.proceed(new Object[]{Math.min(1f, raw * Math.max(BG_BLUR_MIN, k))});
                    if (raw <= 0f) {
                        bg.mix = 1f; // The driver clears the material on collapse.
                    } else {
                        float mix = backdropMix();
                        if (bg.mix != mix) {
                            materialAlpha.invoke(container.get(chain.getThisObject()), mix);
                            bg.mix = mix;
                            if (Log.isLoggable("LiuqiuYuLens", Log.DEBUG)) Log.d("LiuqiuYuLens", name + " bg=" + k + " mix=" + mix);
                        }
                    }
                    return result;
                });
                // Height and alpha are independent drivers of blur AND darkening. Replay
                // the original value through the same driver (height is pixels, not alpha).
                java.util.List<Method> drivers = new ArrayList<>();
                drivers.add(update);
                try { drivers.add(owner.getDeclaredMethod("updateBgViewHeight", float.class)); }
                catch (NoSuchMethodException ignored) {}
                for (Method driver : drivers) {
                    driver.setAccessible(true);
                    module.hook(driver).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                        boolean transparent = on && bgBlur == 0f;
                        synchronized (bgLast) {
                            Backdrop bg = bgLast.computeIfAbsent(chain.getThisObject(), k -> new Backdrop(update, radius));
                            bg.update = driver;
                            bg.lastInput = (Float) chain.getArg(0);
                            bg.transparent = transparent;
                        }
                        View outer = updatingBackdrop.get();
                        Object host = container.get(chain.getThisObject());
                        updatingBackdrop.set(host instanceof View ? (View) host : null);
                        try {
                            return transparent ? chain.proceed(new Object[]{0f}) : chain.proceed();
                        } finally {
                            if (outer == null) updatingBackdrop.remove(); else updatingBackdrop.set(outer);
                        }
                    });
                }
                backdropOwners.add(owner);
                Log.i(TAG, "shade backdrop scale installed: " + name);
            } catch (ClassNotFoundException ignored) {
                // The two hosts can use different class loaders.
            } catch (Throwable t) {
                Log.w(TAG, "shade backdrop scale unavailable: " + name, t);
            }
        }
    }

private void replayBg() {
        synchronized (bgLast) {
            for (Object owner : new ArrayList<>(bgLast.keySet())) {
                Backdrop bg = bgLast.get(owner);
                if (owner == null || bg == null) continue;
                try {
                    boolean transparent = on && bgBlur == 0f;
                    if ((transparent != bg.transparent || bg.lastRadius > 0f && bg.mix != backdropMix()) && Float.isFinite(bg.lastInput)) {
                        bg.update.invoke(owner, bg.lastInput);
                    } else if (!transparent && Float.isFinite(bg.lastRadius)) {
                        bg.radius.invoke(owner, bg.lastRadius);
                    }
                } catch (ReflectiveOperationException e) {
                    Log.w(TAG, "shade backdrop reapply failed", e);
                }
            }
        }
    }

    private int hookCustomized(Class<?> vi) {
        int count = 0;
        for (Method x : vi.getDeclaredMethods()) {
            if (!x.getName().equals("setMaterialCustomized")) continue;
            final int n = x.getParameterCount();
            if ((n != 10 && n != 14) || x.getParameterTypes()[0] != float.class) continue;
            final int fin = n == 10 ? 8 : 11;
            final int[] ops = n == 10 ? new int[]{3, 6} : new int[]{3, 6, 9};
            final Method mx = x;
            mx.setAccessible(true);
            module.hook(x).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                if (DesktopLens.applying()) return chain.proceed(); // already resolved against the stock bundle; do not scale or replay
                int depth = C_DEPTH.get();
                if (depth > 0) return chain.proceed(); // 外层已处理，重载内部转调不再缩放
                C_DEPTH.set(1);
                try {
                    int pos = 0;
                    if (n == 14 && chain.getArg(13) instanceof Integer) pos = (Integer) chain.getArg(13);
                    Object self = chain.getThisObject();
                    int cat = category(self);
                    int style = styleOf(self, pos);
                    if (style < 0) style = lastStyle(self, pos);
                    boolean glass = style >= GLASS_MIN && style <= GLASS_MAX;
                    if (!glass && style != 0) return chain.proceed();
                    recordCustom(self, pos, mx, chain.getArgs().toArray());
                    if (skip(cat) || (fView != null && stockControls.contains(fView.get(self)))) return skipping(chain);
                    if (!on) return chain.proceed();
                    float kt = glass ? tint : zTint, kb = glass ? blur : zBlur;
                    if (kt == 1f && kb == 1f && sat == 1f && alpha == 1f)
                        return cat == CAT_NORMAL ? nativeGeometry(chain) : chain.proceed();
                    Object[] a = chain.getArgs().toArray();
                    a[0] = (Float) a[0] * kb;
                    a[1] = (Float) a[1] * sat;
                    for (int i : ops) a[i] = Math.min(1f, (Float) a[i] * kt);
                    a[fin] = Math.min(1f, (Float) a[fin] * alpha);
                    return cat == CAT_NORMAL ? nativeGeometry(chain, a) : chain.proceed(a);
                } finally {
                    C_DEPTH.set(depth);
                }
            });
            count++;
        }
        return count;
    }

    /** setMaterial 的汇合点：只记录（用于 style 兜底和实时重放），不改参数。 */
    private void hookForce(Class<?> vi) throws Throwable {
        Method force = vi.getDeclaredMethod("setMaterialForce", int.class, int.class, int.class);
        force.setAccessible(true);
        mForce = force;
        module.hook(force).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            if (DesktopLens.applying() || NcTextGlass.applyingBlur() != null || SystemGlassSurfaces.applyingPanel()) return chain.proceed();
            Object[] args = chain.getArgs().toArray();
            Object me = chain.getThisObject();
            int cat = category(me);
            Object view = fView != null ? fView.get(me) : null;
            Object r;
            if (stockControls.contains(view)) {
                r = skipping(chain);
            } else if (view instanceof ControlGlass.Surface surface && surface.narrowRim) {
                ControlGlass.Surface previous = QS_RIM.get();
                QS_RIM.set(surface);
                try {
                    r = chain.proceed();
                } finally {
                    if (previous == null) QS_RIM.remove(); else QS_RIM.set(previous);
                }
            } else {
                r = cat == CAT_NORMAL ? nativeGeometry(chain) : skip(cat) ? skipping(chain) : chain.proceed();
            }
            if (args[0] instanceof Integer && args[2] instanceof Integer) {
                int style = (Integer) args[0], pos = (Integer) args[2];
                Object self = chain.getThisObject();
                if (Boolean.TRUE.equals(r) && (style == 0 || (style >= GLASS_MIN && style <= GLASS_MAX)))
                    recordForce(self, pos, args, style);
                else
                    clearRec(self, pos);
            }
            return r;
        });
    }

    private boolean skip(int cat) {
        return cat == CAT_OTHER && exclOther;
    }

    /**
     * 材质所在窗口的分类，挂到窗口后缓存。还没挂到窗口时无法判断：返回 CAT_UNKNOWN（按普通处理），
     * 并在挂上窗口时重新判定，需要排除就用记录的原始参数重放一次，撤销已经套上的倍数。
     */
    private int category(Object impl) {
        synchronized (cats) {
            Integer c = cats.get(impl);
            if (c != null) return c;
        }
        try {
            Object vv = fView == null ? null : fView.get(impl);
            if (vv instanceof ControlGlass.Surface) return CAT_VOLUME;
            if (!(vv instanceof View)) return CAT_NORMAL;
            View v = (View) vv;
            if (!v.isAttachedToWindow()) {
                watchAttach(impl, v);
                return CAT_UNKNOWN;
            }
            ViewGroup.LayoutParams lp = v.getRootView().getLayoutParams();
            if (!(lp instanceof WindowManager.LayoutParams)) return CAT_UNKNOWN;
            WindowManager.LayoutParams w = (WindowManager.LayoutParams) lp;
            int cat = w.type == TYPE_VOLUME_OVERLAY ? CAT_VOLUME
                    : w.type == TYPE_NOTIFICATION_SHADE || w.type == TYPE_STATUS_BAR ? CAT_NORMAL : CAT_OTHER;
            synchronized (cats) {
                cats.put(impl, cat);
            }
            if (cat != CAT_NORMAL) {
                String title = String.valueOf(w.getTitle()).replaceAll(" of Task=\\d+", "");
                if (loggedExcl.add(cat + "|" + w.type + "|" + title))
                    Log.i(TAG, "system glass window: type=" + w.type + " title=" + title + " view=" + v.getClass().getName());
            }
            return cat;
        } catch (Throwable t) {
            return CAT_NORMAL;
        }
    }

    private void watchAttach(Object impl, View v) {
        synchronized (attachWatch) {
            if (attachWatch.put(v, Boolean.TRUE) != null) return;
        }
        v.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View x) {
                x.removeOnAttachStateChangeListener(this);
                synchronized (attachWatch) {
                    attachWatch.remove(x);
                }
                Rec snap;
                synchronized (recs) {
                    snap = copy(recs.get(impl));
                }
                int cat = category(impl);
                // 挂载前无法识别窗口；挂载后套用通知面板保护或音量面板参数。
                if (snap != null && (cat == CAT_NORMAL || cat == CAT_VOLUME || skip(cat)))
                    x.post(() -> replay(impl, x, snap));
            }

            @Override
            public void onViewDetachedFromWindow(View x) {
            }
        });
    }

    /** 复制一份记录；没有任何可重放的调用时返回 null。调用方持有 recs 锁。 */
    private static Rec copy(Rec src) {
        if (src == null) return null;
        Rec cp = new Rec();
        boolean any = false;
        for (int p = 0; p < MAX_POS; p++) {
            cp.style[p] = src.style[p];
            cp.force[p] = src.force[p];
            cp.cm[p] = src.cm[p];
            cp.cargs[p] = src.cargs[p];
            any |= src.force[p] != null || src.cargs[p] != null;
        }
        return any ? cp : null;
    }

    private Object nativeGeometry(io.github.libxposed.api.XposedInterface.Chain chain) throws Throwable {
        return nativeGeometry(chain, null);
    }

    /** 通知 / 控制中心仅保留原生折射与高光几何，仍允许模糊、染色和透明度调节。 */
    private Object nativeGeometry(io.github.libxposed.api.XposedInterface.Chain chain, Object[] args) throws Throwable {
        boolean previous = NATIVE_GEOMETRY.get();
        NATIVE_GEOMETRY.set(true);
        try {
            return args == null ? chain.proceed() : chain.proceed(args);
        } finally {
            NATIVE_GEOMETRY.set(previous);
        }
    }

    private static Object skipping(io.github.libxposed.api.XposedInterface.Chain chain) throws Throwable {
        boolean prev = SKIP.get();
        SKIP.set(true);
        try {
            return chain.proceed();
        } finally {
            SKIP.set(prev);
        }
    }

    private int styleOf(Object impl, int pos) {
        try {
            int ct = -1;
            Object arr = fContentType == null ? null : fContentType.get(impl);
            if (arr instanceof int[] && pos >= 0 && pos < ((int[]) arr).length) ct = ((int[]) arr)[pos];
            Field f;
            if (ct == 0) f = fSfGeo;
            else f = pos >= 0 && pos < posGeo.length ? posGeo[pos] : null;
            Object g = f == null ? null : f.get(impl);
            return g == null || fStyle == null ? -1 : fStyle.getInt(g);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 按「原值 × 当前倍数」写回；解析器没重写的字段（仍是上次写出值）从记住的原值重新计算。 */
    private void scale(Object g) {
        synchronized (geoStates) {
            GeoState st = geoStates.get(g);
            boolean fresh = st == null;
            if (fresh) st = new GeoState(geo.length);
            for (int i = 0; i < geo.length; i++) {
                Field f = geo[i];
                if (f == null) continue;
                try {
                    float now = f.getFloat(g);
                    float orig = !fresh && Float.compare(now, st.out[i]) == 0 ? st.orig[i] : now;
                    float v = orig * factor(i);
                    if ((i >= 2 && i <= 5) || i == 8) v = Math.min(1f, v); // 不透明度 / 高光强度上限 1
                    if (i == 7) {
                        ControlGlass.Surface surface = QS_RIM.get();
                        if (surface != null && surface.track) surface.refractionRange = v;
                    }
                    if (Float.compare(v, now) != 0) f.setFloat(g, v);
                    st.orig[i] = orig;
                    st.out[i] = v;
                } catch (Throwable ignored) {
                }
            }
            if (fresh) geoStates.put(g, st);
        }
    }

    private float factor(int i) {
        if (!on || (!panelOptics && NATIVE_GEOMETRY.get() && i >= 6)) return 1f;
        switch (i) {
            case 0: return blur;
            case 1: return sat;
            case 2: case 3: case 4: return tint;
            case 5: return alpha;
            case 6: case 7: {
                ControlGlass.Surface rim = QS_RIM.get();
                float base = i == 6 ? refr : refrR;
                return rim == null ? base : base * rim.optics(i);
            }
            case 8: return light;
            case 9: return lightW;
            default: return 1f;
        }
    }

    // ---------------- 记录与实时重放 ----------------

    private Rec rec(Object impl) {
        Rec r = recs.get(impl);
        if (r == null) recs.put(impl, r = new Rec());
        return r;
    }

    private void recordForce(Object impl, int pos, Object[] args, int style) {
        if (pos < 0 || pos >= MAX_POS) return;
        synchronized (recs) {
            Rec r = rec(impl);
            r.style[pos] = style;
            r.force[pos] = args;
            r.cm[pos] = null; // 新预设：之前的自定义参数作废
            r.cargs[pos] = null;
        }
    }

    private void recordCustom(Object impl, int pos, Method m, Object[] args) {
        if (pos < 0 || pos >= MAX_POS) return;
        synchronized (recs) {
            Rec r = rec(impl);
            r.cm[pos] = m;
            r.cargs[pos] = args;
        }
    }

    private void clearRec(Object impl, int pos) {
        if (pos < 0 || pos >= MAX_POS) return;
        synchronized (recs) {
            Rec r = recs.get(impl);
            if (r == null) return;
            r.style[pos] = -1;
            r.force[pos] = null;
            r.cm[pos] = null;
            r.cargs[pos] = null;
        }
    }

    private int lastStyle(Object impl, int pos) {
        if (pos < 0 || pos >= MAX_POS) return -1;
        synchronized (recs) {
            Rec r = recs.get(impl);
            return r == null ? -1 : r.style[pos];
        }
    }

    // Discovery happens after attachment: replay any native material already scaled by then.
    void stockControls(View host, View progress, boolean preserve) {
        for (View v : new View[]{host, progress}) {
            if (v == null) continue;
            if (preserve) stockControls.add(v); else stockControls.remove(v);
        }
        if (fView == null || !host.isAttachedToWindow()) return;
        Map<Object, Rec> pending = new java.util.IdentityHashMap<>();
        synchronized (recs) {
            for (Map.Entry<Object, Rec> e : recs.entrySet()) {
                try {
                    Object v = fView.get(e.getKey());
                    if (v != host && (progress == null || v != progress)) continue;
                    Rec snap = copy(e.getValue());
                    if (snap != null) pending.put(e.getKey(), snap);
                } catch (IllegalAccessException ignored) { }
            }
        }
        for (Map.Entry<Object, Rec> e : pending.entrySet()) replay(e.getKey(), host, e.getValue());
    }

    /** 对所有已记录的材质重走一遍原始调用：经过上面的 Hook 后自然套用新倍数。 */
    private void replayAll() {
        List<Object> impls = new ArrayList<>();
        List<Rec> snaps = new ArrayList<>();
        synchronized (recs) {
            for (Map.Entry<Object, Rec> e : recs.entrySet()) {
                Rec cp = copy(e.getValue());
                if (cp != null) {
                    impls.add(e.getKey());
                    snaps.add(cp);
                }
            }
        }
        int n = 0;
        for (int i = 0; i < impls.size(); i++) {
            Object impl = impls.get(i);
            Rec r = snaps.get(i);
            Object vv;
            try {
                vv = fView == null ? null : fView.get(impl);
            } catch (Throwable t) {
                vv = null;
            }
            if (!(vv instanceof View)) continue;
            View v = (View) vv;
            v.post(() -> replay(impl, v, r));
            n++;
        }
        replayBg();
        Log.i(TAG, "system glass live reapply x" + n + ", bg x" + bgLast.size());
    }

    private void replay(Object impl, View v, Rec r) {
        for (int p = 0; p < MAX_POS; p++) {
            try {
                if (r.force[p] != null && mForce != null) mForce.invoke(impl, r.force[p]);
                if (r.cargs[p] != null && r.cm[p] != null) r.cm[p].invoke(impl, r.cargs[p]);
            } catch (Throwable t) {
                Log.w(TAG, "system glass reapply failed", t);
            }
        }
        v.invalidate();
    }

    private void load() {
        on = !"0".equals(Conf.get("persist.land.sysglass", "1").trim());
        exclOther = !"0".equals(Conf.get("persist.land.sysglass_excl_other", "0").trim());
        tint = num("sysglass_tint", 1.15f, 3f);
        blur = num("sysglass_blur", 1.35f, 3f);
        sat = num("sysglass_sat", 1.15f, 3f);
        alpha = num("sysglass_alpha", 0.92f, 1f);
        refr = num("sysglass_refr", 1.35f, 3f);
        refrR = num("sysglass_refr_r", 1.2f, 3f);
        light = num("sysglass_light", 1.5f, 3f);
        lightW = num("sysglass_light_w", 1.1f, 3f);
        zTint = num("sysglass_zero_tint", 1.1f, 3f);
        zBlur = num("sysglass_zero_blur", 1.25f, 3f);
        // 零档由背景透明度处理，只有正倍数才缩放底层半径。
        bgBlur = num("sysglass_bg_blur", 1.5f, 5f);
        liquidEdge = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
        panelOptics = "1".equals(Conf.get("sysglass_panel_optics", "0"));
        if (panelOptics) { zTint = tint; zBlur = blur; }
    }

    static float num(String key, float fallback, float max) {
        try {
            float v = Float.parseFloat(Conf.get("persist.land." + key, Float.toString(fallback)).trim());
            return Float.isNaN(v) ? fallback : Math.max(0f, Math.min(max, v));
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static Field findField(Class<?> c, String name) {
        for (; c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
            }
        }
        return null;
    }
}