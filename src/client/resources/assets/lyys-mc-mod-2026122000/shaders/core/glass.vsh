#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:globals.glsl>
#include <minecraft:projection.glsl>
#include <minecraft:terrainglobals.glsl>
#include <lyys-mc-mod-2026122000:glass_common.glsl>
#include <lyys-mc-mod-2026122000:glass_vertex.glsl>
#ifndef MULTIDRAW_TERRAIN
    #include <minecraft:chunksection.glsl>
#endif

#ifdef MULTIDRAW_TERRAIN
layout(location = 0) in ivec3 ChunkPosition;
layout(location = 1) in float ChunkVisibility;
layout(location = 2) in ivec2 BufferStartOffsets;
#endif

layout(location = 0) out float sphericalVertexDistance;
layout(location = 1) out float cylindricalVertexDistance;
layout(location = 2) out vec2 texCoord0;
layout(location = 3) out vec3 viewPos;
layout(location = 4) flat out int glassIndex;

void main() {
    VertexData vertexData = decodeVertex(TerrainVertexBuffer, BufferStartOffsets, gl_VertexIndex);

    vec3 pos = vertexData.position + (ChunkPosition - CameraBlockPos) + CameraOffset;
    vec4 viewPosition = ModelViewMat * vec4(pos, 1.0);
    viewPos = viewPosition.xyz;
    gl_Position = ProjMat * viewPosition;

    sphericalVertexDistance = fog_spherical_distance(pos);
    cylindricalVertexDistance = fog_cylindrical_distance(pos);
    texCoord0 = vertexData.UV0;
    // 精灵表查找移到顶点阶段：每个面只做一次，片元阶段直接用插值后的常量
    glassIndex = findGlassIndex(vertexData.UV0);
}