package com.baseline.client.combat;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Estimates what an item adds to a hit when it is swapped in on the attack
 * tick. Because the server still uses the previously held item's attributes
 * for that hit, an item's own base damage does not matter here, only what it
 * contributes on top: enchantment damage, the mace's fall smash, Breach's
 * armor bypass and utility effects. Values are in approximate half-hearts of
 * damage so they can be compared and summed.
 */
public final class HitValue
{
	private static final ResourceKey<Enchantment> SHARPNESS =
		Weapons.enchant("sharpness");
	private static final ResourceKey<Enchantment> SMITE =
		Weapons.enchant("smite");
	private static final ResourceKey<Enchantment> BANE =
		Weapons.enchant("bane_of_arthropods");
	private static final ResourceKey<Enchantment> IMPALING =
		Weapons.enchant("impaling");
	private static final ResourceKey<Enchantment> SWEEPING_EDGE =
		Weapons.enchant("sweeping_edge");
	private static final ResourceKey<Enchantment> FIRE_ASPECT =
		Weapons.enchant("fire_aspect");
	private static final ResourceKey<Enchantment> LOOTING =
		Weapons.enchant("looting");
	private static final ResourceKey<Enchantment> BREACH =
		Weapons.enchant("breach");
	private static final ResourceKey<Enchantment> DENSITY =
		Weapons.enchant("density");
	private static final ResourceKey<Enchantment> WIND_BURST =
		Weapons.enchant("wind_burst");
	private static final ResourceKey<Enchantment> UNBREAKING =
		Weapons.enchant("unbreaking");
	private static final ResourceKey<Enchantment> FIRE_PROTECTION =
		Weapons.enchant("fire_protection");
	
	/** Vanilla: a mace smash needs more than 1.5 blocks of fall. */
	public static final double SMASH_MIN_FALL = 1.5;
	
	/** Which kinds of value the caller cares about. */
	public record Weights(boolean sharpness, boolean smite, boolean bane,
		boolean impaling, boolean sweeping, boolean fireAspect, boolean looting,
		boolean maceSmash, boolean density, boolean windBurst, boolean breach,
		boolean saver)
	{
		/** Only what a mace finisher cares about. */
		public static Weights maceOnly(boolean density, boolean windBurst,
			boolean breach)
		{
			return new Weights(false, false, false, false, false, false, false,
				true, density, windBurst, breach, false);
		}
	}
	
	/** Everything about the target/situation the estimate depends on. */
	public record Situation(boolean living, boolean player, boolean burning,
		boolean fireImmune, boolean undead, boolean arthropod, boolean aquatic,
		double armor, double fall, boolean smashPossible, double heldDamage)
	{
		public static Situation of(LocalPlayer self, Entity target)
		{
			boolean living = target instanceof LivingEntity;
			LivingEntity le = living ? (LivingEntity)target : null;
			boolean fireImmune = target.fireImmune() || le != null
				&& (le.hasEffect(MobEffects.FIRE_RESISTANCE)
					|| wearsFireProtection(le));
			double fall = self.fallDistance;
			boolean smash = fall > SMASH_MIN_FALL && !self.isFallFlying();
			return new Situation(living, target instanceof Player,
				target.isOnFire(), fireImmune,
				hasTag(target, EntityTypeTags.SENSITIVE_TO_SMITE),
				hasTag(target, EntityTypeTags.SENSITIVE_TO_BANE_OF_ARTHROPODS),
				hasTag(target, EntityTypeTags.SENSITIVE_TO_IMPALING),
				le != null ? le.getAttributeValue(Attributes.ARMOR) : 0, fall,
				smash, self.getAttributeValue(Attributes.ATTACK_DAMAGE));
		}
	}
	
	private HitValue()
	{}
	
	/**
	 * @param ownAttributes true when the item will be held long enough for
	 *                      the server to apply its own attributes (a swap made
	 *                      while aiming), so its base damage counts too
	 */
	public static double of(ItemStack stack, Situation s, Weights w,
		boolean ownAttributes)
	{
		double v = ownAttributes ? baseDamage(stack) - s.heldDamage() : 0;
		return v + of(stack, s, w);
	}
	
	/** Player attack damage while holding {@code stack} (fist = 1). */
	public static double baseDamage(ItemStack stack)
	{
		return stack
			.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS,
				ItemAttributeModifiers.EMPTY)
			.compute(Attributes.ATTACK_DAMAGE, 1.0, EquipmentSlot.MAINHAND);
	}
	
	public static double of(ItemStack stack, Situation s, Weights w)
	{
		double v = 0;
		if(w.saver())
			v += saverBonus(stack);
		if(stack.isEmpty())
			return v;
		
		if(w.sharpness())
		{
			int sharp = Weapons.level(stack, SHARPNESS);
			if(sharp > 0)
				v += 0.5 * sharp + 0.5;
		}
		if(w.smite() && s.undead())
			v += 2.5 * Weapons.level(stack, SMITE);
		if(w.bane() && s.arthropod())
			v += 2.5 * Weapons.level(stack, BANE);
		if(w.impaling() && s.aquatic())
			v += 2.5 * Weapons.level(stack, IMPALING);
		
		// sweeps only hurt bystanders, so it's worth less than direct damage
		if(w.sweeping())
		{
			int sweep = Weapons.level(stack, SWEEPING_EDGE);
			if(sweep > 0)
				v += 0.5 * s.heldDamage() * sweep / (sweep + 1.0) * 0.3;
		}
		
		// burning for 4s per level at ~1 damage/s, worth less than upfront
		if(w.fireAspect() && s.living() && !s.burning() && !s.fireImmune())
			v += 3.0 * Weapons.level(stack, FIRE_ASPECT);
		
		// loot doesn't kill faster: only a tie-breaker against mobs
		if(w.looting() && s.living() && !s.player())
			v += 0.4 * Weapons.level(stack, LOOTING);
		
		boolean mace = Weapons.kind(stack) == Weapons.Kind.MACE;
		double smash = 0;
		if(mace && s.smashPossible())
		{
			if(w.maceSmash())
				smash = smashDamage(s.fall());
			if(w.density())
				smash += 0.5 * Weapons.level(stack, DENSITY) * s.fall();
			// wind burst relaunches us for another dive
			if(w.windBurst())
				v += 1.5 * Weapons.level(stack, WIND_BURST);
		}
		v += smash;
		
		if(w.breach() && s.living() && s.armor() > 0)
		{
			int breach = Weapons.level(stack, BREACH);
			if(breach > 0)
			{
				double hit = s.heldDamage() + smash;
				double armorShare = Math.min(20, s.armor()) / 25.0;
				v += hit * armorShare * Math.min(1, 0.15 * breach);
			}
		}
		return v;
	}
	
	/** Vanilla mace smash bonus for a fall of {@code d} blocks. */
	public static double smashDamage(double d)
	{
		if(d <= SMASH_MIN_FALL)
			return 0;
		if(d <= 3)
			return 4 * d;
		if(d <= 8)
			return 12 + 2 * (d - 3);
		return 22 + (d - 8);
	}
	
	/**
	 * Small preference for items that won't lose durability. Only decides
	 * between items that are otherwise equal, e.g. a plain sword vs a stick.
	 */
	private static double saverBonus(ItemStack stack)
	{
		if(!stack.isDamageableItem())
			return 0.25;
		return 0.03 * Weapons.level(stack, UNBREAKING);
	}
	
	private static boolean hasTag(Entity e, TagKey<EntityType<?>> tag)
	{
		return e.getType().builtInRegistryHolder().is(tag);
	}
	
	private static boolean wearsFireProtection(LivingEntity e)
	{
		for(EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD,
			EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
			if(Weapons.level(e.getItemBySlot(slot), FIRE_PROTECTION) > 0)
				return true;
		return false;
	}
}
