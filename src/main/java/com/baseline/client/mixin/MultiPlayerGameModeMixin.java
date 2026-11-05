package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin
{
	/**
	 * Runs before vanilla syncs the carried item and sends the attack, so a
	 * hotbar change made by a listener goes out in the same tick as the hit.
	 */
	@Inject(method = "attack", at = @At("HEAD"))
	private void baseline$beforeAttack(Player player, Entity target,
		CallbackInfo ci)
	{
		Baseline.events().post(new Events.BeforeAttack(target));
	}
}
