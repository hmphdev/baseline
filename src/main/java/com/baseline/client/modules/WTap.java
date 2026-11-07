package com.baseline.client.modules;

import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.gui.Keys;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.KeyMapping;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

/**
 * Lets go of W for a moment after a hit, then presses it again. The next hit
 * starts from a fresh sprint instead of continuing the old one, which is what
 * a player does by hand when they want the extra sprint knockback.
 *
 * The key is only touched through the real key binding, and is left pressed
 * if the player is physically holding it when the re-press comes due.
 */
public final class WTap extends Module
{
	private final Slider chance = add(new Slider("Chance",
		"How often to W-tap a hit.", 90, 0, 100, 1).unit("%"));
	private final Slider releaseDelay = add(new Slider("Release delay",
		"Time between the hit and letting go of W.", 0, 0, 500, 10)
		.unit("ms"));
	private final Slider rePressDelay = add(new Slider("Re-press delay",
		"Time W stays up before it is pressed again.", 0, 0, 500, 10)
		.unit("ms"));
	private final Toggle selectHits = add(new Toggle("Select hits",
		"Only tap when the target can actually take the hit, not while it is"
			+ " still invulnerable.",
		true));

	private long releaseAt = -1;
	private long rePressAt = -1;
	private boolean released;

	public WTap()
	{
		super("WTap", "Taps W after a hit to reset your sprint.",
			Category.COMBAT);
	}

	@Override
	public String suffix()
	{
		return releaseDelay.display();
	}

	@Override
	protected void onEnable()
	{
		listen(Events.BeforeAttack.class, e -> plan(e.target()));
		listen(Events.TickEnd.class, e -> tick());
	}

	@Override
	protected void onDisable()
	{
		releaseAt = -1;
		restore();
	}

	private void plan(Entity target)
	{
		if(releaseAt >= 0 || rePressAt >= 0)
			return;
		if(!(target instanceof LivingEntity living) || living.isDeadOrDying())
			return;
		if(selectHits.on() && living.invulnerableTime > 10)
			return;
		if(ThreadLocalRandom.current().nextDouble(100) >= chance.value())
			return;
		releaseAt = System.nanoTime() + millis(releaseDelay.value());
	}

	private void tick()
	{
		if(mc.player == null || Compat.screen() != null)
		{
			restore();
			return;
		}

		long now = System.nanoTime();
		if(releaseAt >= 0 && now >= releaseAt)
		{
			KeyMapping forward = mc.options.keyUp;
			forward.setDown(false);
			released = true;
			releaseAt = -1;
			rePressAt = now + millis(rePressDelay.value());
		}
		else if(rePressAt >= 0 && now >= rePressAt)
		{
			restore();
		}
	}

	/**
	 * Puts W back where the player has it. A key the player is still holding
	 * stays down; one they let go of stays up.
	 */
	private void restore()
	{
		rePressAt = -1;
		if(!released)
			return;
		released = false;
		KeyMapping forward = mc.options.keyUp;
		String id = forward.saveString();
		boolean held = id.startsWith("key.keyboard.")
			&& Compat.isKeyDown(Keys.fromId(id));
		forward.setDown(held);
	}

	private static long millis(double value)
	{
		return (long)(value * 1_000_000L);
	}
}
