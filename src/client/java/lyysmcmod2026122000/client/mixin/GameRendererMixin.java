package lyysmcmod2026122000.client.mixin;

import lyysmcmod2026122000.client.glass.GlassConfig;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Inject(method = "useImprovedTransparency", at = @At("HEAD"), cancellable = true)
	private void lyys$disableImprovedTransparency(final CallbackInfoReturnable<Boolean> cir) {
		if (GlassConfig.get().enabled) {
			cir.setReturnValue(false);
		}
	}
}
