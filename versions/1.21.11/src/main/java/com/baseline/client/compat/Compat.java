package com.baseline.client.compat;

import java.util.function.Consumer;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/** Version-specific access points (1.21.11). */
public final class Compat
{
	private Compat()
	{}
	
	public static Screen screen()
	{
		return Minecraft.getInstance().screen;
	}
	
	public static void setScreen(Screen screen)
	{
		Minecraft.getInstance().setScreen(screen);
	}
	
	public static boolean isKeyDown(int key)
	{
		return InputConstants.isKeyDown(Minecraft.getInstance().getWindow(),
			key);
	}
	
	public static void registerHud(String id, Consumer<Canvas> painter)
	{
		HudElementRegistry.addLast(
			Identifier.fromNamespaceAndPath("baseline", id),
			(g, tick) -> painter
				.accept(new GraphicsCanvas(g, Minecraft.getInstance().font)));
	}

	/**
	 * Main-hand swing after an automated attack.
	 *
	 * @param visual play the arm animation locally
	 * @param packet tell the server (other players see the swing)
	 */
	public static void swing(boolean visual, boolean packet)
	{
		LocalPlayer p = Minecraft.getInstance().player;
		if(p == null)
			return;
		if(visual && packet)
			p.swing(InteractionHand.MAIN_HAND);
		else if(visual)
			p.swing(InteractionHand.MAIN_HAND, false);
		else if(packet)
			p.connection.send(new ServerboundSwingPacket(InteractionHand.MAIN_HAND));
	}
	
	/** Swing after a successful block click (animation + swing packet). */
	public static void swingUse()
	{
		swing(true, true);
	}

	/** True while the player has hidden the HUD (F1). */
	public static boolean hudHidden()
	{
		return Minecraft.getInstance().options.hideGui;
	}
	
	/** Keyboard key for a key code from this version's input backend. */
	public static InputConstants.Key key(int code)
	{
		return InputConstants.Type.KEYSYM.getOrCreate(code);
	}

	public static int motionEntityId(
		net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket packet)
	{
		return packet.getId();
	}

	/**
	 * Feeds {@link View} before HUD world overlays. On 1.21.11 a mixin on the
	 * level renderer captures the frame's matrices, so nothing to do here.
	 */
	public static void updateView()
	{}

	/** Re-lays out the GUI after a GUI scale change. */
	public static void resizeGui()
	{
		Minecraft.getInstance().resizeDisplay();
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
						.afterRender(screen).register((s, g, mx, my, delta) ->
							painter.accept(
								new GraphicsCanvas(g, Minecraft.getInstance().font)));
			});
	}

	/** Shift-clicks a slot of the open container. */
	public static void quickMove(int slot)
	{
		Minecraft mc = Minecraft.getInstance();
		mc.gameMode.handleInventoryMouseClick(mc.player.containerMenu.containerId,
			slot, 0, net.minecraft.world.inventory.ClickType.QUICK_MOVE,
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
		mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, menuSlot, 40,
			net.minecraft.world.inventory.ClickType.SWAP, p);
	}
}
