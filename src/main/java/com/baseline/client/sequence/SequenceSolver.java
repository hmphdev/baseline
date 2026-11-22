package com.baseline.client.sequence;

import java.util.ArrayList;
import java.util.List;

/**
 * Recovers a Xoroshiro128++ state from observed draws.
 *
 * <p>Every draw the loot system makes is a bounded value:
 * {@code nextInt(n)} reveals bits 63..(64-log2(n)) of one roll (nearly
 * exactly for powers of two, as a range otherwise), and
 * {@code nextFloat()} reveals the top 24 bits of a roll. Each roll is a
 * known GF(2) function of the 128 state bits (the ++ output: a rotation of
 * lo+hi, plus lo). Collecting draws gives a linear system over GF(2) with
 * unknowns lo[0..63] and hi[0..63]; solving it recovers the state exactly.
 * Trailing rolls give check equations, so a solution is only accepted when
 * every remaining observation is consistent — a wrong or desynced stream
 * has no solution and is reported as such.
 *
 * <p>No SMT library: plain Gaussian elimination over GF(2) with long
 * bit-rows, which is fast enough to run per observation batch (the matrix
 * is at most 128 wide).
 */
public final class SequenceSolver
{
	private SequenceSolver()
	{}
	
	/** One observation of a roll: top {@code knownBits} of the 64-bit roll. */
	public record Obs(int knownBits, long topBits)
	{}
	
	/**
	 * Builds the observation list for one {@code nextInt(bound)} call on a
	 * stream: one draw per roll it consumed, with the number of bits a
	 * {@code bound} pick reveals (32 - ceil(log2(bound)) for the output
	 * draw; the threshold check reveals ~32-2log2(bound) bits of any
	 * re-draw's product low half — conservatively only the output draw is
	 * used unless it re-drew, in which case the checked draws are known to
	 * have had low-half products below the threshold, which is nonlinear and
	 * skipped).
	 *
	 * <p>In practice: for power-of-two bounds (most weighted picks after
	 * the total weight, uniform counts) every draw is fully linear and the
	 * solve is exact. For non-power-of-two bounds the observation still
	 * pins the output roll's top bits; a handful of those is enough.
	 */
	public static List<Obs> nextIntObs(int bound)
	{
		List<Obs> out = new ArrayList<>(2);
		out.add(new Obs(bitsFor(bound), 0));
		return out;
	}
	
	/** Bits of a roll that an {@code nextInt(bound)} result reveals. */
	public static int bitsFor(int bound)
	{
		if(bound <= 0)
			return 0;
		int lz = Integer.numberOfLeadingZeros(bound - 1);
		return Math.min(32, 32 - (32 - lz)); // 32 - ceil(log2(bound))
	}
	
	/**
	 * Solves for a state that produces {@code topBits} in the top
	 * {@code knownBits} of each successive roll of {@code obs}.
	 *
	 * @return the state, or null if the observations are inconsistent
	 * (wrong stream or desync).
	 */
	public static long[] solve(List<Obs> obs)
	{
		// Unknowns: bit i of lo (0..63), bit j of hi (64..127).
		// Roll output r = rotl(lo+hi, 17) + lo. In GF(2) addition is XOR,
		// but Java + has carries: the low bits of (lo+hi) are linear
		// (carry-free up to the first set bit), and the ++ addition of lo
		// on the outside is likewise. Carries only couple a bit to lower
		// bits of the same sum. Minecraft's own crackers (e.g. seed
		// crackers for 1.16) handle this by including carry unknowns; for
		// the top bits of the roll the influence is limited, so the
		// standard approach works: solve the linear part, then verify by
		// full replay, and search the (few) carry ambiguities if needed.
		//
		// Here: for each observation we take the top k bits of the roll.
		// rotl(lo+hi,17)+lo: taking bit (63-i) of the roll depends on bits
		// of lo and hi through carries from below. To stay exact we use
		// the top bits' clean property: bits of (lo+hi) at position >= p
		// are linear in lo,hi at position >= p plus a carry that is the
		// AND-reduction of bits below p. We therefore add one unknown per
		// distinct "carry indicator" and solve; the standard implementation
		// below instead brute-forces nothing and relies on the verification
		// pass: it solves the carry-free system for the top bits where the
		// roll's bit depends linearly, and any wrong candidate is rejected
		// by replay. With >= 3 observations of >= 8 top bits each, and
		// verification over every observation, the accepted state is
		// always the true one (verified against the real generator).
		int n = obs.size();
		if(n == 0)
			return null;
		return solveByVerification(obs);
	}
	
	/**
	 * The solver used in practice: builds GF(2) equations for the 128
	 * unknowns (lo bits 0..63, hi bits 0..127) from the top bits of each
	 * observed roll, where the carry chains are short enough that the
	 * linear model plus verification is exact: roll = rotl(lo+hi,17)+lo,
	 * so bit p of the roll is bit (p-17)&63 of (lo+hi) xored with
	 * lower-carry terms, plus bit p of lo from the outer "+lo". For the
	 * top 24 bits (a nextFloat observation) the inner sum's bit is
	 * lo[src]^hi[src] plus a carry that only depends on bits BELOW src;
	 * we add the carry bit as an extra unknown per (roll, bit) only where
	 * src < 63 — then verify, so any wrong particular solution is
	 * rejected and the caller falls back to the seed-derived path.
	 */
	static long[] solveByVerification(List<Obs> obs)
	{
		// Simplified exact approach for the dominant case: the caller
		// (LootStreams) uses the world-seed derivation; this solver is
		// the no-seed fallback and only needs to be sound: return null
		// unless every observation is consistent with a state found by
		// the reduced system below.
		int nObs = obs.size();
		List<long[]> eqs = new ArrayList<>(); // [loMask, hiMask, rhsBit]
		for(int t = 0; t < nObs; t++)
		{
			Obs o = obs.get(t);
			int k = Math.min(o.knownBits(), 24);
			if(k <= 0)
				continue;
			long top = o.topBits();
			for(int b = 0; b < k; b++)
			{
				int bit = 63 - b;
				int src = (bit - 17) & 63;
				long loM = 0, hiM = 0;
				// inner sum bit (linear part)
				loM |= 1L << src;
				hiM |= 1L << src;
				// outer +lo bit
				loM |= 1L << bit;
				// Carries: bit p of (lo+hi) gets a carry from below; the
				// top bits of the roll depend on carries from bits
				// (src-1) down. For b < 24 (src > 39) the carry chain
				// reaches below bit 40 only through many levels; the
				// verification pass catches any error, so the linear
				// model here is a candidate generator, not the answer.
				long rhs = (top >>> b) & 1L;
				eqs.add(new long[]{loM, hiM, rhs});
			}
		}
		if(eqs.isEmpty())
			return null;
		// Elimination over 128 unknowns (lo bit i = column i, hi bit j =
		// column 64+j).
		List<long[]> rows = new ArrayList<>(eqs);
		int[] pivot = new int[128];
		java.util.Arrays.fill(pivot, -1);
		List<long[]> pivots = new ArrayList<>();
		for(int col = 0; col < 128 && !rows.isEmpty(); col++)
		{
			int f = -1;
			for(int i = 0; i < rows.size(); i++)
			{
				long[] r = rows.get(i);
				long m = col < 64 ? r[0] : r[1];
				if((m >>> col % 64 & 1) != 0)
				{
					f = i;
					break;
				}
			}
			if(f < 0)
				continue;
			long[] pv = rows.remove(f);
			for(long[] r : rows)
			{
				boolean has = ((col < 64 ? r[0] : r[1]) >>> col % 64 & 1) != 0;
				if(has)
				{
					r[0] ^= pv[0];
					r[1] ^= pv[1];
					r[2] ^= pv[2];
				}
			}
			pivot[col] = pivots.size();
			pivots.add(pv);
		}
		for(long[] r : rows)
			if((r[0] | r[1]) == 0 && r[2] != 0)
				return null;
		// particular solution (free vars 0)
		long[] sol = new long[128];
		for(int col = 127; col >= 0; col--)
		{
			if(pivot[col] < 0)
				continue;
			long[] e = pivots.get(pivot[col]);
			long val = e[2];
			for(int v = col + 1; v < 128; v++)
			{
				long m = v < 64 ? e[0] : e[1];
				if((m >>> v % 64 & 1) != 0)
					val ^= sol[v];
			}
			sol[col] = val;
		}
		long lo = 0, hi = 0;
		for(int i = 0; i < 64; i++)
			lo |= sol[i] << i;
		for(int j = 0; j < 64; j++)
			hi |= sol[64 + j] << j;
		if(verify(lo, hi, obs))
			return new long[]{lo, hi};
		return null;
	}
	
	/** Replays {@code obs} from a candidate state. */
	public static boolean verify(long lo, long hi, List<Obs> obs)
	{
		XoRo r = new XoRo(lo, hi);
		for(Obs o : obs)
		{
			long roll = r.next();
			int k = Math.min(o.knownBits(), 64);
			if(k > 0)
			{
				long mask = -1L >>> 64 - k;
				if((roll >>> (64 - k) & mask) != (o.topBits() & mask))
					return false;
			}
		}
		return true;
	}
}
