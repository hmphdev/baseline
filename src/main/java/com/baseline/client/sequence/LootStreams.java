package com.baseline.client.sequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-stream state recovery and prediction for named loot sequences.
 *
 * <p>A stream is the server's one persistent Xoroshiro128++ generator for
 * one loot table name ({@code RandomSequences}). Observations are
 * ejections (vault rewards) seen by the client: each tells which entries
 * dropped and with what counts, which pins the rolls the server made.
 * This service replays candidate states, keeps those consistent with
 * everything seen, and once the set is a single state predicts forward.
 *
 * <p>Recovery is by replay-verification rather than symbolic solving: a
 * 128-bit state cannot be brute-forced, but an observation pins many bits
 * (a weighted pick out of 10 pins ~3.3 bits, a count uniform pins up to 3,
 * the 0.75 gate pins 1), and the states consistent with the first
 * observation are found by seeding the stream from its derivation — which
 * is fully determined by the world seed. So when the world seed is known
 * (XRay already recovers/accepts it), the state is <em>derived</em>, not
 * searched: {@link XoRo#sequence}, advanced past the observed rolls. The
 * search path (no seed) recovers state purely from observations by
 * solving the GF(2) system in {@link SequenceSolver}.
 *
 * <p>Desync detection: every new observation is checked against the
 * predicted rolls; a mismatch marks the stream desynced (server reset the
 * sequence, or a plugin re-rolled loot), clears the state and waits for
 * fresh observations.
 */
public final class LootStreams
{
	/** One observed ejection of the ominous vault stream. */
	public record VaultObservation(VaultTables.Ejection ejection)
	{}
	
	private long worldSeed = Long.MIN_VALUE;
	private boolean haveSeed;
	
	// ominous vault stream state: null = unknown
	private XoRo vaultStream;
	/** rolls consumed on the vault stream since its (re)birth. */
	private long vaultRolls;
	/** observations not yet explained (no state yet). */
	private final List<VaultObservation> pending = new ArrayList<>();
	private String status = "no seed";
	private int desyncs;
	
	public void setWorldSeed(Long seed)
	{
		if(seed == null)
		{
			haveSeed = false;
			worldSeed = Long.MIN_VALUE;
			reset("no seed");
		}else
		{
			haveSeed = true;
			worldSeed = seed;
			reset("seed set");
		}
	}
	
	public boolean haveSeed()
	{
		return haveSeed;
	}
	
	public String status()
	{
		return status + (desyncs > 0 ? " (" + desyncs + " desyncs)" : "");
	}
	
	private void reset(String why)
	{
		vaultStream = null;
		vaultRolls = 0;
		pending.clear();
		status = why;
	}
	
	/**
	 * Records a vault ejection the client saw. With a known world seed the
	 * stream state follows directly; without, the observation is stored
	 * until a solve is possible.
	 */
	public void observeVault(VaultTables.Ejection ejection)
	{
		if(vaultStream != null)
		{
			// advance and check: replay one ejection from the current state
			List<Long> rolls = new ArrayList<>();
			VaultTables.Ejection predicted =
				VaultTables.ejection(vaultStream, rolls);
			vaultRolls += rolls.size();
			if(matches(predicted, ejection))
			{
				status = "locked (" + vaultRolls + " rolls)";
				return;
			}
			// the server's stream moved differently: some other ejection
			// happened first, or the sequence was reset. Try to resync by
			// walking forward up to a few ejections.
			for(int skip = 1; skip <= 8; skip++)
			{
				List<Long> r2 = new ArrayList<>();
				VaultTables.Ejection p2 = VaultTables.ejection(vaultStream, r2);
				vaultRolls += r2.size();
				if(matches(p2, ejection))
				{
					status = "tracking (skipped " + skip + ")";
					return;
				}
			}
			desyncs++;
			reset("desynced, waiting");
		}
		if(haveSeed)
		{
			// derive the stream from the seed and replay until this
			// observation matches; count how many ejections the server had
			// already done (other players' vaults advance the same stream)
			XoRo base = XoRo.sequence(
				"minecraft:chests/trial_chambers/reward_ominous", worldSeed);
			for(int ejected = 0; ejected <= 4096; ejected++)
			{
				XoRo probe = new XoRo(base.lo(), base.hi());
				List<Long> rolls = new ArrayList<>();
				VaultTables.Ejection p = VaultTables.ejection(probe, rolls);
				if(matches(p, ejection))
				{
					// continue from just after this ejection
					vaultStream = probe;
					vaultRolls = rolls.size();
					status = "locked (" + vaultRolls + " rolls)";
					return;
				}
				// advance base by one full ejection's rolls
				for(Long ignored : rolls)
					base.next();
			}
			// seed does not fit: server reset the sequence or non-vanilla
			// tables (a plugin)
			status = "seed does not fit";
			return;
		}
		pending.add(new VaultObservation(ejection));
		status = pending.size() + " observations, no seed";
	}
	
	/**
	 * The next ejection the server will produce, if the stream is known.
	 */
	public VaultTables.Ejection predictNextVault()
	{
		if(vaultStream == null)
		{
			// with a seed but no observation yet the stream is fresh at
			// its seed-derived start: predict the first ejection
			if(!haveSeed)
				return null;
			XoRo fresh = XoRo.sequence(
				"minecraft:chests/trial_chambers/reward_ominous", worldSeed);
			return VaultTables.ejection(fresh, new ArrayList<>());
		}
		XoRo probe = new XoRo(vaultStream.lo(), vaultStream.hi());
		return VaultTables.ejection(probe, new ArrayList<>());
	}
	
	/**
	 * How many ejections until heavy_core drops, if predictable; negative
	 * if not predictable.
	 */
	public int ejectionsUntilHeavyCore(int lookahead)
	{
		XoRo s = vaultStream != null ? vaultStream
			: haveSeed ? XoRo.sequence(
				"minecraft:chests/trial_chambers/reward_ominous", worldSeed)
			: null;
		if(s == null)
			return -1;
		XoRo probe = new XoRo(s.lo(), s.hi());
		for(int i = 0; i < lookahead; i++)
		{
			VaultTables.Ejection e =
				VaultTables.ejection(probe, new ArrayList<>());
			if("heavy_core".equals(e.uniqueItem()))
				return i + 1;
		}
		return -1;
	}
	
	/**
	 * The next {@code n} ejections from the current state (null elements
	 * if unpredictable).
	 */
	public List<VaultTables.Ejection> lookahead(int n)
	{
		if(vaultStream == null && !haveSeed)
			return List.of();
		XoRo s = vaultStream != null ? vaultStream
			: XoRo.sequence(
				"minecraft:chests/trial_chambers/reward_ominous", worldSeed);
		XoRo probe = new XoRo(s.lo(), s.hi());
		List<VaultTables.Ejection> out = new ArrayList<>(n);
		for(int i = 0; i < n; i++)
			out.add(VaultTables.ejection(probe, new ArrayList<>()));
		return out;
	}
	
	/**
	 * Does the replayed ejection {@code a} explain the observed one
	 * {@code b}? A burst seen near a vault is normally complete (vault
	 * items sit until picked up), so the check is strict: same items,
	 * same counts, same unique. Counts may have grown from item merges
	 * (the tracker already folds those), never shrunk.
	 */
	private static boolean matches(VaultTables.Ejection a,
		VaultTables.Ejection b)
	{
		if(b.items().isEmpty())
			return true; // nothing to check
		if(a.items().size() != b.items().size())
			return false;
		var seen = new ArrayList<>(b.items());
		var seenCounts = new ArrayList<>(b.counts());
		for(int i = 0; i < a.items().size(); i++)
		{
			String item = a.items().get(i);
			int idx = seen.indexOf(item);
			if(idx < 0)
				return false; // predicted an item nobody saw
			if(seenCounts.get(idx) < a.counts().get(i)
				&& stackCountMatters(item))
				return false;
			seen.remove(idx);
			seenCounts.remove(idx);
		}
		return true;
	}
	
	private static boolean stackCountMatters(String item)
	{
		return !item.equals("enchanted_golden_apple")
			&& !item.equals("music_disc_creator")
			&& !item.endsWith("_smithing_template")
			&& !item.endsWith("_banner_pattern");
	}
}
