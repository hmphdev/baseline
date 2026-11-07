package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Keeps a Totem of Undying in the offhand. After one pops it brings the next
 * one over, using the same slot-to-offhand swap click a player makes by
 * hovering a slot and pressing the offhand key.
 */
public final class AutoTotem extends Module
{
	private enum Mode
	{
		ALWAYS("Always"),
		LOW_HEALTH("Low health");
		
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
	
	/** Player-inventory menu slots: 9-35 main inventory, 36-44 hotbar. */
	private static final int FIRST = 9, LAST = 44;
	
	private final Choice<Mode> mode = add(new Choice<>("Mode",
		"Always: hold a totem all the time. Low health: only once your health"
			+ " is at or below the limit.",
		Mode.ALWAYS));
	private final Slider health = add(new Slider("Health",
		"Bring the totem when health (with absorption) is at or below this,"
			+ " in hearts.",
		5, 0.5, 10, 0.5).unit(" ♥"))
		.visibleWhen(() -> mode.is(Mode.LOW_HEALTH));
	private final Slider delay = add(new Slider("Delay",
		"Ticks to wait between swaps.", 2, 0, 10, 1).unit(" ticks"));
	private final Toggle replace = add(new Toggle("Replace offhand",
		"Swap out whatever is in the offhand (a shield, say). Off: only fill"
			+ " an empty offhand.",
		true));
	private final Toggle hotbarOnly = add(new Toggle("Hotbar only",
		"Only take totems from the hotbar, not the main inventory.", false));
	private final Toggle randomSlot = add(new Toggle("Random slot",
		"Pick a random matching slot instead of the first one.", true));
	private final Toggle extraRandom = add(new Toggle("Extra randomization",
		"Add up to the delay again as random jitter between swaps.", true));
	
	private final Random random = new Random();
	private int wait;
	
	public AutoTotem()
	{
		super("AutoTotem", "Keeps a Totem of Undying in your offhand.",
			Category.COMBAT);
	}
	
	@Override
	protected void onEnable()
	{
		wait = 0;
		listen(Events.TickEnd.class, e -> tick());
	}
	
	private void tick()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null)
			return;
		if(wait > 0)
		{
			wait--;
			return;
		}
		// the click below is for the inventory menu; any other open
		// container would read the slot number differently
		if(p.containerMenu != p.inventoryMenu || p.isSpectator())
			return;
		ItemStack off = p.getOffhandItem();
		if(off.is(Items.TOTEM_OF_UNDYING))
			return;
		if(!off.isEmpty() && !replace.on())
			return;
		if(mode.is(Mode.LOW_HEALTH)
			&& p.getHealth() + p.getAbsorptionAmount() > health.value() * 2)
			return;
		int slot = find(p);
		if(slot < 0)
			return;
		// main-inventory totems need a window click, which Grim's
		// MultiActionsC rejects while moving: wait for a standstill
		if(slot < 36 && moving())
			return;
		Compat.swapOffhand(slot);
		int delayTicks = delay.intValue();
		wait = delayTicks
			+ (extraRandom.on() ? random.nextInt(delayTicks + 1) : 0);
	}
	
	private boolean moving()
	{
		return mc.options.keyUp.isDown() || mc.options.keyDown.isDown()
			|| mc.options.keyLeft.isDown() || mc.options.keyRight.isDown()
			|| mc.options.keyShift.isDown() || mc.options.keySprint.isDown();
	}
	
	private int find(LocalPlayer p)
	{
		List<Integer> slots = new ArrayList<>();
		// hotbar first: that swap uses the vanilla offhand key packet
		for(int i = 36; i <= LAST; i++)
			if(matches(p, i))
				slots.add(i);
		if(slots.isEmpty() && !hotbarOnly.on())
			for(int i = FIRST; i < 36; i++)
				if(matches(p, i))
					slots.add(i);
		if(slots.isEmpty())
			return -1;
		return randomSlot.on() ? slots.get(random.nextInt(slots.size()))
			: slots.get(0);
	}
	
	private static boolean matches(LocalPlayer p, int slot)
	{
		return p.inventoryMenu.getSlot(slot).getItem()
			.is(Items.TOTEM_OF_UNDYING);
	}
	
	private int count(LocalPlayer p)
	{
		int n = p.getOffhandItem().is(Items.TOTEM_OF_UNDYING)
			? p.getOffhandItem().getCount() : 0;
		for(int i = FIRST; i <= LAST; i++)
		{
			ItemStack s = p.inventoryMenu.getSlot(i).getItem();
			if(s.is(Items.TOTEM_OF_UNDYING))
				n += s.getCount();
		}
		return n;
	}
	
	@Override
	public String suffix()
	{
		return mc.player == null ? null : Integer.toString(count(mc.player));
	}
}
