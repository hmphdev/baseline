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
}
