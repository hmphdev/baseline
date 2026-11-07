package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;

/**
 * Eats soup or throws healing potions from the hotbar when you are hurt.
 * Everything happens through the same slot change and use packets a player
 * sends, one item at a time.
 */
public final class Throwpot extends Module
{
	private enum Type
	{
		BOTH("Both"),
		POTS("Pots"),
		SOUP("Soup");
		
		private final String label;
		
		Type(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	private enum Mode
	{
		DYNAMIC("Dynamic"),
		SINGLE("Single");
		
		private final String label;
		
		Mode(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	private static final int HOTBAR = 9;
	
	private final Choice<Type> type = add(new Choice<>("Type",
		"What to heal with. Splash potions land where you look, so aim"
			+ " down.", Type.BOTH));
	private final Choice<Mode> mode = add(new Choice<>("Mode",
		"Dynamic: only as much as your missing health needs. Single: one item.",
		Mode.DYNAMIC));
	private final Slider delay = add(new Slider("Delay",
		"Milliseconds between items.", 80, 0, 200, 5).unit(" ms"));
	private final Toggle scroll = add(new Toggle("Scroll",
		"Scroll through the hotbar one slot at a time instead of jumping.",
		false));
	private final Slider scrollDelay = add(new Slider("Scroll delay",
		"Milliseconds between scroll steps.", 100, 0, 200, 5).unit(" ms"))
		.visibleWhen(scroll::on);
	private final Toggle random = add(new Toggle("Random",
		"Use the hotbar slots in a random order.", false));
	private final Toggle throwBowls = add(new Toggle("Throw bowls",
		"Throw the bowl after eating soup.", true));
	
	private final List<Integer> queue = new ArrayList<>();
	private int savedSlot = -1;
	private int index;
	private int wait;
	private int target = -1;
	private boolean eating;
	private int eatSlot;
	private int eatCount;
	private int eatTimeout;
	
	public Throwpot()
	{
		super("Throwpot", "Eats soup or throws healing potions from the hotbar.",
			Category.COMBAT);
	}
	
	@Override
	protected void onEnable()
	{
		LocalPlayer p = mc.player;
		savedSlot = p == null ? -1 : p.getInventory().getSelectedSlot();
		queue.clear();
		index = 0;
		wait = 0;
		target = -1;
		eating = false;
		if(p != null)
			build(p);
		listen(Events.TickEnd.class, e -> tick());
	}
	
	private void build(LocalPlayer p)
	{
		List<Integer> order = new ArrayList<>();
		for(int i = 0; i < HOTBAR; i++)
			order.add(i);
		if(random.on())
			Collections.shuffle(order);
		
		// Vape ignores absorption here too: it is not health we can heal
		float missing = p.getMaxHealth() - p.getHealth();
		float queued = 0;
		for(int slot : order)
		{
			ItemStack stack = p.getInventory().getItem(slot);
			if(!wanted(stack))
				continue;
			if(mode.is(Mode.DYNAMIC) && queued >= missing)
				break;
			queue.add(slot);
			queued += heal(stack);
			if(mode.is(Mode.SINGLE))
				break;
		}
	}
	
	private void tick()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null)
			return;
		if(p.containerMenu != p.inventoryMenu || p.isSpectator())
			return;
		
		if(eating)
		{
			ItemStack held = p.getInventory().getItem(eatSlot);
			// stew stacks to 1, so eating turns the item into a bowl rather
			// than dropping the count
			if(held.isEmpty() || !held.is(Items.MUSHROOM_STEW)
				|| held.getCount() < eatCount)
			{
				eating = false;
				if(throwBowls.on() && p.getInventory().getSelectedSlot()
					== eatSlot)
					dropHeld(p);
				wait = ticks(delay.value());
				target = -1;
				index++;
				return;
			}
			if(--eatTimeout <= 0)
			{
				eating = false;
				wait = ticks(delay.value());
				target = -1;
				index++;
			}
			return;
		}
		
		if(wait > 0)
		{
			wait--;
			return;
		}
		
		if(index >= queue.size())
		{
			setEnabled(false);
			return;
		}
		
		int slot = queue.get(index);
		if(!wanted(p.getInventory().getItem(slot)))
		{
			index++;
			target = -1;
			return;
		}
		if(target < 0)
			target = slot;
		
		int selected = p.getInventory().getSelectedSlot();
		if(scroll.on() && selected != target)
		{
			select(p, selected + Integer.signum(target - selected));
			wait = ticks(scrollDelay.value());
			return;
		}
		if(selected != target)
			select(p, target);
		
		ItemStack stack = p.getInventory().getItem(target);
		boolean soup = stack.is(Items.MUSHROOM_STEW);
		mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
		if(soup)
		{
			eating = true;
			eatSlot = target;
			eatCount = stack.getCount();
			eatTimeout = 80;
		}
		else
		{
			index++;
			target = -1;
			wait = ticks(delay.value());
		}
	}
	
	private boolean wanted(ItemStack stack)
	{
		if(type.is(Type.SOUP))
			return stack.is(Items.MUSHROOM_STEW);
		if(type.is(Type.POTS))
			return potion(stack);
		return stack.is(Items.MUSHROOM_STEW) || potion(stack);
	}
	
	private static boolean potion(ItemStack stack)
	{
		if(!stack.is(Items.SPLASH_POTION))
			return false;
		PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
		if(contents == null)
			return false;
		for(MobEffectInstance effect : contents.getAllEffects())
			if(effect.is(MobEffects.INSTANT_HEALTH)
				|| effect.is(MobEffects.REGENERATION))
				return true;
		return false;
	}
	
	private static float heal(ItemStack stack)
	{
		if(stack.is(Items.MUSHROOM_STEW))
		{
			FoodProperties food = stack.get(DataComponents.FOOD);
			return food == null ? 6 : food.nutrition();
		}
		PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
		if(contents != null)
		{
			int best = 0;
			for(MobEffectInstance effect : contents.getAllEffects())
				// instant health is 4 << amplifier; regeneration is a
				// rough estimate, it heals over time
				if(effect.is(MobEffects.INSTANT_HEALTH))
					best = Math.max(best,
						4 << Math.min(effect.getAmplifier(), 5));
				else if(effect.is(MobEffects.REGENERATION))
					best = Math.max(best,
						4 * (effect.getAmplifier() + 1));
			if(best > 0)
				return best;
		}
		return 6;
	}
	
	private static int ticks(double ms)
	{
		return Math.max(0, (int)Math.round(ms / 50.0));
	}
	
	private static void select(LocalPlayer p, int slot)
	{
		p.getInventory().setSelectedSlot(slot);
		p.connection.send(new ServerboundSetCarriedItemPacket(slot));
	}
	
	/** Same packets as a player pressing the drop key once. */
	private static void dropHeld(LocalPlayer p)
	{
		p.getInventory().removeFromSelected(false);
		p.connection.send(new ServerboundPlayerActionPacket(
			ServerboundPlayerActionPacket.Action.DROP_ITEM, BlockPos.ZERO,
			Direction.DOWN));
	}
	
	@Override
	protected void onDisable()
	{
		LocalPlayer p = mc.player;
		if(savedSlot >= 0 && p != null)
			select(p, savedSlot);
		savedSlot = -1;
		queue.clear();
		index = 0;
		wait = 0;
		target = -1;
		eating = false;
	}
}
