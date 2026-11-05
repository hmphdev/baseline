package com.baseline.client.combat;

import com.baseline.client.event.EventBus;
import com.baseline.client.event.Events;

/**
 * What this client tick has already sent. A vanilla client never attacks and
 * places a block in the same tick, and never changes slot after a block
 * click in the same tick. Anti-cheats check exactly those orders, so every
 * module asks here before acting.
 */
public final class TickActions
{
	private static boolean attacked;
	private static boolean placed;

	private TickActions()
	{}

	public static void install(EventBus bus)
	{
		bus.subscribe(Events.BeforeAttack.class, e -> attacked = true);
		bus.subscribe(Events.TickEnd.class, e -> attacked = placed = false);
	}

	public static boolean attacked()
	{
		return attacked;
	}

	public static boolean placed()
	{
		return placed;
	}

	public static void markPlaced()
	{
		placed = true;
	}
}
