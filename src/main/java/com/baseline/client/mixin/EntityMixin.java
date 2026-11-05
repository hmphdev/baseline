package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.baseline.client.render.Esp;

import net.minecraft.world.entity.Entity;

/** ESP glow color: the outline takes the entity's team color. */
@Mixin(Entity.class)
abstract class EntityMixin
{
	@Inject(method = "getTeamColor", at = @At("HEAD"), cancellable = true)
	private void baseline$espColor(CallbackInfoReturnable<Integer> cir)
	{
		int color = Esp.glowColor((Entity)(Object)this);
		if(color >= 0)
			cir.setReturnValue(color);
	}
}
