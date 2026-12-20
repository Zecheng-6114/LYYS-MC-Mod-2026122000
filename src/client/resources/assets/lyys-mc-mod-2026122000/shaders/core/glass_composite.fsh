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

// 真实玻璃折射率（轻微色散：蓝光折射率更高，红光更低），色散量由 Params0.w 调制
const float IOR_BASE = 1.500;
const float IOR_DISPERSION_SPREAD = 0.060;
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
// 染色吸收按 1/8 格基准厚度（Beer-Lambert 定律）计算，与几何折射厚度解耦，
// 这样加厚玻璃增强折射视差时不会把染色玻璃压成黑色。
void slabChannel(
    float cosI,
    float ior,
    float sigmaDye,
    float absorptionStrength,
    float fresnelScale,
    out float T,
    out float R
) {
    float sinT2 = max(1.0 - cosI * cosI, 0.0) / (ior * ior);
    float cosT = sqrt(max(1.0 - sinT2, 1.0e-5));
    float opticalPath = ABSORPTION_REFERENCE_THICKNESS / max(cosT, 0.05);
    float transmittance = exp(-sigmaDye * max(absorptionStrength, 0.0) * opticalPath);
    float F = clamp(fresnelDielectric(cosI, ior) * fresnelScale, 0.0, 0.9999);
    float oneMinusF = 1.0 - F;
    float denom = max(1.0 - F * F * transmittance * transmittance, 1.0e-5);
    T = oneMinusF * oneMinusF * transmittance / denom;
    R = F + oneMinusF * oneMinusF * F * transmittance * transmittance / denom;
}

// 平行平板双界面折射：
// 入射光在玻璃内偏折为 refracted 方向，走过 thickness / cosθt 到达出射点 X；
// 出射光线恢复为与入射光平行，整体相当于沿法线方向平移了一小段距离。
//
// 撕裂问题的处理：旧实现用「当前像素背景深度」反算出射光线与背景深度平面的交点，
// 背景深度在相邻方块 / 物体轮廓处是阶跃的，导致每个物体按各自深度取不同偏移量：
// 近处物体被拉走、远处背景几乎不动，两者在轮廓处错开成锯齿状「撕裂」色块。
// 现在改为与背景深度无关的平滑近似：先把出射点投影成屏幕偏移（玻璃面自身的视差偏移），
// 再乘以只依赖玻璃到相机距离的平滑视差系数 Zg / (Zg + REF_DISTANCE)，
// 等价于假定背景在玻璃后方约 REF_DISTANCE 格的均匀参考深度。
// 偏移量在整个玻璃面上连续变化，不再读取背景深度，因此不会在物体轮廓处出现断层。
const float REFRACTION_REFERENCE_DISTANCE = 5.0;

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
    vec2 exitUV = projectToScreen(exitPoint, baseUV);
    float glassDistance = max(-P.z, 0.05);
    float parallax = glassDistance / (glassDistance + REFRACTION_REFERENCE_DISTANCE);
    return baseUV + (exitUV - baseUV) * parallax;
}

float lyysHash12(vec2 p) {
    vec3 p3 = fract(vec3(p.xyx) * 0.1031);
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float lyysValueNoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(
        mix(lyysHash12(i), lyysHash12(i + vec2(1.0, 0.0)), u.x),
        mix(lyysHash12(i + vec2(0.0, 1.0)), lyysHash12(i + vec2(1.0, 1.0)), u.x),
        u.y
    );
}

float lyysFbm3(vec2 p) {
    return 0.55 * lyysValueNoise(p) + 0.30 * lyysValueNoise(p * 2.03 + 7.1) + 0.15 * lyysValueNoise(p * 4.11 + 3.7);
}

// 环境反射：解析天空渐变 + 受光程序化云层 + 地平线以下地面/森林环境色。
// 未命中屏幕空间反射且反射方向投影出屏时使用。
// 注意：不绘制任何自造的太阳盘面/光晕；真正的太阳只来自屏幕空间环境采样所读取的游戏原版天空。
vec3 environmentColor(vec3 dirWorld) {
    vec3 dir = normalize(dirWorld);
    float y = dir.y;
    vec3 env;
    if (y >= 0.0) {
        float up = clamp(y, 0.0, 1.0);
        env = mix(SkyHorizon.rgb, SkyZenith.rgb, pow(up, 0.58));
        // 地平线附近的亮雾霭带，让反射天空有真实的层次过渡
        env += SkyHorizon.rgb * (exp(-up * 16.0) * 0.10 * smoothstep(0.0, 0.04, up));

        // 程序化云层：只根据噪声自身梯度计算明暗受光面，不依赖太阳方向
        float cloudiness = SkyHorizon.a;
        float cloudFade = smoothstep(0.025, 0.24, y);
        if (cloudFade > 0.0 && cloudiness > 0.01) {
            float cloudPlane = max(y, 0.0) + 0.30;
            vec2 cloudUV = dir.xz / cloudPlane * 0.46 + vec2(Params2.z * 0.0036, Params2.z * 0.0012);
            float c = lyysFbm3(cloudUV);
            float cover = smoothstep(0.56 - cloudiness * 0.22, 0.83 - cloudiness * 0.14, c);
            float cLit = lyysFbm3(cloudUV + vec2(0.28, -0.16));
            float lit = clamp((c - cLit) * 3.0 + 0.55, 0.0, 1.0);
            vec3 cloudShade = mix(vec3(0.46, 0.52, 0.62), vec3(0.95, 0.96, 0.98), lit);
            cloudShade = mix(cloudShade, SkyHorizon.rgb, 0.16);
            cloudShade *= mix(0.28, 1.0, SkyZenith.a);
            env = mix(env, cloudShade, cover * cloudFade * (0.52 + 0.48 * cloudiness));
        }
    } else {
        float down = smoothstep(0.0, 1.0, clamp(-y, 0.0, 1.0));
        // 地平线处与天空分支连续衔接（都从 SkyHorizon 出发），向下平滑过渡到地面/森林环境色，
        // 避免地平线处过陡的明暗跳变在倒角反射中被放大成像素噪点
        vec3 ground = mix(SkyHorizon.rgb, GroundColor.rgb, smoothstep(0.0, 0.55, down));
        env = mix(ground, GroundColor.rgb * 0.72, pow(down, 1.4));
    }
    return env;
}

// 屏幕空间环境采样：把反射方向投影到屏幕远端，直接读取主画面里真实的天空 / 云 / 远山颜色。
// 让环境反射与 vanilla 天空盒（太阳、晚霞、真实云层）完全一致，只有投影出屏时才回退解析天空。
vec3 sampleScreenEnvironment(vec3 origin, vec3 dirView, out float weight) {
    weight = 0.0;
    vec3 farPoint = origin + dirView * 600.0;
    vec4 clip = ProjMat * vec4(farPoint, 1.0);
    if (clip.w <= 1.0e-4) {
        return vec3(0.0);
    }
    vec2 uv = clip.xy / clip.w * 0.5 + 0.5;
    vec2 edge = smoothstep(vec2(0.0), vec2(0.10), uv) * smoothstep(vec2(0.0), vec2(0.10), vec2(1.0) - uv);
    weight = clamp(edge.x * edge.y, 0.0, 1.0);
    if (weight <= 0.0) {
        return vec3(0.0);
    }
    vec2 safeUv = clamp(uv, vec2(0.002), vec2(0.998));
    // 直接读取反射方向在屏幕上的落点颜色：天空、云、树、地面都取真实画面。
    // 玻璃是平面正方体、无倒角无波纹，反射方向逐像素平滑变化，不再有旧版高频扭动采样造成的噪点；
    // 向下反射也能取到真实地面/树影，不再退回凭空捏造的深色地面，避免远景玻璃边缘出现不知名暗块。
    return texture(SceneSampler, safeUv).rgb;
}

// 屏幕空间反射：指数增长步长（84 步覆盖约 56 格）+ 深度差减速 + 穿透校验 + 8 次二分精化 + 距离/屏幕边缘渐隐。
// 起始位置带像素级 IGN 抖动以打散条带伪影；未命中时由调用方平滑回退到环境反射。
const float SSR_MAX_DISTANCE = 56.0;

vec4 traceScreenSpaceReflection(vec3 origin, vec3 direction, float jitter) {
    const int MAX_STEPS = 84;
    const int REFINE_STEPS = 8;
    float t = 0.03 + jitter * 0.04;
    float previousT = 0.0;

    for (int i = 0; i < MAX_STEPS; i++) {
        if (t > SSR_MAX_DISTANCE) {
            break;
        }
        vec3 point = origin + direction * t;
        if (point.z > -0.05) {
            break;
        }
        vec2 uv = projectToScreen(point, vec2(-1.0));
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
            break;
        }
        float sceneDepth = linearizeDepth(texture(SceneDepthSampler, uv).r);
        float rayDepth = -point.z;
        bool validScene = sceneDepth > 0.0 && sceneDepth < 1.0e6;
        float growStep = clamp(0.045 + t * 0.070, 0.045, 1.8);
        float stepSize = growStep;
        if (validScene) {
            float gap = sceneDepth - rayDepth;
            // 光线还在场景表面前方时，按剩余深度差加速靠近，但不超过当前指数步长
            if (gap >= 0.0) {
                stepSize = clamp(gap * 0.25 / max(-direction.z, 0.25), 0.045, growStep);
            }
        }
        if (validScene && rayDepth >= sceneDepth) {
            // 一旦步进点落到场景表面之后，就与上一步（仍在表面前方）做二分精化收敛回入射点。
            // 不再因为单步“穿透深度过大”而整条光线判丢：斜视反射细柱时射线弦长长，步长大的中远段
            // 经常一次跨过整根柱子，丢弃会在反射里留下大片空洞和散点；二分总能从前后两个端点找回表面。
            {
                float lowT = previousT;
                float highT = t;
                vec2 hitUV = uv;
                for (int refine = 0; refine < REFINE_STEPS; refine++) {
                    float midT = (lowT + highT) * 0.5;
                    vec3 midPoint = origin + direction * midT;
                    vec2 midUV = projectToScreen(midPoint, hitUV);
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

                float distanceFade = 1.0 - smoothstep(SSR_MAX_DISTANCE * 0.62, SSR_MAX_DISTANCE, highT);
                float edgeFade = smoothstep(0.0, 0.06, hitUV.x) * smoothstep(0.0, 0.06, 1.0 - hitUV.x)
                    * smoothstep(0.0, 0.06, hitUV.y) * smoothstep(0.0, 0.06, 1.0 - hitUV.y);
                float weight = clamp(distanceFade * edgeFade, 0.0, 1.0);
                // 轮廓抗锯齿：反射命中点若落在屏幕空间深度突变边缘（细柱/栏杆/方块轮廓），
                // 单像素采样会在“命中物体”和“漏到背景”之间抖动产生噪点；按邻域深度差平滑退回到环境反射。
                vec2 texel = vec2(1.0 / max(ScreenInfo.x, 1.0), 1.0 / max(ScreenInfo.y, 1.0));
                float centerD = linearizeDepth(texture(SceneDepthSampler, hitUV).r);
                float nL = linearizeDepth(texture(SceneDepthSampler, clamp(hitUV - vec2(texel.x, 0.0), vec2(0.001), vec2(0.999))).r);
                float nR = linearizeDepth(texture(SceneDepthSampler, clamp(hitUV + vec2(texel.x, 0.0), vec2(0.001), vec2(0.999))).r);
                float nU = linearizeDepth(texture(SceneDepthSampler, clamp(hitUV - vec2(0.0, texel.y), vec2(0.001), vec2(0.999))).r);
                float nD = linearizeDepth(texture(SceneDepthSampler, clamp(hitUV + vec2(0.0, texel.y), vec2(0.001), vec2(0.999))).r);
                float dMin = min(min(nL, nR), min(nU, nD));
                float dMax = max(max(nL, nR), max(nU, nD));
                float depthEdge = (dMax - dMin) / max(centerD, 0.001);
                weight *= 1.0 - smoothstep(0.06, 0.35, depthEdge);

                vec2 safeUV = clamp(hitUV, vec2(0.001), vec2(0.999));
                vec3 hitColor = texture(SceneSampler, safeUV).rgb;
                // 轻微粗糙度：对命中点周边做小范围十字柔化
                float rough = clamp(Params1.x, 0.0, 1.0);
                if (rough > 0.001) {
                    vec2 spread = texel * (1.6 + 14.0 * rough + 8.0 * rough * clamp(highT * 0.05, 0.0, 1.0));
                    vec3 blur = texture(SceneSampler, clamp(safeUV + vec2(spread.x, 0.0), vec2(0.001), vec2(0.999))).rgb
                        + texture(SceneSampler, clamp(safeUV - vec2(spread.x, 0.0), vec2(0.001), vec2(0.999))).rgb
                        + texture(SceneSampler, clamp(safeUV + vec2(0.0, spread.y), vec2(0.001), vec2(0.999))).rgb
                        + texture(SceneSampler, clamp(safeUV - vec2(0.0, spread.y), vec2(0.001), vec2(0.999))).rgb;
                    hitColor = mix(hitColor, blur * 0.25, clamp(0.25 + rough * 5.0, 0.0, 1.0));
                }
                return vec4(hitColor, weight);
            }
        }
        previousT = t;
        t += stepSize;
    }
    return vec4(0.0, 0.0, 0.0, 0.0);
}

LayerOptics evaluateLayer(vec3 P, vec3 N, int glassIndex, float perturbMagnitude) {
    LayerOptics result;
    vec4 info = GlassInfo[glassIndex];

    vec3 tint = clamp(info.rgb, vec3(0.02), vec3(1.0));
    vec3 sigmaDye = -log(tint) * (info.a / ABSORPTION_REFERENCE_THICKNESS);
    float thickness = max(Params1.y, 0.0);

    vec3 incident = normalize(P);
    vec3 viewDir = -incident;
    vec3 normal = normalize(N);
    float cosI = clamp(dot(normal, viewDir), 0.0, 1.0);

    float disp = Params0.w * IOR_DISPERSION_SPREAD;
    float iorR = IOR_BASE - disp;
    float iorG = IOR_BASE;
    float iorB = IOR_BASE + disp;

    float TR;
    float TG;
    float TB;
    float RR;
    float RG;
    float RB;
    slabChannel(cosI, iorR, sigmaDye.r, Params1.w, Params0.y, TR, RR);
    slabChannel(cosI, iorG, sigmaDye.g, Params1.w, Params0.y, TG, RG);
    slabChannel(cosI, iorB, sigmaDye.b, Params1.w, Params0.y, TB, RB);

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
        result.haze = 0.44;
        result.hazeColor = vec3(0.86, 0.88, 0.90) * ambient;
    } else {
        result.haze = 0.0;
        result.hazeColor = vec3(0.0);
    }

    // 环境反射：优先屏幕空间反射真实场景，未命中时把反射方向投影到屏幕采样真实天空/远山，
    // 投影出屏时才回退到解析天空环境反射
    vec3 reflectedView = reflect(incident, normal);
    vec3 reflectedWorld = viewToWorldDir(reflectedView);
    vec3 environment = environmentColor(reflectedWorld);
    float screenEnvWeight = 0.0;
    vec3 screenEnv = sampleScreenEnvironment(P + normal * 0.04, reflectedView, screenEnvWeight);
    environment = mix(environment, screenEnv, screenEnvWeight);
    float pixelJitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
    vec4 ssr = traceScreenSpaceReflection(P + normal * 0.022, reflectedView, pixelJitter);
    // ssr.a 是命中权重（含距离/屏幕边缘渐隐），按权重在真实场景反射与环境反射间平滑混合；
    // 倒角/强法线扰动区域反射方向变化极快，SSR 单像素命中会抖动成噪点，这里平滑退回到环境反射
    float ssrStability = 1.0 - smoothstep(0.14, 0.50, perturbMagnitude);
    vec3 reflectionColor = mix(environment, ssr.rgb, clamp(ssr.a, 0.0, 1.0) * ssrStability);
    result.reflection = reflectionColor * result.reflectance * Params0.z;
    return result;
}

// 单层玻璃作用于其后方颜色：吸收后的透射光 + 菲涅尔反射 + 雾化散射白光
vec3 applyLayer(vec3 behind, LayerOptics layer) {
    float clear = 1.0 - layer.haze;
    return behind * (layer.transmittance * clear) + layer.reflection + layer.hazeColor * layer.haze;
}

vec3 sampleRefractedScene(vec3 P, vec3 incident, vec3 normal, float thickness, vec2 baseUV) {
    float disp = Params0.w * IOR_DISPERSION_SPREAD;
    vec2 uvR = refractedScreenUV(P, incident, normal, IOR_BASE - disp, thickness, Params0.x, baseUV);
    vec2 uvG = refractedScreenUV(P, incident, normal, IOR_BASE, thickness, Params0.x, baseUV);
    vec2 uvB = refractedScreenUV(P, incident, normal, IOR_BASE + disp, thickness, Params0.x, baseUV);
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
    // 本帧实际渲染的剥离层数（由 CPU 自适应预算写入；超出预算的层不参与合成）
    int layerBudget = clamp(int(ScreenInfo.w + 0.5), 1, LYYS_MAX_LAYERS);

    vec3 frontP = frontPosition.xyz;
    vec4 frontNormalData = fetchLayerNormal(0, pixel);
    vec3 frontN = frontNormalData.xyz;
    float frontPerturb = frontNormalData.w;
    vec2 baseUV = clamp(gl_FragCoord.xy / max(ScreenInfo.xy, vec2(1.0)), vec2(0.001), vec2(0.999));
    LayerOptics front = evaluateLayer(frontP, frontN, frontGlassIndex, frontPerturb);

    // 原像素上的玻璃总层数（用于背景净折射厚度）
    int originalLayerCount = 1;
    for (int i = 1; i < layerBudget; i++) {
        if (fetchLayerPosition(i, pixel).a <= 0.0) {
            break;
        }
        originalLayerCount++;
    }

    // 后层玻璃按折射落点读取，使双层玻璃与背景同步位移；但落点必须校验为同一玻璃面
    // 或确实位于前玻璃后方的另一块玻璃，否则跨到相邻/前方玻璃块会把别人的表面误叠成后层。
    vec2 refractedUV = refractedScreenUV(
        frontP, front.incident, front.normal, IOR_BASE, front.thickness * float(originalLayerCount), Params0.x, baseUV
    );
    ivec2 screenMax = ivec2(ScreenInfo.xy) - ivec2(1);
    ivec2 samplePixel = clamp(ivec2(refractedUV * ScreenInfo.xy), ivec2(0), screenMax);

    vec3 layerPositions[LYYS_MAX_LAYERS];
    vec3 layerNormals[LYYS_MAX_LAYERS];
    float layerPerturb[LYYS_MAX_LAYERS];
    int layerGlassIndex[LYYS_MAX_LAYERS];
    layerPositions[0] = frontP;
    layerNormals[0] = frontN;
    layerPerturb[0] = frontPerturb;
    layerGlassIndex[0] = frontGlassIndex;
    int layerCount = 1;

    ivec2 sourcePixel = pixel;
    int startLayer = 1;
    vec4 sampledFirst = fetchLayerPosition(0, samplePixel);
    if (sampledFirst.a > 0.0) {
        vec4 sampledNormal = fetchLayerNormal(0, samplePixel);
        float planeOffset = dot(sampledFirst.xyz - frontP, frontN);
        bool parallelFace = abs(dot(sampledNormal.xyz, frontN)) > 0.995;
        if (abs(planeOffset) <= 0.08 && parallelFace) {
            // 同一玻璃面上的相邻玻璃块：落点处层数必须与本像素一致，否则退回本像素层栈
            int sampledLayers = 1;
            for (int i = 1; i < layerBudget; i++) {
                if (fetchLayerPosition(i, samplePixel).a <= 0.0) {
                    break;
                }
                sampledLayers++;
            }
            if (sampledLayers == originalLayerCount) {
                sourcePixel = samplePixel;
                startLayer = 1;
            }
        } else if (planeOffset <= -0.15 && parallelFace) {
            // 落点落在前玻璃后方的另一块平行玻璃上：从该像素最近层开始收集
            sourcePixel = samplePixel;
            startLayer = 0;
        }
    }

    for (int i = startLayer; i < layerBudget && layerCount < LYYS_MAX_LAYERS; i++) {
        vec4 position = fetchLayerPosition(i, sourcePixel);
        if (position.a <= 0.0) {
            break;
        }
        int glassIndex = int(position.a + 0.5) - 1;
        if (glassIndex < 0 || glassIndex >= LYYS_GLASS_MAX) {
            break;
        }
        layerPositions[layerCount] = position.xyz;
        vec4 normalData = fetchLayerNormal(i, sourcePixel);
        layerNormals[layerCount] = normalData.xyz;
        layerPerturb[layerCount] = normalData.w;
        layerGlassIndex[layerCount] = glassIndex;
        layerCount++;
    }

    // N 层平行玻璃的净折射位移按总厚度（单层厚度 × 层数）计算
    float totalThickness = front.thickness * float(originalLayerCount);
    vec3 refractedScene = sampleRefractedScene(frontP, front.incident, front.normal, totalThickness, baseUV);

    // 从后往前合成：最远层先作用于背景，近层依次叠在上面
    vec3 behind = refractedScene;
    for (int i = layerCount - 1; i >= 1; i--) {
        LayerOptics layer = evaluateLayer(layerPositions[i], layerNormals[i], layerGlassIndex[i], layerPerturb[i]);
        behind = applyLayer(behind, layer);
    }
    vec3 color = applyLayer(behind, front);

    // 距离雾（把视空间位置转回世界方向，保持与地形雾相同的世界坐标距离）
    vec3 worldOffset = viewToWorldDir(frontP);
    float sphericalDistance = length(worldOffset);
    float cylindricalDistance = max(length(worldOffset.xz), abs(worldOffset.y));
    float environmentalValue = linear_fog_value(sphericalDistance, FogEnvironmentalStart, FogEnvironmentalEnd);
    float renderDistanceValue = linear_fog_value(cylindricalDistance, FogRenderDistanceStart, FogRenderDistanceEnd);
    float fogValue = max(environmentalValue, renderDistanceValue);
    color = mix(color, FogColor.rgb, fogValue);

    // 轻微抖动，消除天空渐变等大面积平滑区域在 8bit 输出上的色带
    float dither = (lyysHash12(gl_FragCoord.xy + fract(Params2.z) * 61.0) - 0.5) / 255.0;
    fragColor = vec4(color + dither, 1.0);
}