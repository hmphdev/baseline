package com.baseline.client.modules;

import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Slider;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Holds a click that would land while the target is still invulnerable. The
 * click is dropped, not queued: the attack key keeps being processed, so the
 * next click after the target can take damage goes through normally.
 */
public final class HitSelect extends Module
{
	private final Slider chance = add(new Slider("Chance",
		"How often to hold a click that would be wasted.", 90, 0, 100, 1)
		.unit("%"));

	public HitSelect()
	{
		super("HitSelect", "Only hits targets that can actually take damage.",
			Category.COMBAT);
	}

	@Override
	public String suffix()
	{
		return chance.display();
	}

	@Override
	protected void onEnable()
	{
		listen(Events.AttackKey.class, this::onAttackKey);
	}

	private void onAttackKey(Events.AttackKey event)
	{
		if(!(event.hit() instanceof EntityHitResult hit))
			return;
		Entity entity = hit.getEntity();
		if(!(entity instanceof LivingEntity target) || target.isDeadOrDying())
			return;
		// hurtTime runs exactly while new hits are still blocked
		// shortcut: a stronger follow-up can still land in that window; this drops it too
		if(target.hurtTime <= 0)
			return;
		if(ThreadLocalRandom.current().nextDouble(100) >= chance.value())
			return;
		event.cancel();
	}
}
