package lyysmcmod2026122000.client.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import lyysmcmod2026122000.client.glass.GlassRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
	@Shadow
	private @Nullable GpuSampler chunkLayerSampler;

	@Inject(method = "addMainPass", at = @At("HEAD"))
	private void lyys$prepareFrame(final CallbackInfo ci) {
		GlassRenderer.prepareFrame();
	}

	@Inject(method = "executeClassicTransparency", at = @At("HEAD"))
	private void lyys$captureClassicTransparency(
		final ChunkSectionsToRender chunkSectionsToRender,
		final ChunkSectionsToRender.@Nullable ImprovedFogTextures improvedFogTextures,
		final FeatureRenderDispatcher.PreparedFrame featureFrame,
		final RenderPass renderPass,
		final boolean hasWaterMask,
		final CallbackInfo ci
	) {
		GlassRenderer.onClassicTransparency(chunkSectionsToRender, improvedFogTextures, hasWaterMask, renderPass);
	}

	@Inject(method = "executeOutline", at = @At("HEAD"))
	private void lyys$runGlassPass(final FeatureRenderDispatcher.PreparedFrame featureFrame, final CallbackInfo ci) {
		GlassRenderer.onAfterMainPass((LevelRenderer)(Object)this, this.chunkLayerSampler);
	}
}
