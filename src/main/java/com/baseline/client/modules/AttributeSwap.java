package com.baseline.client.modules;

import java.util.Random;

import com.baseline.client.Baseline;
import com.baseline.client.combat.Gauss;
import com.baseline.client.combat.AttackAssist;
import com.baseline.client.combat.AutoAttacker;
import com.baseline.client.combat.Descent;
import com.baseline.client.combat.HitValue;
import com.baseline.client.combat.Reach;
import com.baseline.client.combat.ShieldWatch;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Switches the hotbar slot in the same tick as an attack. The server still
 * applies the previous item's attributes to that hit, while the new item's
 * own effects (enchantments, mace smash, shield knock-out, durability) apply.
 * Smart mode picks the slot that adds the most to the hit.
 */
public final class AttributeSwap extends Module implements AttackAssist
{
	private enum Mode
	{
		SIMPLE("Simple"),
		SMART("Smart");

		private final String label;

		Mode(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private enum Trigger
	{
		HIT("On hit"),
		AIM("While aiming"),
		BOTH("Both");

		private final String label;

		Trigger(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private enum Prefer
	{
		ANY("Any", null),
		SWORD("Sword", Kind.SWORD),
		AXE("Axe", Kind.AXE),
		MACE("Mace", Kind.MACE),
		SPEAR("Spear", Kind.SPEAR),
		TRIDENT("Trident", Kind.TRIDENT),
		PICKAXE("Pickaxe", Kind.PICKAXE),
		SHOVEL("Shovel", Kind.SHOVEL),
		HOE("Hoe", Kind.HOE);

		private final String label;
		private final Kind kind;

		Prefer(String label, Kind kind)
		{
			this.label = label;
			this.kind = kind;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	/** Whether a decision is made while aiming or on the attack tick. */
	private enum Phase
	{
		AIM,
		HIT
	}

	private final Choice<Mode> mode = add(new Choice<>("Mode",
		"Simple: always swap to one slot. Smart: pick the best slot for the"
			+ " target and situation.",
		Mode.SMART));
	private final Choice<Trigger> trigger = add(new Choice<>("Trigger",
		"On hit: swap in the attack tick only (keeps your weapon's"
			+ " attributes). While aiming: pre-select the item while a target"
			+ " is in the crosshair, so it is fully synced but hits with its"
			+ " own attributes. Both: either.",
		Trigger.HIT)).visibleWhen(() -> mode.is(Mode.SMART));
	private final Slider slot = add(new Slider("Slot",
		"Hotbar slot to swap to in Simple mode.", 2, 1, 9, 1))
		.visibleWhen(() -> mode.is(Mode.SIMPLE));
	private final Toggle paperMode = add(new Toggle("Paper mode",
		"For servers that apply your held item the moment you change slot"
			+ " (stock Paper). There a swap to a different item type in the"
			+ " attack tick resets your charge, so the hit lands weak. Paper"
			+ " mode only swaps in the attack tick between items of the same"
			+ " type (e.g. two diamond swords with different enchants). Aim"
			+ " swaps, mace and spear dives and the shield axe still happen.",
		false));
	private final Toggle swapOnMiss = add(new Toggle("Swap on miss",
		"Simple mode: also swap when the swing hits nothing.", false))
		.visibleWhen(() -> mode.is(Mode.SIMPLE));

	private final Toggle swapBack = add(new Toggle("Swap back",
		"Return to the previous slot after the hit.", true));
	private final Slider swapBackDelay = add(new Slider("Swap-back delay",
		"Ticks before returning. A little random spread (bell curve) is added.", 2, 0, 20,
		1).unit("t")).visibleWhen(swapBack::on);

	private final Toggle shieldBreaker = add(new Toggle("Shield breaker",
		"Hit raised shields with an axe to knock them out.", true))
		.visibleWhen(this::smart);
	private final Slider shieldHold = add(new Slider("Shield hold",
		"How long a shield must stay up before the axe answers it. Ignores"
			+ " quick shield taps.",
		4, 0, 10, 1).unit("t"))
		.visibleWhen(() -> smart() && shieldBreaker.on());
	private final Slider retrySpacing = add(new Slider("Retry spacing",
		"Minimum ticks between knock-out attempts on the same shield. Never"
			+ " shorter than your round trip.",
		4, 0, 20, 1).unit("t"))
		.visibleWhen(() -> smart() && shieldBreaker.on());
	private final Toggle stunSlam = add(new Toggle("Stun slam",
		"After knocking out a shield mid-fall, follow up with a mace hit as"
			+ " you come down on the target.",
		false)).visibleWhen(() -> smart() && shieldBreaker.on());
	private final Slider stunChance = add(new Slider("Chance",
		"Chance to actually follow up with the mace. A combo that lands"
			+ " every single time is the clearest macro signature.",
		70, 0, 100, 1).unit("%"))
		.visibleWhen(() -> smart() && shieldBreaker.on() && stunSlam.on());
	private final Slider stunLead = add(new Slider("Lead",
		"Fire the mace this many ticks before you reach the ground, with a"
			+ " tick of bell spread. The fall is the clock, not the axe hit:"
			+ " the gap after a knock-out changes with every dive.",
		1, 0, 4, 1).unit("t"))
		.visibleWhen(() -> smart() && shieldBreaker.on() && stunSlam.on());
	private final Slider stunWindow = add(new Slider("Stun window",
		"Ticks after a knock-out during which the follow-up stays armed"
			+ " (and the hit is forced to the mace).",
		10, 2, 40, 1).unit("t"))
		.visibleWhen(() -> smart() && shieldBreaker.on() && stunSlam.on());

	private final Toggle maceDive = add(new Toggle("Mace on dive",
		"While falling far enough to smash, hit with the best mace.", true))
		.visibleWhen(this::smart);
	private final Toggle density = add(new Toggle("Density",
		"Value Density maces by fall height.", true))
		.visibleWhen(() -> smart() && maceDive.on());
	private final Toggle windBurst = add(new Toggle("Wind Burst",
		"Value Wind Burst maces (relaunch for another dive).", true))
		.visibleWhen(() -> smart() && maceDive.on());
	private final Toggle spearReach = add(new Toggle("Spear reach",
		"Swap to a spear when the target is beyond normal reach.", true))
		.visibleWhen(this::smart);
	private final Toggle excludeLunge = add(new Toggle("Exclude Lunge",
		"Never use Lunge spears for reach (keeps them for travel).", true))
		.visibleWhen(() -> smart() && spearReach.on());
	private final Toggle spearSwapOut = add(new Toggle("Spear swap-out",
		"You hold the spear: every attack swaps from it to the best weapon"
			+ " in the same tick, so the hit still passes the spear's reach"
			+ " check (the start-of-tick item) but lands with the other"
			+ " weapon's effects. Also on maces mid-dive.",
		true)).visibleWhen(() -> smart() && spearReach.on());
	private final Toggle chargeless = add(new Toggle("Ignore charge",
		"While the swap-out is armed, attackers (TBot) don't wait for the"
			+ " held spear's charge bar: the hit lands with the swapped weapon"
			+ " and the swap resets the bar anyway. They click at their own"
			+ " human rate instead. Off: normal charge gate.",
		true)).visibleWhen(() -> smart() && spearReach.on()
			&& spearSwapOut.on());
	private final Toggle spearDive = add(new Toggle("Spear dive",
		"Falling with a spear at long range: aim with the spear, hit with"
			+ " the mace.",
		true)).visibleWhen(this::smart);
	private final Toggle lungeOnMiss = add(new Toggle("Lunge on miss",
		"Swap to a Lunge spear when you swing at nothing.", false))
		.visibleWhen(this::smart);

	private final Toggle sharpness = add(new Toggle("Sharpness",
		"Value Sharpness.", true)).visibleWhen(this::smart);
	private final Toggle smite = add(new Toggle("Smite",
		"Value Smite against undead.", true)).visibleWhen(this::smart);
	private final Toggle bane = add(new Toggle("Bane of Arthropods",
		"Value Bane of Arthropods against spiders, bees, ...", true))
		.visibleWhen(this::smart);
	private final Toggle impaling = add(new Toggle("Impaling",
		"Value Impaling against aquatic mobs.", true))
		.visibleWhen(this::smart);
	private final Toggle sweeping = add(new Toggle("Sweeping Edge",
		"Slightly value Sweeping Edge (only hurts bystanders).", true))
		.visibleWhen(this::smart);
	private final Toggle fireAspect = add(new Toggle("Fire Aspect",
		"Value Fire Aspect on targets that aren't burning.", true))
		.visibleWhen(this::smart);
	private final Toggle looting = add(new Toggle("Looting",
		"Slightly prefer Looting against mobs.", true))
		.visibleWhen(this::smart);
	private final Toggle breach = add(new Toggle("Breach",
		"Value Breach against armored targets.", true))
		.visibleWhen(this::smart);
	private final Toggle saver = add(new Toggle("Durability saver",
		"When nothing adds damage, hit with an unbreakable item instead.",
		true)).visibleWhen(this::smart);
	private final Choice<Prefer> prefer = add(new Choice<>("Prefer",
		"Only consider one weapon type when one is in the hotbar.",
		Prefer.ANY)).visibleWhen(this::smart);

	private final Toggle onlyWithAttacker = add(new Toggle(
		"Only with auto-attack",
		"Only swap while an auto-attacker such as TBot is enabled.", false));
	private final WeaponGate weapons = new WeaponGate(
		"Only swap while your weapon is one of the checked types.");

	/** Follow-up must wait at least until the next tick. */
	private static final int SLAM_MIN_TICKS = 1;
	private static final int AIM_HOLD_TICKS = 4;
	private static final int AIM_STABLE_TICKS = 2;
	private static final float AIM_FRESH_CHARGE = 0.2F;
	private static final int FLICKER_TICKS = 2;

	private final Random random = new Random();
	private final ShieldWatch shields = Baseline.shields();

	/** Active swap waiting to be undone. */
	private int originSlot = -1, swappedSlot = -1;
	private long returnAt, aimHoldUntil;

	private int aimCandidate = -1, aimCandidateTicks;

	private int breakTargetId = -1;
	private long breakTick = Long.MIN_VALUE, breakRest;

	private Entity stunTarget;
	private long stunArmedAt = -1, stunWindowEnd = -1;
	private boolean firingFinisher;

	public AttributeSwap()
	{
		super("AttributeSwap",
			"Swaps items in the attack tick to combine one item's attributes"
				+ " with another's effects.",
			Category.COMBAT);
		weapons.settings().forEach(this::add);
	}

	private boolean smart()
	{
		return mode.is(Mode.SMART);
	}

	@Override
	public String suffix()
	{
		return mode.get().toString();
	}

	@Override
	protected void onEnable()
	{
		clearSwap();
		clearStun();
		aimCandidate = -1;
		breakTargetId = -1;
		listen(Events.BeforeAttack.class, e -> onAttack(e.target()));
		listen(Events.AttackKey.class, e -> onAttackKey(e.hit()));
		listen(Events.InputPhase.class, e -> fireFinisherIfDue());
		listen(Events.TickEnd.class, e -> tick());
	}

	@Override
	protected void onDisable()
	{
		returnNow();
		clearStun();
	}

	// ---------------------------------------------------------------- hooks

	private void onAttack(Entity target)
	{
		if(firingFinisher || !mayAct())
			return;
		// an ordinary click on the stun target takes the finisher's place
		// (clear after choosing, so this click still lands with the mace)
		boolean stunHit = stunArmedAt >= 0 && target == stunTarget;
		// dives stay same-tick in every trigger mode: a pre-swap would reset
		// the charge mid-fall and the smash would land on a cold mace. Same
		// for the spear swap-out: swapping out while aiming would drop the
		// spear's reach before the hit, so the hit tick decides alone
		if(smart() && trigger.is(Trigger.AIM))
		{
			if(swapOutArmed())
			{
				int slot = choose(target, Phase.HIT);
				if(slot >= 0)
					select(slot);
				if(stunHit)
					clearStun();
				return;
			}
			int mace = diveSlot(target);
			if(mace >= 0)
				select(mace);
			if(stunHit)
				clearStun();
			return;
		}

		boolean threat = shieldThreat(target, Phase.HIT);
		int slot = choose(target, Phase.HIT);
		if(slot >= 0)
			select(slot);
		if(threat && Weapons.breaksShields(mc.player.getMainHandItem()))
		{
			stampBreakAttempt(target);
			maybeArmStun(target);
		}
		if(stunHit)
			clearStun();
	}

	private void onAttackKey(HitResult hit)
	{
		if(hit == null || hit.getType() != HitResult.Type.MISS || !mayAct())
			return;
		if(mode.is(Mode.SIMPLE) && swapOnMiss.on())
			select(slot.intValue() - 1);
		else if(smart() && lungeOnMiss.on() && !trigger.is(Trigger.AIM))
			select(findSpear(true));
	}

	@Override
	public void aiming(Entity target)
	{
		if(!isEnabled() || !smart() || trigger.is(Trigger.HIT) || !mayAct())
			return;
		if(stunArmedAt >= 0 || diving())
			return;
		aimHoldUntil = shields.now() + AIM_HOLD_TICKS;

		// a shield must be answered right away, nothing else may wait for it
		if(shieldThreat(target, Phase.AIM))
		{
			aimCandidate = -1;
			int breaker = breakerSlot(target);
			if(breaker >= 0)
				select(breaker);
			return;
		}

		// swapping resets the attack charge: only do it right after a swing,
		// when there is little charge to lose
		float charge = mc.player.getAttackStrengthScale(0);
		if(charge > AIM_FRESH_CHARGE)
		{
			aimCandidate = -1;
			return;
		}

		int want = choose(target, Phase.AIM);
		if(want < 0 || want == selected())
		{
			aimCandidate = -1;
			return;
		}
		// only act on a decision that holds for consecutive ticks
		aimCandidateTicks = want == aimCandidate ? aimCandidateTicks + 1 : 1;
		aimCandidate = want;
		if(aimCandidateTicks >= AIM_STABLE_TICKS)
		{
			aimCandidate = -1;
			select(want);
		}
	}

	private void tick()
	{
		if(mc.player == null)
		{
			clearSwap();
			clearStun();
			return;
		}
		if(stunTarget != null && (shields.now() >= stunWindowEnd
			|| !stunTarget.isAlive() || stunTarget.level() != mc.level))
			clearStun();

		// the player (or something else) changed slot: their choice wins
		if(swappedSlot >= 0 && selected() != swappedSlot)
			clearSwap();

		if(swappedSlot < 0 || stunArmedAt >= 0)
			return;
		long now = shields.now();
		if(now >= returnAt && now >= aimHoldUntil)
			returnNow();
	}

	// --------------------------------------------------- AttackAssist hooks

	@Override
	public boolean wantsImmediateSwing(Entity target)
	{
		if(!isEnabled() || !smart() || trigger.is(Trigger.AIM) || !mayAct())
			return false;
		// only to fetch the axe: a held axe follows its normal cooldown
		return !Weapons.breaksShields(mc.player.getMainHandItem())
			&& shieldThreat(target, Phase.HIT) && breakerSlot(target) >= 0;
	}

	@Override
	public boolean answersShield(Entity target)
	{
		return isEnabled() && smart() && mayAct() && breakerSlot(target) >= 0;
	}

	@Override
	public boolean smashesOn(Entity target)
	{
		return isEnabled() && smart() && (maceDive.on() || spearDive.on())
			&& mayAct()
			&& bestMace(target) >= 0;
	}

	@Override
	public boolean holdsNextSwing()
	{
		// hold while the follow-up is armed: an ordinary click on the stun
		// target may still take its place once the fire step arrives, but
		// never before (it would land with the wrong weapon)
		return isEnabled() && stunArmedAt >= 0 && shields.now() < stunWindowEnd;
	}
	
	@Override
	public boolean bypassesCharge(Entity target)
	{
		if(!isEnabled() || !smart() || !mayAct() || mc.player == null
			|| !chargeless.on() || !swapOutArmed())
			return false;
		// the swap-out takes the hit tick alone: the hit lands with the
		// swapped-in weapon and every swap resets the charge bar anyway,
		// so waiting for the held spear's bar buys nothing. In a flying
		// fight it hands the first hit to the other side.
		return choose(target, Phase.HIT) >= 0;
	}

	// ------------------------------------------------------------- decision

	private int choose(Entity target, Phase phase)
	{
		if(mode.is(Mode.SIMPLE))
		{
			int simple = slot.intValue() - 1;
			return phase == Phase.HIT && !keepsCharge(simple) ? -1 : simple;
		}
		LocalPlayer p = mc.player;

		if(shieldThreat(target, phase))
			return breakerSlot(target);

		double fall = p.fallDistance;
		boolean falling =
			fall > HitValue.SMASH_MIN_FALL && !p.isFallFlying();
		double dist = Reach.toHitbox(p, target);
		double baseReach = Reach.base(p);
		Kind held = Weapons.kind(p.getMainHandItem());

		if(phase == Phase.HIT && falling && stunTarget == target
			&& stunArmedAt >= 0 && shields.now() < stunWindowEnd)
			return bestMace(target);

		// aim with the spear's reach, land the hit with the mace
		if(phase == Phase.HIT && spearDive.on() && falling
			&& held == Kind.SPEAR && dist > baseReach)
			return bestMace(target);

		// you chose to hold the spear: keep its reach on the hit and swap
		// out to the best weapon in the same tick. The server's range check
		// uses the start-of-tick item (the spear), so the hit lands at 4.5
		// blocks with the swapped weapon's effects and durability wear.
		// Any target in the spear's reach qualifies, not only one beyond
		// normal reach: the swap adds the weapon's enchants either way.
		if(phase == Phase.HIT && spearSwapOut.on() && held == Kind.SPEAR
			&& dist <= Weapons.reachWith(p, p.getMainHandItem())
			&& !(excludeLunge.on() && Weapons.level(p.getMainHandItem(),
				Weapons.enchant("lunge")) > 0))
			// dist 0: the spear's own range carries this hit, so candidates
			// are not filtered by their (shorter) reach
			return bestScored(target, 0, false);

		if(maceDive.on() && falling && held != Kind.MACE)
		{
			int mace = bestMace(target);
			if(mace >= 0 && dist <= reachOf(mace))
				return mace;
		}

		if(spearReach.on() && dist > baseReach)
		{
			if(held == Kind.SPEAR && !(excludeLunge.on() && Weapons
				.level(p.getMainHandItem(), Weapons.enchant("lunge")) > 0))
				return selected();
			int spear = findSpear(false);
			if(spear >= 0 && (phase == Phase.AIM || keepsCharge(spear)))
				return spear;
		}

		return bestScored(target, dist, phase == Phase.AIM);
	}

	/**
	 * Whether swapping to {@code slot} in the attack tick keeps the attack
	 * charge. Always true on vanilla-like servers (the swap is applied at
	 * the player's next tick, after the hit). In Paper mode only for the
	 * same item type: Paper applies the swap at once and resets the charge
	 * when the item type changes.
	 */
	private boolean keepsCharge(int slot)
	{
		if(!paperMode.on())
			return true;
		ItemStack held = mc.player.getMainHandItem();
		ItemStack next = mc.player.getInventory().getItem(slot);
		return ItemStack.isSameItem(held, next);
	}

	private boolean smashFall()
	{
		LocalPlayer p = mc.player;
		return p.fallDistance > HitValue.SMASH_MIN_FALL && !p.isFallFlying();
	}

	/**
	 * Falling with a mace on the hotbar: a dive is under way, even before the
	 * fall is deep enough to smash. Any pre-swap now would reset the charge
	 * the smash needs, so the hit decides alone.
	 */
	private boolean diving()
	{
		LocalPlayer p = mc.player;
		if(p.onGround() || p.isFallFlying() || p.getDeltaMovement().y >= 0
			|| !(maceDive.on() || spearDive.on()))
			return false;
		for(int i = 0; i < 9; i++)
			if(Weapons.kind(p.getInventory().getItem(i)) == Kind.MACE)
				return true;
		return false;
	}

	/** The mace slot the hit-phase decision picks mid-dive, or -1. */
	private int diveSlot(Entity target)
	{
		if(!smashFall())
			return -1;
		int slot = choose(target, Phase.HIT);
		return slot >= 0 && Weapons.kind(
			mc.player.getInventory().getItem(slot)) == Kind.MACE ? slot : -1;
	}

	/**
	 * True while the player holds a spear the swap-out should take over on
	 * the hit tick (its own toggle on, and the spear is not a travel Lunge
	 * spear we are told to leave alone). Used to keep the swap same-tick in
	 * every trigger mode, like a dive.
	 */
	private boolean swapOutArmed()
	{
		if(!spearSwapOut.on())
			return false;
		ItemStack held = mc.player.getMainHandItem();
		return Weapons.kind(held) == Kind.SPEAR
			&& !(excludeLunge.on() && Weapons.level(held,
				Weapons.enchant("lunge")) > 0);
	}

	/** Highest-value hotbar item that can still reach the target. */
	private int bestScored(Entity target, double dist, boolean own)
	{
		LocalPlayer p = mc.player;
		HitValue.Situation s = HitValue.Situation.of(p, target);
		HitValue.Weights w = weights();
		Kind preferred = prefer.get().kind;
		boolean restrict = preferred != null && hotbarHas(preferred);

		ItemStack heldStack = p.getMainHandItem();
		double best = restrict && Weapons.kind(heldStack) != preferred
			? Double.NEGATIVE_INFINITY : HitValue.of(heldStack, s, w, own);
		int bestSlot = -1;

		Inventory inv = p.getInventory();
		for(int i = 0; i < 9; i++)
		{
			if(i == selected())
				continue;
			ItemStack stack = inv.getItem(i);
			Kind kind = Weapons.kind(stack);
			if(restrict && kind != preferred)
				continue;
			// spears are picked by the reach rules, not by score
			if(kind == Kind.SPEAR && preferred != Kind.SPEAR)
				continue;
			if(!saver.on() && !Weapons.isCombatItem(stack))
				continue;
			if(Weapons.reachWith(p, stack) + 0.05 < dist)
				continue;
			// own == false: decided in the attack tick
			if(!own && !keepsCharge(i))
				continue;
			double v = HitValue.of(stack, s, w, own);
			// a margin keeps near-ties from flipping slots back and forth
			if(v > best + 0.05)
			{
				best = v;
				bestSlot = i;
			}
		}
		return bestSlot;
	}

	private HitValue.Weights weights()
	{
		return new HitValue.Weights(sharpness.on(), smite.on(), bane.on(),
			impaling.on(), sweeping.on(), fireAspect.on(), looting.on(),
			maceDive.on(), density.on(), windBurst.on(), breach.on(),
			saver.on());
	}

	private int bestMace(Entity target)
	{
		HitValue.Situation s = HitValue.Situation.of(mc.player, target);
		HitValue.Weights w =
			HitValue.Weights.maceOnly(density.on(), windBurst.on(), breach.on());
		int bestSlot = -1;
		double best = Double.NEGATIVE_INFINITY;
		for(int i = 0; i < 9; i++)
		{
			ItemStack stack = mc.player.getInventory().getItem(i);
			if(Weapons.kind(stack) != Kind.MACE)
				continue;
			double v = HitValue.of(stack, s, w);
			if(v > best)
			{
				best = v;
				bestSlot = i;
			}
		}
		return bestSlot;
	}

	private int findSpear(boolean wantLunge)
	{
		int fallback = -1;
		for(int i = 0; i < 9; i++)
		{
			ItemStack stack = mc.player.getInventory().getItem(i);
			if(Weapons.kind(stack) != Kind.SPEAR)
				continue;
			boolean lunge =
				Weapons.level(stack, Weapons.enchant("lunge")) > 0;
			if(lunge == wantLunge)
				return i;
			if(!wantLunge && fallback < 0 && !excludeLunge.on())
				fallback = i;
		}
		// for reach, a Lunge spear still beats no spear unless excluded
		return wantLunge ? -1 : fallback;
	}

	// --------------------------------------------------------------- shields

	/** The target's shield would absorb our hit. */
	private boolean shieldThreat(Entity target, Phase phase)
	{
		if(!smart() || !shieldBreaker.on()
			|| !(target instanceof LivingEntity living))
			return false;
		if(shields.wouldBlock(target, mc.player))
			return shields.heldTicks(living) >= shieldHold.intValue();
		// the blocking flag lags and flickers: trust a very recent sighting
		return phase == Phase.HIT && !shields.isKnockedOut(target)
			&& shields.ticksSinceUp(target) <= FLICKER_TICKS;
	}

	/** Slot with a shield-breaking item, or -1 (also while pacing). */
	private int breakerSlot(Entity target)
	{
		if(!shieldThreat(target, Phase.HIT) && !shieldThreat(target, Phase.AIM))
			return -1;
		if(target.getId() == breakTargetId
			&& shields.now() - breakTick < breakRest)
			return -1;
		if(Weapons.breaksShields(mc.player.getMainHandItem()))
			return selected();
		for(int i = 0; i < 9; i++)
			if(Weapons.breaksShields(mc.player.getInventory().getItem(i)))
				return i;
		return -1;
	}

	private void stampBreakAttempt(Entity target)
	{
		breakTargetId = target.getId();
		breakTick = shields.now();
		// a retry before the result could arrive would be blind
		int base = Math.max(retrySpacing.intValue(), Reach.pingTicks() + 2);
		breakRest = base + Gauss.ticks(random, base / 2);
	}

	private void maybeArmStun(Entity target)
	{
		if(!stunSlam.on() || stunArmedAt >= 0
			|| mc.player.fallDistance <= HitValue.SMASH_MIN_FALL
			|| bestMace(target) < 0)
			return;
		// Vape's AutoMace exposes the same roll: a combo that is pulled
		// off every time is the clearest macro signature.
		if(random.nextInt(100) >= stunChance.intValue())
			return;
		long now = shields.now();
		// The follow-up has to stay airborne for the whole lead, and the
		// fall itself is the deadline. One tick of margin keeps the server's
		// view of the fall (roughly half a round trip behind) smashing.
		Descent d = Descent.predict(mc.player, stunWindow.intValue() + 1);
		// A fall that is about to end either way leaves nothing to lead;
		// drop the combo rather than smash into the ground.
		if(d.landingStep() > 0 && d.landingStep() <= SLAM_MIN_TICKS)
			return;
		stunTarget = target;
		stunArmedAt = now;
		stunWindowEnd = now + stunWindow.intValue();
	}

	private void fireFinisherIfDue()
	{
		if(stunArmedAt < 0)
			return;
		Entity target = stunTarget;
		LocalPlayer p = mc.player;
		if(p == null || target == null || !target.isAlive()
			|| Compat.screen() != null || !mayAct()
			|| p.fallDistance <= HitValue.SMASH_MIN_FALL
			|| p.onGround())
		{
			clearStun();
			return;
		}
		int mace = bestMace(target);
		if(mace < 0)
		{
			clearStun();
			return;
		}
		// The fall is the clock. Each tick while armed, the lead is drawn
		// anew (a tick of bell spread around the setting) and compared
		// against the predicted landing: fire when the ticks left to the
		// ground fall at or under it. The gap after the axe hit is whatever
		// the dive's geometry left — it is not a function of the knock-out,
		// so no two dives repeat the same interval. A landing that is not
		// yet in sight (step 0) means the dive is still high: keep waiting,
		// or the mace would go out right after the axe.
		Descent d = Descent.predict(p, stunLead.intValue() + 2);
		if(d.landingStep() <= 0)
			return;
		int lead = (int)Math.round(Gauss.between(random,
			stunLead.intValue(), 1, SLAM_MIN_TICKS,
			stunLead.intValue() + 2));
		if(d.landingStep() > lead)
			return;
		// like Vape, only hit what the crosshair is actually on; the
		// vanilla click path below checks the item's range as well. A
		// human holds the click until the crosshair is on the target, so
		// keep waiting (the fall and stun window still bound it) instead
		// of giving the combo up when the crosshair is briefly off.
		if(!crosshairOn(target))
			return;

		select(mace);
		if(selected() != mace)
			return;
		firingFinisher = true;
		try
		{
			((MinecraftInvoker)mc).baseline$startAttack();
		}finally
		{
			firingFinisher = false;
		}
		clearStun();
	}

	/** The vanilla click path can only attack the crosshair entity. */
	private boolean crosshairOn(Entity target)
	{
		HitResult hit = mc.hitResult;
		return hit != null && hit.getType() == HitResult.Type.ENTITY
			&& ((EntityHitResult)hit).getEntity() == target;
	}

	// --------------------------------------------------------------- slots

	private boolean mayAct()
	{
		LocalPlayer p = mc.player;
		if(p == null || mc.gameMode == null || p.isUsingItem())
			return false;
		if(onlyWithAttacker.on() && Baseline.modules().all().stream()
			.noneMatch(m -> m.isEnabled() && m instanceof AutoAttacker))
			return false;
		// mid-swap the held item is ours, judge by the original weapon
		ItemStack weapon = swappedSlot >= 0 && originSlot >= 0
			? p.getInventory().getItem(originSlot) : p.getMainHandItem();
		return weapons.allows(weapon);
	}

	private int selected()
	{
		return mc.player.getInventory().getSelectedSlot();
	}

	/** Reach when {@code slot} is swapped in for the hit (see Weapons). */
	private double reachOf(int slot)
	{
		return Weapons.swapReach(mc.player, mc.player.getMainHandItem(),
			mc.player.getInventory().getItem(slot));
	}

	private boolean hotbarHas(Kind kind)
	{
		for(int i = 0; i < 9; i++)
			if(Weapons.kind(mc.player.getInventory().getItem(i)) == kind)
				return true;
		return false;
	}

	/** True while a swapped-in item is held, before swapping back. */
	public boolean isMidSwap()
	{
		return isEnabled() && swappedSlot >= 0;
	}

	private void select(int slot)
	{
		if(slot < 0 || slot > 8 || slot == selected()
			|| com.baseline.client.combat.TickActions.placed())
			return;
		// swapping onto the original slot simply ends the swap
		if(swappedSlot >= 0 && slot == originSlot)
		{
			mc.player.getInventory().setSelectedSlot(slot);
			clearSwap();
			return;
		}
		// chained swaps keep the very first slot as the way home
		if(swappedSlot < 0)
			originSlot = selected();
		mc.player.getInventory().setSelectedSlot(slot);

		if(!swapBack.on())
		{
			clearSwap();
			return;
		}
		swappedSlot = slot;
		int delay = swapBackDelay.intValue();
		returnAt = shields.now() + delay
			+ (delay > 0 ? Gauss.ticks(random, delay / 2 + 1) : 0);
	}

	private void returnNow()
	{
		if(mc.player != null && swappedSlot >= 0 && selected() == swappedSlot
			&& originSlot >= 0)
			mc.player.getInventory().setSelectedSlot(originSlot);
		clearSwap();
	}

	private void clearSwap()
	{
		originSlot = -1;
		swappedSlot = -1;
		aimHoldUntil = 0;
	}

	private void clearStun()
	{
		stunTarget = null;
		stunArmedAt = -1;
		stunWindowEnd = -1;
	}
}
