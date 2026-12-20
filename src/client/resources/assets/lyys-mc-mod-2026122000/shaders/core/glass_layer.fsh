#version 330
#extension GL_ARB_separate_shader_objects : require

#include <lyys-mc-mod-2026122000:glass_common.glsl>

#ifdef HAS_PREVIOUS_LAYER
uniform sampler2D PrevPosSampler;
uniform sampler2D PrevDepthSampler;
#endif

layout(location = 2) in vec2 texCoord0;
layout(location = 3) in vec3 viewPos;

// G-buffer 输出：
// location 0: xyz = 视空间位置, w = 玻璃种类索引 + 1（0 表示无效）
// location 1: xyz = 视空间法线, w 保留
layout(location = 0) out vec4 layerPositionOut;
layout(location = 1) out vec4 layerNormalOut;

void main() {
    int glassIndex = findGlassIndex(texCoord0);
    if (glassIndex < 0) {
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

    // 几何平面法线（视空间，朝向相机）；玻璃是完美正方体，不做任何边缘扰动或边框效果
    vec3 normal = normalize(cross(dFdx(viewPos), dFdy(viewPos)));
    if (dot(normal, viewPos) > 0.0) {
        normal = -normal;
    }

    layerPositionOut = vec4(viewPos, float(glassIndex + 1));
    layerNormalOut = vec4(normal, 0.0);
}
