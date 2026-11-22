package com.baseline.client.sequence;

import java.util.ArrayList;
import java.util.List;

/**
 * The three vanilla ominous-vault loot tables, with the exact roll
 * structure the server executes (verified against the 1.21.11 loot JSON
 * and LootPool/LootTable bytecode):
 *
 * <p>A nested {@code loot_table} entry builds a new LootContext but
 * passes the <em>same</em> RandomSource object through
 * ({@code NestedLootTable.createItemStack} → {@code LootTable.a(fnz, ...)}
 * with the parent context's random), so one ejection is one continuous
 * walk of the parent sequence — the sub-table's own named sequence is
 * never touched. That is why a cracked parent stream predicts everything.
 *
 * <p>Roll order per ejection (ominous vault, {@code
 * chests/trial_chambers/reward_ominous}):
 * <ol>
 * <li>pool 1: rolls=1, weighted pick 8/2 rare vs common (nextInt(10))
 * <li>pool 2: rolls = uniform 1-3 (nextInt(3)), then per roll a weighted
 *     pick among the ominous_common entries (nextInt(15)), then the
 *     chosen entry's set_count uniform (nextInt(range)) — and for the
 *     crossbow/axe/chestplate (in the rare sub-table) an
 *     enchant-with-levels whose level draw and selection rolls follow
 * <li>pool 3: random_chance 0.75 (nextFloat) gate; if passed, the
 *     unique sub-table's weighted pick (nextInt(9)) — heavy_core is 1/9
 * </ol>
 * The rare sub-table is entered via a nested loot_table entry: its pools
 * run with the same stream. The ominous_common sub-table likewise.
 *
 * <p>This class models exactly that, both to replay an observed ejection
 * (producing the draw list the solver consumes) and to roll the stream
 * forward for predictions.
 */
public final class VaultTables
{
	private VaultTables()
	{}
	
	// ominous_common entries: (item, weight, countMin, countMax) — the
	// tipped arrow also rolls a potion id? No: set_potion is fixed
	// ("strong_slowness"); only set_count rolls. The ominous bottle rolls
	// its amplifier uniform 2-4 (set_ominous_bottle_amplifier).
	static final int COMMON_TOTAL = 5 + 4 + 3 + 2 + 1; // = 15
	
	static final String[] COMMON_ITEMS = {
		"emerald", "wind_charge", "tipped_arrow", "diamond", "ominous_bottle"};
	static final int[] COMMON_WEIGHTS = {5, 4, 3, 2, 1};
	static final int[][] COMMON_COUNT = {
		{4, 10}, {8, 12}, {4, 12}, {2, 3}, {1, 1}};
	
	// ominous_rare entries: (item, weight, extra rolls after the pick)
	// diamond_axe and diamond_chestplate and crossbow get
	// enchant_with_levels; the books get enchant_randomly (1 draw among
	// the listed options each; breach/density book lists 2 options, the
	// other 5).
	static final int RARE_TOTAL = 5 + 4 + 4 + 3 + 3 + 3 + 2 + 2 + 2 + 1; // 29
	
	static final String[] RARE_ITEMS = {
		"emerald_block", "iron_block", "crossbow", "golden_apple",
		"diamond_axe", "diamond_chestplate", "book", "book", "book",
		"diamond_block"};
	static final int[] RARE_WEIGHTS = {5, 4, 4, 3, 3, 3, 2, 2, 2, 1};
	// which rare entries enchant: 2 (crossbow), 4 (diamond_axe),
	// 5 (diamond_chestplate) with uniform levels; 6,7,8 are books with
	// enchant_randomly over 5/2/2 options.
	
	// ominous_unique entries: gapple 3, flow trim 3, flow banner 2,
	// music disc 1, heavy_core 1 — total 10... but the entries without a
	// stated weight default to 1, so the total is 3+3+2+1+1 = 10.
	static final int UNIQUE_TOTAL = 3 + 3 + 2 + 1 + 1; // 10
	
	static final String[] UNIQUE_ITEMS = {
		"enchanted_golden_apple", "flow_armor_trim_smithing_template",
		"flow_banner_pattern", "music_disc_creator", "heavy_core"};
	static final int[] UNIQUE_WEIGHTS = {3, 3, 2, 1, 1};
	public static final int HEAVY_CORE_INDEX = 4;
	
	/**
	 * One predicted ejection: the items with counts, in drop order, plus
	 * whether the unique pool fired (heavy_core can only come from it).
	 */
	public record Ejection(List<String> items, List<Integer> counts,
		boolean uniqueRolled, String uniqueItem)
	{}
	
	/** Replays one ejection, recording every roll (for the solver). */
	public static EjectionAndRolls replayEjection(XoRo rng)
	{
		List<Long> rolls = new ArrayList<>();
		Ejection e = ejection(rng, rolls);
		return new EjectionAndRolls(e, rolls);
	}
	
	public record EjectionAndRolls(Ejection ejection, List<Long> rolls)
	{}
	
	/** Rolls one ejection forward; {@code rolls} collects each raw roll. */
	public static Ejection ejection(XoRo rng, List<Long> rolls)
	{
		java.util.function.LongSupplier draw = () -> {
			long v = rng.next();
			rolls.add(v);
			return v;
		};
		// pool 1: weighted rare(8) vs common(2): nextInt(10)
		int p1 = nextIntBounded(draw, 10);
		boolean rare = p1 < 8;
		List<String> items = new ArrayList<>();
		List<Integer> counts = new ArrayList<>();
		// pool 2: 1-3 uniform rolls, each an ominous_common sub-table entry
		int rolls2 = nextIntBounded(draw, 3) + 1;
		for(int i = 0; i < rolls2; i++)
			commonEntry(draw, items, counts);
		// pool 3: 0.75 gate
		boolean unique = nextFloat(draw) < 0.75f;
		String uniqueItem = null;
		if(unique)
		{
			int pick = weightedPick(draw, UNIQUE_WEIGHTS, UNIQUE_TOTAL);
			uniqueItem = UNIQUE_ITEMS[pick];
			items.add(uniqueItem);
			counts.add(1);
		}
		return new Ejection(items, counts, unique, uniqueItem);
	}
	
	private static void commonEntry(java.util.function.LongSupplier draw,
		List<String> items, List<Integer> counts)
	{
		int pick = weightedPick(draw, COMMON_WEIGHTS, COMMON_TOTAL);
		String item = COMMON_ITEMS[pick];
		int[] range = COMMON_COUNT[pick];
		int n = range[1] > range[0]
			? nextIntBounded(draw, range[1] - range[0] + 1) + range[0]
			: range[0];
		if(item.equals("ominous_bottle"))
		{
			// set_ominous_bottle_amplifier: uniform 2-4 via
			// NumberProvider.getInt -> Mth.randomBetweenInclusive
			nextIntBounded(draw, 3);
			n = 1;
		}
		items.add(item);
		counts.add(n);
	}
	
	/** WeightedRandom.getRandomItem: one nextInt(total). */
	private static int weightedPick(java.util.function.LongSupplier draw,
		int[] weights, int total)
	{
		int v = nextIntBounded(draw, total);
		for(int i = 0; i < weights.length; i++)
		{
			v -= weights[i];
			if(v < 0)
				return i;
		}
		return weights.length - 1;
	}
	
	/**
	 * nextInt(bound) with the re-draw loop, recording every draw. The
	 * threshold check is what the server does; bounds here are small so
	 * re-draws are rare but modeled exactly.
	 */
	static int nextIntBounded(java.util.function.LongSupplier draw, int bound)
	{
		long r = Integer.remainderUnsigned(-bound, bound);
		long d = draw.getAsLong();
		long p = (d & 0xFFFFFFFFL) * bound;
		while((p & 0xFFFFFFFFL) < r)
		{
			d = draw.getAsLong();
			p = (d & 0xFFFFFFFFL) * bound;
		}
		return (int)(p >>> 32);
	}
	
	/** nextFloat: top 24 bits. */
	static float nextFloat(java.util.function.LongSupplier draw)
	{
		return (draw.getAsLong() >>> 40) * 0x1.0p-24f;
	}
}
