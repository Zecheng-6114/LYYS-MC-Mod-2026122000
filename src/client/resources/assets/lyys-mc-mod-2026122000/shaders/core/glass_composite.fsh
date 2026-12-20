#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:projection.glsl>
#include <lyys-mc-mod-2026122000:glass_common.glsl>
#include <lyys-mc-mod-2026122000:glass_params.glsl>

uniform sampler2D SceneSampler;
uniform sampler2D SceneDepthSampler;
// 最多 LYYS_MAX_LAYERS 层玻璃的剥离结果（与 GlassPipelines.MAX_LAYERS 一致）
uniform sampler2D Layer0PosSampler;
uniform sampler2D Layer0NormalSampler;
uniform sampler2D Layer1PosSampler;
uniform sampler2D Layer1NormalSampler;
uniform sampler2D Layer2PosSampler;
uniform sampler2D Layer2NormalSampler;
uniform sampler2D Layer3PosSampler;
uniform sampler2D Layer3NormalSampler;
uniform sampler2D Layer4PosSampler;
uniform sampler2D Layer4NormalSampler;
uniform sampler2D Layer5PosSampler;
uniform sampler2D Layer5NormalSampler;
uniform sampler2D Layer6PosSampler;
uniform sampler2D Layer6NormalSampler;
uniform sampler2D Layer7PosSampler;
uniform sampler2D Layer7NormalSampler;
uniform sampler2D Layer8PosSampler;
uniform sampler2D Layer8NormalSampler;
uniform sampler2D Layer9PosSampler;
uniform sampler2D Layer9NormalSampler;
uniform sampler2D Layer10PosSampler;
uniform sampler2D Layer10NormalSampler;
uniform sampler2D Layer11PosSampler;
uniform sampler2D Layer11NormalSampler;

const int LYYS_MAX_LAYERS = 12;

vec4 fetchLayerPosition(int layer, ivec2 pixel) {
    if (layer == 0) return texelFetch(Layer0PosSampler, pixel, 0);
    if (layer == 1) return texelFetch(Layer1PosSampler, pixel, 0);
    if (layer == 2) return texelFetch(Layer2PosSampler, pixel, 0);
    if (layer == 3) return texelFetch(Layer3PosSampler, pixel, 0);
    if (layer == 4) return texelFetch(Layer4PosSampler, pixel, 0);
    if (layer == 5) return texelFetch(Layer5PosSampler, pixel, 0);
    if (layer == 6) return texelFetch(Layer6PosSampler, pixel, 0);
    if (layer == 7) return texelFetch(Layer7PosSampler, pixel, 0);
    if (layer == 8) return texelFetch(Layer8PosSampler, pixel, 0);
    if (layer == 9) return texelFetch(Layer9PosSampler, pixel, 0);
    if (layer == 10) return texelFetch(Layer10PosSampler, pixel, 0);
    if (layer == 11) return texelFetch(Layer11PosSampler, pixel, 0);
    return vec4(0.0);
}

vec4 fetchLayerNormal(int layer, ivec2 pixel) {
    if (layer == 0) return texelFetch(Layer0NormalSampler, pixel, 0);
    if (layer == 1) return texelFetch(Layer1NormalSampler, pixel, 0);
    if (layer == 2) return texelFetch(Layer2NormalSampler, pixel, 0);
    if (layer == 3) return texelFetch(Layer3NormalSampler, pixel, 0);
    if (layer == 4) return texelFetch(Layer4NormalSampler, pixel, 0);
    if (layer == 5) return texelFetch(Layer5NormalSampler, pixel, 0);
    if (layer == 6) return texelFetch(Layer6NormalSampler, pixel, 0);
    if (layer == 7) return texelFetch(Layer7NormalSampler, pixel, 0);
    if (layer == 8) return texelFetch(Layer8NormalSampler, pixel, 0);
    if (layer == 9) return texelFetch(Layer9NormalSampler, pixel, 0);
    if (layer == 10) return texelFetch(Layer10NormalSampler, pixel, 0);
    if (layer == 11) return texelFetch(Layer11NormalSampler, pixel, 0);
    return vec4(0.0);
}

layout(location = 0) in vec2 texCoord;
layout(location = 0) out vec4 fragColor;

// 真实玻璃折射率（轻微色散：蓝光折射率更高，红光更低）
const float IOR_R = 1.480;
const float IOR_G = 1.500;
const float IOR_B = 1.520;
// 染色玻璃吸收系数以 1/8 格（2 像素 ≈ 12.5cm）为基准标定
const float ABSORPTION_REFERENCE_THICKNESS = 0.125;

struct LayerOptics {
    vec3 transmittance;
    vec3 reflectance;
    vec3 reflection;
    float thickness;
    vec3 normal;
    vec3 incident;
    // 乳白雾化散射（白色染色玻璃）：haze 为散射占比，hazeColor 为散射出的雾白光颜色
    float haze;
    vec3 hazeColor;
};

// 把深度纹理中的设备深度转成沿视线到相机的正距离（与 vanilla oit_common 公式一致）
float linearizeDepth(float deviceDepth) {
    #ifndef RENDERPEARL_DEPTH_IS_ZERO_TO_ONE
    deviceDepth = (deviceDepth - 0.5) * 2.0;
    #endif
    float denom = deviceDepth + ProjMat[2][2];
    return abs(denom) > 1.0e-7 ? ProjMat[3][2] / denom : 1.0e9;
}

vec2 projectToScreen(vec3 viewPoint, vec2 fallback) {
    vec4 clip = ProjMat * vec4(viewPoint, 1.0);
    if (clip.w <= 1.0e-4) {
        return fallback;
    }
    return clip.xy / clip.w * 0.5 + 0.5;
}

// 精确非偏振介质菲涅尔反射率（空气 n=1 入射到折射率 ior 的玻璃）
float fresnelDielectric(float cosI, float ior) {
    float sinI2 = max(1.0 - cosI * cosI, 0.0);
    float sinT2 = sinI2 / (ior * ior);
    float cosT = sqrt(max(1.0 - sinT2, 0.0));
    float rs = (cosI - ior * cosT) / max(cosI + ior * cosT, 1.0e-5);
    float rp = (ior * cosI - cosT) / max(ior * cosI + cosT, 1.0e-5);
    return clamp(0.5 * (rs * rs + rp * rp), 0.0, 1.0);
}

// 平板玻璃双界面光学：
// T/R 为计入前表面菲涅尔反射与玻璃内部多次反射后的总透射/总反射率。
// 吸收使用 Beer-Lambert 定律并随光线在玻璃内的真实路径长度（thickness / cosθt）变化。
void slabChannel(
    float cosI,
    float ior,
    float thickness,
    float sigmaDye,
    float absorptionStrength,
    float fresnelScale,
    out float T,
    out float R
) {
    float sinT2 = max(1.0 - cosI * cosI, 0.0) / (ior * ior);
    float cosT = sqrt(max(1.0 - sinT2, 1.0e-5));
    float pathLength = max(thickness, 0.0) / max(cosT, 1.0e-3);
    float tau = sigmaDye * max(absorptionStrength, 0.0);
    float transmittance = exp(-tau * pathLength);
    float F = clamp(fresnelDielectric(cosI, ior) * fresnelScale, 0.0, 0.9999);
    float oneMinusF = 1.0 - F;
    float denom = max(1.0 - F * F * transmittance * transmittance, 1.0e-5);
    T = oneMinusF * oneMinusF * transmittance / denom;
    R = F + oneMinusF * oneMinusF * F * transmittance * transmittance / denom;
}

// 平行平板双界面折射：
// 入射光在玻璃内偏折为 refracted 方向，走过 thickness / cosθt 到达出射点 X；
// 出射光线恢复为与入射光平行，因此从 X 沿入射方向继续走，与场景背景深度平面相交，
// 得到该像素透过玻璃后真正看到的背景点并投影回屏幕。
//
// 注意：背景深度平面必须取“当前像素对应的场景不透明表面”，不能用折射后屏幕位置
// 重新采样的深度。否则在玻璃后方有方块、树叶、云等深度突变轮廓时，二次深度校正会把
// 射线重新绑到另一个表面上，产生一圈圈弧形/环状折射残影。
vec2 refractedScreenUV(
    vec3 P,
    vec3 incident,
    vec3 N,
    float ior,
    float thickness,
    float refractionStrength,
    vec2 baseUV
) {
    vec3 refracted = refract(incident, N, 1.0 / ior);
    if (dot(refracted, refracted) < 1.0e-6) {
        return baseUV;
    }
    float cosT = max(-dot(refracted, N), 1.0e-4);
    float pathLength = max(thickness, 0.0) / cosT;
    vec3 exitPoint = P + refracted * (pathLength * max(refractionStrength, 0.0));

    float backgroundDepth = linearizeDepth(texture(SceneDepthSampler, baseUV).r);
    if (!(backgroundDepth > 0.0) || backgroundDepth > 1.0e6) {
        return projectToScreen(exitPoint, baseUV);
    }

    float s = (-backgroundDepth - exitPoint.z) / incident.z;
    vec3 backgroundPoint = exitPoint + incident * max(s, 0.0);
    return projectToScreen(backgroundPoint, baseUV);
}

// 前层平板玻璃折射后，位于视深 viewDepth 处的后层物体在屏幕上的落点。
// 用于让后层玻璃的 G-buffer 图像也跟随前层玻璃一起偏移，而不是像贴在屏幕上一样不动。
vec2 refractedScreenUVAtDepth(
    vec3 P,
    vec3 incident,
    vec3 N,
    float ior,
    float thickness,
    float viewDepth,
    float refractionStrength,
    vec2 baseUV
) {
    vec3 refracted = refract(incident, N, 1.0 / ior);
    if (dot(refracted, refracted) < 1.0e-6) {
        return baseUV;
    }
    float cosT = max(-dot(refracted, N), 1.0e-4);
    float pathLength = max(thickness, 0.0) / cosT;
    vec3 exitPoint = P + refracted * (pathLength * max(refractionStrength, 0.0));
    float s = ((-viewDepth) - exitPoint.z) / incident.z;
    vec3 point = exitPoint + incident * max(s, 0.0);
    return projectToScreen(point, baseUV);
}

// 天空/地面环境反射渐变：
// 用 smoothstep 让天顶方向与地平线方向都平滑过渡，避免 sqrt(y) 在地平线附近导数为无穷大，
// 在玻璃面上形成边界清晰的圆饼状/弧形色块。
vec3 environmentColor(vec3 dirWorld) {
    if (dirWorld.y >= 0.0) {
        float up = smoothstep(0.0, 1.0, clamp(dirWorld.y, 0.0, 1.0));
        return mix(SkyHorizon.rgb, SkyZenith.rgb, up);
    }
    float down = smoothstep(0.0, 1.0, clamp(-dirWorld.y, 0.0, 1.0));
    return mix(SkyHorizon.rgb, GroundColor.rgb, down);
}

// 屏幕空间反射：沿反射方向步进，与场景深度比较求交；命中返回 rgb + a=命中权重(0~1)。
//
// 关键点（两类伪影各对应一个原因，改参数时不要破坏）：
// 1. 步长必须保持“固定小步长”。一旦让步长随距离按指数/倍数增长（原来 0.07×1.11，
//    或 0.05×1.08），远处步距变粗，会在深度轮廓上扫描出一圈一圈的环形条纹。
// 2. 步长必须保持“固定小步长”。一旦让步长随距离按指数/倍数增长（原来 0.07×1.11，
//    或 0.05×1.08），远处步距变粗，会在深度轮廓上扫描出一圈一圈的环形条纹。
// 3. 射线追约 13 格内的真实场景：穿透厚度校验 + 距离渐隐 + 屏幕边缘渐隐，
//    未命中或淡出时平滑回退到天空/地面环境反射；更远处不做屏幕空间追踪。
const float SSR_MAX_DISTANCE = 13.0;
const float SSR_HIT_THICKNESS = 0.6;

vec4 traceScreenSpaceReflection(vec3 origin, vec3 direction) {
    const int MAX_STEPS = 110;
    const int REFINE_STEPS = 4;
    const float STEP_SIZE = 0.12;
    float t = 0.06;
    float previousT = 0.06;

    for (int i = 0; i < MAX_STEPS; i++) {
        vec3 point = origin + direction * t;
        if (point.z > -0.05 || t > SSR_MAX_DISTANCE) {
            break;
        }
        vec2 uv = projectToScreen(point, vec2(-1.0));
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
            break;
        }
        float sceneDepth = linearizeDepth(texture(SceneDepthSampler, uv).r);
        float rayDepth = -point.z;
        bool validScene = sceneDepth > 0.0 && sceneDepth < 1.0e6;
        if (validScene && rayDepth >= sceneDepth) {
            // 只接受“刚刚穿到表面前方之后”的命中：若射线一次性穿到表面后方很深，
            // 说明步长跨过了薄物体或打到了远处背景，属于不可信命中，继续前进。
            float penetration = rayDepth - sceneDepth;
            if (penetration <= SSR_HIT_THICKNESS + STEP_SIZE) {
                float lowT = previousT;
                float highT = t;
                vec2 hitUV = uv;
                for (int refine = 0; refine < REFINE_STEPS; refine++) {
                    float midT = (lowT + highT) * 0.5;
                    vec3 midPoint = origin + direction * midT;
                    vec2 midUV = projectToScreen(midPoint, uv);
                    if (midUV.x < 0.0 || midUV.x > 1.0 || midUV.y < 0.0 || midUV.y > 1.0) {
                        break;
                    }
                    float midSceneDepth = linearizeDepth(texture(SceneDepthSampler, midUV).r);
                    float midRayDepth = -midPoint.z;
                    if (midSceneDepth > 0.0 && midSceneDepth < 1.0e6 && midRayDepth >= midSceneDepth) {
                        highT = midT;
                        hitUV = midUV;
                    } else {
                        lowT = midT;
                    }
                }

                // 距离渐隐：越远越不可信，平滑过渡回环境反射
                float distanceFade = 1.0 - smoothstep(SSR_MAX_DISTANCE * 0.5, SSR_MAX_DISTANCE, highT);
                // 屏幕边缘渐隐：避免命中点贴近屏幕边界时被拉成长条
                float edgeFade = smoothstep(0.0, 0.08, hitUV.x) * smoothstep(0.0, 0.08, 1.0 - hitUV.x)
                    * smoothstep(0.0, 0.08, hitUV.y) * smoothstep(0.0, 0.08, 1.0 - hitUV.y);
                float weight = clamp(distanceFade * edgeFade, 0.0, 1.0);
                vec3 hitColor = texture(SceneSampler, clamp(hitUV, vec2(0.001), vec2(0.999))).rgb;
                return vec4(hitColor, weight);
            }
        }
        previousT = t;
        t += STEP_SIZE;
    }
    return vec4(0.0, 0.0, 0.0, 0.0);
}

LayerOptics evaluateLayer(vec3 P, vec3 N, int glassIndex) {
    LayerOptics result;
    vec4 info = GlassInfo[glassIndex];

    vec3 tint = clamp(info.rgb, vec3(0.02), vec3(1.0));
    vec3 sigmaDye = -log(tint) * (info.a / ABSORPTION_REFERENCE_THICKNESS);
    float thickness = max(Params1.y, 0.0);

    vec3 incident = normalize(P);
    vec3 viewDir = -incident;
    vec3 normal = normalize(N);
    float cosI = clamp(dot(normal, viewDir), 0.0, 1.0);

    float TR;
    float TG;
    float TB;
    float RR;
    float RG;
    float RB;
    slabChannel(cosI, IOR_R, thickness, sigmaDye.r, Params1.w, Params0.y, TR, RR);
    slabChannel(cosI, IOR_G, thickness, sigmaDye.g, Params1.w, Params0.y, TG, RG);
    slabChannel(cosI, IOR_B, thickness, sigmaDye.b, Params1.w, Params0.y, TB, RB);

    result.transmittance = vec3(TR, TG, TB);
    result.reflectance = vec3(RR, RG, RB);
    result.thickness = thickness;
    result.normal = normal;
    result.incident = incident;

    // 白色染色玻璃（kind=3）：乳白雾化散射，把一部分透射光变成均匀的雾白散射光，
    // 同时保留吸收与菲涅尔反射，使其与普通玻璃的清透青绿明显区分。
    float kind = GlassAux[glassIndex].x;
    if (kind > 2.5 && kind < 3.5) {
        // 散射光强跟随天空环境亮度：白天接近雾白，夜晚/阴天按天空亮度衰减，避免看起来自发光
        vec3 skyLit = mix(SkyHorizon.rgb, SkyZenith.rgb, 0.35);
        float skyLum = dot(skyLit, vec3(0.299, 0.587, 0.114));
        float ambient = clamp(skyLum / 0.60, 0.0, 1.0);
        result.haze = 0.45;
        result.hazeColor = vec3(0.86, 0.88, 0.90) * ambient;
    } else {
        result.haze = 0.0;
        result.hazeColor = vec3(0.0);
    }

    // 环境反射：优先屏幕空间反射真实场景，未命中回退到天空/地面渐变
    vec3 reflectedView = reflect(incident, normal);
    vec3 reflectedWorld = normalize(
        ViewToWorld0.xyz * reflectedView.x
        + ViewToWorld1.xyz * reflectedView.y
        + ViewToWorld2.xyz * reflectedView.z
    );
    vec3 environment = environmentColor(reflectedWorld);
    vec4 ssr = traceScreenSpaceReflection(P + normal * 0.02, reflectedView);
    // ssr.a 是命中权重（含距离/屏幕边缘渐隐），按权重在真实场景反射与环境反射间平滑混合
    vec3 reflectionColor = mix(environment, ssr.rgb, clamp(ssr.a, 0.0, 1.0));
    result.reflection = reflectionColor * result.reflectance * Params0.z;
    return result;
}

// 单层玻璃作用于其后方颜色：吸收后的透射光 + 菲涅尔反射 + 雾化散射白光
vec3 applyLayer(vec3 behind, LayerOptics layer) {
    float clear = 1.0 - layer.haze;
    return behind * (layer.transmittance * clear) + layer.reflection + layer.hazeColor * layer.haze;
}

vec3 sampleRefractedScene(vec3 P, vec3 incident, vec3 normal, float thickness, vec2 baseUV) {
    vec2 uvR = refractedScreenUV(P, incident, normal, IOR_R, thickness, Params0.x, baseUV);
    vec2 uvG = refractedScreenUV(P, incident, normal, IOR_G, thickness, Params0.x, baseUV);
    vec2 uvB = refractedScreenUV(P, incident, normal, IOR_B, thickness, Params0.x, baseUV);
    return vec3(
        texture(SceneSampler, uvR).r,
        texture(SceneSampler, uvG).g,
        texture(SceneSampler, uvB).b
    );
}

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec4 frontPosition = fetchLayerPosition(0, pixel);
    if (frontPosition.a <= 0.0) {
        discard;
    }
    int frontGlassIndex = int(frontPosition.a + 0.5) - 1;
    if (frontGlassIndex < 0 || frontGlassIndex >= LYYS_GLASS_MAX) {
        discard;
    }
    vec3 frontP = frontPosition.xyz;
    vec3 frontN = fetchLayerNormal(0, pixel).xyz;
    vec2 baseUV = clamp(gl_FragCoord.xy / max(ScreenInfo.xy, vec2(1.0)), vec2(0.001), vec2(0.999));
    LayerOptics front = evaluateLayer(frontP, frontN, frontGlassIndex);

    // 原像素上的玻璃总层数（用于背景净折射厚度）
    int originalLayerCount = 1;
    for (int i = 1; i < LYYS_MAX_LAYERS; i++) {
        if (fetchLayerPosition(i, pixel).a <= 0.0) {
            break;
        }
        originalLayerCount++;
    }

    // 前层玻璃折射后的屏幕落点，后层玻璃按这个落点整体读取：
    // 使用与背景折射相同的 UV，后层玻璃与背景同步偏移；且无论原像素有没有后层玻璃都从落点读取，
    // 玻璃边缘不会因为“原像素没有后层数据”而丢失后面的玻璃。
    vec2 refractedUV = refractedScreenUV(
        frontP, front.incident, front.normal, IOR_G, front.thickness * float(originalLayerCount), Params0.x, baseUV
    );
    ivec2 screenMax = ivec2(ScreenInfo.xy) - ivec2(1);
    ivec2 samplePixel = clamp(ivec2(refractedUV * ScreenInfo.xy), ivec2(0), screenMax);

    // 收集后层玻璃：从折射落点像素读取玻璃层栈。
    // 落点处最靠近相机的层如果与当前前层玻璃处在同一深度（同一块前玻璃面），就跳过它，取它后面的层；
    // 如果落点已经离开前块玻璃、落在别的玻璃上，那层本身就是透过前玻璃看到的后层玻璃，直接使用。
    vec3 layerPositions[LYYS_MAX_LAYERS];
    vec3 layerNormals[LYYS_MAX_LAYERS];
    int layerGlassIndex[LYYS_MAX_LAYERS];
    layerPositions[0] = frontP;
    layerNormals[0] = frontN;
    layerGlassIndex[0] = frontGlassIndex;
    int layerCount = 1;

    int startLayer = 1;
    vec4 sampleFirst = fetchLayerPosition(0, samplePixel);
    if (sampleFirst.a > 0.0 && abs(sampleFirst.z - frontP.z) > 0.75) {
        startLayer = 0;
    }
    for (int i = startLayer; i < LYYS_MAX_LAYERS && layerCount < LYYS_MAX_LAYERS; i++) {
        vec4 position = fetchLayerPosition(i, samplePixel);
        if (position.a <= 0.0) {
            break;
        }
        int glassIndex = int(position.a + 0.5) - 1;
        if (glassIndex < 0 || glassIndex >= LYYS_GLASS_MAX) {
            break;
        }
        layerPositions[layerCount] = position.xyz;
        layerNormals[layerCount] = fetchLayerNormal(i, samplePixel).xyz;
        layerGlassIndex[layerCount] = glassIndex;
        layerCount++;
    }

    // N 层平行玻璃的净折射位移按总厚度（单层厚度 × 层数）计算
    float totalThickness = front.thickness * float(originalLayerCount);
    vec3 refractedScene = sampleRefractedScene(frontP, front.incident, front.normal, totalThickness, baseUV);

    // 从后往前合成：最远层先作用于背景，近层依次叠在上面
    vec3 behind = refractedScene;
    for (int i = layerCount - 1; i >= 1; i--) {
        LayerOptics layer = evaluateLayer(layerPositions[i], layerNormals[i], layerGlassIndex[i]);
        behind = applyLayer(behind, layer);
    }
    vec3 color = applyLayer(behind, front);

    // 距离雾（把视空间位置转回世界方向，保持与地形雾相同的世界坐标距离）
    vec3 worldOffset = ViewToWorld0.xyz * frontP.x + ViewToWorld1.xyz * frontP.y + ViewToWorld2.xyz * frontP.z;
    float sphericalDistance = length(worldOffset);
    float cylindricalDistance = max(length(worldOffset.xz), abs(worldOffset.y));
    float environmentalValue = linear_fog_value(sphericalDistance, FogEnvironmentalStart, FogEnvironmentalEnd);
    float renderDistanceValue = linear_fog_value(cylindricalDistance, FogRenderDistanceStart, FogRenderDistanceEnd);
    float fogValue = max(environmentalValue, renderDistanceValue);
    color = mix(color, FogColor.rgb, fogValue);

    fragColor = vec4(color, 1.0);
}
