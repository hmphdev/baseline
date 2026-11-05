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
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Jumps on the tick knockback lands, so the sprint-jump push cancels part of
 * it.
 *
 * Everything goes through the real jump key in the normal input step, never
 * by moving the player directly. Vanilla then does the jump itself, with its
 * own ground check, jump delay and sprint boost, on exactly the tick the
 * server's own simulation allows a jump. To the server it is the same
 * movement a player pressing space at the right moment would make.
 */
public final class JumpReset extends Module
{
	private final Slider chance = add(new Slider("Chance",
		"How often to jump-reset a hit.", 100, 0, 100, 1).unit("%"));
	private final Toggle needSprint = add(new Toggle("Need sprint",
		"Only jump while sprinting. Without sprint the jump adds no push"
			+ " against the knockback, it only lifts you.",
		true));
	private final Toggle direction = add(new Toggle("Direction check",
		"Only jump when the knockback pushes you backwards. The jump pushes"
			+ " you where you look, so in other directions it adds knockback.",
		true));
	private final Slider minKnock = add(new Slider("Min knockback",
		"Ignore pushes weaker than this (blocks per tick).", 0.1, 0, 1, 0.05));

	private final Minecraft mc = Minecraft.getInstance();
	private boolean armed;
	private boolean pressed;

	public JumpReset()
	{
		super("JumpReset", "Jumps the moment you take knockback to reduce it.",
			Category.COMBAT);
	}

	@Override
	protected void onEnable()
	{
		listen(Events.Knockback.class, e -> armed = wants(e.motion()));
		listen(Events.InputPhase.class, e -> tick());
	}

	@Override
	protected void onDisable()
	{
		armed = false;
		release();
	}

	private boolean wants(Vec3 motion)
	{
		LocalPlayer p = mc.player;
		double horizontal = motion.horizontalDistance();
		if(p == null || horizontal < minKnock.value())
			return false;
		if(needSprint.on() && !p.isSprinting())
			return false;
		if(direction.on())
		{
			float yaw = p.getYRot() * Mth.DEG_TO_RAD;
			double dot = (-Mth.sin(yaw) * motion.x + Mth.cos(yaw) * motion.z)
				/ horizontal;
			// pushed at least somewhat backwards (more than ~100 degrees off)
			if(dot > -0.2)
				return false;
		}
		return ThreadLocalRandom.current().nextDouble(100) < chance.value();
	}

	private void tick()
	{
		// hold for exactly one input step, like a quick tap of space
		if(pressed)
			release();
		if(!armed)
			return;
		armed = false;

		LocalPlayer p = mc.player;
		KeyMapping jump = mc.options.keyJump;
		if(p == null || jump.isDown() || !canJumpNow(p))
			return;
		jump.setDown(true);
		pressed = true;
	}

	/** States where a jump key press would not produce a ground jump. */
	private static boolean canJumpNow(LocalPlayer p)
	{
		return p.onGround() && !p.isInWater() && !p.isInLava()
			&& !p.onClimbable() && !p.isPassenger() && !p.isFallFlying()
			&& !p.getAbilities().flying && !p.isUsingItem();
	}

	private void release()
	{
		if(!pressed)
			return;
		pressed = false;
		KeyMapping jump = mc.options.keyJump;
		// leave it down if the player is physically holding it
		String id = jump.saveString();
		boolean held = id.startsWith("key.keyboard.")
			&& Compat.isKeyDown(Keys.fromId(id));
		jump.setDown(held);
	}
}
