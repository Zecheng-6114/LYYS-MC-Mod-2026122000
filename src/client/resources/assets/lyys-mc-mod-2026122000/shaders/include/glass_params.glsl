#ifndef LYYS_GLASS_PARAMS_GLSL
#define LYYS_GLASS_PARAMS_GLSL

layout(std140) uniform GlassParams {
    vec4 Params0;       // x refraction, y fresnel, z reflection, w dispersion
    vec4 Params1;       // x roughness, y thickness(方块), z reserved(已无表面波纹), w absorption
    vec4 Params2;       // x reserved(已无边缘倒角), y reserved, z time(秒), w reserved
    vec4 SkyHorizon;    // rgb, a = cloudiness(0 晴 ~ 1 雨)
    vec4 SkyZenith;     // rgb, a = dayFactor(0 夜 ~ 1 昼)
    vec4 GroundColor;   // rgb, a = weatherDim
    vec4 SunGlow;       // rgb, a = sunIntensity
    vec4 SunDir;        // xyz 世界空间太阳方向, w = starBrightness
    vec4 ScreenInfo;    // xy 屏幕尺寸, z 时间(秒), w = 当前剥离层预算
    vec4 CameraInfo;    // xyz 相机方块坐标 mod 1024, w reserved
    vec4 ViewToWorld0;  // 视空间 -> 世界空间旋转矩阵的三行（行 r 的第 r 个向量 = 视空间轴在世界空间的方向）
    vec4 ViewToWorld1;
    vec4 ViewToWorld2;
};

// 视空间方向 -> 世界空间方向
vec3 viewToWorldDir(vec3 v) {
    return ViewToWorld0.xyz * v.x + ViewToWorld1.xyz * v.y + ViewToWorld2.xyz * v.z;
}

// 世界空间方向 -> 视空间方向（旋转矩阵正交，转置即可）
vec3 worldToViewDir(vec3 w) {
    return vec3(dot(ViewToWorld0.xyz, w), dot(ViewToWorld1.xyz, w), dot(ViewToWorld2.xyz, w));
}

#endif