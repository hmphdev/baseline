package com.baseline.client.compat;

import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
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
	 * Main-hand swing after an automated attack, like vanilla 26.3's
	 * startAttack: the local animation, then a punch packet (the swing
	 * everyone else sees). Anti-cheats expect that packet after every
	 * attack (Grim PacketOrderB cancels the next attack without it).
	 *
	 * @param visual play the arm animation locally
	 * @param packet send the punch packet
	 */
	public static void swing(boolean visual, boolean packet)
	{
		LocalPlayer p = Minecraft.getInstance().player;
		if(p == null)
			return;
		if(visual)
			p.swing(InteractionHand.MAIN_HAND,
				p.getMainHandItem().getAttackAnimation(), false);
		if(packet)
			p.connection.send(
				net.minecraft.network.protocol.game.ServerboundPunchPacket.INSTANCE);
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

	private static final org.joml.Matrix4f VIEW = new org.joml.Matrix4f();
	
	/** Feeds {@link View} from the camera, before HUD world overlays. */
	public static void updateView()
	{
		var camera = Minecraft.getInstance().gameRenderer.mainCamera();
		var pos = camera.position();
		View.setCombined(camera.getViewRotationProjectionMatrix(VIEW), pos.x,
			pos.y, pos.z);
	}

	/** Re-lays out the GUI after a GUI scale change. */
	public static void resizeGui()
	{
		Minecraft.getInstance().resizeGui();
	}

	/**
	 * Draws on top of every screen that matches, after it has rendered.
	 */
	public static void screenOverlay(
		java.util.function.Predicate<Screen> which, Consumer<Canvas> painter)
	{
		net.fabricmc.fabric.api.client.screen.v1.ScreenEvents.AFTER_INIT
			.register((client, screen, w, h) -> {
				if(which.test(screen))
					net.fabricmc.fabric.api.client.screen.v1.ScreenEvents
						.afterExtract(screen).register((s, g, mx, my, delta) ->
							painter.accept(Hud.canvas(g)));
			});
	}

	/** Shift-clicks a slot of the open container. */
	public static void quickMove(int slot)
	{
		Minecraft mc = Minecraft.getInstance();
		mc.gameMode.handleContainerInput(mc.player.containerMenu.containerId,
			slot, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE,
			mc.player);
	}

	/**
	 * Swaps the item in player-inventory menu slot {@code menuSlot} with the
	 * offhand. Hotbar slots use the vanilla offhand key: a window click is
	 * rejected by Grim's MultiActionsC while the player is moving.
	 */
	public static void swapOffhand(int menuSlot)
	{
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null)
			return;
		if(menuSlot >= 36 && menuSlot <= 44)
		{
			int hotbar = menuSlot - 36;
			int previous = p.getInventory().getSelectedSlot();
			p.getInventory().setSelectedSlot(hotbar);
			p.connection.send(new ServerboundSetCarriedItemPacket(hotbar));
			p.connection.send(new ServerboundPlayerActionPacket(
				ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND,
				BlockPos.ZERO, Direction.DOWN));
			p.getInventory().setSelectedSlot(previous);
			p.connection.send(new ServerboundSetCarriedItemPacket(previous));
			return;
		}
		mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, menuSlot, 40,
			net.minecraft.world.inventory.ContainerInput.SWAP, p);
	}
}
