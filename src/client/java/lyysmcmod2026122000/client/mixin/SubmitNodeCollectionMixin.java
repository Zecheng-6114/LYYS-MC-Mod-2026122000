package lyysmcmod2026122000.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollection;
import net.minecraft.client.renderer.feature.ShapeOutlineFeatureRenderer;
import net.minecraft.client.renderer.feature.phase.SimpleFeatureRenderPhase;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SubmitNodeCollection.class)
public abstract class SubmitNodeCollectionMixin {
	@Shadow
	public SimpleFeatureRenderPhase shapeOutlines;

	/**
	 * 原版：ARGB alpha 为 255 的 shape outline 会被投进 solid 阶段（高对比度方块轮廓就是 alpha=255 的
	 * lines / linesDepthBias），在实体/不透明阶段就画进主画面，从而被玻璃的场景快照采到。
	 * 这里把这类线条轮廓改投到 shapeOutlines 阶段，由 PreparedFrameMixin 延后到玻璃合成之后补画。
	 */
	@Inject(method = "submitShapeOutline", at = @At("HEAD"), cancellable = true)
	private void lyys$deferOpaqueLineOutlines(
		final PoseStack poseStack,
		final VoxelShape shape,
		final RenderType renderType,
		final int color,
		final float width,
		final boolean translucent,
		final CallbackInfo ci
	) {
		if (ARGB.alpha(color) == 255 && (renderType == RenderTypes.lines() || renderType == RenderTypes.linesDepthBias())) {
			this.shapeOutlines.submit(
				new ShapeOutlineFeatureRenderer.Submit(poseStack.last().copy(), shape, renderType, color, width)
			);
			ci.cancel();
		}
	}
}