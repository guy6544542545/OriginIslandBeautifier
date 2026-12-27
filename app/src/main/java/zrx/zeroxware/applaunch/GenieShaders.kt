package zrx.zeroxware.applaunch

/** The program [GenieLayer] draws a [GenieFrame] with; what each uniform means is told there. */
internal object GenieShaders {
    const val VERTEX = """
attribute vec2 pos;
uniform vec2 buf;
void main() {
    gl_Position = vec4(pos.x / buf.x * 2.0 - 1.0, 1.0 - pos.y / buf.y * 2.0, 0.0, 1.0);
}
"""

    const val FRAGMENT = """#extension GL_OES_EGL_image_external : require
precision highp float;
uniform samplerExternalOES content;
uniform samplerExternalOES previous;
uniform sampler2D icon;
uniform mat4 contentM;
uniform mat4 previousM;
uniform vec2 buf;
uniform vec2 span;
uniform vec4 iconRect;
uniform vec4 iconBox;
uniform float iconFit;
uniform float centerX;
uniform float fullHalf;
uniform float q;
uniform float lead;
uniform float lag;
uniform float bend;
uniform float flip;
uniform float tilt;
uniform float perspective;
uniform float radius;
uniform float heightScale;
uniform float fade;
uniform float iconMix;
uniform float hasContent;
uniform vec2 shift;
uniform float splash;
uniform vec4 bg;
uniform vec4 splashBox;
uniform float splashIcon;
uniform mat3 contentCv;
uniform float contentOn;
uniform mat3 previousCv;
uniform float previousOn;
uniform mat3 iconCv;
uniform float iconOn;

// A premultiplied colour from a texture's space into the layer's: both on the sRGB curve, so
// decode, the linear matrix, encode again.
vec4 toOut(vec4 c, mat3 m, float on) {
    if (on < 0.5 || c.a <= 0.0) return c;
    vec3 e = clamp(c.rgb / c.a, 0.0, 1.0);
    vec3 l = mix(e / 12.92, pow((e + 0.055) / 1.055, vec3(2.4)), step(0.04045, e));
    l = clamp(m * l, 0.0, 1.0);
    e = mix(l * 12.92, 1.055 * pow(l, vec3(1.0 / 2.4)) - 0.055, step(0.0031308, l));
    return vec4(e * c.a, c.a);
}

float row(float n, float qq) {
    return mix(qq, pow(qq, mix(lead, lag, n)), bend);
}

vec2 edges(float s) {
    float n = mix(s, 1.0 - s, flip);
    float qq = max(q, 0.0001);
    float k = mix(row(n, qq), mix(row(0.0, qq), row(1.0, qq), n), tilt);
    float c = mix((iconRect.x + iconRect.z) * 0.5, centerX, k);
    float h = mix((iconRect.z - iconRect.x) * 0.5, fullHalf, k);
    return vec2(c - h, c + h);
}

void main() {
    vec2 p = vec2(gl_FragCoord.x, buf.y - gl_FragCoord.y) - shift;
    float top = span.x;
    float hgt = max(span.y - span.x, 1.0);
    float s = clamp((p.y - top) / hgt, 0.0, 1.0);
    vec2 e = edges(s);
    vec2 slope = edges(clamp(s + 1.0 / hgt, 0.0, 1.0)) - e;
    float wE = max(e.y - e.x, 1.0);
    float u = clamp((p.x - e.x) / wE, 0.0, 1.0);
    float dx = min((p.x - e.x) * inversesqrt(1.0 + slope.x * slope.x), (e.y - p.x) * inversesqrt(1.0 + slope.y * slope.y));
    float dy = min(p.y - top, span.y - p.y);
    // Each end's corners are a window as wide as that end: the end at the icon is narrow.
    vec2 eEnd = edges(p.y - top < span.y - p.y ? 0.0 : 1.0);
    float rad = radius * min((eEnd.y - eEnd.x) / (2.0 * fullHalf), heightScale);
    rad = min(rad, min(wE * 0.5, hgt * 0.5));
    float d = (dx < rad && dy < rad) ? rad - length(vec2(rad - dx, rad - dy)) : min(dx, dy);
    float a = clamp(d + 0.5, 0.0, 1.0);
    if (a <= 0.0) discard;
    // A card tilted away: its rows lie evenly in depth, not on screen, so the content bunches up
    // toward the narrower end (perspective-correct: v * width is linear in s).
    vec2 eTop = edges(0.0);
    vec2 eBottom = edges(1.0);
    float wTop = max(eTop.y - eTop.x, 1.0);
    float wBottom = max(eBottom.y - eBottom.x, 1.0);
    float v = mix(s, s * wBottom / mix(wTop, wBottom, s), perspective);
    vec4 col = vec4(0.0);
    if (hasContent > 0.5) {
        vec4 tc = vec4(u, 1.0 - v, 0.0, 1.0);
        col = toOut(texture2D(content, (contentM * tc).xy), contentCv, contentOn);
        if (fade < 1.0) col = mix(toOut(texture2D(previous, (previousM * tc).xy), previousCv, previousOn), col, fade);
    }
    if (splash > 0.0) {
        // The app's background with its icon at the icon's own size in the middle.
        vec2 su = (p - splashBox.xy) / max(splashBox.zw - splashBox.xy, vec2(1.0));
        vec2 si = step(vec2(0.0), su) * step(su, vec2(1.0));
        vec4 ic = toOut(texture2D(icon, clamp(su, 0.0, 1.0)), iconCv, iconOn) * (si.x * si.y * splashIcon);
        col = mix(col, ic + bg * (1.0 - ic.a), splash);
    }
    if (iconMix > 0.0) {
        // In its box the icon keeps its proportions and the rest of the genie fades out around it;
        // fitted, it covers the outline as the content does.
        vec2 iu = (p - iconBox.xy) / max(iconBox.zw - iconBox.xy, vec2(1.0));
        vec2 inside = step(vec2(0.0), iu) * step(iu, vec2(1.0));
        vec4 boxed = toOut(texture2D(icon, clamp(iu, 0.0, 1.0)), iconCv, iconOn) * (inside.x * inside.y);
        vec4 fitted = toOut(texture2D(icon, vec2(u, v)), iconCv, iconOn);
        col = mix(col, mix(boxed, fitted, iconFit), iconMix);
    }
    gl_FragColor = col * a;
}
"""
}
