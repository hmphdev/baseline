package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.baseline.client.modules.XRay;

import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

/**
 * XRay: the chunk mesher (which runs on worker threads) sees only the ores
 * we want drawn. Returning air for everything else also drops it from the
 * section's occlusion graph, so buried ores are not culled.
 */
@Mixin(RenderSectionRegion.class)
abstract class RenderSectionRegionMixin
{
	@Inject(method = "getBlockState", at = @At("RETURN"), cancellable = true)
	private void baseline$hideWorld(BlockPos pos,
		CallbackInfoReturnable<BlockState> ci)
	{
		BlockState state = XRay.override(ci.getReturnValue(), pos);
		if(state != null)
			ci.setReturnValue(state);
	}
	
	/** Fluids are read from the section copy directly, not via the above. */
	@Inject(method = "getFluidState", at = @At("RETURN"), cancellable = true)
	private void baseline$hideFluids(BlockPos pos,
		CallbackInfoReturnable<FluidState> ci)
	{
		if(XRay.active() && !ci.getReturnValue().isEmpty())
			ci.setReturnValue(((RenderSectionRegion)(Object)this)
				.getBlockState(pos).getFluidState());
	}
}
