package io.liuqiuyu.app;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import java.lang.reflect.Method;

/** Desktop blur and displacement are absolute; panel settings are OEM material multipliers. */
record DesktopLens(float blur, float strength, float range, float light, float lightWidth,
                   float tint, float saturation, float opacity, boolean relative, boolean liquid) {
    private static Method preset, custom, stroke;
    private static final ThreadLocal<Boolean> APPLYING = new ThreadLocal<>();
    static boolean applying() { return Boolean.TRUE.equals(APPLYING.get()); }

    static DesktopLens read() { return read(false); }
    static DesktopLens readPanel() { return read(true); }
    private static DesktopLens read(boolean panel) {
        boolean liquid = "1".equals(Conf.get("sysglass_liquid_edge", "0"));
        boolean relative = panel && !liquid;
        return new DesktopLens(relative ? SystemGlass.num("sysglass_blur", 1.35f, 3f) : SystemGlass.num("sysglass_folder_blur", .075f, .3f),
                relative ? SystemGlass.num("sysglass_refr", 1.35f, 3f) : SystemGlass.num("sysglass_folder_refr", 160f, 300f),
                SystemGlass.num("sysglass_refr_r", 1.2f, 3f), SystemGlass.num("sysglass_light", 1.5f, 3f),
                SystemGlass.num("sysglass_light_w", 1.1f, 3f), SystemGlass.num("sysglass_tint", 1.15f, 3f),
                SystemGlass.num("sysglass_sat", 1.15f, 3f), SystemGlass.num("sysglass_alpha", .92f, 1f), relative, liquid);
    }

    float backdropTint() { return liquid ? 0f : Math.min(1f, .18f * tint); }

    static float maxBand(View v, int w, int h) {
        return Math.min(14f * v.getResources().getDisplayMetrics().density, Math.min(w, h) * .11f);
    }

    float cardRadius(int w, int h, float nativeRadius) {
        if (!liquid) return nativeRadius;
        float side = Math.min(w, h);
        // A rounded tile at 1:1, a capsule at 2:1. Keep a rounder OEM outline if present.
        return Math.min(side * .5f, Math.max(nativeRadius, side * .22f + Math.abs(w - h) * .28f));
    }

    boolean apply(View v, Method force, Method refraction, int w, int h) throws ReflectiveOperationException {
        return apply(v, force, refraction, w, h, 0f);
    }

    boolean apply(View v, Method force, Method refraction, int w, int h, float cardRadius) throws ReflectiveOperationException {
        if (preset == null) preset = Class.forName("android.view.blur.BlurMaterial")
                .getMethod("getGlassEffectParamsByStyle", int.class);
        if (custom == null) custom = View.class.getMethod("setMaterialCustomized", Bundle.class);
        if (stroke == null) stroke = View.class.getMethod("setGlassEffectInnerStrokeLight", int.class,
                float.class, float.class, float.class, float.class, int.class, float.class);
        int style = SystemGlassSurfaces.volumeStyle(v);
        APPLYING.set(true);
        try {
            Bundle p = new Bundle((Bundle) preset.invoke(null, style));
            if (!Boolean.TRUE.equals(force.invoke(v, style, 2))) return false;
            float displacement = relative ? p.getFloat("refraction_intensity") * strength : strength;
            if (liquid && v instanceof ControlGlass.Surface s && s.track)
                displacement = SystemGlass.num("sysglass_refr", 1.35f, 3f);
            float band = Math.min(maxBand(v, w, h), p.getFloat("refraction_range")) * range;
            boolean card = liquid && cardRadius > 0f;
            float density = v.getResources().getDisplayMetrics().density;
            if (card) {
                float side = Math.min(w, h);
                float bevel = Math.min(cardRadius * .65f, Math.min(side * .14f, 20f * density));
                band = Math.min(side * .16f, bevel * range);
            }
            p.putFloat("blur_radius", relative ? p.getFloat("blur_radius") * blur : blur);
            p.putFloat("saturation", liquid ? saturation : p.getFloat("saturation") * saturation);
            p.putFloat("final_opacity", Math.min(1f, p.getFloat("final_opacity") * opacity));
            for (int i = 1; i <= 3; i++) {
                String key = "mask_opacity_" + i;
                p.putFloat(key, Math.min(1f, p.getFloat(key) * tint));
            }
            p.putFloat("refraction_intensity", displacement);
            p.putFloat("refraction_range", band);
            float shine = p.getFloat("light1_intensity"), strokeWidth = p.getFloat("light1_stroke_width");
            if (card) {
                // Keep a slim directional glint inside the refracted band, not a solid outline.
                shine = Math.max(shine, .45f);
                strokeWidth = Math.min(2.2f * density, Math.min(w, h) * .025f);
                p.putFloat("light1_rotation", -.75f);
                p.putFloat("light1_lengthL", 1f);
                p.putFloat("light1_lengthR", 1f);
            }
            p.putFloat("light1_intensity", Math.min(1f, shine * light));
            int width = Math.round(strokeWidth * lightWidth);
            p.putFloat("light1_stroke_width", width);
            custom.invoke(v, p);
            refraction.invoke(v, displacement, band);
            stroke.invoke(v, p.getInt("light_color"), p.getFloat("light1_intensity"), p.getFloat("light1_rotation"),
                    p.getFloat("light1_lengthL"), p.getFloat("light1_lengthR"), width, p.getFloat("light1_saturation"));
            if (Log.isLoggable("LiuqiuYuLens", Log.DEBUG)) Log.d("LiuqiuYuLens", v.getClass().getSimpleName()
                    + " " + w + "x" + h + " blur=" + p.getFloat("blur_radius") + " refr=" + displacement + " sat=" + p.getFloat("saturation")
                    + (card ? " corner=" + cardRadius + " band=" + band + " stroke=" + width : ""));
            return true;
        } finally { APPLYING.remove(); }
    }
}