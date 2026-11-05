package com.baseline.client.render;

import com.baseline.client.compat.View;

import net.minecraft.world.phys.AABB;

/**
 * One thing to frame on screen.
 *
 * @param box    world box (already interpolated for this frame)
 * @param color  RGB, no alpha
 * @param label  text above the box, or null
 * @param health 0..1 for a health bar, or a negative value for none
 * @param frame  draw the frame (false: tracer only)
 * @param fill   tint the inside of the box
 * @param tracer draw a line from the crosshair
 * @param distSq squared camera distance to the box center (draw order)
 */
public record EspTarget(AABB box, int color, String label, float health,
	boolean frame, boolean fill, boolean tracer, double distSq)
{
	/** Measures the distance from the camera {@link View} holds now. */
	public EspTarget(AABB box, int color, String label, float health,
		boolean frame, boolean fill, boolean tracer)
	{
		this(box, color, label, health, frame, fill, tracer,
			sq((box.minX + box.maxX) / 2 - View.camX())
				+ sq((box.minY + box.maxY) / 2 - View.camY())
				+ sq((box.minZ + box.maxZ) / 2 - View.camZ()));
	}
	
	private static double sq(double d)
	{
		return d * d;
	}
}
