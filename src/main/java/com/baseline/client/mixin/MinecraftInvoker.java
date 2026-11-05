package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.client.Minecraft;

@Mixin(Minecraft.class)
public interface MinecraftInvoker
{
	/** Runs the vanilla left-click path exactly like a mouse press. */
	@Invoker("startAttack")
	boolean baseline$startAttack();
}
