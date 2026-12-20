package lyysmcmod2026122000.client.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import lyysmcmod2026122000.client.glass.DeferredShapeOutlines;
import lyysmcmod2026122000.client.glass.PreparedFrameOutline;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.feature.phase.FeatureRenderPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(FeatureRenderDispatcher.PreparedFrame.class)
public abstract class PreparedFrameMixin implements PreparedFrameOutline {
	/**
	 * 原版在 executeClassicTransparency 开头的 executeTranslucent 里，第 6 个 executePhase（ordinal 5）就是
	 * shapeOutlines（方块选中轮廓 / 高对比度描边）。这里先不画，等玻璃合成把场景快照采完之后再补画，
	 * 避免轮廓被写进 SceneColor 从而被折射 / 屏幕空间反射纳入。
	 */
	@Redirect(
		method = "executeTranslucent",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;executePhase(Lnet/minecraft/client/renderer/feature/phase/FeatureRenderPhase;Lnet/minecraft/client/renderer/feature/FeatureFrameContext;Lcom/mojang/renderpearl/api/commands/RenderPass;)V",
			ordinal = 5
		)
	)
	private void lyys$deferShapeOutlines(
		final FeatureRenderDispatcher.PreparedFrame instance,
		final FeatureRenderPhase<?> phase,
		final FeatureFrameContext context,
		final RenderPass pass
	) {
		DeferredShapeOutlines.stash(instance, phase, context);
	}

	@Invoker("executePhase")
	protected abstract void lyys$invokeExecutePhase(
		FeatureRenderPhase<?> phase,
		FeatureFrameContext context,
		RenderPass pass
	);

	@Override
	public void lyys$executeDeferredPhase(
		final FeatureRenderPhase<?> phase,
		final FeatureFrameContext context,
		final RenderPass pass
	) {
		this.lyys$invokeExecutePhase(phase, context, pass);
	}
}