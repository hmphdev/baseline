package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;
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

	@Inject(method = "useItemOn", at = @At("HEAD"))
	private void baseline$beforeUseItemOn(LocalPlayer player,
		InteractionHand hand, BlockHitResult hit,
		CallbackInfoReturnable<InteractionResult> cir)
	{
		Baseline.events().post(new Events.UseItemOn(hand, hit));
	}
}
