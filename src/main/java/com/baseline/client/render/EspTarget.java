package com.baseline.client.render;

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
 */
public record EspTarget(AABB box, int color, String label, float health,
	boolean frame, boolean fill, boolean tracer)
{}
