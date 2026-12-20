package lyysmcmod2026122000.client.glass;

import com.mojang.blaze3d.pipeline.RenderPipeline;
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
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.data.AtlasIds;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public final class GlassRenderer {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final int TABLE_BYTES = GlassSpriteTable.TABLE_BYTES;
	/** 13 个 vec4：Params0-2 / 天空环境参数 / 太阳 / 屏幕 / 相机 / 视空间->世界矩阵 3 行 */
	private static final int PARAMS_BYTES = 13 * 16;
	private static final int ATTACHMENT_USAGE = GpuTexture.USAGE_COPY_DST
		| GpuTexture.USAGE_COPY_SRC
		| GpuTexture.USAGE_TEXTURE_BINDING
		| GpuTexture.USAGE_RENDER_ATTACHMENT;

	// 自适应剥离层数统计：16x9 小目标的每个像素负责扫描屏幕上一块区域，回读后决定下一帧要跑几层剥离
	private static final int STATS_W = 16;
	private static final int STATS_H = 9;
	private static final int STATS_BYTES = STATS_W * STATS_H;
	private static final int STATS_RING = 3;
	// 自适应统计每 2 帧采样一次，减少 16x9 统计 Pass 与异步回读开销（预算更新延迟约 4 帧）
	private static final int STATS_INTERVAL = 2;
	private static int statsFrameCounter;

	private static @Nullable GpuBuffer tableBuffer;
	private static @Nullable GpuBuffer paramsBuffer;
	private static @Nullable GpuBufferSlice tableSlice;
	private static @Nullable GpuBufferSlice paramsSlice;
	private static @Nullable TextureTarget sceneTarget;
	private static final int MAX_LAYERS = GlassPipelines.MAX_LAYERS;
	private static final AttachmentTarget[] LAYERS = new AttachmentTarget[MAX_LAYERS];
	// 深度剥离只需要“当前层”和“上一层”的深度，两块深度缓冲乒乓复用，避免每层都占一张 D32F
	private static final AttachmentTarget DEPTH_A = new AttachmentTarget("lyys_glass_depth_a", 0, true);
	private static final AttachmentTarget DEPTH_B = new AttachmentTarget("lyys_glass_depth_b", 0, true);
	private static final StatsTarget STATS_TARGET = new StatsTarget();
	private static @Nullable GpuBuffer[] statsBuffers;
	private static boolean statsInitFailed;
	private static boolean statsDisabled;
	private static int statsWriteCount;
	private static int observedMaxLayers = -1;
	private static int activeBudget;
	private static int allocatedLayers;
	private static final ByteBuffer PARAMS_BUFFER = ByteBuffer.allocateDirect(PARAMS_BYTES).order(ByteOrder.nativeOrder());
	private static @Nullable Capture capture;
	/** 当前正在渲染的剥离层索引（0 = 最近层），-1 表示未处于玻璃剥离 Pass */
	private static int activeLayer = -1;
	private static @Nullable String lastError;

	static {
		for (int i = 0; i < MAX_LAYERS; i++) {
			LAYERS[i] = new AttachmentTarget("LYYS Glass Layer " + i, 2, false);
		}
	}

	private GlassRenderer() {
	}

	private record Capture(ChunkSectionsToRender chunkSections) {
	}

	/** 返回当前正在渲染的玻璃剥离层索引（0 起）；未处于剥离 Pass 时返回 -1。 */
	public static int activeLayerPass() {
		return activeLayer;
	}

	/** 供 /lyysglass status 展示的运行时信息。 */
	public static String debugStatus() {
		return "renderBudget=" + activeBudget
			+ " observedLayers=" + observedMaxLayers
			+ " statsDisabled=" + statsDisabled
			+ " frameSamples=" + statsWriteCount;
	}

	public static void prepareFrame() {
		if (!GlassConfig.get().enabled) {
			return;
		}

		try {
			boolean tableCreated = ensureUniformBuffers();
			boolean tableChanged = GlassSpriteTable.refresh();
			if ((tableCreated || tableChanged) && tableSlice != null) {
				RenderSystem.getDevice().createCommandEncoder().writeToBuffer(tableSlice, GlassSpriteTable.buffer());
			}
		} catch (Throwable t) {
			reportError("prepareFrame", t);
		}
	}

	public static void onClassicTransparency(
		final ChunkSectionsToRender chunkSections,
		final RenderPass renderPass
	) {
		capture = new Capture(chunkSections);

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

	public static void onAfterMainPass(final @Nullable GpuSampler chunkLayerSampler) {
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
		GlassConfig config = GlassConfig.get();
		if (current == null || !config.enabled || chunkLayerSampler == null) {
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

		int maxLayers = Math.max(1, Math.min(MAX_LAYERS, config.maxLayers));
		RenderPipeline statsPipe = config.adaptiveLayers && maxLayers > 1 && !statsDisabled ? GlassPipelines.stats() : null;
		boolean adaptive = statsPipe != null;
		if (adaptive) {
			ensureStatsResources();
			adaptive = !statsInitFailed;
		}

		int budget = maxLayers;
		if (adaptive) {
			if (statsWriteCount >= 2) {
				pollStats((statsWriteCount - 2) % STATS_RING);
			}
			if (!statsDisabled) {
				budget = observedMaxLayers >= 0 ? Math.min(maxLayers, observedMaxLayers + 1) : Math.min(maxLayers, 4);
				budget = Math.max(1, budget);
			}
		}
		activeBudget = budget;

		ensureSceneTarget(width, height);
		allocatedLayers = maxLayers;
		for (int i = 0; i < maxLayers; i++) {
			LAYERS[i].ensure(width, height);
		}
		if (budget > 1) {
			DEPTH_A.ensure(width, height);
			DEPTH_B.ensure(width, height);
		}

		ByteBuffer params = buildParams(minecraft, width, height, budget);
		RenderSystem.getDevice().createCommandEncoder().writeToBuffer(paramsSlice, params);
		sceneTarget.copyColorFrom(mainTarget);
		sceneTarget.copyDepthFrom(mainTarget);

		GpuTextureView blockAtlas = minecraft.getTextureManager().getTexture(AtlasIds.BLOCKS).textureView();
		GpuSampler linearSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		GpuSampler nearestSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);

		// 深度剥离：第 0 遍取最近一层玻璃；第 k 遍剔除位于第 k-1 层之前/同层的片元，
		// 剩下的玻璃中最靠前的即第 k 层。budget 由上一帧统计结果自适应决定（至少比观测到的层数多 1 层用于探测），
		// 场景里没有玻璃时只跑 1 遍。
		for (int i = 0; i < budget; i++) {
			AttachmentTarget layer = LAYERS[i];
			AttachmentTarget currentDepth = (i % 2 == 0) ? DEPTH_A : DEPTH_B;
			AttachmentTarget previousDepth = (i % 2 == 0) ? DEPTH_B : DEPTH_A;

			// 每层深度缓冲先装入场景不透明深度：既用来剔除被不透明物体遮挡的玻璃，
			// 也保证深度测试只在“场景表面前方”的玻璃片元之间比较。
			RenderSystem.getDevice()
				.createCommandEncoder()
				.copyTextureToTexture(sceneTarget.getDepthTexture(), currentDepth.depth, 0, 0, 0, 0, 0, width, height);

			RenderPassDescriptor.Builder layerBuilder = RenderPassDescriptor.builder(
				() -> layer.label, GlassPipelines.GLASS_LAYER_LAYOUT
			);
			layerBuilder.withAttachment(layer.views[0], new Vector4f(0.0f, 0.0f, 0.0f, 0.0f));
			layerBuilder.withAttachment(layer.views[1], new Vector4f(0.0f, 0.0f, 0.0f, 0.0f));
			layerBuilder.withAttachment(currentDepth.depthView);
			try (RenderPass layerPass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(layerBuilder.build())) {
				RenderSystem.bindDefaultUniforms(layerPass);
				layerPass.setUniform("GlassTable", tableSlice);
				layerPass.setUniform("GlassParams", paramsSlice);
				if (i > 0) {
					// 上一层的位置与深度用于本层的深度剥离剔除
					layerPass.setUniform("PrevPosSampler", LAYERS[i - 1].views[0], nearestSampler);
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
		GpuTextureView placeholderPos = LAYERS[0].views[0];
		GpuTextureView placeholderNormal = LAYERS[0].views[1];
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
				boolean available = i < allocatedLayers;
				compositePass.setUniform("Layer" + i + "PosSampler", available ? LAYERS[i].views[0] : placeholderPos, nearestSampler);
				compositePass.setUniform("Layer" + i + "NormalSampler", available ? LAYERS[i].views[1] : placeholderNormal, nearestSampler);
			}
			compositePass.draw(3, 1, 0, 0);
		}

		// 层数统计：在合成之后读取本帧各层 G-buffer，把每块区域的最大层数写入 16x9 小目标并异步回读
		if (adaptive && statsPipe != null && !statsDisabled && (statsFrameCounter++ % STATS_INTERVAL == 0)) {
			try {
				STATS_TARGET.ensure(STATS_W, STATS_H);
				try (RenderPass statsPass = RenderSystem.getDevice()
					.createCommandEncoder()
					.createRenderPass(
						() -> "LYYS Glass Stats",
						GlassPipelines.STATS_LAYOUT,
						STATS_TARGET.view,
						Optional.of(new Vector4f(0.0f, 0.0f, 0.0f, 1.0f))
					)) {
					RenderSystem.bindDefaultUniforms(statsPass);
					statsPass.setPipeline(RenderSystem.getCompiledPipeline(statsPipe, statsPass.activeSubpass()));
					statsPass.setUniform("GlassParams", paramsSlice);
					for (int i = 0; i < MAX_LAYERS; i++) {
						boolean available = i < allocatedLayers;
						statsPass.setUniform("Layer" + i + "PosSampler", available ? LAYERS[i].views[0] : placeholderPos, nearestSampler);
					}
					statsPass.draw(3, 1, 0, 0);
				}
				int slot = statsWriteCount % STATS_RING;
				RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(
					STATS_TARGET.texture, statsBuffers[slot], 0L, 0, 0, 0, STATS_W, STATS_H
				);
				statsWriteCount++;
			} catch (Throwable t) {
				statsDisabled = true;
				reportError("stats pass", t);
			}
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

	private static boolean ensureUniformBuffers() {
		boolean tableCreated = false;
		if (tableBuffer == null || tableBuffer.isClosed()) {
			tableBuffer = RenderSystem.getDevice().createBuffer(
				() -> "LYYS Glass Table",
				GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
				TABLE_BYTES
			);
			tableSlice = tableBuffer.slice();
			tableCreated = true;
		}
		if (paramsBuffer == null || paramsBuffer.isClosed()) {
			paramsBuffer = RenderSystem.getDevice().createBuffer(
				() -> "LYYS Glass Params",
				GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST,
				PARAMS_BYTES
			);
			paramsSlice = paramsBuffer.slice();
		}
		return tableCreated;
	}

	private static void ensureStatsResources() {
		if (statsInitFailed) {
			return;
		}
		try {
			if (statsBuffers == null) {
				GpuBuffer[] buffers = new GpuBuffer[STATS_RING];
				for (int i = 0; i < STATS_RING; i++) {
					buffers[i] = RenderSystem.getDevice().createBuffer(
						() -> "LYYS Glass Stats Readback",
						GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ,
						STATS_BYTES
					);
				}
				statsBuffers = buffers;
			}
			STATS_TARGET.ensure(STATS_W, STATS_H);
		} catch (Throwable t) {
			statsInitFailed = true;
			reportError("stats init", t);
		}
	}

	private static void pollStats(final int slot) {
		GpuBuffer[] buffers = statsBuffers;
		if (buffers == null || buffers[slot] == null || buffers[slot].isClosed()) {
			return;
		}
		try (GpuBufferSlice.MappedView view = buffers[slot].map(true, false)) {
			ByteBuffer data = view.data();
			int max = 0;
			int n = Math.min(data.remaining(), STATS_BYTES);
			for (int i = 0; i < n; i++) {
				int v = data.get(i) & 0xFF;
				if (v > max) {
					max = v;
				}
			}
			if (max <= MAX_LAYERS) {
				observedMaxLayers = max;
			} else {
				statsDisabled = true;
			}
		} catch (Throwable t) {
			statsDisabled = true;
			reportError("stats readback", t);
		}
	}

	private static void ensureSceneTarget(final int width, final int height) {
		if (sceneTarget == null) {
			sceneTarget = new TextureTarget("lyys_glass_scene", width, height, GpuFormat.RGBA8_UNORM, GpuFormat.D32_FLOAT);
		} else if (sceneTarget.width != width || sceneTarget.height != height) {
			sceneTarget.resize(width, height);
		}
	}

	private static ByteBuffer buildParams(final Minecraft minecraft, final int width, final int height, final int budget) {
		GlassConfig config = GlassConfig.get();
		GameRenderState renderState = minecraft.gameRenderer.gameRenderState();
		LevelRenderState level = renderState.levelRenderState;
		SkyRenderState sky = level.skyRenderState;
		CameraRenderState camera = level.cameraRenderState;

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
		float cloudiness = clamp(1.0f - clearSky, 0.0f, 1.0f);

		float horizonR = clamp((skyR * 1.08f + sunsetR * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float horizonG = clamp((skyG * 1.08f + sunsetG * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float horizonB = clamp((skyB * 1.08f + sunsetB * sunsetA * 0.85f) * weatherDim, 0.0f, 2.0f);
		float zenithR = clamp(skyR * 0.92f * weatherDim, 0.0f, 2.0f);
		float zenithG = clamp(skyG * 0.92f * weatherDim, 0.0f, 2.0f);
		float zenithB = clamp(skyB * 0.92f * weatherDim, 0.0f, 2.0f);

		float rawLum = 0.299f * skyR + 0.587f * skyG + 0.114f * skyB;
		float dayFactor = clamp((rawLum - 0.06f) / 0.38f, 0.0f, 1.0f);

		// 太阳方向：vanilla 天空先绕 Y -90°，再绕 X 旋转 sunAngle（弧度），天顶为 +Y
		float sunAngle = sky.sunAngle;
		float sunDirX = -sin(sunAngle);
		float sunDirY = cos(sunAngle);
		float sunDirZ = 0.0f;
		float sunIntensity = smoothstep(-0.03f, 0.12f, sunDirY) * (1.0f - 0.75f * cloudiness);
		float glowR = clamp(sunsetR * sunsetA + 0.35f * dayFactor, 0.0f, 2.0f);
		float glowG = clamp(sunsetG * sunsetA + 0.30f * dayFactor, 0.0f, 2.0f);
		float glowB = clamp(sunsetB * sunsetA + 0.23f * dayFactor, 0.0f, 2.0f);

		// 相机方块坐标按 1024 取模，给浮法玻璃表面噪声提供既稳定（不随相机移动游动）又精确（远离大坐标）的坐标
		BlockPos blockPos = camera.blockPos;
		float camBlockX = blockPos != null ? Math.floorMod(blockPos.getX(), 1024) : 0.0f;
		float camBlockY = blockPos != null ? Math.floorMod(blockPos.getY(), 1024) : 0.0f;
		float camBlockZ = blockPos != null ? Math.floorMod(blockPos.getZ(), 1024) : 0.0f;

		long gameTime = level.gameTime;
		float partial = level.worldPartialTicks;
		float timeSeconds = ((float)(gameTime & 0x7FFFFFFFL) + partial) / 20.0f;

		// viewRotationMatrix 是 world -> view 的旋转矩阵，其转置即为 view -> world（三列 = 原矩阵的三行）
		Matrix4fc viewRotation = camera.viewRotationMatrix;

		ByteBuffer buffer = PARAMS_BUFFER;
		buffer.clear();
		// Params0：x refraction, y fresnel, z reflection, w dispersion
		buffer.putFloat(config.refraction);
		buffer.putFloat(config.fresnel);
		buffer.putFloat(config.reflection);
		buffer.putFloat(config.dispersion);
		// Params1：x roughness, y thickness, z reserved(原表面波纹，已移除), w absorption
		buffer.putFloat(config.roughness);
		buffer.putFloat(config.thickness);
		buffer.putFloat(0.0f);
		buffer.putFloat(config.absorption);
		// Params2：x reserved(原边缘倒角，已移除), y reserved, z time(sec), w reserved
		buffer.putFloat(0.0f);
		buffer.putFloat(0.0f);
		buffer.putFloat(timeSeconds);
		buffer.putFloat(0.0f);
		// SkyHorizon：rgb, a = cloudiness
		buffer.putFloat(horizonR);
		buffer.putFloat(horizonG);
		buffer.putFloat(horizonB);
		buffer.putFloat(cloudiness);
		// SkyZenith：rgb, a = dayFactor
		buffer.putFloat(zenithR);
		buffer.putFloat(zenithG);
		buffer.putFloat(zenithB);
		buffer.putFloat(dayFactor);
		// GroundColor：地平线以下的地面/森林环境色（白天偏暗绿、夜晚近黑、阴雨与晚霞衰减），a = weatherDim
		float groundR = clamp((0.13f * dayFactor + 0.018f * (1.0f - dayFactor) + sunsetR * sunsetA * 0.09f) * weatherDim, 0.0f, 2.0f);
		float groundG = clamp((0.17f * dayFactor + 0.024f * (1.0f - dayFactor) + sunsetG * sunsetA * 0.07f) * weatherDim, 0.0f, 2.0f);
		float groundB = clamp((0.10f * dayFactor + 0.016f * (1.0f - dayFactor) + sunsetB * sunsetA * 0.04f) * weatherDim, 0.0f, 2.0f);
		buffer.putFloat(groundR);
		buffer.putFloat(groundG);
		buffer.putFloat(groundB);
		buffer.putFloat(weatherDim);
		// SunGlow：rgb, a = sunIntensity
		buffer.putFloat(glowR);
		buffer.putFloat(glowG);
		buffer.putFloat(glowB);
		buffer.putFloat(sunIntensity);
		// SunDir：xyz, w = starBrightness
		buffer.putFloat(sunDirX);
		buffer.putFloat(sunDirY);
		buffer.putFloat(sunDirZ);
		buffer.putFloat(clamp(sky.starBrightness, 0.0f, 1.0f));
		// ScreenInfo：xy 屏幕尺寸, z 时间(秒), w = 当前剥离层预算
		buffer.putFloat(width);
		buffer.putFloat(height);
		buffer.putFloat(timeSeconds);
		buffer.putFloat(budget);
		// CameraInfo：xyz = 相机方块坐标 mod 1024, w reserved
		buffer.putFloat(camBlockX);
		buffer.putFloat(camBlockY);
		buffer.putFloat(camBlockZ);
		buffer.putFloat(0.0f);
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

	private static float smoothstep(final float edge0, final float edge1, final float x) {
		float t = clamp((x - edge0) / (edge1 - edge0), 0.0f, 1.0f);
		return t * t * (3.0f - 2.0f * t);
	}

	private static float sin(final float radians) {
		return (float)Math.sin(radians);
	}

	private static float cos(final float radians) {
		return (float)Math.cos(radians);
	}

	/** 玻璃层 G-buffer（N 张 RGBA16F 颜色纹理）或深度剥离用的 D32F 深度缓冲。 */
	private static final class AttachmentTarget {
		private final String label;
		private final int colorCount;
		private final boolean hasDepth;
		private int width;
		private int height;
		@Nullable GpuTexture[] colors;
		@Nullable GpuTextureView[] views;
		@Nullable GpuTexture depth;
		@Nullable GpuTextureView depthView;

		private AttachmentTarget(final String label, final int colorCount, final boolean hasDepth) {
			this.label = label;
			this.colorCount = colorCount;
			this.hasDepth = hasDepth;
		}

		private void ensure(final int width, final int height) {
			boolean ready = this.colors != null || this.depth != null;
			if (width == this.width && height == this.height && ready) {
				return;
			}
			close();
			var device = RenderSystem.getDevice();
			if (colorCount > 0) {
				this.colors = new GpuTexture[colorCount];
				this.views = new GpuTextureView[colorCount];
				for (int c = 0; c < colorCount; c++) {
					final int index = c;
					this.colors[index] = device.createTexture(() -> this.label + " / Color" + index, ATTACHMENT_USAGE, GpuFormat.RGBA16_FLOAT, width, height, 1, 1);
					this.views[index] = device.createTextureView(this.colors[index]);
				}
			}
			if (hasDepth) {
				this.depth = device.createTexture(() -> this.label, ATTACHMENT_USAGE, GpuFormat.D32_FLOAT, width, height, 1, 1);
				this.depthView = device.createTextureView(this.depth);
			}
			this.width = width;
			this.height = height;
		}

		private void close() {
			if (this.views != null) {
				for (GpuTextureView view : this.views) {
					if (view != null) {
						view.close();
					}
				}
			}
			if (this.colors != null) {
				for (GpuTexture texture : this.colors) {
					if (texture != null) {
						texture.close();
					}
				}
			}
			if (this.depthView != null) {
				this.depthView.close();
				this.depthView = null;
			}
			if (this.depth != null) {
				this.depth.close();
				this.depth = null;
			}
			this.colors = null;
			this.views = null;
			this.width = 0;
			this.height = 0;
		}
	}

	/** 自适应层数统计用的 16x9 R8 目标纹理。 */
	private static final class StatsTarget {
		private static final int USAGE = GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT;
		private int width;
		private int height;
		@Nullable GpuTexture texture;
		@Nullable GpuTextureView view;

		private void ensure(final int width, final int height) {
			if (this.texture != null && !this.texture.isClosed() && this.width == width && this.height == height) {
				return;
			}
			close();
			var device = RenderSystem.getDevice();
			this.texture = device.createTexture(() -> "LYYS Glass Stats", USAGE, GpuFormat.R8_UNORM, width, height, 1, 1);
			this.view = device.createTextureView(this.texture);
			this.width = width;
			this.height = height;
		}

		private void close() {
			if (this.view != null) {
				this.view.close();
				this.view = null;
			}
			if (this.texture != null) {
				this.texture.close();
				this.texture = null;
			}
			this.width = 0;
			this.height = 0;
		}
	}
}