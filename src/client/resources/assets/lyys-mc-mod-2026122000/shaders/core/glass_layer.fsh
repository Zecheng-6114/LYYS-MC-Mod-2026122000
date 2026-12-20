#version 330
#extension GL_ARB_separate_shader_objects : require

#include <lyys-mc-mod-2026122000:glass_common.glsl>
#include <lyys-mc-mod-2026122000:glass_params.glsl>

#ifdef HAS_PREVIOUS_LAYER
uniform sampler2D PrevPosSampler;
uniform sampler2D PrevDepthSampler;
#endif

layout(location = 2) in vec2 texCoord0;
layout(location = 3) in vec3 viewPos;
layout(location = 4) flat in int glassIndex;

// G-buffer 输出：
// location 0: xyz = 视空间位置, w = 玻璃种类索引 + 1（0 表示无效）
// location 1: xyz = 视空间法线（严格几何平面法线）, w = 微扰幅度（恒为 0）
layout(location = 0) out vec4 layerPositionOut;
layout(location = 1) out vec4 layerNormalOut;

void main() {
    if (glassIndex < 0 || glassIndex >= LYYS_GLASS_MAX) {
        discard;
    }

#ifdef HAS_PREVIOUS_LAYER
    // 深度剥离：第 k 层只保留位于第 k-1 层玻璃之后、且在场景不透明表面之前的玻璃。
    // 上一层的深度已写入 PrevDepthSampler（深度测试保证它是最靠近相机的那一层），
    // 这里剔除与上一层同深度或更近的片元，剩下的片元中最靠前的即第 k 层。
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 previousPosition = texelFetch(PrevPosSampler, pixel, 0);
    if (previousPosition.a <= 0.0) {
        discard;
    }
    float previousDepth = texelFetch(PrevDepthSampler, pixel, 0).r;
    if (gl_FragCoord.z >= previousDepth - 1.0e-6) {
        discard;
    }
#endif

    // 严格几何平面法线（视空间，朝向相机）：
    // Minecraft 的玻璃是完美正方体，表面完全平整、无瑕疵，不做任何倒角、波纹或法线扰动。
    vec3 geoNormal = normalize(cross(dFdx(viewPos), dFdy(viewPos)));
    if (dot(geoNormal, viewPos) > 0.0) {
        geoNormal = -geoNormal;
    }
    vec3 finalViewN = normalize(worldToViewDir(normalize(viewToWorldDir(geoNormal))));
    if (dot(finalViewN, viewPos) > 0.0) {
        finalViewN = -finalViewN;
    }

    layerPositionOut = vec4(viewPos, float(glassIndex + 1));
    layerNormalOut = vec4(finalViewN, 0.0);
}