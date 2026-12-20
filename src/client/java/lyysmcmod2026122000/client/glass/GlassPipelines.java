package lyysmcmod2026122000.client.glass;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPassLayout;
import com.mojang.renderpearl.api.pipeline.UniformType;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.TerrainRenderPipelineVariant;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

public final class GlassPipelines {
	private static final Logger LOGGER = LogUtils.getLogger();
	public static final String NAMESPACE = "lyys-mc-mod-2026122000";
	/** 最多支持的叠加玻璃层数（与 glass_composite.fsh 中的 LYYS_MAX_LAYERS 保持一致） */
	public static final int MAX_LAYERS = 12;

	// 玻璃 G-buffer：两张 RGBA16F 颜色附件（位置+种类索引 / 法线）+ 深度附件
	public static final RenderPassLayout GLASS_LAYER_LAYOUT = RenderPassLayout.simple(
		"LYYS Glass Layer", GpuFormat.RGBA16_FLOAT, GpuFormat.RGBA16_FLOAT, GpuFormat.D32_FLOAT
	);
	// 自适应层数统计用的低分辨率单通道目标
	public static final RenderPassLayout STATS_LAYOUT = RenderPassLayout.simple(
		"LYYS Glass Stats", GpuFormat.R8_UNORM
	);

	public static final BindGroupLayout GLASS_TABLE = BindGroupLayout.builder()
		.withUniform("GlassTable", UniformType.UNIFORM_BUFFER)
		.build();
	public static final BindGroupLayout GLASS_PARAMS = BindGroupLayout.builder()
		.withUniform("GlassParams", UniformType.UNIFORM_BUFFER)
		.build();
	public static final BindGroupLayout SCENE_SAMPLER = BindGroupLayout.builder()
		.withUniform("SceneSampler", UniformType.COMBINED_IMAGE_SAMPLER)
		.build();
	public static final BindGroupLayout SCENE_DEPTH_SAMPLER = BindGroupLayout.builder()
		.withUniform("SceneDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
		.build();
	public static final BindGroupLayout PREV_POS_SAMPLER = BindGroupLayout.builder()
		.withUniform("PrevPosSampler", UniformType.COMBINED_IMAGE_SAMPLER)
		.build();
	public static final BindGroupLayout PREV_DEPTH_SAMPLER = BindGroupLayout.builder()
		.withUniform("PrevDepthSampler", UniformType.COMBINED_IMAGE_SAMPLER)
		.build();
	/** 合成阶段使用的逐层采样器：Layer{i}PosSampler / Layer{i}NormalSampler */
	public static final BindGroupLayout[] LAYER_POS_SAMPLERS = new BindGroupLayout[MAX_LAYERS];
	public static final BindGroupLayout[] LAYER_NORMAL_SAMPLERS = new BindGroupLayout[MAX_LAYERS];

	static {
		for (int i = 0; i < MAX_LAYERS; i++) {
			LAYER_POS_SAMPLERS[i] = BindGroupLayout.builder()
				.withUniform("Layer" + i + "PosSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.build();
			LAYER_NORMAL_SAMPLERS[i] = BindGroupLayout.builder()
				.withUniform("Layer" + i + "NormalSampler", UniformType.COMBINED_IMAGE_SAMPLER)
				.build();
		}
	}

	private static final DepthStencilState LAYER_DEPTH = new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, true);
	private static final Map<SuppressKey, RenderPipeline> SUPPRESS_CACHE = new ConcurrentHashMap<>();
	private static final Map<LayerKey, RenderPipeline> LAYER_CACHE = new ConcurrentHashMap<>();
	private static volatile RenderPipeline compositePipeline;
	private static volatile RenderPipeline statsPipeline;
	private static volatile boolean statsPipelineFailed;

	private GlassPipelines() {
	}

	public static RenderPipeline suppress(
		final boolean multiDraw,
		final boolean improvedFog,
		final boolean cloudsInFog,
		final boolean wireframe,
		final boolean hasWaterMask
	) {
		SuppressKey key = new SuppressKey(multiDraw, improvedFog, cloudsInFog, wireframe, hasWaterMask);
		return SUPPRESS_CACHE.computeIfAbsent(key, GlassPipelines::buildSuppress);
	}

	public static RenderPipeline layer(final boolean multiDraw, final boolean wireframe, final boolean hasPreviousLayer) {
		LayerKey key = new LayerKey(multiDraw, wireframe, hasPreviousLayer);
		return LAYER_CACHE.computeIfAbsent(key, GlassPipelines::buildLayer);
	}

	public static RenderPipeline composite() {
		RenderPipeline pipeline = compositePipeline;
		if (pipeline == null) {
			pipeline = buildComposite();
			compositePipeline = pipeline;
		}
		return pipeline;
	}

	/** 自适应层数统计管线；创建失败时返回 null（调用方回退到固定层数）。 */
	public static RenderPipeline stats() {
		if (statsPipelineFailed) {
			return null;
		}
		RenderPipeline pipeline = statsPipeline;
		if (pipeline == null) {
			try {
				pipeline = buildStats();
				statsPipeline = pipeline;
			} catch (Throwable t) {
				statsPipelineFailed = true;
				LOGGER.error("LYYS glass stats pipeline unavailable, adaptive layers disabled", t);
				return null;
			}
		}
		return pipeline;
	}

	private static void applyTerrainVertex(final RenderPipeline.Builder builder, final boolean multiDraw) {
		TerrainRenderPipelineVariant variant = TerrainRenderPipelineVariant.TRANSLUCENT;
		int texelSize = BindGroupLayouts.TERRAIN_VERTEX_TEXEL_FORMAT.blockSize();
		builder.withShaderDefine("PER_FACE_INCREMENT", variant.vertexFaceSize() / texelSize)
			.withShaderDefine("PER_BAKED_FACE_INCREMENT", variant.vertexBakedFaceSize() / texelSize)
			.withShaderDefine("PER_BAKED_FACE_VERTEX_INCREMENT", variant.vertexBakedFaceSize() / 4 / texelSize);
		if (multiDraw) {
			builder.withVertexBinding(0, DefaultVertexFormat.CHUNK_DATA_INSTANCED).withShaderDefine("MULTIDRAW_TERRAIN");
		} else {
			builder.withBindGroupLayout(BindGroupLayouts.CHUNK_SECTION);
		}
	}

	private static RenderPipeline buildSuppress(final SuppressKey key) {
		TerrainRenderPipelineVariant variant = TerrainRenderPipelineVariant.TRANSLUCENT;
		RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER0)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.TERRAIN_INFO)
			.withBindGroupLayout(GLASS_TABLE)
			.withVertexShader(shaderId("core/glass_suppress"))
			.withFragmentShader(shaderId("core/glass_suppress"));

		applyTerrainVertex(builder, key.multiDraw);

		if (variant.hasAlphaCutout()) {
			builder.withShaderDefine("ALPHA_CUTOUT", variant.alphaCutoutThreshold());
		}

		if (variant.supportsOit() && key.hasWaterMask) {
			builder.withShaderDefine("CHECK_WATER_MASK").withBindGroupLayout(BindGroupLayouts.WATER_MASK_SAMPLER);
		}

		builder.withBindGroupLayout(BindGroupLayouts.SAMPLER2);
		if (key.improvedFog) {
			builder.withSnippet(RenderPipelines.IMPROVED_FOG_SNIPPET);
		}

		if (!key.wireframe) {
			builder.withColorTargetState(variant.nonOitColorTargetState());
			if (key.cloudsInFog) {
				builder.withSnippet(RenderPipelines.CLOUDS_IN_FOG_SNIPPET);
			}
		} else {
			builder.withPolygonMode(PolygonMode.WIREFRAME).withColorTargetState(ColorTargetState.DEFAULT);
		}

		String path = "pipeline/glass_suppress_translucent"
			+ (key.improvedFog ? "_improved_fog" : "")
			+ (key.cloudsInFog ? "_with_clouds" : "")
			+ (key.multiDraw ? "_multi_draw" : "")
			+ (key.wireframe ? "_wireframe" : "")
			+ (key.hasWaterMask ? "_water_mask" : "");
		builder.withLocation(Identifier.fromNamespaceAndPath(NAMESPACE, path));
		LOGGER.debug("Built LYYS suppress pipeline {}", path);
		return builder.build();
	}

	private static RenderPipeline buildLayer(final LayerKey key) {
		RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.TERRAIN_INFO)
			.withBindGroupLayout(BindGroupLayouts.SAMPLER2)
			.withBindGroupLayout(GLASS_TABLE)
			.withBindGroupLayout(GLASS_PARAMS)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(LAYER_DEPTH)
			.withVertexShader(shaderId("core/glass"))
			.withFragmentShader(shaderId("core/glass_layer"));

		applyTerrainVertex(builder, key.multiDraw);

		if (key.hasPreviousLayer) {
			builder.withShaderDefine("HAS_PREVIOUS_LAYER")
				.withBindGroupLayout(PREV_POS_SAMPLER)
				.withBindGroupLayout(PREV_DEPTH_SAMPLER);
		}

		if (key.wireframe) {
			builder.withPolygonMode(PolygonMode.WIREFRAME);
		}
		builder.withColorTargetState(0, ColorTargetState.DEFAULT).withColorTargetState(1, ColorTargetState.DEFAULT);

		String path = "pipeline/glass_layer"
			+ (key.hasPreviousLayer ? "_peel" : "")
			+ (key.multiDraw ? "_multi_draw" : "")
			+ (key.wireframe ? "_wireframe" : "");
		builder.withLocation(Identifier.fromNamespaceAndPath(NAMESPACE, path));
		LOGGER.debug("Built LYYS glass layer pipeline {}", path);
		return builder.build();
	}

	private static RenderPipeline buildComposite() {
		RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.FOG)
			.withBindGroupLayout(GLASS_TABLE)
			.withBindGroupLayout(GLASS_PARAMS)
			.withBindGroupLayout(SCENE_SAMPLER)
			.withBindGroupLayout(SCENE_DEPTH_SAMPLER);
		for (int i = 0; i < MAX_LAYERS; i++) {
			builder.withBindGroupLayout(LAYER_POS_SAMPLERS[i])
				.withBindGroupLayout(LAYER_NORMAL_SAMPLERS[i]);
		}
		builder.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withVertexShader(shaderId("core/glass_composite"))
			.withFragmentShader(shaderId("core/glass_composite"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withLocation(Identifier.fromNamespaceAndPath(NAMESPACE, "pipeline/glass_composite"));
		LOGGER.debug("Built LYYS glass composite pipeline");
		return builder.build();
	}

	private static RenderPipeline buildStats() {
		RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(GLASS_PARAMS);
		for (int i = 0; i < MAX_LAYERS; i++) {
			builder.withBindGroupLayout(LAYER_POS_SAMPLERS[i]);
		}
		builder.withPrimitiveTopology(PrimitiveTopology.TRIANGLES)
			.withVertexShader(shaderId("core/glass_stats"))
			.withFragmentShader(shaderId("core/glass_stats"))
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withLocation(Identifier.fromNamespaceAndPath(NAMESPACE, "pipeline/glass_stats"));
		LOGGER.debug("Built LYYS glass stats pipeline");
		return builder.build();
	}

	private static Identifier shaderId(final String path) {
		return Identifier.fromNamespaceAndPath(NAMESPACE, path);
	}

	private record SuppressKey(boolean multiDraw, boolean improvedFog, boolean cloudsInFog, boolean wireframe, boolean hasWaterMask) {
	}

	private record LayerKey(boolean multiDraw, boolean wireframe, boolean hasPreviousLayer) {
	}
}