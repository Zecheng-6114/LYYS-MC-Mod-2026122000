#ifndef LYYS_GLASS_COMMON_GLSL
#define LYYS_GLASS_COMMON_GLSL

#define LYYS_GLASS_MAX 40

layout(std140) uniform GlassTable {
    vec4 Header; // x = entry count
    vec4 GlassRect[LYYS_GLASS_MAX]; // xy = uv0, zw = uv1
    vec4 GlassInfo[LYYS_GLASS_MAX]; // rgb = absorption tint, a = density
    vec4 GlassAux[LYYS_GLASS_MAX];  // x = kind (0 普通/染色玻璃与玻璃板本体, 2 遮光玻璃, 4 玻璃板窄边面标记)
};

int findGlassIndex(vec2 uv) {
    int count = int(Header.x + 0.5);
    for (int i = 0; i < LYYS_GLASS_MAX; i++) {
        if (i >= count) {
            break;
        }
        vec4 rect = GlassRect[i];
        if (uv.x >= rect.x - 0.0006 && uv.x <= rect.z + 0.0006 && uv.y >= rect.y - 0.0006 && uv.y <= rect.w + 0.0006) {
            return i;
        }
    }
    return -1;
}

#endif
