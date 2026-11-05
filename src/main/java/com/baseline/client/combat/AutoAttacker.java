package com.baseline.client.combat;

/**
 * Marker for modules that attack on their own (TBot, future auras). Helpers
 * can offer an "only while an auto-attacker is on" gate by looking for
 * enabled modules implementing this.
 */
public interface AutoAttacker
{}
