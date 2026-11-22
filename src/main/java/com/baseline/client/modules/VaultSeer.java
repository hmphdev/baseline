package com.baseline.client.modules;

import java.util.List;

import com.baseline.client.event.Events;

import com.baseline.client.compat.Canvas;
import com.baseline.client.gui.Theme;
import com.baseline.client.render.HudWidgetModule;
import com.baseline.client.sequence.LootStreams;
import com.baseline.client.sequence.VaultTables;
import com.baseline.client.sequence.VaultTracker;
import com.baseline.client.setting.Text;
import com.baseline.client.setting.Toggle;

/**
 * Predicts ominous vault rewards (heavy core → mace) before spending a
 * key: recovers the server's persistent loot-sequence state and rolls it
 * forward.
 *
 * <p>Minecraft gives every loot table a named {@code random_sequence} —
 * one Xoroshiro128++ generator per table name, per world, seeded from the
 * world seed and the table name, saved in the world files and advanced by
 * every roll of that table anywhere on the server. The ominous vault's
 * ejections all walk one stream, and (verified in the bytecode) a nested
 * {@code loot_table} entry reuses the same RandomSource, so even the
 * sub-tables' picks come off the parent stream.
 *
 * <p>With the world seed (typed in — the same field XRay uses, or this
 * module's own) the stream state is derived exactly and then aligned to
 * the ejections the client actually sees: someone else's vault run
 * advances the same stream, so alignment is by replay until the observed
 * ejection matches. After that the HUD shows the next ejections and how
 * many keys until heavy core. A mismatch means the server reset or a
 * plugin re-rolled loot: the stream is marked desynced and re-aligned
 * from the next observation.
 */
public final class VaultSeer extends HudWidgetModule
{
	private final Text seed = add(new Text("Seed",
		"The world's seed: a number, or the text it was made from. Empty"
			+ " uses your own singleplayer world's seed.", "", 64));
	private final Toggle showItems = add(new Toggle("Show items",
		"List the next ejection's items, not just the core count.", true));
	
	private final LootStreams streams = new LootStreams();
	private final VaultTracker tracker = new VaultTracker();
	private String appliedSeed = null;
	
	public VaultSeer()
	{
		super("VaultSeer",
			"Predicts ominous vault rewards (heavy core) before the key.", 2, 60);
	}
	
	@Override
	protected void onEnable()
	{
		listen(Events.TickEnd.class, e -> tick());
	}
	
	private void tick()
	{
		if(mc.level == null || mc.player == null)
			return;
		// apply the seed when it changes
		String want = seed.get().strip();
		String key = want.isEmpty() ? "sp" : want;
		if(!key.equals(appliedSeed))
		{
			appliedSeed = key;
			Long v;
			if(want.isEmpty())
				v = com.baseline.client.xray.OreSim.singleplayerSeed();
			else
				try
				{
					v = Long.parseLong(want);
				}catch(NumberFormatException ex)
				{
					v = (long)want.hashCode();
				}
			streams.setWorldSeed(v);
		}
		tracker.tick();
		for(LootStreams.VaultObservation o : tracker.drain())
			streams.observeVault(o.ejection());
	}
	
	@Override
	protected void draw(Canvas c)
	{
		int lh = c.lineHeight() + 2;
		int y = 0;
		y = line(c, "VaultSeer", Theme.ACCENT, y, lh);
		y = line(c, streams.status(), Theme.TEXT_MID, y, lh);
		if(streams.predictNextVault() != null)
		{
			int n = streams.ejectionsUntilHeavyCore(64);
			y = line(c, n < 0 ? "core not in next 64"
				: n == 0 ? "HEAVY CORE next ejection!"
				: "heavy core in " + n + (n == 1 ? " ejection" : " ejections"),
				n >= 0 && n <= 2 ? Theme.ACCENT_LIGHT : Theme.TEXT, y, lh);
			if(showItems.on() && n > 0 && n <= 8)
			{
				// roll forward to the ejection before the core so the
				// player knows which key not to waste
				var skip = n - 1;
				var it = streams.lookahead(n);
				for(int i = 0; i < it.size(); i++)
				{
					var e = it.get(i);
					if(e == null)
						continue;
					String tag = i == skip ? "→ " : "  ";
					StringBuilder items = new StringBuilder(tag);
					for(int j = 0; j < e.items().size(); j++)
					{
						if(j > 0)
							items.append(", ");
						items.append(e.items().get(j));
						if(e.counts().get(j) > 1)
							items.append('x').append(e.counts().get(j));
					}
					y = line(c, items.toString(), i == skip ? Theme.ACCENT_LIGHT
						: Theme.TEXT_DIM, y, lh);
				}
			}
		}
	}
	
	private int line(Canvas c, String s, int color, int y, int lh)
	{
		if(s.isEmpty())
			return y;
		c.text(s, 2, y + 2, color, true);
		return y + lh;
	}
	
	/** For tests: the service. */
	public LootStreams streams()
	{
		return streams;
	}
}
