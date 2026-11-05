package com.baseline.client.render;

import java.util.List;

import com.baseline.client.module.Category;
import com.baseline.client.module.Module;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/**
 * Base for ESP modules. Each enabled one adds its targets every frame; the
 * shared {@link EspHud} projects and draws them. Entity ESPs can also ask
 * for the vanilla glow outline (visible through walls).
 */
public abstract class EspModule extends Module
{
	protected EspModule(String name, String description)
	{
		super(name, description, Category.RENDER);
	}
	
	/** Adds this frame's targets. */
	public abstract void collect(float partialTick, List<EspTarget> out);
	
	/** RGB outline color if {@code e} should glow, otherwise -1. */
	public int glowColor(Entity e)
	{
		return -1;
	}
	
	/** The entity's box where it is drawn this frame. */
	protected static AABB lerpedBox(Entity e, float partialTick)
	{
		double dx = Mth.lerp(partialTick, e.xo, e.getX()) - e.getX();
		double dy = Mth.lerp(partialTick, e.yo, e.getY()) - e.getY();
		double dz = Mth.lerp(partialTick, e.zo, e.getZ()) - e.getZ();
		return e.getBoundingBox().move(dx, dy, dz);
	}
	
	/** Squared distance from the player, or infinity without one. */
	protected static double distSq(Entity e)
	{
		return mc.player == null ? Double.POSITIVE_INFINITY
			: mc.player.distanceToSqr(e);
	}
	
	/** Red (near) to yellow to green (far), over {@code range} blocks. */
	protected static int distanceColor(double dist, double range)
	{
		float t = (float)Mth.clamp(dist / Math.min(range, 48), 0, 1);
		return t < 0.5f ? mixRgb(0xFF4D4D, 0xFFD24D, t * 2)
			: mixRgb(0xFFD24D, 0x5BE37D, (t - 0.5f) * 2);
	}
	
	/** Red (dying) to green (full health). */
	protected static int healthColor(float fraction)
	{
		return fraction < 0.5f ? mixRgb(0xFF4D4D, 0xFFD24D, fraction * 2)
			: mixRgb(0xFFD24D, 0x5BE37D, (fraction - 0.5f) * 2);
	}
	
	protected static int mixRgb(int a, int b, float t)
	{
		int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
		int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
		int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
		return r << 16 | g << 8 | bl;
	}
}
