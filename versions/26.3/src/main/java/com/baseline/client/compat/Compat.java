package com.baseline.client.compat;

import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.client.gui.screens.Screen;

/** Version-specific access points (26.3). */
public final class Compat
{
	private Compat()
	{}
	
	public static Screen screen()
	{
		return Minecraft.getInstance().gui.screen();
	}
	
	public static void setScreen(Screen screen)
	{
		Minecraft.getInstance().gui.setScreen(screen);
	}
	
	public static boolean isKeyDown(int key)
	{
		return InputConstants.isKeyDown(key);
	}
	
	public static void registerHud(String id, Consumer<Canvas> painter)
	{
		Hud.register(id, painter);
	}

	/**
	 * Main-hand swing after an automated attack. In 26.3+ the server derives
	 * the swing from the attack itself, so only the local animation is ours.
	 */
	public static void swing(boolean visual, boolean packet)
	{
		LocalPlayer p = Minecraft.getInstance().player;
		if(p == null || !visual)
			return;
		p.swing(InteractionHand.MAIN_HAND,
			p.getMainHandItem().getAttackAnimation(), false);
	}
	
	/**
	 * Swing after a successful block click, like vanilla: the item's
	 * interact animation, local only (the server swings for everyone else).
	 */
	public static void swingUse()
	{
		LocalPlayer p = Minecraft.getInstance().player;
		if(p != null)
			p.swing(InteractionHand.MAIN_HAND,
				p.getMainHandItem().getInteractAnimation(), false);
	}

	/** True while the player has hidden the HUD (F1). */
	public static boolean hudHidden()
	{
		return Minecraft.getInstance().gui.hud.isHidden();
	}
	
	/** Keyboard key for a key code from this version's input backend. */
	public static InputConstants.Key key(int code)
	{
		return InputConstants.Type.KEYBOARD.getOrCreate(code);
	}

	public static int motionEntityId(
		net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket packet)
	{
		return packet.id();
	}
}
