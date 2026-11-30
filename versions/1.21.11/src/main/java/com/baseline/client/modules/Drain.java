package com.baseline.client.modules;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.Baseline;
import com.baseline.client.combat.TickActions;
import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Steals an opponent's escape water from a web fight ("draining", the
 * diamond-SMP / 1.8+ web-PvP counter): the moment they place water next to
 * a web that is holding a target, that water is scooped with an empty
 * bucket (bucket drain — the water ends up in your bucket) or replaced by
 * a cobweb (web drain — costs a web), so they stay trapped without their
 * water.
 *
 * Like WebAura it never turns your head. A fluid-only ray (the one the
 * crosshair uses when you hold a bucket) finds the water source; the
 * clicks themselves are exactly what a player right-clicking there sends,
 * because the vanilla crosshair ignores fluids and hits the block behind
 * the water:
 * <ul>
 * <li>Bucket drain: vanilla's click cascade — the block click under the
 * water ({@code useItemOn}, usually PASS on plain ground), then the item
 * use ({@code useItem}) whose server side does the bucket's own
 * fluid raycast and scoops the source.</li>
 * <li>Web drain: a plain block click with a cobweb, where vanilla's
 * placement logic targets the water cell (the fluid is replaceable), so
 * the web lands in it and the water is gone.</li>
 * </ul>
 *
 * Never a click in a tick that already has an attack or another placement,
 * hotbar only (no inventory clicks), and never a slot change after the
 * click in the same tick.
 *
 * Not a macro: the first click after the water appears waits a human
 * reaction time drawn from a bell curve (most often around a third of the
 * setting, never below 100 ms), every retry waits the vanilla right-click
 * delay plus jitter, and "Movement-safe" re-checks the click from where
 * you will be after this tick's movement — the same rays anti-cheats
 * re-cast after your next movement packet (the fluid ray for the bucket,
 * the block ray for the placement).
 */
public final class Drain extends Module
{
	private enum Mode
	{
		BUCKET("Bucket"),
		WEB("Web"),
		ANY("Any");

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

	private final Choice<Mode> mode = add(new Choice<>("Drain with",
		"Bucket: scoop the water source with an empty bucket (steals their"
			+ " water). Web: place a cobweb into the source cell (costs a"
			+ " web). Any: whichever the hotbar has.",
		Mode.ANY));
	private final Toggle keepWeb = add(new Toggle("Keep web",
		"Only drain water whose flow would reach a web holding a target (the"
			+ " web that traps them stays). Off: drain any water source"
			+ " under the crosshair.",
		true));
	private final Slider range = add(new Slider("Drain range",
		"Furthest click distance. Capped by your real block reach.", 4.5, 1,
		6, 0.05));
	private final Toggle movementSafe = add(new Toggle("Movement-safe",
		"Only click when the same look from where you will be after this"
			+ " tick's movement still hits the water (what anti-cheats"
			+ " re-check). Turning this off drains more often near edges and"
			+ " max range, but those are the clicks that get flagged.",
		true));
	private final Slider margin = add(new Slider("Safety margin",
		"Extra distance kept from block edges and max reach.", 0.1, 0, 0.5,
		0.01)).visibleWhen(movementSafe::on);
	private final Slider reaction = add(new Slider("Reaction",
		"Longest reaction delay after the water appears, most often around"
			+ " a third of it.",
		350, 100, 1000, 25)).unit("ms");
	private final Slider retryDelay = add(new Slider("Retry delay",
		"Minimum ticks between two drain attempts when the first click"
			+ " missed or was skipped. Up to 2 random ticks are added.",
		4, 2, 20, 1));
	private final Slider swapBack = add(new Slider("Swap-back delay",
		"Ticks to hold the drain item before switching back. Never 0: a slot"
			+ " change after a click in the same tick is not something"
			+ " vanilla does.",
		1, 1, 5, 1));

	private final Minecraft mc = Minecraft.getInstance();
	private long tick;
	private long nextAttempt = -1;
	private long swapBackAt = -1;
	private int originSlot = -1;
	private int toolSlot = -1;

	/** Water cells this module has noticed (first tick seen). */
	private final Map<BlockPos, Long> seen = new HashMap<>();

	public Drain()
	{
		super("Drain", "Steals the water a webbed target places to escape.",
			Category.COMBAT);
	}

	@Override
	protected void onEnable()
	{
		listen(Events.InputPhase.class, e -> onInput());
		listen(Events.TickEnd.class, e ->
		{
			tick++;
			forgetGoneWater();
		});
	}

	@Override
	protected void onDisable()
	{
		restoreSlot();
		seen.clear();
		nextAttempt = -1;
		swapBackAt = -1;
	}

	private void restoreSlot()
	{
		if(originSlot >= 0 && mc.player != null
			&& mc.player.getInventory().getSelectedSlot() == toolSlot)
			mc.player.getInventory().setSelectedSlot(originSlot);
		originSlot = toolSlot = -1;
	}

	private void onInput()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.level == null || mc.gameMode == null)
			return;
		swapBackIfDue(p);
		if(tick < nextAttempt || !mayAct(p))
			return;

		BlockHitResult fluid = fluidHit(p);
		if(fluid == null || fluid.getType() != HitResult.Type.BLOCK
			|| fluid.isInside())
			return;
		BlockPos source = fluid.getBlockPos().immutable();
		if(!isWaterSource(source))
			return;
		if(eyeTooFar(p, fluid.getLocation()))
			return;
		if(!helps(p, source))
			return;

		// the first tick this water is visible starts the reaction timer;
		// water that was scooped and placed back starts it over
		if(!seen.containsKey(source))
		{
			seen.put(source, tick);
			nextAttempt = tick + reactionTicks();
			return;
		}
		act(p, source);
	}

	private boolean mayAct(LocalPlayer p)
	{
		return Compat.screen() == null && !p.isUsingItem()
			&& !mc.gameMode.isDestroying() && !TickActions.attacked()
			&& !TickActions.placed() && !mc.options.keyUse.isDown()
			&& !Baseline.modules().get(AttributeSwap.class).isMidSwap();
	}

	/**
	 * Reaction delay in ticks: a bell curve around a third of the setting
	 * (human reaction to a sudden visual change is 100-350 ms), cut to its
	 * range and never below 100 ms.
	 */
	private long reactionTicks()
	{
		double maxMs = reaction.value();
		double ms = ThreadLocalRandom.current().nextGaussian() * maxMs * 0.28
			+ maxMs * 0.38;
		ms = Math.max(100, Math.min(maxMs, ms));
		return Math.max(2, Math.round(ms / 50.0));
	}

	/** Retries wait the vanilla right-click repeat delay plus jitter. */
	private long retryTicks()
	{
		return retryDelay.intValue() + ThreadLocalRandom.current().nextInt(3);
	}

	/** Water cells that stopped being a source are forgotten. */
	private void forgetGoneWater()
	{
		if(seen.isEmpty() || mc.level == null)
			return;
		seen.entrySet().removeIf(e -> !isWaterSource(e.getKey()));
	}

	// -------------------------------------------------------- the target

	/**
	 * The fluid-only ray a player sees when they hold a bucket (what the
	 * bucket's own use re-does on the server): the crosshair is on the
	 * water exactly when a click would scoop it. Detection only — no
	 * packet is built from this hit.
	 */
	private BlockHitResult fluidHit(LocalPlayer p)
	{
		Vec3 eye = p.getEyePosition();
		Vec3 look = p.getViewVector(1);
		double reach = Math.min(range.value(), p.blockInteractionRange());
		Vec3 end = eye.add(look.scale(reach));
		return mc.level.clip(new ClipContext(eye, end,
			ClipContext.Block.OUTLINE, ClipContext.Fluid.SOURCE_ONLY, p));
	}

	/**
	 * The block-only ray the vanilla crosshair uses (it never picks
	 * fluids): what a real right-click's hit is — the block under or
	 * behind the water.
	 */
	private BlockHitResult blockHit(LocalPlayer p, Vec3 eye)
	{
		Vec3 look = p.getViewVector(1);
		double reach = Math.min(range.value(), p.blockInteractionRange());
		Vec3 end = eye.add(look.scale(reach));
		return mc.level.clip(new ClipContext(eye, end,
			ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
	}

	private boolean eyeTooFar(LocalPlayer p, Vec3 at)
	{
		return p.getEyePosition().distanceTo(at)
			> Math.min(range.value(), p.blockInteractionRange());
	}

	private boolean isWaterSource(BlockPos pos)
	{
		FluidState f = mc.level.getFluidState(pos);
		return f.is(Fluids.WATER) && f.isSource();
	}

	/**
	 * Draining this source must actually help: with "Keep web" the water
	 * must be escape water, one whose flow would reach a web that holds a
	 * target. The trapped entity is what counts, not the web's owner: the
	 * counter is the same whether the trap web is yours (WebAura's) or
	 * theirs.
	 */
	private boolean helps(LocalPlayer p, BlockPos source)
	{
		if(!keepWeb.on())
			return true;
		AABB area = new AABB(source).inflate(6);
		for(Entity e : mc.level.getEntities(p, area))
		{
			if(!(e instanceof LivingEntity) || e instanceof ArmorStand)
				continue;
			List<BlockPos> cells = webCells((LivingEntity)e);
			if(!cells.isEmpty() && flowReaches(source, cells))
				return true;
		}
		return false;
	}

	// -------------------------------------------------- water flow model

	/**
	 * Vanilla water spread, followed as the server does it: from each wet
	 * cell to the sides and down, one layer at a time, never climbing.
	 * Does it reach any of {@code cells} within {@code SPREAD} steps? A
	 * cell is checked before it must be able to hold water, so a web cell
	 * (what the flow would wash away) counts as reached.
	 */
	private static final int SPREAD = 5;

	private boolean flowReaches(BlockPos source, List<BlockPos> cells)
	{
		Set<BlockPos> wanted = new HashSet<>();
		for(BlockPos c : cells)
			wanted.add(c.immutable());
		Set<BlockPos> visited = new HashSet<>();
		ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
		frontier.add(source.immutable());
		visited.add(source.immutable());
		for(int depth = 0; depth < SPREAD && !frontier.isEmpty(); depth++)
		{
			int n = frontier.size();
			for(int i = 0; i < n; i++)
			{
				BlockPos at = frontier.poll();
				for(Direction d : new Direction[]{Direction.DOWN,
					Direction.NORTH, Direction.SOUTH, Direction.WEST,
					Direction.EAST})
				{
					BlockPos next = at.relative(d).immutable();
					if(!visited.add(next))
						continue;
					if(wanted.contains(next))
						return true;
					if(canHoldWater(next))
						frontier.add(next);
				}
			}
		}
		return false;
	}

	private boolean canHoldWater(BlockPos pos)
	{
		BlockState state = mc.level.getBlockState(pos);
		return state.isAir() || state.getFluidState().is(Fluids.WATER);
	}

	/** The cobweb cells that hold this entity (feet layer and above). */
	private List<BlockPos> webCells(LivingEntity e)
	{
		List<BlockPos> cells = new ArrayList<>();
		AABB box = e.getBoundingBox();
		int x0 = Mth.floor(box.minX), x1 = Mth.floor(box.maxX - 1e-4);
		int z0 = Mth.floor(box.minZ), z1 = Mth.floor(box.maxZ - 1e-4);
		int y0 = Mth.floor(box.minY + 0.01), y1 = Mth.floor(box.maxY - 1e-4);
		for(int y = y0; y <= y1; y++)
			for(int x = x0; x <= x1; x++)
				for(int z = z0; z <= z1; z++)
				{
					BlockPos b = new BlockPos(x, y, z);
					if(mc.level.getBlockState(b).is(Blocks.COBWEB))
						cells.add(b);
				}
		return cells;
	}

	// -------------------------------------------------------- the click

	private void act(LocalPlayer p, BlockPos source)
	{
		boolean bucket = !mode.is(Mode.WEB);
		if(bucket)
		{
			int slot = slotOf(p, Items.BUCKET);
			if(slot >= 0)
			{
				if(scoop(p, slot, source))
					afterClick();
				else
					scheduleRetry();
				return;
			}
			if(mode.is(Mode.BUCKET))
			{
				// bucket mode with no empty bucket: nothing to do until
				// the hotbar changes
				scheduleRetry();
				return;
			}
		}
		int web = slotOf(p, Items.COBWEB);
		if(web < 0)
		{
			scheduleRetry();
			return;
		}
		if(webDrain(p, web, source))
			afterClick();
		else
			scheduleRetry();
	}

	/**
	 * Where we will be after this tick's movement, with a margin: the
	 * positions an anti-cheat re-casts our rays from after the next
	 * movement packet.
	 */
	private Vec3[] futureEyes(LocalPlayer p)
	{
		double m = Math.min(margin.value(), 0.4);
		Vec3 eye = p.getEyePosition();
		Vec3 next = eye.add(p.getDeltaMovement());
		return new Vec3[]{eye, next, next.add(m, 0, m), next.add(-m, 0, -m),
			next.add(m, 0, -m), next.add(-m, 0, m)};
	}

	/**
	 * The bucket scoop is re-checked with the bucket's own fluid ray: from
	 * every position we might be seen at, the same look must still hit the
	 * source.
	 */
	private boolean scoopSafe(LocalPlayer p, BlockPos source)
	{
		if(!movementSafe.on())
			return true;
		double reach = p.blockInteractionRange();
		double m = Math.min(margin.value(), 0.4);
		Vec3 look = p.getViewVector(1);
		for(Vec3 eye : futureEyes(p))
		{
			BlockHitResult r = mc.level.clip(new ClipContext(eye,
				eye.add(look.scale(reach - m)), ClipContext.Block.OUTLINE,
				ClipContext.Fluid.SOURCE_ONLY, p));
			if(!source.equals(r.getBlockPos()))
				return false;
		}
		return true;
	}

	/**
	 * Vanilla's click cascade for the scoop: the real crosshair hit is a
	 * block (the floor under or the block behind the water; the vanilla
	 * crosshair never picks fluids), so a player's click is the block use
	 * first, and only when that passes does the item use run — where the
	 * bucket's server-side fluid raycast scoops the source. Both calls are
	 * vanilla's own, so the packets are exactly a player right-clicking
	 * with a bucket.
	 */
	private boolean scoop(LocalPlayer p, int slot, BlockPos source)
	{
		if(!scoopSafe(p, source))
			return false;
		if(!select(p, slot, Items.BUCKET))
			return false;
		if(mc.hitResult instanceof BlockHitResult block
			&& block.getType() == HitResult.Type.BLOCK && !block.isInside())
		{
			InteractionResult blockUse =
				mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, block);
			TickActions.markPlaced();
			// vanilla stops the click on a successful or failed block use;
			// only a pass falls through to the item use
			if(blockUse instanceof InteractionResult.Success
				|| blockUse instanceof InteractionResult.Fail)
				return true;
		}
		InteractionResult use =
			mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
		TickActions.markPlaced();
		// the bucket's arm animation usually comes from the server (it
		// cannot be predicted); swing only when vanilla's result asks the
		// client to, like startUseItem does
		if(use instanceof InteractionResult.Success s
			&& s.swingSource().name().equals("CLIENT"))
			Compat.swingUse();
		return true;
	}

	/**
	 * The placement is re-checked the way anti-cheats re-check any
	 * placement: from where we will be, the block ray (the vanilla
	 * crosshair ignores fluids) must still lead to a cobweb placement
	 * into the water cell.
	 */
	private boolean webSafe(LocalPlayer p, ItemStack web, BlockHitResult hit,
		BlockPos source)
	{
		if(!movementSafe.on())
			return true;
		double reach = p.blockInteractionRange();
		double m = Math.min(margin.value(), 0.4);
		if(p.getEyePosition().distanceTo(hit.getLocation()) > reach - m)
			return false;
		for(Vec3 from : futureEyes(p))
		{
			BlockHitResult r = blockHit(p, from);
			if(!placementInto(placeContext(p, web, r), source))
				return false;
		}
		return true;
	}

	private BlockPlaceContext placeContext(LocalPlayer p, ItemStack web,
		BlockHitResult hit)
	{
		if(hit == null || hit.getType() != HitResult.Type.BLOCK
			|| hit.isInside())
			return null;
		return new BlockPlaceContext(p, InteractionHand.MAIN_HAND, web, hit);
	}

	/** Does clicking {@code ctx} put the cobweb into {@code source}? */
	private boolean placementInto(BlockPlaceContext ctx, BlockPos source)
	{
		return ctx != null && ctx.canPlace()
			&& ctx.getClickedPos().equals(source);
	}

	/**
	 * The web drain: a plain block click with a cobweb, on the real
	 * crosshair hit (the block under the water — the vanilla crosshair
	 * ignores fluids). The water cell is replaceable, so vanilla's
	 * placement puts the web into it and removes the fluid, exactly the
	 * right-click a player does to web-drain.
	 */
	private boolean webDrain(LocalPlayer p, int slot, BlockPos source)
	{
		// exactly what a player would click: the crosshair's own block hit
		if(!(mc.hitResult instanceof BlockHitResult hit)
			|| hit.getType() != HitResult.Type.BLOCK || hit.isInside())
			return false;
		ItemStack web = p.getInventory().getItem(slot);
		if(!placementInto(placeContext(p, web, hit), source))
			return false;
		if(!webSafe(p, web, hit, source))
			return false;
		if(!select(p, slot, Items.COBWEB))
			return false;
		InteractionResult result =
			mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
		TickActions.markPlaced();
		// like WebAura: the swing the placement itself calls for, so the
		// arm shows what the server will swing for anyway
		if(result instanceof InteractionResult.Success s
			&& !s.swingSource().name().equals("NONE")
			&& !s.swingSource().name().equals("SERVER"))
			Compat.swingUse();
		return true;
	}

	/** After any drain click: when to try again and when to swap back. */
	private void afterClick()
	{
		nextAttempt = tick + retryTicks();
		scheduleSwapBack();
	}

	private void scheduleRetry()
	{
		nextAttempt = tick + retryTicks();
		scheduleSwapBack();
	}

	private void scheduleSwapBack()
	{
		if(originSlot >= 0)
			swapBackAt = tick + swapBack.intValue()
				+ ThreadLocalRandom.current().nextInt(2);
	}

	private static int slotOf(LocalPlayer p, Item item)
	{
		if(p.getMainHandItem().is(item))
			return p.getInventory().getSelectedSlot();
		for(int i = 0; i < 9; i++)
			if(p.getInventory().getItem(i).is(item))
				return i;
		return -1;
	}

	private boolean select(LocalPlayer p, int slot, Item expect)
	{
		int selected = p.getInventory().getSelectedSlot();
		if(slot != selected)
		{
			if(originSlot < 0)
				originSlot = selected;
			toolSlot = slot;
			// sent by useItemOn/useItem right before the click, like a
			// hotbar key
			p.getInventory().setSelectedSlot(slot);
		}
		if(!p.getInventory().getItem(slot).is(expect))
		{
			restoreSlot();
			return false;
		}
		return true;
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
		// a slot change may come before an attack in a tick (vanilla reads
		// hotbar keys first), never after one or after the click
		if(tick < swapBackAt || TickActions.placed() || TickActions.attacked())
			return;
		p.getInventory().setSelectedSlot(originSlot);
		originSlot = toolSlot = -1;
		swapBackAt = -1;
	}
}
