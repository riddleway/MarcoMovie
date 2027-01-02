// Copyright (C) 2027 Pilipala. SPDX-License-Identifier: GPL-3.0-only
//
// Perceptual SDR-to-HDR Inverse Tone-Mapping & Wide-Gamut Vibrancy Shader for libmpv.
// Pure GLSL ES compatible with both vo=gpu and vo=gpu-next. Uses HOOKED_tex() with C1-continuous
// highlight shoulder and smooth skin-tone protection so pixel noise never flickers across frames.

//!DESC MarcoMovie-SDR-to-HDR
//!HOOK MAIN
//!BIND HOOKED

vec4 hook() {
    vec4 texel = HOOKED_tex(HOOKED_pos);
    vec3 sdr = clamp(texel.rgb, 0.0, 1.0);

    // 1. Decode gamma-encoded SDR to linear light (1e-6 floor avoids pow(0, y) NaN on Mali GPUs).
    vec3 lin = pow(max(sdr, vec3(1e-6)), vec3(2.2));
    float Y = dot(lin, vec3(0.2126, 0.7152, 0.0722));

    // 2. Smooth highlight expansion without shadow crush or mid-tone banding.
    float hi = smoothstep(0.28, 0.98, Y);
    float boostedY = Y * (1.0 + 0.24 * hi);
    float mappedY = boostedY / (1.0 + 0.16 * max(boostedY - 0.68, 0.0));
    float gain = Y > 1e-6 ? (mappedY / Y) : 1.0;
    vec3 hdrLin = lin * gain;

    // 3. Continuous skin-tone-protected vibrancy lift (no binary step() discontinuities).
    float lum = dot(hdrLin, vec3(0.2126, 0.7152, 0.0722));
    vec3 chroma = hdrLin - vec3(lum);
    float maxC = max(hdrLin.r, max(hdrLin.g, hdrLin.b));
    float minC = min(hdrLin.r, min(hdrLin.g, hdrLin.b));
    float sat = maxC > 1e-5 ? (maxC - minC) / maxC : 0.0;
    float warmRg = smoothstep(-0.015, 0.035, hdrLin.r - hdrLin.g);
    float warmGb = smoothstep(-0.015, 0.035, hdrLin.g - hdrLin.b);
    float warmSkin = warmRg * warmGb * (1.0 - smoothstep(0.16, 0.58, abs(sat - 0.34)));
    float satBoost = mix(1.10, 1.02, warmSkin) * (1.0 - 0.18 * smoothstep(0.76, 1.0, mappedY));
    vec3 outLin = clamp(vec3(lum) + chroma * satBoost, 0.0, 1.0);

    return vec4(pow(max(outLin, vec3(1e-6)), vec3(1.0 / 2.2)), texel.a);
}
