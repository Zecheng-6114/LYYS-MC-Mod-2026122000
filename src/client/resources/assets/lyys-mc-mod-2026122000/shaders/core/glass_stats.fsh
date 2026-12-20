#version 330
#extension GL_ARB_separate_shader_objects : require

#include <lyys-mc-mod-2026122000:glass_params.glsl>

// 自适应剥离层数统计：把屏幕切成 16x9 块，每个片元扫描自己负责区域内的所有像素，
// 统计“连续非空剥离层”的最大值并写入 R 通道（值 = 层数，0 表示没有玻璃）。
// CPU 下一帧回读这个 16x9 小目标，即可只跑实际需要的剥离遍数。
uniform sampler2D Layer0PosSampler;
uniform sampler2D Layer1PosSampler;
uniform sampler2D Layer2PosSampler;
uniform sampler2D Layer3PosSampler;
uniform sampler2D Layer4PosSampler;
uniform sampler2D Layer5PosSampler;
uniform sampler2D Layer6PosSampler;
uniform sampler2D Layer7PosSampler;
uniform sampler2D Layer8PosSampler;
uniform sampler2D Layer9PosSampler;
uniform sampler2D Layer10PosSampler;
uniform sampler2D Layer11PosSampler;

const int LYYS_MAX_LAYERS = 12;

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

float fetchLayerAlpha(int layer, ivec2 pixel) {
    if (layer == 0) return texelFetch(Layer0PosSampler, pixel, 0).a;
    if (layer == 1) return texelFetch(Layer1PosSampler, pixel, 0).a;
    if (layer == 2) return texelFetch(Layer2PosSampler, pixel, 0).a;
    if (layer == 3) return texelFetch(Layer3PosSampler, pixel, 0).a;
    if (layer == 4) return texelFetch(Layer4PosSampler, pixel, 0).a;
    if (layer == 5) return texelFetch(Layer5PosSampler, pixel, 0).a;
    if (layer == 6) return texelFetch(Layer6PosSampler, pixel, 0).a;
    if (layer == 7) return texelFetch(Layer7PosSampler, pixel, 0).a;
    if (layer == 8) return texelFetch(Layer8PosSampler, pixel, 0).a;
    if (layer == 9) return texelFetch(Layer9PosSampler, pixel, 0).a;
    if (layer == 10) return texelFetch(Layer10PosSampler, pixel, 0).a;
    if (layer == 11) return texelFetch(Layer11PosSampler, pixel, 0).a;
    return 0.0;
}

void main() {
    ivec2 tile = ivec2(gl_FragCoord.xy);
    int screenW = max(int(ScreenInfo.x + 0.5), 1);
    int screenH = max(int(ScreenInfo.y + 0.5), 1);
    int budget = clamp(int(ScreenInfo.w + 0.5), 1, LYYS_MAX_LAYERS);

    int x0 = tile.x * screenW / 16;
    int x1 = max((tile.x + 1) * screenW / 16, x0 + 1);
    int y0 = tile.y * screenH / 9;
    int y1 = max((tile.y + 1) * screenH / 9, y0 + 1);

    int best = 0;
    bool done = false;
    for (int y = y0; y < y1 && y < screenH && !done; y++) {
        for (int x = x0; x < x1 && x < screenW; x++) {
            ivec2 p = ivec2(x, y);
            if (fetchLayerAlpha(0, p) <= 0.0) {
                continue;
            }
            int count = 1;
            for (int l = 1; l < budget; l++) {
                if (fetchLayerAlpha(l, p) <= 0.0) {
                    break;
                }
                count++;
            }
            if (count > best) {
                best = count;
                if (best >= budget) {
                    done = true;
                    break;
                }
            }
        }
    }

    fragColor = vec4(float(best) / 255.0, 0.0, 0.0, 1.0);
}