package lyysmcmod2026122000.client.glass;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public final class GlassRenderer {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final int TABLE_BYTES = GlassSpriteTable.TABLE_BYTES;
	private static final int PARAMS_BYTES = 9 * 16;
	private static final int ATTACHMENT_USAGE = GpuTexture.USAGE_COPY_DST
		| GpuTexture.USAGE_COPY_SRC
		| GpuTexture.USAGE_TEXTURE_BINDING
		| GpuTexture.USAGE_RENDER_ATTACHMENT;

	private static @Nullable GpuBuffer tableBuffer;
	private static @Nullable GpuBuffer paramsBuffer;
	private static @Nullable GpuBufferSlice tableSlice;
	private static @Nullable GpuBufferSlice paramsSlice;
	private static @Nullable TextureTarget sceneTarget;
	private static final int MAX_LAYERS = GlassPipelines.MAX_LAYERS;
	private static final LayerTarget[] LAYERS = new LayerTarget[MAX_LAYERS];
	// 深度剥离只需要“当前层”和“上一层”的深度，两块深度缓冲乒乓复用，避免每层都占一张 D32F
	private static final DepthTarget DEPTH_A = new DepthTarget("lyys_glass_depth_a");
	private static final DepthTarget DEPTH_B = new DepthTarget("lyys_glass_depth_b");
	private static @Nullable Capture capture;
	/** 当前正在渲染的剥离层索引（0 = 最近层），-1 表示未处于玻璃剥离 Pass */
	private static int activeLayer = -1;
	private static @Nullable String lastError;

	static {
		for (int i = 0; i < MAX_LAYERS; i++) {
			LAYERS[i] = new LayerTarget("LYYS Glass Layer " + i);
		}
	}

	private GlassRenderer() {
	}

	private record Capture(
		ChunkSectionsToRender chunkSections,
		ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFog,
		boolean hasWaterMask
	) {
	}

	/** 返回当前正在渲染的玻璃剥离层索引（0 起）；未处于剥离 Pass 时返回 -1。 */
	public static int activeLayerPass() {
		return activeLayer;
	}

	public static void prepareFrame() {
		if (!GlassConfig.get().enabled) {
			return;
		}

		try {
			ensureUniformBuffers();
			ByteBuffer table = GlassSpriteTable.build();
			RenderSystem.getDevice().createCommandEncoder().writeToBuffer(tableSlice, table);
		} catch (Throwable t) {
			reportError("prepareFrame", t);
		}
	}

	public static void onClassicTransparency(
		final ChunkSectionsToRender chunkSections,
		final ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFog,
		final boolean hasWaterMask,
		final RenderPass renderPass
	) {
		capture = new Capture(chunkSections, improvedFog, hasWaterMask);

		if (!GlassConfig.get().enabled) {
			return;
		}

		try {
			ensureUniformBuffers();
			if (tableSlice != null) {
				renderPass.setUniform("GlassTable", tableSlice);
			}
		} catch (Throwable t) {
			reportError("onClassicTransparency", t);
		}
	}

	public static void onAfterMainPass(final LevelRenderer levelRenderer, final @Nullable GpuSampler chunkLayerSampler) {
		Capture current = capture;
		capture = null;

		try {
			runGlassPass(current, chunkLayerSampler);
		} catch (Throwable t) {
			activeLayer = -1;
			reportError("glass pass", t);
		} finally {
			// 方块轮廓被延后到这里补画：合成已采完干净场景，轮廓也不会被反射 / 折射纳入
			DeferredShapeOutlines.replay();
		}
	}

	private static void runGlassPass(final @Nullable Capture current, final @Nullable GpuSampler chunkLayerSampler) {
		if (current == null || !GlassConfig.get().enabled || chunkLayerSampler == null) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft.level == null) {
			return;
		}

		ensureUniformBuffers();
		RenderTarget mainTarget = minecraft.gameRenderer.mainRenderTarget();
		int width = mainTarget.width;
		int height = mainTarget.height;
		if (width <= 0 || height <= 0 || tableSlice == null || paramsSlice == null) {
			return;
		}

		ensureSceneTarget(width, height);
		for (int i = 0; i < MAX_LAYERS; i++) {
			LAYERS[i].ensure(width, height);
		}
		DEPTH_A.ensure(width, height);
		DEPTH_B.ensure(width, height);
		ByteBuffer params = buildParams(minecraft, width, height);
		RenderSystem.getDevice().createCommandEncoder().writeToBuffer(paramsSlice, params);
		sceneTarget.copyColorFrom(mainTarget);
		sceneTarget.copyDepthFrom(mainTarget);

		GpuTextureView blockAtlas = minecraft.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).textureView();
		GpuSampler linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);

		// 深度剥离：第 0 遍取最近一层玻璃；第 k 遍剔除位于第 k-1 层之前/同层的片元，
		// 剩下的玻璃中最靠前的即第 k 层。最多支持 MAX_LAYERS 层，超出的更深玻璃不再显示。
		for (int i = 0; i < MAX_LAYERS; i++) {
			LayerTarget layer = LAYERS[i];
			DepthTarget currentDepth = (i % 2 == 0) ? DEPTH_A : DEPTH_B;
			DepthTarget previousDepth = (i % 2 == 0) ? DEPTH_B : DEPTH_A;

			// 每层深度缓冲先装入场景不透明深度：既用来剔除被不透明物体遮挡的玻璃，
			// 也保证深度测试只在“场景表面前方”的玻璃片元之间比较。
			RenderSystem.getDevice()
				.createCommandEncoder()
				.copyTextureToTexture(sceneTarget.getDepthTexture(), currentDepth.depth, 0, 0, 0, 0, 0, width, height);

			RenderPassDescriptor.Builder layerBuilder = RenderPassDescriptor.builder(
				() -> layer.label, GlassPipelines.GLASS_LAYER_LAYOUT
			);
			layerBuilder.withAttachment(layer.color0View, new Vector4f(0.0f, 0.0f, 0.0f, 0.0f));
			layerBuilder.withAttachment(layer.color1View, new Vector4f(0.0f, 0.0f, 0.0f, 0.0f));
			layerBuilder.withAttachment(currentDepth.depthView);
			try (RenderPass layerPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(layerBuilder.build())) {
				RenderSystem.bindDefaultUniforms(layerPass);
				layerPass.setUniform("GlassTable", tableSlice);
				if (i > 0) {
					// 上一层的位置与深度用于本层的深度剥离剔除
					layerPass.setUniform("PrevPosSampler", LAYERS[i - 1].color0View, nearestSampler);
					layerPass.setUniform("PrevDepthSampler", previousDepth.depthView, nearestSampler);
				}

				activeLayer = i;
				try {
					renderGroup(current, layerPass, chunkLayerSampler, blockAtlas);
				} finally {
					activeLayer = -1;
				}
			}
		}

		// 全屏合成：从最远一层到最近一层依次叠加折射、吸收、菲涅尔与反射
		try (RenderPass compositePass = RenderSystem.getDevice()
			.createCommandEncoder()
			.createRenderPass(
				() -> "LYYS Glass Composite",
				RenderPassLayouts.COLOR_ONLY,
				mainTarget.getColorTextureView()
			)) {
			RenderSystem.bindDefaultUniforms(compositePass);
			compositePass.setPipeline(RenderSystem.getCompiledPipeline(GlassPipelines.composite(), compositePass.activeSubpass()));
			compositePass.setUniform("GlassTable", tableSlice);
			compositePass.setUniform("GlassParams", paramsSlice);
			compositePass.setUniform("SceneSampler", sceneTarget.getColorTextureView(), linearSampler);
			compositePass.setUniform("SceneDepthSampler", sceneTarget.getDepthTextureView(), nearestSampler);
			for (int i = 0; i < MAX_LAYERS; i++) {
				compositePass.setUniform("Layer" + i + "PosSampler", LAYERS[i].color0View, nearestSampler);
				compositePass.setUniform("Layer" + i + "NormalSampler", LAYERS[i].color1View, nearestSampler);
			}
			compositePass.draw(3, 1, 0, 0);
		}
	}

	private static void renderGroup(
		final Capture capture,
		final RenderPass renderPass,
		final GpuSampler chunkLayerSampler,
		final GpuTextureView blockAtlas
	) {
		capture.chunkSections.renderGroup(
			ChunkSectionLayerGroup.TRANSLUCENT,
			renderPass,
			chunkLayerSampler,
			blockAtlas,
			null,
			false,
			false
		);
	}

	private static void ensureUniformBuffers() {
		if (tableBuffer == null || tableBuffer.isClosed()) {
			tableBuffer = RenderSystem.getDevice().createBuffer(
				() -> "LYYS Glass Table",
				GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
				TABLE_BYTES
			);
			tableSlice = tableBuffer.slice();
		}
		if (paramsBuffer == null || paramsBuffer.isClosed()) {
			paramsBuffer = RenderSystem.getDevice().createBuffer(
				() -> "LYYS Glass Params",
				GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
				PARAMS_BYTES
			);
			paramsSlice = paramsBuffer.slice();
		}
	}

	private static void ensureSceneTarget(final int width, final int height) {
		if (sceneTarget == null) {
			sceneTarget = new TextureTarget("lyys_glass_scene", width, height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
		} else if (sceneTarget.width != width || sceneTarget.height != height) {
			sceneTarget.resize(width, height);
		}
	}

	private static ByteBuffer buildParams(final Minecraft minecraft, final int width, final int height) {
		GlassConfig config = GlassConfig.get();
		GameRenderState renderState = minecraft.gameRenderer.gameRenderState();
		SkyRenderState sky = renderState.levelRenderState.skyRenderState;

		Vector3fc skyColorVec = sky.skyColor;
		float skyR = skyColorVec != null ? clamp(skyColorVec.x(), 0.0f, 2.0f) : 0.30f;
		float skyG = skyColorVec != null ? clamp(skyColorVec.y(), 0.0f, 2.0f) : 0.45f;
		float skyB = skyColorVec != null ? clamp(skyColorVec.z(), 0.0f, 2.0f) : 0.70f;

		Vector4fc sunsetVec = sky.sunriseAndSunsetColor;
		float sunsetR = sunsetVec != null ? clamp(sunsetVec.x(), 0.0f, 2.0f) : 0.0f;
		float sunsetG = sunsetVec != null ? clamp(sunsetVec.y(), 0.0f, 2.0f) : 0.0f;
		float sunsetB = sunsetVec != null ? clamp(sunsetVec.z(), 0.0f, 2.0f) : 0.0f;
		float sunsetA = sunsetVec != null ? clamp(sunsetVec.w(), 0.0f, 1.0f) : 0.0f;

		// rainBrightness 在 vanilla 中等于 1 - rainLevel（1 = 晴天，0 = 暴雨），阴雨时天空反射变暗
		float clearSky = clamp(sky.rainBrightness, 0.0f, 1.0f);
		float weatherDim = 0.60f + 0.40f * clearSky;

		float horizonR = clamp((skyR * 1.08f + sunsetR * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float horizonG = clamp((skyG * 1.08f + sunsetG * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float horizonB = clamp((skyB * 1.08f + sunsetB * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float zenithR = clamp(skyR * 0.92f * weatherDim, 0.0f, 2.0f);
		float zenithG = clamp(skyG * 0.92f * weatherDim, 0.0f, 2.0f);
		float zenithB = clamp(skyB * 0.92f * weatherDim, 0.0f, 2.0f);

		// viewRotationMatrix 是 world -> view 的旋转矩阵，其转置即为 view -> world（三列 = 原矩阵的三行）
		Matrix4fc viewRotation = renderState.levelRenderState.cameraRenderState.viewRotationMatrix;

		ByteBuffer buffer = ByteBuffer.allocateDirect(PARAMS_BYTES).order(ByteOrder.nativeOrder());
		// Params0：x refraction, y fresnel, z reflection
		buffer.putFloat(config.refraction);
		buffer.putFloat(config.fresnel);
		buffer.putFloat(config.reflection);
		buffer.putFloat(0.0f);
		// Params1：y thickness, w absorption
		buffer.putFloat(0.0f);
		buffer.putFloat(config.thickness);
		buffer.putFloat(0.0f);
		buffer.putFloat(config.absorption);
		// SkyHorizon
		buffer.putFloat(horizonR);
		buffer.putFloat(horizonG);
		buffer.putFloat(horizonB);
		buffer.putFloat(1.0f);
		// SkyZenith
		buffer.putFloat(zenithR);
		buffer.putFloat(zenithG);
		buffer.putFloat(zenithB);
		buffer.putFloat(1.0f);
		// GroundColor
		buffer.putFloat(horizonR * 0.28f);
		buffer.putFloat(horizonG * 0.28f);
		buffer.putFloat(horizonB * 0.28f);
		buffer.putFloat(1.0f);
		// ScreenInfo
		buffer.putFloat(width);
		buffer.putFloat(height);
		buffer.putFloat((System.currentTimeMillis() % 1_000_000L) / 1000.0f);
		buffer.putFloat(1.0f);
		// ViewToWorld0..2
		buffer.putFloat(viewRotation.m00());
		buffer.putFloat(viewRotation.m01());
		buffer.putFloat(viewRotation.m02());
		buffer.putFloat(0.0f);
		buffer.putFloat(viewRotation.m10());
		buffer.putFloat(viewRotation.m11());
		buffer.putFloat(viewRotation.m12());
		buffer.putFloat(0.0f);
		buffer.putFloat(viewRotation.m20());
		buffer.putFloat(viewRotation.m21());
		buffer.putFloat(viewRotation.m22());
		buffer.putFloat(0.0f);
		buffer.flip();
		return buffer;
	}

	private static void reportError(final String phase, final Throwable t) {
		String message = phase + ": " + t.getClass().getName() + ": " + t.getMessage();
		if (!message.equals(lastError)) {
			lastError = message;
			LOGGER.error("LYYS glass {} failed", phase, t);
		}
	}

	private static float clamp(final float v, final float min, final float max) {
		return v < min ? min : (v > max ? max : v);
	}

	/** 玻璃层 G-buffer：两张 RGBA16F 颜色纹理（视空间位置+种类索引 / 视空间法线）。 */
	private static final class LayerTarget {
		private final String label;
		private int width;
		private int height;
		@Nullable GpuTexture color0;
		@Nullable GpuTexture color1;
		@Nullable GpuTextureView color0View;
		@Nullable GpuTextureView color1View;

		private LayerTarget(final String label) {
			this.label = label;
		}

		private void ensure(final int width, final int height) {
			if (width == this.width && height == this.height && this.color0 != null) {
				return;
			}
			close();
			var device = RenderSystem.getDevice();
			this.color0 = device.createTexture(() -> this.label + " / Color0", ATTACHMENT_USAGE, GpuFormat.RGBA16_FLOAT, width, height, 1, 1);
			this.color1 = device.createTexture(() -> this.label + " / Color1", ATTACHMENT_USAGE, GpuFormat.RGBA16_FLOAT, width, height, 1, 1);
			this.color0View = device.createTextureView(this.color0);
			this.color1View = device.createTextureView(this.color1);
			this.width = width;
			this.height = height;
		}

		private void close() {
			if (this.color0View != null) {
				this.color0View.close();
				this.color0View = null;
			}
			if (this.color1View != null) {
				this.color1View.close();
				this.color1View = null;
			}
			if (this.color0 != null) {
				this.color0.close();
				this.color0 = null;
			}
			if (this.color1 != null) {
				this.color1.close();
				this.color1 = null;
			}
			this.width = 0;
			this.height = 0;
		}
	}

	/** 深度剥离用的 D32F 深度缓冲（两块乒乓复用）。 */
	private static final class DepthTarget {
		private final String label;
		private int width;
		private int height;
		@Nullable GpuTexture depth;
		@Nullable GpuTextureView depthView;

		private DepthTarget(final String label) {
			this.label = label;
		}

		private void ensure(final int width, final int height) {
			if (width == this.width && height == this.height && this.depth != null) {
				return;
			}
			close();
			var device = RenderSystem.getDevice();
			this.depth = device.createTexture(() -> this.label, ATTACHMENT_USAGE, GpuFormat.D32_FLOAT, width, height, 1, 1);
			this.depthView = device.createTextureView(this.depth);
			this.width = width;
			this.height = height;
		}

		private void close() {
			if (this.depthView != null) {
				this.depthView.close();
				this.depthView = null;
			}
			if (this.depth != null) {
				this.depth.close();
				this.depth = null;
			}
			this.width = 0;
			this.height = 0;
		}
	}
}
