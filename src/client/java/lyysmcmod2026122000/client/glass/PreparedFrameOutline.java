package lyysmcmod2026122000.client.glass;

import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;

/** 由 PreparedFrameMixin 实现：把被延后的 shapeOutlines 阶段补画到指定 RenderPass。 */
public interface PreparedFrameOutline {
	void lyys$executeDeferredPhase(FeatureRenderPhase<?> phase, FeatureFrameContext context, RenderPass pass);
}