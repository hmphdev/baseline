package com.baseline.client.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Distances, reach and latency helpers. */
public final class Reach
{
	private Reach()
	{}
	
	/** Reach without held-item bonuses (3 in survival). */
	public static double base(Player player)
	{
		AttributeInstance a =
			player.getAttribute(Attributes.ENTITY_INTERACTION_RANGE);
		return a != null ? a.getBaseValue() : 3.0;
	}
	
	/** Squared distance from a point to the closest point of a box. */
	public static double toBoxSq(Vec3 p, AABB b)
	{
		double dx = Math.max(0, Math.max(b.minX - p.x, p.x - b.maxX));
		double dy = Math.max(0, Math.max(b.minY - p.y, p.y - b.maxY));
		double dz = Math.max(0, Math.max(b.minZ - p.z, p.z - b.maxZ));
		return dx * dx + dy * dy + dz * dz;
	}
	
	/** Eye-to-hitbox distance, the measure the server's reach check uses. */
	public static double toHitbox(LocalPlayer player, Entity e)
	{
		return Math.sqrt(toBoxSq(player.getEyePosition(), e.getBoundingBox()));
	}
	
	/** Whether next tick (both moving at their current speed) still reaches. */
	public static boolean stillInReachNextTick(LocalPlayer player, Entity e,
		double reach)
	{
		Vec3 eye = player.getEyePosition().add(player.getDeltaMovement());
		AABB box = e.getBoundingBox().move(e.getX() - e.xo, e.getY() - e.yo,
			e.getZ() - e.zo);
		return toBoxSq(eye, box) <= reach * reach;
	}
	
	/** Own latency from the tab list in ms, 0 when unknown. */
	public static int pingMs()
	{
		Minecraft mc = Minecraft.getInstance();
		if(mc.player == null || mc.getConnection() == null)
			return 0;
		PlayerInfo info = mc.getConnection().getPlayerInfo(mc.player.getUUID());
		return info == null ? 0 : Math.max(0, info.getLatency());
	}
	
	/** Round trip in whole ticks, capped at 10. */
	public static int pingTicks()
	{
		return Math.min(10, (pingMs() + 49) / 50);
	}
}
