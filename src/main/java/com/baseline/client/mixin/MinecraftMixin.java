package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import net.minecraft.client.Minecraft;

@Mixin(Minecraft.class)
abstract class MinecraftMixin
{
	@Inject(method = "handleKeybinds", at = @At("HEAD"))
	private void baseline$inputPhase(CallbackInfo ci)
	{
		Baseline.events().post(Events.InputPhase.INSTANCE);
	}
	
	@Inject(method = "startAttack", at = @At("HEAD"))
	private void baseline$attackKey(CallbackInfoReturnable<Boolean> cir)
	{
		Minecraft mc = (Minecraft)(Object)this;
		Baseline.events().post(new Events.AttackKey(mc.hitResult));
	}
}
