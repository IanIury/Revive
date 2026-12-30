#version 150

in vec2 texCoord0;
in vec4 vertexColor;

uniform vec4 ColorModulator;
uniform float uProgress;
uniform float uThickness;
uniform vec4 uTrackColor;
uniform vec4 uBgColor;
uniform float uMarkerPos;
uniform vec4 uMarkerColor;

out vec4 fragColor;

const float TWO_PI = 6.28318530718;

void main() {
    // Centered coordinates in [-1, 1]
    vec2 p = (texCoord0 - vec2(0.5)) * 2.0;
    float r = length(p);
    float aa = max(fwidth(r), 0.015);

    float outerR = 0.96;
    float innerR = clamp(outerR - uThickness * 2.0, 0.1, outerR - 0.04);

    float discMask = 1.0 - smoothstep(outerR - aa, outerR + aa, r);
    if (discMask <= 0.001) {
        discard;
    }

    float ringMask = discMask * smoothstep(innerR - aa, innerR + aa, r);
    float innerDiscMask = 1.0 - smoothstep(innerR - aa, innerR + aa, r);

    // Clockwise progress starting at 12 o'clock (top, y = -1 in GUI coords)
    float angle = atan(p.x, -p.y);
    if (angle < 0.0) {
        angle += TWO_PI;
    }
    float frac = angle / TWO_PI;
    float angAA = max(fwidth(frac), 0.006);

    float prog = clamp(uProgress, 0.0, 1.0);
    float fillMask = (prog >= 0.999) ? 1.0 : ((prog <= 0.001) ? 0.0 : (1.0 - smoothstep(prog - angAA, prog + angAA, frac)));

    vec4 fillCol = vertexColor * ColorModulator;
    vec4 ringCol = mix(uTrackColor, fillCol, fillMask);

    // Optional checkpoint tick marker on ring (e.g. 0.50 for HALF_KNEELING)
    if (uMarkerPos >= 0.0 && uMarkerPos <= 1.0) {
        float dMark = abs(frac - uMarkerPos);
        dMark = min(dMark, 1.0 - dMark);
        float markMask = 1.0 - smoothstep(0.008 - angAA, 0.008 + angAA, dMark);
        ringCol = mix(ringCol, uMarkerColor, markMask * uMarkerColor.a);
    }

    vec4 outCol = vec4(0.0);
    // Inner glass backing disc
    outCol = mix(outCol, uBgColor, innerDiscMask);
    // Anti-aliased ring arc
    outCol = mix(outCol, ringCol, ringMask);
    outCol.a *= discMask;

    if (outCol.a <= 0.002) {
        discard;
    }
    fragColor = outCol;
}
