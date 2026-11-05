package com.baseline.client.combat;

import java.util.HashMap;
import java.util.Map;

import com.baseline.client.event.EventBus;
import com.baseline.client.event.Events;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * Remembers every cobweb this client placed, by hand or by a module, for as
 * long as it stands. Lets helpers tell your own webs (a web bubble) from
 * webs someone put on you.
 */
public final class PlacedWebs
{
	private PlacedWebs()
	{}

	/** Ticks a placement may take to show up before it is forgotten. */
	private static final int GRACE = 20;

	/** A placement, and whether its web has been seen standing yet. */
	private static final class Entry
	{
		final long placedAt;
		boolean seen;

		Entry(long placedAt)
		{
			this.placedAt = placedAt;
		}
	}

	private static final Map<BlockPos, Entry> WEBS = new HashMap<>();
	private static Level level;
	private static long tick;

	public static void install(EventBus bus)
	{
		bus.subscribe(Events.UseItemOn.class, PlacedWebs::onUse);
		bus.subscribe(Events.TickEnd.class, e -> cleanUp());
	}

	/**
	 * Did this client place the web standing at {@code pos}? Once our web
	 * is gone the entry is dropped on the next tick, so a web someone else
	 * puts back in the same spot is never mistaken for ours.
	 */
	public static boolean isOwn(BlockPos pos)
	{
		return WEBS.containsKey(pos) && level != null
			&& level.getBlockState(pos).is(Blocks.COBWEB);
	}

	private static void onUse(Events.UseItemOn e)
	{
		Minecraft mc = Minecraft.getInstance();
		if(mc.player == null)
			return;
		ItemStack stack = mc.player.getItemInHand(e.hand());
		if(!stack.is(Items.COBWEB))
			return;
		BlockPlaceContext ctx =
			new BlockPlaceContext(mc.player, e.hand(), stack, e.hit());
		if(ctx.canPlace())
			WEBS.put(ctx.getClickedPos().immutable(), new Entry(tick));
	}

	private static void cleanUp()
	{
		tick++;
		Minecraft mc = Minecraft.getInstance();
		if(mc.level != level)
		{
			WEBS.clear();
			level = mc.level;
		}
		if(level == null || WEBS.isEmpty())
			return;
		WEBS.entrySet().removeIf(en -> {
			Entry e = en.getValue();
			if(level.getBlockState(en.getKey()).is(Blocks.COBWEB))
			{
				e.seen = true;
				return false;
			}
			// ours broke, or it never showed up (placement rejected)
			return e.seen || tick - e.placedAt > GRACE;
		});
	}
}
