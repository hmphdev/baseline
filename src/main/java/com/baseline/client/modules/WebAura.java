package com.baseline.client.modules;

import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.Baseline;
import com.baseline.client.combat.Reach;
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
import net.minecraft.world.entity.player.Player;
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
 * <li>Slot change, then the click, in the normal input step. Never a click
 * in a tick with an attack, and never a slot change after an attack or a
 * click in the same tick.</li>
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
	private final Toggle pinned = add(new Toggle("Head web after hit",
		"A target you just hit counts even in the air: its knockback is"
			+ " followed into walls, so aiming at the wall beside them webs the"
			+ " spot they get pinned in.",
		true));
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
	private int hitId = -1;
	private long hitTick = -100;

	/** Why the last tick did not click, shown in the HUD; null = armed. */
	private volatile String reason;
	/** Why trapsTarget found no trap, or null when it did. */
	private String trapsWhy;

	/** How long a hit target's knockback is followed. */
	private static final int HIT_WINDOW = 12;

	public WebAura()
	{
		super("WebAura", "Webs targets where your crosshair already points.",
			Category.COMBAT);
		filter.settings().forEach(this::add);
	}

	@Override
	public String suffix()
	{
		// why nothing is happening, so a server that changed something shows
		// up as a word next to the module name instead of silence
		return reason;
	}

	@Override
	protected void onEnable()
	{
		listen(Events.InputPhase.class, e -> onInput());
		listen(Events.TickEnd.class, e -> tick++);
		listen(Events.BeforeAttack.class, e -> {
			hitId = e.target().getId();
			hitTick = tick;
			kbMotion = null;
		});
		listen(Events.EntityMotion.class, this::onEntityMotion);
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
		if(tick < nextPlace)
		{
			reason = "wait " + (nextPlace - tick) + "t";
			return;
		}
		if(!mayAct(p))
		{
			reason = busyWhy(p);
			return;
		}

		if(!(mc.hitResult instanceof BlockHitResult hit)
			|| hit.getType() != HitResult.Type.BLOCK || hit.isInside())
		{
			reason = "not aiming at a block";
			return;
		}
		int slot = webSlot(p);
		if(slot < 0)
		{
			reason = "no web in hotbar";
			return;
		}

		ItemStack web = p.getInventory().getItem(slot);
		BlockPlaceContext ctx =
			new BlockPlaceContext(p, InteractionHand.MAIN_HAND, web, hit);
		BlockPos cell = ctx.getClickedPos();
		if(!ctx.canPlace())
		{
			reason = "spot not placeable";
			return;
		}
		if(!trapsTarget(p, cell))
		{
			reason = trapsWhy;
			return;
		}
		if(avoidSelf.on() && selfArea(p).intersects(new AABB(cell)))
		{
			reason = "cell too close to self";
			return;
		}
		if(!reachable(p, hit))
		{
			reason = "click not movement-safe";
			return;
		}

		place(p, slot, hit);
		reason = null;
	}

	private boolean mayAct(LocalPlayer p)
	{
		return Compat.screen() == null && !p.isUsingItem()
			&& !mc.gameMode.isDestroying() && !TickActions.attacked()
			&& !TickActions.placed() && !mc.options.keyUse.isDown()
			&& !Baseline.modules().get(AttributeSwap.class).isMidSwap();
	}

	/** The first thing keeping this tick from clicking, for the HUD. */
	private String busyWhy(LocalPlayer p)
	{
		if(Compat.screen() != null)
			return "screen open";
		if(p.isUsingItem())
			return "using an item";
		if(mc.gameMode.isDestroying())
			return "mining";
		if(TickActions.attacked())
			return "attacked this tick";
		if(TickActions.placed())
			return "placed this tick";
		if(mc.options.keyUse.isDown())
			return "use key held";
		if(Baseline.modules().get(AttributeSwap.class).isMidSwap())
			return "mid item swap";
		return "busy";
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
			Compat.swingUse();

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
		// a slot change may come before an attack in a tick (vanilla reads
		// hotbar keys first), never after one or after the click
		if(tick < swapBackAt || TickActions.placed() || TickActions.attacked())
			return;
		p.getInventory().setSelectedSlot(originSlot);
		originSlot = webSlot = -1;
	}

	// ------------------------------------------------------------ targets

	/**
	 * Other entities are drawn this many ticks behind their newest server
	 * position: vanilla interpolates living entities over 3 ticks (measured
	 * in the gametests: a mob moving every tick is drawn exactly 3 ticks of
	 * movement behind the server).
	 */
	static final int INTERP_LAG = 3;

	/**
	 * Ticks from now until our web exists on the server, measured against
	 * where we see the target: what we see is half a round trip plus the
	 * interpolation old, our click needs the other half to arrive, and the
	 * server places it in its next tick.
	 */
	public static int leadTicks(int pingMs)
	{
		return INTERP_LAG + 1 + Math.min(10, (pingMs + 49) / 50);
	}

	/**
	 * Runs only once the crosshair is on a placeable block with a web in
	 * the hotbar. Any web placed now lands {@link #leadTicks} from now, so
	 * the cell must hold the target at that moment (or just after: a web in
	 * their path catches them as they walk in). A cell they will already
	 * have left does not count.
	 */
	private boolean trapsTarget(LocalPlayer p, BlockPos cell)
	{
		int lead = leadTicks(Reach.pingMs());
		AABB area = p.getBoundingBox().inflate(12);
		String playerWhy = null;
		boolean allowed = false, eligible = false;
		for(Entity e : mc.level.getEntities(p, area))
		{
			if(!(e instanceof LivingEntity))
				continue;
			String why = filter.rejection(e);
			if(why != null)
			{
				// remember why the first PLAYER was rejected: on a practice
				// server that is the interesting answer ("same team",
				// "tab list", ...), mobs are noise
				if(e instanceof Player && playerWhy == null)
					playerWhy = why;
				continue;
			}
			allowed = true;
			boolean knocked = knocked(e);
			if(groundOnly.on() && !knocked && !standing(e))
				continue;
			eligible = true;
			if(knocked ? pinnedIn(e, cell, lead) : inPath(e, cell, lead))
			{
				trapsWhy = null;
				return true;
			}
		}
		trapsWhy = !allowed
			? "no valid target" + (playerWhy == null ? "" : ": " + playerWhy)
			: !eligible ? "target in the air"
				: "target not in that cell";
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

	/**
	 * Follows the target's current walking velocity, stopped by blocks
	 * like vanilla movement, and checks the cells it covers from one tick
	 * before the web lands until "Ticks to predict" after.
	 */
	private boolean inPath(Entity e, BlockPos cell, int lead)
	{
		double vx = e.getX() - e.xo, vz = e.getZ() - e.zo;
		AABB box = e.getBoundingBox();
		int from = Math.max(0, lead - 1);
		int to = lead + (predict.on() ? predictTicks.intValue() : 1);
		if(vx * vx + vz * vz < 1e-6)
			return covers(box, cell);
		Vec3 step = new Vec3(vx, 0, vz);
		for(int t = 0; t <= to; t++)
		{
			if(t >= from && covers(box, cell))
				return true;
			Vec3 moved = Entity.collideBoundingBox(e, step, box, mc.level,
				java.util.List.of());
			if(moved.horizontalDistanceSqr() < 1e-8)
				return t < from ? covers(box, cell) : false;
			box = box.move(moved);
		}
		return false;
	}

	/**
	 * Is {@code cell} one the box is in, on a layer this module webs? The
	 * feet layer is the one the box stands in; head layers are every layer
	 * above it up to the top of the box (a raised or jumping target's head
	 * can be two layers up).
	 */
	private boolean covers(AABB box, BlockPos cell)
	{
		int feetY = Mth.floor(box.minY + 0.01);
		int topY = Mth.floor(box.maxY - 1e-4);
		int y = cell.getY();
		boolean layer = y == feetY ? feet.on()
			: y > feetY && y <= topY && head.on();
		if(!layer)
			return false;
		int x = cell.getX(), z = cell.getZ();
		return x >= Mth.floor(box.minX) && x <= Mth.floor(box.maxX - 1e-4)
			&& z >= Mth.floor(box.minZ) && z <= Mth.floor(box.maxZ - 1e-4);
	}

	private boolean knocked(Entity e)
	{
		return pinned.on() && e.getId() == hitId
			&& tick - hitTick <= HIT_WINDOW;
	}

	/** The knockback the server gave the target we hit, and when it came. */
	private Vec3 kbMotion;
	private long kbTick;

	private void onEntityMotion(Events.EntityMotion m)
	{
		if(m.entity().getId() != hitId)
			return;
		kbMotion = m.motion();
		kbTick = tick;
	}

	/**
	 * The target's velocity where we see it now. The client never runs
	 * physics for other entities, so their stored velocity stays at the
	 * last knockback forever. Age that knockback instead, with vanilla air
	 * drag and gravity, by the ticks since it arrived minus the
	 * interpolation lag (what we see is that much older).
	 */
	private Vec3 knockedVelocity(Entity e)
	{
		Vec3 seen = new Vec3(e.getX() - e.xo, e.getY() - e.yo,
			e.getZ() - e.zo);
		if(kbMotion == null || tick - kbTick > HIT_WINDOW)
			return seen;
		Vec3 v = kbMotion;
		// a target that has since landed slides to a stop with ground
		// friction, far faster than air drag
		boolean ground = standing(e);
		for(long k = tick - kbTick - INTERP_LAG; k > 0; k--)
			v = ground ? new Vec3(v.x * 0.546, 0, v.z * 0.546)
				: new Vec3(v.x * 0.91, (v.y - 0.08) * 0.98, v.z * 0.91);
		return v;
	}

	/**
	 * Follows a knocked-back target with vanilla block collision, air and
	 * ground drag and gravity until it stops: is {@code cell} where it runs
	 * into a wall, or where it comes to rest, at or after the moment the
	 * web lands?
	 */
	private boolean pinnedIn(Entity e, BlockPos cell, int lead)
	{
		Vec3 v = knockedVelocity(e);
		AABB box = e.getBoundingBox();
		int from = Math.max(0, lead - 1);
		for(int t = 1; t <= 20; t++)
		{
			// vanilla tick order: gravity ages the velocity before the box
			// moves with it; drag (air or ground) is applied after the move
			v = new Vec3(v.x, (v.y - 0.08) * 0.98, v.z);
			Vec3 moved = Entity.collideBoundingBox(e, v, box, mc.level,
				java.util.List.of());
			box = box.move(moved);
			boolean wallX = Math.abs(moved.x - v.x) > 1e-5;
			boolean wallZ = Math.abs(moved.z - v.z) > 1e-5;
			boolean ground = v.y < 0 && Math.abs(moved.y - v.y) > 1e-5;
			// pinned against a wall: it stays there, so a later web still
			// catches it; anywhere else it must be there when the web lands
			if((wallX || wallZ) && covers(box, cell))
				return true;
			if(t >= from && t <= from + 2 && covers(box, cell))
				return true;
			double drag = ground ? 0.546 : 0.91;
			v = new Vec3(wallX ? 0 : v.x * drag, ground ? 0 : v.y,
				wallZ ? 0 : v.z * drag);
			if(ground && v.horizontalDistanceSqr() < 1e-5)
				break;
		}
		return covers(box, cell);
	}

	private static AABB selfArea(LocalPlayer p)
	{
		return p.getBoundingBox().expandTowards(p.getDeltaMovement().scale(2))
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
