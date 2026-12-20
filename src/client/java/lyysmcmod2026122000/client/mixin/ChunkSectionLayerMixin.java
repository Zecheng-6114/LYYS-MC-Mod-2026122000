package lyysmcmod2026122000.client.mixin;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import lyysmcmod2026122000.client.glass.GlassConfig;
import lyysmcmod2026122000.client.glass.GlassPipelines;
import lyysmcmod2026122000.client.glass.GlassRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.oit.OitStage;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkSectionLayer.class)
public abstract class ChunkSectionLayerMixin {
	@Inject(method = "pipeline", at = @At("HEAD"), cancellable = true)
	private void lyys$pipeline(
		final boolean multiDraw,
		final boolean improvedFog,
		final boolean cloudsInFog,
		final boolean wireframe,
		final @Nullable OitStage oitStage,
		final boolean hasWaterMask,
		final CallbackInfoReturnable<RenderPipeline> cir
	) {
		if ((Object)this != ChunkSectionLayer.TRANSLUCENT) {
			return;
		}

		int layer = GlassRenderer.activeLayerPass();
		if (layer >= 0) {
			cir.setReturnValue(GlassPipelines.layer(multiDraw, wireframe, layer > 0));
		} else if (GlassConfig.get().enabled && oitStage == null) {
			cir.setReturnValue(GlassPipelines.suppress(multiDraw, improvedFog, cloudsInFog, wireframe, hasWaterMask));
		}
	}
}
