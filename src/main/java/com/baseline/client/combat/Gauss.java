package com.baseline.client.combat;

import java.util.Random;

/**
 * Bell-curve random timings. Human reaction and click intervals bunch up
 * around a typical value with thin tails; a uniform spread (every value
 * equally likely, hard edges) is a statistical fingerprint. All values are
 * drawn from a normal distribution truncated to their range by redrawing,
 * so the shape stays a bell inside the bounds, not a pile-up at the edges.
 */
public final class Gauss
{
	private Gauss()
	{}
	
	/**
	 * Normal(mean, sd) limited to [min, max]. Redraws outliers a few times,
	 * then clamps (only reached with extreme parameters).
	 */
	public static double between(Random r, double mean, double sd, double min,
		double max)
	{
		if(max <= min)
			return min;
		if(sd <= 0)
			return Math.max(min, Math.min(max, mean));
		for(int i = 0; i < 16; i++)
		{
			double v = mean + r.nextGaussian() * sd;
			if(v >= min && v <= max)
				return v;
		}
		return Math.max(min, Math.min(max, mean));
	}
	
	/**
	 * A delay in [0, max], most often a bit under half of max: mean 0.45 max,
	 * sd 0.22 max.
	 */
	public static double delay(Random r, double max)
	{
		return max <= 0 ? 0 : between(r, max * 0.45, max * 0.22, 0, max);
	}
	
	/** A symmetric offset in [-range, range], sd half the range. */
	public static double spread(Random r, double range)
	{
		return range <= 0 ? 0 : between(r, 0, range / 2, -range, range);
	}
	
	/** A value in [lo, hi] centred between them, sd a quarter of the span. */
	public static double within(Random r, double lo, double hi)
	{
		return between(r, (lo + hi) / 2, (hi - lo) / 4, lo, hi);
	}
	
	/** Whole extra ticks in [0, max] for a delay drawn by {@link #delay}. */
	public static int ticks(Random r, int max)
	{
		return max <= 0 ? 0 : (int)Math.round(delay(r, max));
	}
}
