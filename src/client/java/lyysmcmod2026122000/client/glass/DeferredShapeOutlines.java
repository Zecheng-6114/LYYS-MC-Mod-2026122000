package lyysmcmod2026122000.client.glass;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * 暂存被延后的 shapeOutlines 阶段（方块选中轮廓，含高对比度线条轮廓）。
 * executeTranslucent 会对每个 SubmitNodeCollection 各执行一次该阶段，所以必须全部收集，
 * 不能只保存最后一个。玻璃合成完成后再补画到主画面最上层。
 */
public final class DeferredShapeOutlines {
	private static final Logger LOGGER = LogUtils.getLogger();
	private record Pending(
		FeatureRenderDispatcher.PreparedFrame frame,
		FeatureRenderPhase<?> phase,
		FeatureFrameContext context
	) {
	}

	private static final List<Pending> PENDING = new ArrayList<>();

	private DeferredShapeOutlines() {
	}

	public static void stash(
		final FeatureRenderDispatcher.PreparedFrame preparedFrame,
		final FeatureRenderPhase<?> renderPhase,
		final FeatureFrameContext frameContext
	) {
		PENDING.add(new Pending(preparedFrame, renderPhase, frameContext));
	}

	public static void replay() {
		if (PENDING.isEmpty()) {
			return;
		}
		List<Pending> pending = new ArrayList<>(PENDING);
		PENDING.clear();

		try {
			Minecraft minecraft = Minecraft.getInstance();
			if (minecraft.level == null || minecraft.gameRenderer == null) {
				return;
			}
			RenderTarget mainTarget = minecraft.gameRenderer.mainRenderTarget();
			if (mainTarget.width <= 0 || mainTarget.height <= 0 || !mainTarget.hasDepth()) {
				return;
			}
			RenderPassDescriptor.Builder builder = RenderPassDescriptor.builder(
				() -> "LYYS Deferred Shape Outlines", RenderPassLayouts.COLOR_DEPTH
			);
			builder.withAttachment(mainTarget.getColorTextureView());
			builder.withAttachment(mainTarget.getDepthTextureView());
			try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(builder.build())) {
				RenderSystem.bindDefaultUniforms(pass);
				for (Pending entry : pending) {
					((PreparedFrameOutline)entry.frame()).lyys$executeDeferredPhase(entry.phase(), entry.context(), pass);
				}
			}
		} catch (Throwable t) {
			LOGGER.error("LYYS deferred shape outlines failed", t);
		}
	}
}