package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import net.minecraft.client.MouseHandler;

/**
 * AimAssist's only hook. Vanilla reads the two accumulated deltas at the
 * start of handleAccumulatedMovement, so adding to them here is exactly a
 * real mouse movement this frame: sensitivity, inversion, smoothing and
 * pitch clamping all stay vanilla's.
 */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin
{
	@Shadow
	private double accumulatedDX;

	@Shadow
	private double accumulatedDY;

	@Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
	private void baseline$mouseTurn(CallbackInfo ci)
	{
		Events.MouseTurn turn = Baseline.events().post(new Events.MouseTurn());
		accumulatedDX += turn.dx();
		accumulatedDY += turn.dy();
	}
}
