package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;

import com.baseline.client.render.Esp;

@Mixin(Minecraft.class)
abstract class MinecraftMixin
{
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void baseline$inputPhase(CallbackInfo ci)
	{
		Baseline.events().post(Events.InputPhase.INSTANCE);
	}
	
	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void baseline$attackKey(CallbackInfoReturnable<Boolean> cir)
	{
		Minecraft mc = (Minecraft)(Object)this;
		Events.AttackKey event = Baseline.events().post(
			new Events.AttackKey(mc.hitResult));
		if(event.cancelled())
			cir.setReturnValue(false);
	}

	/** ESP glow: the vanilla outline, visible through walls. */
	@Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"),
		cancellable = true)
	private void baseline$espGlow(Entity entity,
		CallbackInfoReturnable<Boolean> cir)
	{
		if(Esp.glowColor(entity) >= 0)
			cir.setReturnValue(true);
	}
}
