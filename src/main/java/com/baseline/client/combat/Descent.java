package com.baseline.client.combat;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.AABB;

/**
 * Forecast of the local player's vertical motion: steps vanilla's
 * move → gravity → drag loop against the world until the feet touch ground.
 *
 * @param landingStep 1 = this tick's move lands, 2 = next tick's, ...;
 *                    0 when no landing is found within the horizon
 * @param extraFall   downward distance still covered before landing
 */
public record Descent(int landingStep, double extraFall)
{
	private static final double DRAG = 0.98;
	
	public boolean landsWithin(int steps)
	{
		return landingStep > 0 && landingStep <= steps;
	}
	
	public static Descent predict(LocalPlayer p, int horizon)
	{
		AABB box = p.getBoundingBox();
		double vy = p.getDeltaMovement().y;
		double gravity = p.getGravity();
		boolean slow = p.hasEffect(MobEffects.SLOW_FALLING);
		double offset = 0;
		double fallen = 0;
		
		for(int step = 1; step <= horizon; step++)
		{
			double next = offset + vy;
			if(next < offset)
			{
				// sweep the whole step so fast falls can't skip thin floors
				AABB sweep =
					box.move(0, offset, 0).expandTowards(0, next - offset, 0);
				if(!p.level().noCollision(p, sweep))
					return new Descent(step, fallen);
				fallen += offset - next;
			}
			offset = next;
			double g = slow && vy <= 0 ? Math.min(gravity, 0.01) : gravity;
			vy = (vy - g) * DRAG;
		}
		return new Descent(0, fallen);
	}
}
