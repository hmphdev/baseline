package com.baseline.client.combat;

import java.util.HashMap;
import java.util.Map;

import com.baseline.client.event.EventBus;
import com.baseline.client.event.Events;

import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Always-on tracker of who has a shield up, for how long, and whose shield
 * was just knocked out. Knock-outs are confirmed from the server's
 * shield-break sound, which arrives together with the dropped blocking flag
 * and is therefore more reliable than the (laggy) flag itself.
 */
public final class ShieldWatch
{
	/** Vanilla axe knock-out: 5 seconds. */
	private static final int KNOCKOUT_TICKS = 100;
	/** How recently an entity must have been seen blocking to own a sound. */
	private static final int SOUND_OWNER_GRACE = 3;
	private static final double SOUND_MATCH_RADIUS = 1.5;
	private static final double TRACK_RANGE = 32;
	
	private final Minecraft mc = Minecraft.getInstance();
	private final Map<Integer, Long> lastSeenUp = new HashMap<>();
	private final Map<Integer, Long> knockedOutUntil = new HashMap<>();
	private long now;
	
	public ShieldWatch(EventBus bus)
	{
		bus.subscribe(Events.TickEnd.class, e -> tick());
		bus.subscribe(Events.SoundHeard.class, e -> onSound(e.packet()));
	}
	
	public long now()
	{
		return now;
	}
	
	/** Shield up right now (flag set, or mid-raise with a blocking item). */
	public static boolean isRaised(LivingEntity e)
	{
		if(e.isBlocking())
			return true;
		return e.isUsingItem() && Weapons.canBlock(e.getUseItem());
	}
	
	/** Ticks the current block has been held; -1 when not blocking. */
	public static int heldTicks(LivingEntity e)
	{
		if(e.isUsingItem() && Weapons.canBlock(e.getUseItem()))
			return e.getTicksUsingItem();
		return e.isBlocking() ? Integer.MAX_VALUE : -1;
	}
	
	public boolean isKnockedOut(Entity e)
	{
		Long until = knockedOutUntil.get(e.getId());
		return until != null && now < until;
	}
	
	/** Ticks since the entity last had its shield up (huge if never). */
	public long ticksSinceUp(Entity e)
	{
		Long seen = lastSeenUp.get(e.getId());
		return seen == null ? Long.MAX_VALUE : now - seen;
	}
	
	/**
	 * Whether a melee hit from {@code attacker} would be absorbed. Mobs are
	 * treated as always facing us; players only block inside their front arc,
	 * which we widen with latency because their head yaw reaches us late.
	 */
	public boolean wouldBlock(Entity target, Player attacker)
	{
		if(!(target instanceof LivingEntity living) || isKnockedOut(target))
			return false;
		if(!isRaised(living))
			return false;
		if(!(target instanceof Player))
			return true;
		
		double dx = attacker.getX() - living.getX();
		double dz = attacker.getZ() - living.getZ();
		double len = Math.sqrt(dx * dx + dz * dz);
		if(len < 1e-3)
			return true;
		Vec3 facing = Vec3.directionFromRotation(0, living.getYHeadRot());
		double cos = (dx * facing.x + dz * facing.z) / len;
		return cos >= Math.cos(Math.toRadians(blockHalfArcDegrees()));
	}
	
	/** 90° is exact; add 6° at LAN ping up to 20° at 150 ms+. */
	private static double blockHalfArcDegrees()
	{
		double t = Math.min(1, Math.max(0, (Reach.pingMs() - 30) / 120.0));
		return 96 + 14 * t;
	}
	
	private void tick()
	{
		now++;
		knockedOutUntil.values().removeIf(until -> until <= now);
		lastSeenUp.values().removeIf(t -> now - t > 40);
		if(mc.level == null || mc.player == null)
		{
			lastSeenUp.clear();
			knockedOutUntil.clear();
			return;
		}
		for(Entity e : mc.level.entitiesForRendering())
			if(e instanceof LivingEntity living
				&& e.distanceTo(mc.player) <= TRACK_RANGE && isRaised(living))
				lastSeenUp.put(e.getId(), now);
	}
	
	private void onSound(ClientboundSoundPacket packet)
	{
		if(mc.level == null
			|| packet.getSound().value() != SoundEvents.SHIELD_BREAK.value())
			return;
		
		Vec3 at = new Vec3(packet.getX(), packet.getY(), packet.getZ());
		LivingEntity owner = null;
		double best = Double.MAX_VALUE;
		for(LivingEntity e : mc.level.getEntitiesOfClass(LivingEntity.class,
			new AABB(at, at).inflate(SOUND_MATCH_RADIUS)))
		{
			boolean wasUp = isRaised(e) || ticksSinceUp(e) <= SOUND_OWNER_GRACE;
			if(!wasUp || isKnockedOut(e))
				continue;
			double d = e.position().distanceToSqr(at);
			if(d < best)
			{
				best = d;
				owner = e;
			}
		}
		// our own shield breaking must not be pinned on someone hugging us
		if(owner == null || owner == mc.player)
			return;
		
		// the cooldown began about half a round trip before we heard it
		knockedOutUntil.put(owner.getId(),
			now + KNOCKOUT_TICKS - (Reach.pingTicks() + 1) / 2);
	}
}
