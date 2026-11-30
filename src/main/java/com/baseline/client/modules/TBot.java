package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import com.baseline.client.Baseline;
import com.baseline.client.combat.Gauss;
import com.baseline.client.combat.AttackAssist;
import com.baseline.client.combat.AutoAttacker;
import com.baseline.client.combat.Descent;
import com.baseline.client.combat.HitValue;
import com.baseline.client.combat.Reach;
import com.baseline.client.combat.TargetFilter;
import com.baseline.client.combat.WeaponGate;
import com.baseline.client.combat.Weapons;
import com.baseline.client.combat.Weapons.Kind;
import com.baseline.client.compat.Compat;
import com.baseline.client.event.Events;
import com.baseline.client.mixin.MinecraftInvoker;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.EntityHitResult;

/**
 * Trigger bot: attacks whatever valid entity is under the crosshair. Aiming
 * stays fully manual; this only decides when to click.
 */
public final class TBot extends Module implements AutoAttacker
{
	private enum Targets
	{
		FILTERED("Filtered"),
		ANYTHING("Anything");

		private final String label;

		Targets(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private enum Timing
	{
		COOLDOWN("Cooldown"),
		CPS("CPS");

		private final String label;

		Timing(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private enum ItemUse
	{
		WAIT("Wait"),
		RELEASE("Release"),
		IGNORE("Ignore");

		private final String label;

		ItemUse(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private enum Swing
	{
		NORMAL("Normal"),
		SERVER("Server only"),
		CLIENT("Client only");

		private final String label;

		Swing(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private final Slider range = add(new Slider("Range",
		"Maximum distance to the target's hitbox. Never exceeds your real"
			+ " reach with the held item.",
		3.05, 1, 6, 0.05));
	private final Choice<Targets> targets = add(new Choice<>("Targets",
		"Filtered: only entities allowed below. Anything: whatever is in the"
			+ " crosshair except projectiles.",
		Targets.FILTERED));

	private final Choice<Timing> timing = add(new Choice<>("Timing",
		"Cooldown: hit when the attack is charged. CPS: fixed click rate.",
		Timing.COOLDOWN));
	private final Slider charge = add(new Slider("Charge",
		"Attack charge needed before hitting.", 100, 50, 100, 1).unit("%"))
		.visibleWhen(() -> timing.is(Timing.COOLDOWN));
	private final Slider minCps = add(new Slider("Min CPS",
		"Lowest click rate.", 8, 1, 20, 0.5))
		.visibleWhen(() -> timing.is(Timing.CPS));
	private final Slider maxCps = add(new Slider("Max CPS",
		"Highest click rate.", 11, 1, 20, 0.5))
		.visibleWhen(() -> timing.is(Timing.CPS));
	private final Slider jitter = add(new Slider("Jitter",
		"Randomizes hit timing on a bell curve. CPS: up to +- this much"
			+ " around each click. Cooldown: scheduled from the click, so the"
			+ " vanilla cooldown usually swallows it and no tick is lost.",
		40, 0, 300, 10).unit("ms"));
	private final Toggle jitterAfterCharge = add(new Toggle("Jitter after charge",
		"Apply the Jitter delay only once the attack is charged, in whole"
			+ " ticks. That costs up to a tick per hit; off fires on the"
			+ " first full tick and is faster.",
		false)).visibleWhen(() -> !timing.is(Timing.CPS));

	private final Slider reaction = add(new Slider("Reaction",
		"Delay before the first hit on a new target, up to this long (bell"
			+ " curve, usually a bit under half).",
		100, 0, 300, 10).unit("ms"));
	private final Slider skipChance = add(new Slider("Skip chance",
		"Chance to let an attack opportunity pass, like a human hesitating.",
		0, 0, 15, 1).unit("%"));

	private final Toggle critTiming = add(new Toggle("Crit timing",
		"When jumping, hold the hit until you fall so it crits. A crit is"
			+ " half again the damage, so the wait is usually worth it.", true));
	private final Slider critChance = add(new Slider("Crit chance",
		"Share of jumps that wait for the crit. The rest hit on the way up.",
		85, 50, 95, 1).unit("%")).visibleWhen(critTiming::on);
	private final Toggle smashTiming = add(new Toggle("Smash timing",
		"With a mace (or a mace swap ready), hold the hit until just before"
			+ " landing for the deepest smash.",
		true));
	private final Toggle shieldHold = add(new Toggle("Shield hold",
		"Don't hit a raised shield unless an axe answer is ready.", true));

	private final Choice<ItemUse> itemUse = add(new Choice<>("While using",
		"Wait: hold hits while eating, blocking or drawing. Release: stop"
			+ " using and hit. Ignore: hit anyway.",
		ItemUse.WAIT));
	private final Slider afterUse = add(new Slider("After use",
		"Ticks to wait after using an item.", 0, 0, 10, 1).unit("t"))
		.visibleWhen(() -> !itemUse.is(ItemUse.IGNORE));
	private final Toggle pauseMining = add(new Toggle("Pause on mining",
		"Hold hits while and shortly after breaking blocks.", true));

	private final Choice<Swing> swing = add(new Choice<>("Swing",
		"Who sees the arm swing.", Swing.NORMAL));
	private final Toggle simulateClick = add(new Toggle("Simulate click",
		"Attack through the vanilla click path, as if the mouse was pressed.",
		false));
	private final WeaponGate weapons =
		new WeaponGate("Only attack while holding one of the checked types.");

	private final TargetFilter filter = new TargetFilter();

	private static final int TARGET_GRACE_TICKS = 4;
	private static final int MAX_CRIT_HOLD_TICKS = 14;
	private static final int MAX_SMASH_HOLD_TICKS = 40;
	private static final int MINING_COOLDOWN_TICKS = 6;

	private final Random random = new Random();

	/** Why the crosshair entity can't be attacked, null when it can. */
	private volatile String reason;
	/** When the last attacks happened, for the HUD's live rate. */
	private final long[] clickNanos = new long[16];
	private int clickIndex;

	private int targetId = -1;
	private int lostTicks;
	private int reactionTicks;

	private long nextClickNanos;
	/** Cooldown mode: extra ticks to wait once charged, -1 = not rolled. */
	private int readyTicks = -1;
	private boolean windowRolled;
	/** Next allowed click when an assist bypasses the charge gate. */
	private long spamNextNanos;
	/** Whether the current opportunity clicks past the charge gate. */
	private boolean chargelessClick;

	private int critHold = -1;
	private int critReact;
	private int smashHold;

	private boolean wasUsing;
	private int useCooldown;
	private boolean wasMining;
	private int miningCooldown;

	public TBot()
	{
		super("TBot", "Attacks the entity under your crosshair.",
			Category.COMBAT);
		weapons.settings().forEach(this::add);
		filter.settings().forEach(s -> add(s)
			.visibleWhen(() -> targets.is(Targets.FILTERED)));
	}

	@Override
	public String suffix()
	{
		// why nothing is happening, when something is under the crosshair
		String why = reason;
		if(why != null)
			return why;
		String rate = timing.is(Timing.CPS)
			? minCps.display() + "-" + maxCps.display() : charge.display();
		// the clicks actually made, so "feels slow" can be checked against
		// what the module is really doing (a sword's cooldown alone is 1.5/s)
		double cps = clicksPerSecond();
		return cps <= 0 ? rate : rate + " " + String.format(
			java.util.Locale.ROOT, "%.1f/s", cps);
	}

	/** Attacks per second over the last few seconds, 0 until there are some. */
	private double clicksPerSecond()
	{
		long now = System.nanoTime();
		int n = 0;
		for(long t : clickNanos)
			if(t != 0 && now - t < 4_000_000_000L)
				n++;
		return n / 4.0;
	}

	@Override
	protected void onEnable()
	{
		resetTarget();
		nextClickNanos = 0;
		readyTicks = -1;
		useCooldown = 0;
		miningCooldown = 0;
		listen(Events.InputPhase.class, e -> tick());
	}

	private void tick()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null || Compat.screen() != null)
		{
			resetTarget();
			return;
		}
		// a block was clicked this tick: an attack now is a non-vanilla order
		if(com.baseline.client.combat.TickActions.placed())
			return;
		if(!miningAllows() || !itemUseAllows(p) || !weaponAllows(p))
		{
			dropHolds();
			return;
		}

		Entity target = crosshairTarget(p);
		if(target == null)
		{
			if(++lostTicks > TARGET_GRACE_TICKS)
				resetTarget();
			dropHolds();
			return;
		}
		lostTicks = 0;
		if(target.getId() != targetId)
		{
			targetId = target.getId();
			reactionTicks = rollTicks(reaction.value());
			dropHolds();
		}

		List<AttackAssist> assists = assists();
		for(AttackAssist a : assists)
			if(a.holdsNextSwing())
				return;

		if(shieldHold.on() && Baseline.shields().wouldBlock(target, p)
			&& !Weapons.breaksShields(p.getMainHandItem())
			&& assists.stream().noneMatch(a -> a.answersShield(target)))
		{
			dropHolds();
			return;
		}

		boolean urgent =
			assists.stream().anyMatch(a -> a.wantsImmediateSwing(target));
		assists.forEach(a -> a.aiming(target));

		if(reactionTicks > 0)
		{
			reactionTicks--;
			return;
		}
		// a smash does not need charge: the mace's fall bonus is added after
		// the charge scaling, only the small base hit shrinks. Waiting for a
		// full bar would just let the fall run out
		boolean smash = smashTiming.on() && smashAvailable(p, target, assists);
		// the swap-out lands the hit with another weapon and resets the bar
		// anyway: waiting for the held spear's bar buys nothing (and in a
		// flying fight it hands the first hit to the other side). Spam at
		// the chargeless rate instead of the charge gate
		boolean chargeless = assists.stream()
			.anyMatch(a -> a.bypassesCharge(target));
		if(!urgent && !smash && !chargeless && !timerReady(p))
			return;
		// CPS timing already paces clicks humanly on its own; only the
		// cooldown mode needs a replacement pace now the charge bar is
		// bypassed, else it would collapse to one click per tick
		if(!urgent && chargeless && timing.is(Timing.COOLDOWN)
			&& !spamReady())
			return;
		chargelessClick = chargeless;

		// decide skipping once per attack opportunity, not every tick
		if(!windowRolled)
		{
			windowRolled = true;
			if(!urgent && random.nextInt(100) < skipChance.intValue())
			{
				restartTimer();
				return;
			}
		}

		if(!urgent && smashTiming.on()
			&& holdForSmash(p, target, assists))
			return;
		smashHold = 0;

		if(!urgent && critTiming.on() && holdForCrit(p, target))
			return;

		attack(p, target);
	}

	// ------------------------------------------------------------- targets

	private Entity crosshairTarget(LocalPlayer p)
	{
		reason = null;
		if(!(mc.hitResult instanceof EntityHitResult hit))
			return null;
		Entity e = hit.getEntity();
		if(e == p || !e.isAlive() || e.isRemoved())
			return null;

		double reach = Math.min(range.value(),
			Weapons.reachWith(p, p.getMainHandItem()));
		if(Reach.toHitbox(p, e) > reach)
		{
			reason = "range";
			return null;
		}

		if(targets.is(Targets.ANYTHING))
		{
			reason = e instanceof Projectile || e.isSpectator()
				|| !e.isPickable() ? "not pickable" : null;
			return reason == null ? e : null;
		}
		String why = filter.rejection(e);
		reason = why;
		return why == null ? e : null;
	}

	private List<AttackAssist> assists()
	{
		List<AttackAssist> list = new ArrayList<>();
		for(Module m : Baseline.modules().all())
			if(m != this && m.isEnabled() && m instanceof AttackAssist a)
				list.add(a);
		return list;
	}

	// --------------------------------------------------------------- gates

	private boolean miningAllows()
	{
		if(!pauseMining.on())
			return true;
		boolean mining = mc.gameMode.isDestroying();
		if(wasMining && !mining)
			miningCooldown = MINING_COOLDOWN_TICKS;
		wasMining = mining;
		if(mining || mc.missTime > 0)
			return false;
		if(miningCooldown > 0)
		{
			miningCooldown--;
			return false;
		}
		return true;
	}

	private boolean itemUseAllows(LocalPlayer p)
	{
		if(p.isUsingItem())
		{
			switch(itemUse.get())
			{
				case WAIT ->
				{
					wasUsing = true;
					return false;
				}
				case RELEASE ->
				{
					mc.gameMode.releaseUsingItem(p);
					useCooldown = afterUse.intValue();
					return false;
				}
				case IGNORE ->
				{
					return !simulateClick.on();
				}
			}
		}else if(wasUsing)
		{
			wasUsing = false;
			useCooldown = afterUse.intValue();
		}
		if(useCooldown > 0)
		{
			useCooldown--;
			return false;
		}
		return true;
	}

	private boolean weaponAllows(LocalPlayer p)
	{
		return weapons.allows(p.getMainHandItem());
	}

	// -------------------------------------------------------------- timing

	/**
	 * Pace while an assist bypasses the charge gate: a bell-curve click
	 * rate like a human spamming clicks, never a flat one-per-tick (that
	 * is a macro signature).
	 */
	private boolean spamReady()
	{
		return System.nanoTime() >= spamNextNanos;
	}

	/** Draws the next spam click interval, ~8-11 CPS with tails. */
	private void restartSpamTimer()
	{
		double cps = Gauss.within(random, 8, 11);
		long interval = (long)(1e9 / cps);
		long spread =
			(long)(Gauss.spread(random, 40) * 1_000_000L);
		spamNextNanos = System.nanoTime() + Math.max(50_000_000L,
			interval + spread);
	}

	private boolean timerReady(LocalPlayer p)
	{
		if(timing.is(Timing.CPS))
			return System.nanoTime() >= nextClickNanos;
		if(p.getAttackStrengthScale(0.5F) * 100 < charge.value())
		{
			readyTicks = -1;
			return false;
		}
		// default: the human offset was scheduled from the click, so the long
		// vanilla cooldown swallows it and the hit lands on the first full tick
		if(!jitterAfterCharge.on())
			return System.nanoTime() >= nextClickNanos;
		// opt-in: the same offset after the charge, rounded up to whole ticks
		// (hits only happen on a tick, so a few ms cost one)
		if(readyTicks < 0)
			readyTicks = jitterTicks();
		if(readyTicks > 0)
		{
			readyTicks--;
			return false;
		}
		return true;
	}

	private void restartTimer()
	{
		windowRolled = false;
		readyTicks = -1;
		if(timing.is(Timing.CPS))
		{
			double lo = Math.min(minCps.value(), maxCps.value());
			double hi = Math.max(minCps.value(), maxCps.value());
			double cps = Gauss.within(random, lo, hi);
			long interval = (long)(1e9 / cps);
			long spread =
				(long)(Gauss.spread(random, jitter.intValue()) * 1_000_000L);
			// schedule from when this click was due, not from the tick it
			// landed on: clicks can only land on ticks, so counting from
			// "now" rounded every interval up (9 CPS came out as 6.7).
			// After a pause, start fresh.
			long now = System.nanoTime();
			long base = nextClickNanos > 0 && now - nextClickNanos < 100_000_000L
				? nextClickNanos : now;
			// never closer than one tick, never negative
			nextClickNanos = base + Math.max(50_000_000L, interval + spread);
		}else if(!jitterAfterCharge.on())
		{
			// schedule the human offset from this click, in real time: a
			// 40 ms jitter is long gone by the time the cooldown fills, so
			// the next hit loses no tick (a large jitter can still hesitate
			// past it, by design)
			nextClickNanos = System.nanoTime() + Math.max(0,
				Gauss.humanizedOffsetNanos(random, jitter.intValue()));
		}
	}

	/** The cooldown jitter as whole ticks: mostly 0 for small settings. */
	private int jitterTicks()
	{
		return (int)Math.round(Gauss.delay(random, jitter.intValue()) / 50);
	}

	private int rollTicks(double maxMs)
	{
		return (int)Math.round(Gauss.delay(random, maxMs) / 50);
	}

	// --------------------------------------------------------- smash / crit

	/** True while waiting for a deeper fall makes the smash hit harder. */
	private boolean smashAvailable(LocalPlayer p, Entity target,
		List<AttackAssist> assists)
	{
		if(!(target instanceof LivingEntity) || p.isFallFlying()
			|| p.fallDistance <= HitValue.SMASH_MIN_FALL)
			return false;
		return Weapons.kind(p.getMainHandItem()) == Kind.MACE
			|| assists.stream().anyMatch(a -> a.smashesOn(target));
	}

	private boolean holdForSmash(LocalPlayer p, Entity target,
		List<AttackAssist> assists)
	{
		if(smashHold >= MAX_SMASH_HOLD_TICKS
			|| !(target instanceof LivingEntity) || !canFallFreely(p))
			return false;
		boolean mace = Weapons.kind(p.getMainHandItem()) == Kind.MACE
			|| assists.stream().anyMatch(a -> a.smashesOn(target));
		if(!mace || Baseline.shields().wouldBlock(target, p))
			return false;

		Descent d = Descent.predict(p, MAX_SMASH_HOLD_TICKS - smashHold);
		// hits happen before this tick's move: step 1 = last airborne hit
		if(d.landingStep() == 1)
			return false;
		if(d.landingStep() > 0
			&& p.fallDistance + d.extraFall() <= HitValue.SMASH_MIN_FALL)
			return false;
		double reach = Math.min(range.value(),
			Weapons.reachWith(p, p.getMainHandItem())) - 0.1;
		if(!Reach.stillInReachNextTick(p, target, reach))
			return false;
		smashHold++;
		return true;
	}

	/** True while holding a rising jump hit for the falling crit window. */
	private boolean holdForCrit(LocalPlayer p, Entity target)
	{
		if(!critPossible(p, target))
		{
			critHold = -1;
			return false;
		}
		boolean falling = p.fallDistance > 0;
		if(critHold < 0)
		{
			if(falling || random.nextInt(100) >= critChance.intValue())
				return false;
			critHold = 0;
			// human reaction ~80 ms +- 60, used up during the rise
			double ms = Math.max(0, Math.min(250,
				80 + random.nextGaussian() * 60));
			critReact = (int)Math.round(ms / 50);
		}
		critHold++;
		if(critReact > 0)
			critReact--;
		if(falling && critReact <= 0 || critHold > MAX_CRIT_HOLD_TICKS)
		{
			critHold = -1;
			return false;
		}
		return true;
	}

	private boolean critPossible(LocalPlayer p, Entity target)
	{
		if(!(target instanceof LivingEntity) || target instanceof EnderDragon)
			return false;
		Kind held = Weapons.kind(p.getMainHandItem());
		if(held == Kind.SPEAR || held == Kind.MACE)
			return false;
		if(!canFallFreely(p) || p.isSprinting()
			|| p.hasEffect(MobEffects.BLINDNESS)
			|| p.hasEffect(MobEffects.SLOW_FALLING)
			|| p.hasEffect(MobEffects.LEVITATION))
			return false;
		return p.getAttackStrengthScale(0.5F) > 0.9F;
	}

	private boolean canFallFreely(LocalPlayer p)
	{
		if(p.onGround() || p.onClimbable() || p.isPassenger()
			|| p.isFallFlying() || p.isInWater())
			return false;
		return p.level().getBlockStatesIfLoaded(p.getBoundingBox())
			.noneMatch(s -> s.is(Blocks.COBWEB));
	}

	// -------------------------------------------------------------- attack

	private int attacks;
	
	/** Attacks made since enabled (for tests). */
	public int attackCount()
	{
		return attacks;
	}
	
	private void attack(LocalPlayer p, Entity target)
	{
		attacks++;
		clickNanos[clickIndex++ & 15] = System.nanoTime();
		if(simulateClick.on())
			((MinecraftInvoker)mc).baseline$startAttack();
		else
		{
			mc.gameMode.attack(p, target);
			Compat.swing(!swing.is(Swing.SERVER), !swing.is(Swing.CLIENT));
		}
		if(chargelessClick && timing.is(Timing.COOLDOWN))
			restartSpamTimer();
		else
			restartTimer();
		dropHolds();
		chargelessClick = false;
	}

	private void dropHolds()
	{
		critHold = -1;
		smashHold = 0;
	}

	private void resetTarget()
	{
		targetId = -1;
		lostTicks = 0;
		reactionTicks = 0;
		dropHolds();
	}
}
