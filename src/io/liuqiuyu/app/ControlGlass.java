package io.liuqiuyu.app;

import android.content.Context;
import android.graphics.Matrix;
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
import android.view.ViewOutlineProvider;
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
    private static final String MUSIC = CENTER + "view.VivoQsMixMusicContainer";
    private static final String PANEL_TILE = "com.vivo.systemuiplugin.android.systemui.qs.paneltile.";
    private final IdentityHashMap<View, Plate> plates = new IdentityHashMap<>();
    private final SystemGlass materials;
    ControlGlass(SystemGlass materials) { this.materials = materials; }
    private Method force, region, clear, insert, remove, setRefraction;
    private float fillRatio;
    private boolean enabled, clearPlates, liquid, panelOptics;
    private DesktopLens optics;

    static final class Surface extends View {
        final boolean track;
        boolean narrowRim;
        float refractionRange;
        Surface(Context ctx, boolean track) {
            super(ctx); this.track = track; setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }
        float optics(int field) {
            return switch (field) {
                case 6 -> track ? 1f : .42f; // backdrop displacement
                case 7 -> track ? 1f : .65f; // band width
                default -> 1f;
            };
        }
    }

    void install(XposedModule module) throws ReflectiveOperationException {
        force = View.class.getMethod("setMaterialForce", int.class, int.class);
        region = View.class.getMethod("setMaterialRegion", RectF.class, float.class);
        setRefraction = View.class.getMethod("setGlassEffectCustomized", float.class, float.class);
        clear = View.class.getMethod("clearMaterial");
        insert = ViewGroup.class.getMethod("addTransientView", View.class, int.class);
        remove = ViewGroup.class.getMethod("removeTransientView", View.class);
        enabled = isEnabled();
        liquid = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
        panelOptics = "1".equals(Conf.get("sysglass_panel_optics", "0"));
        optics = DesktopLens.readPanel();
        clearPlates = SystemGlass.num("sysglass_alpha", .92f, 1f) == 0f;
        fillRatio = SystemGlass.num("sysglass_control_fill", .25f, 1f);
        Handler main = new Handler(Looper.getMainLooper());
        Conf.subscribe(key -> {
            if (key != null && key.startsWith("sysglass")) main.post(() -> {
                boolean next = isEnabled();
                DesktopLens nextOptics = DesktopLens.readPanel();
                boolean opticsChanged = !nextOptics.equals(optics);
                optics = nextOptics;
                float ratio = SystemGlass.num("sysglass_control_fill", .25f, 1f);
                boolean transparent = SystemGlass.num("sysglass_alpha", .92f, 1f) == 0f;
                boolean edge = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
                boolean panel = "1".equals(Conf.get("sysglass_panel_optics", "0"));
                if (ratio != fillRatio || transparent != clearPlates || liquid != edge || panel != panelOptics) {
                    panelOptics = panel;
                    liquid = edge;
                    clearPlates = transparent;
                    fillRatio = ratio;
                    opticsChanged = true;
                }
                if (enabled != next) {
                    enabled = next;
                    for (Plate plate : new ArrayList<>(plates.values())) plate.listen(next);
                } else if (opticsChanged) {
                    for (Plate plate : plates.values()) plate.host.invalidate();
                }
            });
        });
        module.hook(View.class.getDeclaredMethod("onAttachedToWindow")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            View owner = (View) chain.getThisObject();
            String n = owner.getClass().getName();
            if (usesNativeCardBackground(n) || (n.startsWith(QS) || n.startsWith(PANEL_TILE)) && (n.contains("Tile") || n.endsWith("SeekBar")))
                owner.post(() -> discover(owner));
            return result;
        });
    }

    private static boolean isEnabled() { return "1".equals(Conf.get("sysglass", "1")); }

    static Class<?> sliderBase(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().equals(QS + "ui.VivoQsSeekBar")) return c;
        }
        return null;
    }

    private void discover(View owner) {
        if (!owner.isAttachedToWindow()) return;
        boolean inPanel = false;
        String name = owner.getClass().getName();
        Class<?> slider = sliderBase(owner.getClass());
        boolean track = slider != null;
        boolean nestedTrack = false;
        for (View v = owner; v != null; v = v.getParent() instanceof View parent ? parent : null) {
            String n = v.getClass().getName();
            // OriginOS draws the composite card on its own effect background.
            if (v != owner && usesNativeCardBackground(n)) {
                if (!track) return;
                nestedTrack = true;
            }
            if (n.equals(CENTER + "mvvm.VivoSuperQSContainer") || n.equals(CENTER + "QSCenterWindowView") || n.equals(QS + "VivoQSContainerImpl")) {
                inPanel = true;
                break;
            }
        }
        if (!inPanel && !track) return;
        if (name.equals(QS + "tileimpl.os7.VivoSuperQSTileCustomViewImpl")) return;
        View host = null, progress = null;
        if (name.equals(MUSIC)) {
            host = owner; // setEffectBackgroundColor writes to the container, not the cover image
        } else if (track) {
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
        Plate plate = new Plate(host, progress == host ? null : progress, usesNativeCardBackground(name), track, nestedTrack || !inPanel);
        plates.put(host, plate);
        host.addOnAttachStateChangeListener(plate);
        if (enabled) plate.listen(true);
    }

    private static boolean usesNativeCardBackground(String className) {
        return switch (className) {
            case MUSIC, OS7 + "VivoSuperQSConnectGroupTileViewImpl",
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
        boolean stock;
        Drawable outlineBackground;
        ViewOutlineProvider stockOutline;
        boolean stockClip;
        int inset;
        final ViewOutlineProvider interior = new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline out) {
                int w = v.getWidth(), h = v.getHeight();
                int edge = Math.min(inset, Math.min(w, h) / 2);
                out.setRoundRect(edge, edge, w - edge, h - edge, Math.min(w, h) * .5f - edge);
                out.setAlpha(0f); // the inner clipping contour casts no additional shadow
            }
        };
        final Surface lens;
        final boolean nativeCard, nestedTrack;
        final RectF rect = new RectF();
        final Matrix transform = new Matrix();
        final Outline outline = new Outline();
        ViewGroup parent;
        Drawable fill;
        int alpha, style;
        GradientDrawable rim;
        ColorDrawable trackFill;
        Surface level;
        final RectF levelBounds = new RectF();
        boolean hidProgress;
        Method clearTrackBlur, refreshTrack;
        static final int TRACK_COLOR = 0x18384550;
        float lastProgressRatio = -1;
        float radius, progressAlpha, lastRatio = -1;
        DesktopLens appliedOptics, levelOptics;
        int levelStyle;
        Plate(View host, View progress, boolean nativeCard, boolean track, boolean nestedTrack) {
            this.nativeCard = nativeCard;
            this.nestedTrack = nestedTrack;
            this.host = host; this.progress = progress; lens = nativeCard ? null : new Surface(host.getContext(), track);
        }
        void listen(boolean active) {
            ViewTreeObserver observer = host.getViewTreeObserver();
            if (active) { observer.addOnPreDrawListener(this); host.invalidate(); }
            else { if (observer.isAlive()) observer.removeOnPreDrawListener(this); reset(); }
        }
        @Override public boolean onPreDraw() {
            int w = host.getWidth(), h = host.getHeight();
            if (w <= 0 || h <= 0) return true;
            boolean styledPanel = liquid || panelOptics;
            if (nestedTrack && !styledPanel) {
                if (parent != null) reset();
                return true;
            }
            if (nativeCard) {
                if (styledPanel) updateFill(); else restoreFill();
                return true; // compositor already owns this card; never add a second lens
            }
            try {
                boolean styledTrack = lens.track && styledPanel && progress != null;
                boolean nativeInterior = styledTrack || liquid && (lens.track || !clearPlates);
                if (nativeInterior != stock) {
                    if (parent != null) {
                        remove.invoke(parent, lens);
                        parent = null;
                        style = 0;
                    }
                    setStock(nativeInterior);
                }
                if (parent == null) {
                    boolean behindTrack = stock && lens.track;
                    ViewGroup dest = !behindTrack && host instanceof ViewGroup group ? group : (ViewGroup)host.getParent();
                    if (dest == null) return true;
                    int index = dest == host ? 0 : dest.indexOfChild(host);
                    if (index < 0) return true;
                    if (dest != host && stock && !behindTrack) index++;
                    insert.invoke(dest, lens, index);
                    parent = dest;
                }
                int x = parent == host ? 0 : host.getLeft(), y = parent == host ? 0 : host.getTop();
                if (lens.getLeft() != x || lens.getTop() != y || lens.getWidth() != w || lens.getHeight() != h)
                    lens.layout(x, y, x + w, y + h);
                if (parent != host) {
                    if (!transform.equals(host.getMatrix())) {
                        transform.set(host.getMatrix()); lens.setAnimationMatrix(transform.isIdentity() ? null : transform);
                    }
                    lens.setAlpha(host.getAlpha() * host.getTransitionAlpha());
                    lens.setVisibility(host.getVisibility());
                }
                int next = clearPlates && !(stock && lens.track) ? -1 : SystemGlassSurfaces.volumeStyle(host);
                DesktopLens currentOptics = optics;
                boolean customLens = liquid || styledTrack;
                boolean changed = next != style || lens.narrowRim != liquid || customLens &&
                        (!currentOptics.equals(appliedOptics) || lens.track && (rect.right != w || rect.bottom != h));
                lens.narrowRim = liquid;
                if (changed && next == -1) {
                    if (style > 0) clear.invoke(lens);
                    rim = new GradientDrawable();
                    rim.setColor(0);
                    rim.setStroke(Math.max(1, Math.round(host.getResources().getDisplayMetrics().density * .5f)), 0x50ffffff);
                    lens.setBackground(rim);
                } else if (changed) {
                    rim = null;
                    lens.setBackground(null);
                    boolean applied = customLens
                            ? currentOptics.apply(lens, force, setRefraction, w, h)
                            : Boolean.TRUE.equals(force.invoke(lens, next, 2));
                    if (!applied) { listen(false); return true; }
                }
                float nativeRadius = stock && lens.track ? Math.min(w,h) * .5f : -1f;
                if (changed || rect.right != w || rect.bottom != h || outlineBackground != host.getBackground()
                        || (nativeRadius > 0 && nativeRadius != radius)) {
                    outlineBackground = host.getBackground();
                    outline.setEmpty();
                    if (host.getOutlineProvider() != null) host.getOutlineProvider().getOutline(host, outline);
                    radius = outline.getRadius();
                    if (nativeRadius > 0) radius = nativeRadius;
                    if (radius <= 0f) radius = Math.min(w, h) / 2f;
                    rect.set(0, 0, w, h);
                    if (rim != null) rim.setCornerRadius(radius);
                    else region.invoke(lens, rect, radius);
                }
                style = next;
                appliedOptics = customLens ? currentOptics : null;
                if (stock) {
                    if (lens.track && progress != null) {
                        clipInterior(Math.max(1, Math.round(host.getResources().getDisplayMetrics().density)));
                        updateTrackFill();
                        if (liquid) restoreProgress();
                        else {
                            if (hidProgress && progress.getVisibility() == View.INVISIBLE) progress.setVisibility(View.VISIBLE);
                            hidProgress = false;
                            setProgressRatio(fillRatio);
                        }
                        updateLevelGlass(changed);
                    }
                    restoreFill();
                    return true;
                }
                setProgressRatio(liquid ? 1f : fillRatio);
                updateFill();
            } catch (ReflectiveOperationException | RuntimeException e) {
                listen(false); Log.w("LiuqiuYu", "QS plate material unavailable", e);
            }
            return true;
        }
        void updateFill() {
            Drawable background = host.getBackground();
            if (nativeCard && !(background instanceof android.graphics.drawable.ColorDrawable || background instanceof GradientDrawable)) {
                restoreFill(); return; // never fade album artwork or a content drawable
            }
            if (fill != background) {
                restoreFill();
                if (background != null) { fill = background.mutate(); alpha = fill.getAlpha(); }
            } else if (fill != null && fill.getAlpha() != Math.round(alpha * lastRatio)) {
                alpha = fill.getAlpha(); // stock state change on the same drawable
            }
            if (fill != null && fill.getAlpha() != Math.round(alpha * fillRatio)) fill.setAlpha(Math.round(alpha * fillRatio));
            lastRatio = fillRatio;
        }
        void restoreFill() {
            if (fill != null && fill.getAlpha() == Math.round(alpha * lastRatio)) fill.setAlpha(alpha);
            fill = null;
        }
        // Keep the native track, progress, glyph and touch bounds together. Only the
        // exposed annulus samples the sibling lens underneath, even at full progress.
        void clipInterior(int next) {
            if (next <= 0) {
                if (host.getOutlineProvider() == interior) {
                    host.setOutlineProvider(stockOutline);
                    host.setClipToOutline(stockClip);
                }
                stockOutline = null;
                inset = 0;
                return;
            }
            if (host.getOutlineProvider() != interior) {
                stockOutline = host.getOutlineProvider();
                stockClip = host.getClipToOutline();
                host.setOutlineProvider(interior);
            }
            if (!host.getClipToOutline()) host.setClipToOutline(true);
            if (inset != next) {
                inset = next;
                host.invalidateOutline();
            }
        }
        void setStock(boolean next) {
            if (stock == next) return;
            stock = next;
            if (!next && lens.track) clipInterior(0);
            restoreFill();
            restoreProgress();
            materials.stockControls(host, progress, next);
            if (!next && level != null) {
                try {
                    clear.invoke(level);
                } catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "clear progress glass", e); }
                if (level.getParent() instanceof ViewGroup group) try { remove.invoke(group, level); }
                catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "remove progress glass", e); }
                if (hidProgress && progress.getVisibility() == View.INVISIBLE) progress.setVisibility(View.VISIBLE);
                hidProgress = false;
                level = null;
                levelBounds.setEmpty();
            }
            if (!next && trackFill != null) {
                if (host.getBackground() == trackFill) host.setBackground(null);
                trackFill = null;
                try { refreshTrack.invoke(host); }
                catch (ReflectiveOperationException e) { Log.w("LiuqiuYu", "restore slider material", e); }
            }
        }
        void updateTrackFill() throws ReflectiveOperationException {
            if (refreshTrack == null) {
                clearTrackBlur = host.getClass().getMethod("clearBlurBg");
                refreshTrack = sliderBase(host.getClass()).getDeclaredMethod("updateBg");
                refreshTrack.setAccessible(true);
            }
            // Let the glass track sample the backdrop through the host.
            int color = liquid ? TRACK_COLOR : ((Math.round(255f * fillRatio) << 24) | (TRACK_COLOR & 0x00ffffff));
            if (trackFill == null || host.getBackground() != trackFill || trackFill.getColor() != color) {
                clearTrackBlur.invoke(host);
                clear.invoke(host);
                if (trackFill == null) trackFill = new ColorDrawable(color);
                else trackFill.setColor(color);
                if (host.getBackground() != trackFill) host.setBackground(trackFill);
            }
        }
        void updateLevelGlass(boolean changed) throws ReflectiveOperationException {
            if (!(progress.getParent() instanceof ViewGroup group)) return;
            if (level == null) {
                level = new Surface(host.getContext(), false);
                insert.invoke(group, level, group.indexOfChild(progress));
                changed = true;
            }
            int w = progress.getWidth(), h = progress.getHeight();
            boolean visible = progress.getVisibility() == View.VISIBLE ||
                    (hidProgress && progress.getVisibility() == View.INVISIBLE);
            level.setVisibility(visible && w > 0 && h > 0 ? View.VISIBLE : View.INVISIBLE);
            if (level.getVisibility() != View.VISIBLE) return;
            if (level.getLeft() != progress.getLeft() || level.getTop() != progress.getTop()
                    || level.getWidth() != w || level.getHeight() != h)
                level.layout(progress.getLeft(), progress.getTop(), progress.getRight(), progress.getBottom());
            level.setTranslationX(progress.getTranslationX());
            level.setTranslationY(progress.getTranslationY());
            level.setAlpha((liquid ? progress.getAlpha() : progressAlpha) * progress.getTransitionAlpha());
            if (changed || !optics.equals(levelOptics) || levelStyle != style || levelBounds.right != w || levelBounds.bottom != h) {
                if (!optics.apply(level, force, setRefraction, w, h)) { listen(false); return; }
                levelBounds.set(0, 0, w, h);
                region.invoke(level, levelBounds, Math.min(w, h) * .5f);
                if (Log.isLoggable("LiuqiuYuLens", Log.DEBUG)) Log.d("LiuqiuYuLens", "slider " + host.getClass().getSimpleName()
                        + " level=" + w + "x" + h + " fill=" + fillRatio + " liquid=" + liquid);
                levelOptics = optics;
                levelStyle = style;
            }
            // Keep OEM layout and animation as the level source. The sibling supplies its pixels.
            if (liquid && progress.getVisibility() == View.VISIBLE) {
                hidProgress = true;
                progress.setVisibility(View.INVISIBLE);
            }
        }
        void setProgressRatio(float ratio) {
            if (progress == null) return;
            float current = progress.getAlpha();
            if (lastProgressRatio < 0 || current != progressAlpha * lastProgressRatio) progressAlpha = current;
            if (current != progressAlpha * ratio) progress.setAlpha(progressAlpha * ratio);
            lastProgressRatio = ratio;
        }
        void restoreProgress() {
            if (lastProgressRatio >= 0 && progress != null && progress.getAlpha() == progressAlpha * lastProgressRatio) progress.setAlpha(progressAlpha);
            lastProgressRatio = -1;
        }
        void reset() {
            setStock(false);
            restoreFill();
            restoreProgress();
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