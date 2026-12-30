#version 150

in vec2 texCoord0;
in vec4 vertexColor;

uniform vec4 ColorModulator;
uniform vec2 uSize;
uniform float uRadius;
uniform float uBorderWidth;
uniform vec4 uBorderColor;

out vec4 fragColor;

float sdRoundedBox(vec2 p, vec2 b, float r) {
    vec2 q = abs(p) - b + vec2(r);
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

void main() {
    vec2 halfSize = max(uSize * 0.5, vec2(0.5));
    vec2 p = (texCoord0 - vec2(0.5)) * uSize;
    float r = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));

    float dist = sdRoundedBox(p, halfSize, r);
    float aa = max(fwidth(dist), 0.5);

    float outerMask = 1.0 - smoothstep(-aa, aa, dist);
    if (outerMask <= 0.001) {
        discard;
    }

    vec4 fillCol = vertexColor * ColorModulator;
    vec4 finalCol = fillCol;

    if (uBorderWidth > 0.001 && uBorderColor.a > 0.001) {
        float innerMask = 1.0 - smoothstep(-aa, aa, dist + uBorderWidth);
        float borderBand = clamp(outerMask - innerMask, 0.0, 1.0);
        // Alpha-blend border cleanly over fill inside the rounded outline
        vec3 blendedRgb = mix(fillCol.rgb, uBorderColor.rgb, uBorderColor.a);
        float blendedA = max(fillCol.a, uBorderColor.a);
        finalCol = mix(fillCol, vec4(blendedRgb, blendedA), borderBand);
    }

    fragColor = vec4(finalCol.rgb, finalCol.a * outerMask);
}
