package com.baseline.client.modules;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.Baseline;
import com.baseline.client.combat.TargetFilter;
import com.baseline.client.combat.TickActions;
import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Places a cobweb where you are already looking, when that spot traps a
 * target. It never turns your head: the click is exactly the block, face and
 * point under your real crosshair.
 *
 * Built so every packet matches a player right-clicking with a hotbar web:
 * <ul>
 * <li>Hotbar only, no inventory clicks (servers flag inventory clicks while
 * moving).</li>
 * <li>Slot change, then the click, in the normal input step. Never in a tick
 * with an attack, never a slot change after the click in the same tick.</li>
 * <li>Servers re-check a placement after your next movement, with your new
 * position and the rotation you send. "Movement-safe" only clicks when the
 * same ray, cast from where you will be, still hits the block within reach
 * and from the visible side of the clicked face.</li>
 * </ul>
 */
public final class WebAura extends Module
{
	private final Toggle feet = add(new Toggle("Feet webs",
		"Web the cells the target is standing in.", true));
	private final Toggle head = add(new Toggle("Head webs",
		"Also web the cells one block up.", true));
	private final Toggle predict = add(new Toggle("Predict movement",
		"Also count cells the target is about to walk into.", true));
	private final Slider predictTicks = add(new Slider("Ticks to predict",
		"How far ahead to follow the target.", 3, 1, 10, 1))
		.visibleWhen(predict::on);
	private final Toggle groundOnly = add(new Toggle("Ground only",
		"Skip targets in the air (they fly through the web).", true));
	private final Toggle avoidSelf = add(new Toggle("Avoid self",
		"Never web a cell you are in or about to move into.", true));
	private final Slider range = add(new Slider("Place range",
		"Furthest click distance. Capped by your real block reach.", 4.5, 1,
		6, 0.05));
	private final Toggle movementSafe = add(new Toggle("Movement-safe",
		"Only click when the click still lines up after this tick's movement"
			+ " (what anti-cheats re-check). Turning this off places more"
			+ " often near edges and max range, but those are the clicks that"
			+ " get flagged.",
		true));
	private final Slider margin = add(new Slider("Safety margin",
		"Extra distance kept from block edges and max reach.", 0.1, 0, 0.5,
		0.01)).visibleWhen(movementSafe::on);
	private final Slider placeDelay = add(new Slider("Place delay",
		"Minimum ticks between webs (vanilla right-click repeat is 4)."
			+ " Up to 2 random ticks are added.",
		4, 4, 20, 1));
	private final Slider swapBack = add(new Slider("Swap-back delay",
		"Ticks to hold the web before switching back. Never 0: a slot change"
			+ " after a click in the same tick is not something vanilla does.",
		1, 1, 5, 1));
	private final TargetFilter filter = new TargetFilter();

	private final Minecraft mc = Minecraft.getInstance();
	private long tick;
	private long nextPlace;
	private long swapBackAt = -1;
	private int originSlot = -1;
	private int webSlot = -1;

	public WebAura()
	{
		super("WebAura", "Webs targets where your crosshair already points.",
			Category.COMBAT);
		filter.settings().forEach(this::add);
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
		if(originSlot >= 0 && mc.player != null
			&& mc.player.getInventory().getSelectedSlot() == webSlot)
			mc.player.getInventory().setSelectedSlot(originSlot);
		originSlot = webSlot = -1;
		swapBackAt = -1;
	}

	private void onInput()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null || mc.level == null)
			return;
		swapBackIfDue(p);
		if(tick < nextPlace || !mayAct(p))
			return;

		if(!(mc.hitResult instanceof BlockHitResult hit)
			|| hit.getType() != HitResult.Type.BLOCK || hit.isInside())
			return;
		int slot = webSlot(p);
		if(slot < 0)
			return;

		ItemStack web = p.getInventory().getItem(slot);
		BlockPlaceContext ctx =
			new BlockPlaceContext(p, InteractionHand.MAIN_HAND, web, hit);
		BlockPos cell = ctx.getClickedPos();
		if(!ctx.canPlace() || !trapsTarget(p, cell))
			return;
		if(avoidSelf.on() && selfArea(p).intersects(new AABB(cell)))
			return;
		if(!reachable(p, hit))
			return;

		place(p, slot, hit);
	}

	private boolean mayAct(LocalPlayer p)
	{
		return Compat.screen() == null && !p.isUsingItem()
			&& !mc.gameMode.isDestroying() && !TickActions.attacked()
			&& !TickActions.placed() && !mc.options.keyUse.isDown()
			&& !Baseline.modules().get(AttributeSwap.class).isMidSwap();
	}

	private int webSlot(LocalPlayer p)
	{
		if(p.getMainHandItem().is(Items.COBWEB))
			return p.getInventory().getSelectedSlot();
		for(int i = 0; i < 9; i++)
			if(p.getInventory().getItem(i).is(Items.COBWEB))
				return i;
		return -1;
	}

	private void place(LocalPlayer p, int slot, BlockHitResult hit)
	{
		int selected = p.getInventory().getSelectedSlot();
		if(slot != selected)
		{
			if(originSlot < 0)
				originSlot = selected;
			webSlot = slot;
			// sent by useItemOn right before the click, like a hotbar key
			p.getInventory().setSelectedSlot(slot);
		}
		InteractionResult result =
			mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
		TickActions.markPlaced();
		if(result instanceof InteractionResult.Success s
			// CLIENT up to 26.2, PREDICTED from 26.3: the client shows the swing
			&& !s.swingSource().name().equals("NONE")
			&& !s.swingSource().name().equals("SERVER_ONLY"))
			Compat.swing(true, true);

		ThreadLocalRandom r = ThreadLocalRandom.current();
		nextPlace = tick + placeDelay.intValue() + r.nextInt(3);
		if(originSlot >= 0)
			swapBackAt = tick + swapBack.intValue() + r.nextInt(2);
	}

	private void swapBackIfDue(LocalPlayer p)
	{
		if(originSlot < 0)
			return;
		// the player picked another slot: their choice wins
		if(p.getInventory().getSelectedSlot() != webSlot)
		{
			originSlot = webSlot = -1;
			return;
		}
		if(tick < swapBackAt || TickActions.placed())
			return;
		p.getInventory().setSelectedSlot(originSlot);
		originSlot = webSlot = -1;
	}

	// ------------------------------------------------------------ targets

	private boolean trapsTarget(LocalPlayer p, BlockPos cell)
	{
		double max = 12;
		for(Entity e : mc.level.getEntities(p,
			p.getBoundingBox().inflate(max)))
		{
			if(!(e instanceof LivingEntity) || !filter.allows(e))
				continue;
			if(groundOnly.on() && !standing(e))
				continue;
			if(cellsOf(e).contains(cell))
				return true;
		}
		return false;
	}

	/**
	 * Other entities' onGround flag only arrives with movement packets, so a
	 * mob standing still reads as airborne. Look for blocks under it instead.
	 */
	private boolean standing(Entity e)
	{
		return e.onGround()
			|| !mc.level.noCollision(e.getBoundingBox().move(0, -0.05, 0));
	}

	private Set<BlockPos> cellsOf(Entity e)
	{
		Set<BlockPos> cells = new HashSet<>();
		AABB box = e.getBoundingBox();
		addCells(cells, box);
		if(predict.on())
		{
			double vx = e.getX() - e.xo;
			double vz = e.getZ() - e.zo;
			for(int t = 1; t <= predictTicks.intValue(); t++)
				addCells(cells, box.move(vx * t, 0, vz * t));
		}
		return cells;
	}

	private void addCells(Set<BlockPos> cells, AABB box)
	{
		int y = Mth.floor(box.minY + 0.01);
		for(int x = Mth.floor(box.minX); x <= Mth.floor(box.maxX - 1e-4); x++)
			for(int z = Mth.floor(box.minZ); z <= Mth.floor(box.maxZ - 1e-4);
				z++)
			{
				if(feet.on())
					cells.add(new BlockPos(x, y, z));
				if(head.on())
					cells.add(new BlockPos(x, y + 1, z));
			}
	}

	private static AABB selfArea(LocalPlayer p)
	{
		return p.getBoundingBox().expandTowards(p.getDeltaMovement())
			.inflate(0.05);
	}

	// ---------------------------------------------------------- the click

	/**
	 * The server re-casts this click after our next movement packet: from
	 * where we will be, along the rotation we send, up to block reach. It has
	 * to hit the clicked block, and the eye has to be on the visible side of
	 * the clicked face. Check that ourselves, with a margin, before clicking.
	 */
	private boolean reachable(LocalPlayer p, BlockHitResult hit)
	{
		Vec3 eye = p.getEyePosition();
		double reach = Math.min(range.value(), p.blockInteractionRange());
		if(eye.distanceTo(hit.getLocation()) > reach)
			return false;
		if(!movementSafe.on())
			return true;

		double m = margin.value();
		AABB block = new AABB(hit.getBlockPos()).deflate(Math.min(m, 0.4));
		Vec3 look = p.getViewVector(1);
		Vec3 next = eye.add(p.getDeltaMovement());
		double reachSafe = p.blockInteractionRange() - m;
		if(eye.distanceTo(hit.getLocation()) > reachSafe)
			return false;

		for(Vec3 from : new Vec3[]{eye, next, next.add(m, 0, m),
			next.add(-m, 0, -m), next.add(m, 0, -m), next.add(-m, 0, m)})
		{
			if(block.clip(from, from.add(look.scale(reachSafe))).isEmpty())
				return false;
			if(!onVisibleSide(from, hit))
				return false;
		}
		return true;
	}

	private static boolean onVisibleSide(Vec3 eye, BlockHitResult hit)
	{
		BlockPos b = hit.getBlockPos();
		Direction face = hit.getDirection();
		return switch(face)
		{
			case UP -> eye.y >= b.getY() + 1;
			case DOWN -> eye.y <= b.getY();
			case NORTH -> eye.z <= b.getZ();
			case SOUTH -> eye.z >= b.getZ() + 1;
			case WEST -> eye.x <= b.getX();
			case EAST -> eye.x >= b.getX() + 1;
		};
	}
}
