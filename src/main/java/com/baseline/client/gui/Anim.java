package com.baseline.client.gui;

import java.util.HashMap;
import java.util.Map;

/**
 * Frame-rate independent easing for UI values. Call {@link #frame()} once
 * per frame, then {@link #to} for each animated value.
 */
public final class Anim
{
	private final Map<Object, Float> values = new HashMap<>();
	private long last = System.nanoTime();
	private float dt;
	
	/** Seconds since the previous frame (capped at 0.1). */
	public float dt()
	{
		return dt;
	}
	
	public void frame()
	{
		long now = System.nanoTime();
		dt = Math.min(0.1F, (now - last) / 1e9F);
		last = now;
	}
	
	/**
	 * Moves the value for {@code key} towards {@code target}. A new key
	 * starts at the target (no animation on first sight).
	 *
	 * @param speed higher is faster (about 1/speed seconds to settle 63%)
	 */
	public float to(Object key, float target, float speed)
	{
		return from(key, target, target, speed);
	}
	
	/** Like {@link #to}, but a new key starts at {@code start}. */
	public float from(Object key, float start, float target, float speed)
	{
		Float cur = values.get(key);
		float v = cur == null ? start : cur;
		v += (target - v) * (1 - (float)Math.exp(-speed * dt));
		if(Math.abs(target - v) < 0.002F)
			v = target;
		values.put(key, v);
		return v;
	}
}
