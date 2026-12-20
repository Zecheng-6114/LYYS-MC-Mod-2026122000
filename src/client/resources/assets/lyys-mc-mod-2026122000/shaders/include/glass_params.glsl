#ifndef LYYS_GLASS_PARAMS_GLSL
#define LYYS_GLASS_PARAMS_GLSL

layout(std140) uniform GlassParams {
    vec4 Params0;       // x refraction, y fresnel, z reflection
    vec4 Params1;       // y thickness(方块), w absorption
    vec4 SkyHorizon;    // rgb
    vec4 SkyZenith;     // rgb
    vec4 GroundColor;   // rgb
    vec4 ScreenInfo;    // xy 屏幕尺寸, z 时间
    vec4 ViewToWorld0;  // 视空间 -> 世界空间旋转矩阵的三列
    vec4 ViewToWorld1;
    vec4 ViewToWorld2;
};

#endif
