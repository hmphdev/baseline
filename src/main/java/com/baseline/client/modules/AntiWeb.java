package com.baseline.client.modules;

import com.baseline.client.Baseline;
import com.baseline.client.combat.PlacedWebs;
import com.baseline.client.combat.TickActions;
import com.baseline.client.combat.Weapons;
import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.gui.Keys;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Breaks a cobweb you are stuck in, when your crosshair is on it. With your
 * eyes inside a web (a head web) the crosshair is always on it, so that case
 * needs no aiming at all.
 *
 * It never mines a web you placed yourself, so a web bubble stays up.
 *
 * Mining is vanilla's own: AntiWeb only holds the attack key, so the dig
 * packets, swing (or 26.3's punch packet), break speed and break delay are
 * exactly what a player holding left click sends. The tool switch is a
 * hotbar change before the dig in the same input step, the order vanilla
 * uses for a hotbar key.
 */
public final class AntiWeb extends Module
{
	private final Toggle feetWebs = add(new Toggle("Feet webs",
		"Also break webs you are in below your eyes (you have to look at"
			+ " them). Head webs are always broken.",
		true));
	private final Toggle skipOwn = add(new Toggle("Skip own webs",
		"Never break a web you placed (keeps a web bubble up).", true));
	private final Toggle autoTool = add(new Toggle("Auto tool",
		"Switch to the fastest hotbar tool for webs (shears, sword) while"
			+ " breaking, and back after.",
		true));
	private final Slider swapBack = add(new Slider("Swap-back delay",
		"Ticks to wait after the web breaks before switching back.", 1, 1, 5,
		1)).visibleWhen(autoTool::on);

	private final Minecraft mc = Minecraft.getInstance();
	private boolean pressed;
	private int originSlot = -1;
	private int toolSlot = -1;
	private long tick;
	private long swapBackAt = -1;

	public AntiWeb()
	{
		super("AntiWeb", "Breaks webs someone put on you.", Category.COMBAT);
	}

	@Override
	protected void onEnable()
	{
		listen(Events.InputPhase.class, e -> onInput());
		listen(Events.TickEnd.class, e -> tick++);
	}

	@Override
	protected void onDisable()
	{
		release();
		if(originSlot >= 0 && mc.player != null
			&& mc.player.getInventory().getSelectedSlot() == toolSlot)
			mc.player.getInventory().setSelectedSlot(originSlot);
		originSlot = toolSlot = -1;
		swapBackAt = -1;
	}

	private void onInput()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.level == null || mc.gameMode == null)
			return;

		BlockPos web = targetWeb(p);
		if(web == null)
		{
			if(pressed)
			{
				release();
				swapBackAt = tick + swapBack.intValue();
			}
			swapBackIfDue(p);
			return;
		}

		swapBackAt = -1;
		if(autoTool.on())
			selectTool(p, mc.level.getBlockState(web));
		if(!pressed)
		{
			// held by the player already: vanilla mines, we only picked the tool
			if(mc.options.keyAttack.isDown())
				return;
			mc.options.keyAttack.setDown(true);
			pressed = true;
		}
	}

	/** The web under the crosshair, if it is one you are stuck in. */
	private BlockPos targetWeb(LocalPlayer p)
	{
		if(Compat.screen() != null || p.isUsingItem()
			|| TickActions.placed()
			|| Baseline.modules().get(AttributeSwap.class).isMidSwap())
			return null;
		if(!(mc.hitResult instanceof BlockHitResult hit)
			|| hit.getType() != HitResult.Type.BLOCK)
			return null;
		BlockPos pos = hit.getBlockPos();
		if(!mc.level.getBlockState(pos).is(Blocks.COBWEB))
			return null;
		if(skipOwn.on() && PlacedWebs.isOwn(pos))
			return null;
		AABB cell = new AABB(pos);
		if(cell.contains(p.getEyePosition()))
			return pos;
		return feetWebs.on() && p.getBoundingBox().intersects(cell) ? pos
			: null;
	}

	private void selectTool(LocalPlayer p, BlockState state)
	{
		var inv = p.getInventory();
		int selected = inv.getSelectedSlot();
		int best = selected;
		double bestSpeed = speed(inv.getItem(selected), state);
		for(int i = 0; i < 9; i++)
		{
			double s = speed(inv.getItem(i), state);
			if(s > bestSpeed + 1e-6)
			{
				best = i;
				bestSpeed = s;
			}
		}
		if(best == selected)
			return;
		if(originSlot < 0)
			originSlot = selected;
		toolSlot = best;
		inv.setSelectedSlot(best);
	}

	/** Mining speed of {@code stack} on {@code state}, with Efficiency. */
	private static double speed(ItemStack stack, BlockState state)
	{
		double s = stack.getDestroySpeed(state);
		if(s > 1)
		{
			int eff = Weapons.level(stack, Weapons.enchant("efficiency"));
			if(eff > 0)
				s += eff * eff + 1;
		}
		return s;
	}

	private void swapBackIfDue(LocalPlayer p)
	{
		if(originSlot < 0)
			return;
		// the player picked another slot: their choice wins
		if(p.getInventory().getSelectedSlot() != toolSlot)
		{
			originSlot = toolSlot = -1;
			return;
		}
		if(swapBackAt < 0 || tick < swapBackAt || TickActions.attacked()
			|| TickActions.placed())
			return;
		p.getInventory().setSelectedSlot(originSlot);
		originSlot = toolSlot = -1;
		swapBackAt = -1;
	}

	private void release()
	{
		if(!pressed)
			return;
		pressed = false;
		KeyMapping attack = mc.options.keyAttack;
		// leave it down if the player is physically holding it
		String id = attack.saveString();
		boolean held = id.equals("key.mouse.left")
			? mc.mouseHandler.isLeftPressed()
			: id.startsWith("key.keyboard.") && Compat.isKeyDown(Keys.fromId(id));
		attack.setDown(held);
	}
}
