#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform float uDecayProgress;
uniform float uDecaySeed;

in float vertexDistance;
in vec4 vertexColor;
in vec4 lightMapColor;
in vec4 overlayColor;
in vec2 texCoord0;

out vec4 fragColor;

float hash21(vec2 p, float seed) {
    vec2 q = fract(p * vec2(123.34, 456.21) + seed * 0.0173);
    q += dot(q, q + 45.32);
    return fract(q.x * q.y);
}

float valueNoise(vec2 uv, float scale, float seed) {
    vec2 p = uv * scale;
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);

    float a = hash21(i, seed);
    float b = hash21(i + vec2(1.0, 0.0), seed);
    float c = hash21(i + vec2(0.0, 1.0), seed);
    float d = hash21(i + vec2(1.0, 1.0), seed);

    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

void main() {
    vec4 color = texture(Sampler0, texCoord0);
    if (color.a < 0.05) {
        discard;
    }

    float progress = clamp(uDecayProgress, 0.0, 1.0);
    if (progress >= 0.999) {
        discard;
    }

    if (progress > 0.0005) {
        // Resolution-independent organic multi-octave dissolve in normalized UV space (0..1).
        // Works identically on 64x64 vanilla skins and HD skins (128x128, 256x256, 512x512+ QuickSkin).
        vec2 uv = fract(texCoord0);
        float nCoarse = valueNoise(uv, 14.0, uDecaySeed);
        float nMid = valueNoise(uv, 32.0, uDecaySeed + 19.7);
        float nFine = valueNoise(uv, 72.0, uDecaySeed + 53.3);
        float rawNoise = nCoarse * 0.56 + nMid * 0.30 + nFine * 0.14;
        // Remap central bell curve slightly so 0%..100% covers the full skin smoothly from first percent to last.
        float maskVal = clamp((rawNoise - 0.14) / 0.72, 0.0, 1.0);

        if (maskVal < progress) {
            discard;
        }

        // Subtle organic weathered edge right next to the dissolve border + smooth pale progression.
        float edgeDist = clamp((maskVal - progress) / 0.075, 0.0, 1.0);
        float edgeDarken = mix(0.66, 1.0, edgeDist);
        float luma = dot(color.rgb, vec3(0.299, 0.587, 0.114));
        vec3 paleColor = vec3(luma * 0.85 + 0.07, luma * 0.89 + 0.08, luma * 0.78 + 0.06);
        float paleBlend = clamp(progress * 0.44, 0.0, 0.44);
        color.rgb = mix(color.rgb, paleColor, paleBlend) * edgeDarken;
    }

    color *= vertexColor * ColorModulator;
    color.rgb = mix(overlayColor.rgb, color.rgb, overlayColor.a);
    color *= lightMapColor;
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
