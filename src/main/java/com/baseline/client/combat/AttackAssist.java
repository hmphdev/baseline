package com.baseline.client.combat;

import net.minecraft.world.entity.Entity;

/**
 * Lets a module cooperate with automated attackers (TBot and future auras)
 * without them knowing about each other. Enabled modules implementing this
 * are consulted on every automated swing.
 */
public interface AttackAssist
{
	/** Called every tick a target is being aimed at, before any swing. */
	default void aiming(Entity target)
	{}
	
	/** Swing now even if the attack timer isn't ready (e.g. shield break). */
	default boolean wantsImmediateSwing(Entity target)
	{
		return false;
	}
	
	/** A blocked hit on this target would be turned into a shield break. */
	default boolean answersShield(Entity target)
	{
		return false;
	}
	
	/** A swing on this target would land with a mace (smash possible). */
	default boolean smashesOn(Entity target)
	{
		return false;
	}
	
	/** This assist will perform the next swing itself; attackers wait. */
	default boolean holdsNextSwing()
	{
		return false;
	}
	
	/**
	 * A swing on this target barely uses the attack charge: the assist's
	 * attack-tick swap lands the hit with another weapon (and every swap
	 * resets the charge bar anyway - see AttributeSwap's spear
	 * swap-out). True tells the attacker to stop waiting for the held
	 * item's charge bar and click at its own human rate instead.
	 */
	default boolean bypassesCharge(Entity target)
	{
		return false;
	}
}
