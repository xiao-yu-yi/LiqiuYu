package io.liuqiuyu.app;

import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;

/** Two capsule lenses in the backdrop's pixel coordinates, composited in one pass. */
final class DockRefraction {
    private static final String SOURCE = """
            uniform shader backdrop;
            uniform float4 shell;
            uniform float4 selection;
            uniform float density;
            uniform float pressed;
            uniform float night;

            // xy is the center and zw are the half extents. The shorter axis sets the radius.
            float2 capsuleVector(float2 p, float4 shape) {
                float2 q = p - shape.xy;
                float radius = min(shape.z, shape.w);
                float2 axis = shape.zw - radius;
                return q - clamp(q, -axis, axis);
            }

            float distanceToEdge(float2 p, float4 shape) {
                return length(capsuleVector(p, shape)) - min(shape.z, shape.w);
            }

            float2 bend(float2 p, float4 shape, float band, float strength) {
                float2 radial = capsuleVector(p, shape);
                float lengthFromAxis = length(radial);
                float depth = min(shape.z, shape.w) - lengthFromAxis;
                float edge = 1.0 - smoothstep(0.0, band, depth);
                return radial / max(lengthFromAxis, 0.001) * edge * edge * strength;
            }

            float2 throughShell(float2 p) {
                float inside = 1.0 - smoothstep(-0.75, 0.75, distanceToEdge(p, shell));
                return p - bend(p, shell, 18.0 * density, 17.0 * density) * inside;
            }

            half4 main(float2 p) {
                float shellEdge = distanceToEdge(p, shell);
                float shellMask = 1.0 - smoothstep(-0.75, 0.75, shellEdge);
                float lensEdge = distanceToEdge(p, selection);
                float lensMask = 1.0 - smoothstep(-0.75, 0.75, lensEdge);
                lensMask *= mix(shellMask, 1.0, smoothstep(0.0, 0.25, pressed));
                if (max(shellMask, lensMask) <= 0.0) return half4(0);

                half3 shellColor = half3(0);
                if (shellMask > 0.0) {
                    half3 tint = mix(half3(0.98, 0.99, 1.0), half3(0.10, 0.11, 0.14), half(night));
                    shellColor = mix(backdrop.eval(throughShell(p)).rgb, tint, half(mix(0.24, 0.36, night)));
                }
                half3 lensColor = half3(0);
                if (lensMask > 0.0) {
                    float2 shift = bend(p, selection, 12.0 * density, 14.0 * density * pressed);
                    half r = backdrop.eval(throughShell(p - shift * 1.12)).r;
                    half g = backdrop.eval(throughShell(p - shift)).g;
                    half b = backdrop.eval(throughShell(p - shift * 0.88)).b;
                    half3 lensTint = mix(half3(0.76, 0.85, 0.94), half3(0.23, 0.26, 0.32), half(night));
                    lensColor = mix(half3(r, g, b), lensTint, half(0.25 - 0.10 * pressed));
                    float rim = 1.0 - smoothstep(0.0, 2.3 * density, abs(lensEdge));
                    lensColor = mix(lensColor, half3(0.90, 0.96, 1.0), half(rim * pressed * 0.36));
                }
                float base = shellMask * (1.0 - lensMask);
                return half4(shellColor * half(base) + lensColor * half(lensMask), half(base + lensMask));
            }
            """;

    private final RuntimeShader shader = new RuntimeShader(SOURCE);

    DockRefraction(float density, boolean dark) {
        shader.setFloatUniform("density", density);
        shader.setFloatUniform("night", dark ? 1f : 0f);
    }

    RenderEffect effect(RectF shell, RectF lens, int padding, float pressed) {
        shader.setFloatUniform("shell", shell.centerX() + padding, shell.centerY() + padding,
                shell.width() / 2f, shell.height() / 2f);
        shader.setFloatUniform("selection", lens.centerX() + padding, lens.centerY() + padding,
                lens.width() / 2f, lens.height() / 2f);
        shader.setFloatUniform("pressed", pressed);
        return RenderEffect.createRuntimeShaderEffect(shader, "backdrop");
    }
}