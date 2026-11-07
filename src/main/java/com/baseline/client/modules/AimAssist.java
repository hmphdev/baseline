package com.baseline.client.modules;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import com.baseline.client.compat.Compat;
import com.baseline.client.combat.TargetFilter;
import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * A light pull towards the target nearest the crosshair, applied as real
 * mouse movement (see MouseHandlerMixin). It only runs while the attack
 * button is held, aims horizontally by default, and stops a few degrees
 * short so the crosshair settles instead of sticking to the target.
 */
public final class AimAssist extends Module
{
	/** Degrees of error inside which the pull stops and the camera damps. */
	private static final double DEAD_ZONE = 4.0;

	private final Slider horizontalSpeed = add(new Slider("Horizontal speed",
		"How hard the crosshair is pulled sideways.", 5, 1, 10, 1));
	private final Toggle aimVertically = add(new Toggle("Aim vertically",
		"Also pull the crosshair up and down.", false));
	private final Slider verticalSpeed = add(new Slider("Vertical speed",
		"How hard the crosshair is pulled up and down.", 5, 1, 10, 1))
		.visibleWhen(aimVertically::on);
	private final Toggle requireMouseDown = add(new Toggle("Require mouse down",
		"Only aim while the attack button is held.", true));
	private final Slider maxAngle = add(new Slider("Max angle",
		"Furthest angle off the crosshair it will pick up a target from.",
		90, 5, 180, 5).unit("°"));
	private final Slider distance = add(new Slider("Distance",
		"Furthest distance it will pick up a target from.", 5, 1, 8, 0.1));
	private final TargetFilter filter = new TargetFilter();

	private double yawVelocity;
	private double pitchVelocity;
	private double yawRemainder;
	private double pitchRemainder;

	public AimAssist()
	{
		super("AimAssist",
			"Pulls the crosshair towards the target while you attack.",
			Category.COMBAT);
		filter.settings().forEach(this::add);
	}

	@Override
	public String suffix()
	{
		return horizontalSpeed.display();
	}

	@Override
	protected void onEnable()
	{
		listen(Events.MouseTurn.class, this::onMouseTurn);
	}

	@Override
	protected void onDisable()
	{
		reset();
	}

	private void onMouseTurn(Events.MouseTurn turn)
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.level == null)
		{
			reset();
			return;
		}
		// A screen would read the delta as cursor movement; an inactive
		// window means vanilla will not turn the player either.
		if(Compat.screen() != null || !mc.isWindowActive())
		{
			reset();
			return;
		}
		if(requireMouseDown.on() && !mc.options.keyAttack.isDown())
		{
			reset();
			return;
		}

		LivingEntity target = best(p);
		if(target == null)
		{
			reset();
			return;
		}

		double yawError = Mth.wrapDegrees(yawTo(p, target) - p.getYRot());
		yawVelocity = velocity(yawError, horizontalSpeed.value(), yawVelocity);
		double yawStep = whole(yawVelocity, true);

		double pitchStep = 0;
		if(aimVertically.on())
		{
			double pitchError = pitchTo(p, target) - p.getXRot();
			pitchVelocity = velocity(pitchError, verticalSpeed.value(), pitchVelocity);
			pitchStep = whole(pitchVelocity, false);
		}else
		{
			pitchVelocity = 0;
			pitchRemainder = 0;
		}

		// vanilla applies the user's invert settings to this same delta
		if(Boolean.TRUE.equals(mc.options.invertMouseX().get()))
			yawStep = -yawStep;
		if(Boolean.TRUE.equals(mc.options.invertMouseY().get()))
			pitchStep = -pitchStep;
		turn.add(yawStep, pitchStep);
	}

	/**
	 * Mouse steps this frame for a given angle error, smoothed so the pull
	 * ramps up and the dead zone damps the leftover speed.
	 */
	private static double velocity(double error, double speed, double current)
	{
		if(Math.abs(error) <= DEAD_ZONE)
			return current * 0.55;

		double wanted = (Math.abs(error) / 10.0 + 0.6) * (speed / 5.0);
		wanted *= 0.85 + ThreadLocalRandom.current().nextDouble() * 0.3;
		wanted = Math.copySign(wanted, error);
		double next = current + (wanted - current) * 0.35;
		double max = 2.0 + speed * 1.5;
		return Math.max(-max, Math.min(max, next));
	}

	/** Whole mouse steps, carrying the fraction into the next frame. */
	private double whole(double velocity, boolean yaw)
	{
		double remainder = (yaw ? yawRemainder : pitchRemainder) + velocity;
		double steps = (long)remainder;
		if(yaw)
			yawRemainder = remainder - steps;
		else
			pitchRemainder = remainder - steps;
		return steps;
	}

	private LivingEntity best(LocalPlayer p)
	{
		double range = distance.value();
		List<LivingEntity> entities = mc.level.getEntitiesOfClass(
			LivingEntity.class,
			new AABB(p.getX() - range, p.getY() - range, p.getZ() - range,
				p.getX() + range, p.getY() + range, p.getZ() + range),
			e -> e != p && e.isAlive() && !e.isRemoved()
				&& filter.allows(e) && p.distanceTo(e) <= range);
		LivingEntity best = null;
		double bestAngle = Double.MAX_VALUE;
		for(LivingEntity e : entities)
		{
			double angle = Math.abs(Mth.wrapDegrees(
				yawTo(p, e) - p.getYRot()));
			if(angle <= maxAngle.value() && angle < bestAngle)
			{
				bestAngle = angle;
				best = e;
			}
		}
		return best;
	}

	private static float yawTo(LocalPlayer p, Entity e)
	{
		Vec3 aim = aimPoint(e);
		double dx = aim.x - p.getX();
		double dz = aim.z - p.getZ();
		return (float)(Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90.0f;
	}

	private static float pitchTo(LocalPlayer p, Entity e)
	{
		Vec3 eye = p.getEyePosition();
		Vec3 aim = aimPoint(e);
		double dx = aim.x - eye.x;
		double dy = aim.y - eye.y;
		double dz = aim.z - eye.z;
		return (float)(-(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz))
			* (180.0 / Math.PI)));
	}

	/** Track a moving target slightly ahead instead of chasing its past. */
	private static Vec3 aimPoint(Entity e)
	{
		Vec3 centre = e.getBoundingBox().getCenter();
		Vec3 motion = e.getDeltaMovement();
		return centre.add(motion.x * 1.5, motion.y * 0.5, motion.z * 1.5);
	}

	private void reset()
	{
		yawVelocity = 0;
		pitchVelocity = 0;
		yawRemainder = 0;
		pitchRemainder = 0;
	}
}
