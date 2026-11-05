package com.baseline.client.enchant;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.IdMap;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;

/**
 * Recovers an enchanting table's seed and with it the full result of every
 * button.
 *
 * The table rolls its three offers from the player's 32-bit enchantment
 * seed. The server sends the client the low 16 bits of it (a data slot,
 * which travels as a short; vanilla uses it for the decorative glyphs), plus
 * the three costs and the clue (one enchantment and level) of each offer.
 * That leaves 65,536 candidates for the high bits, times 16 bookshelf
 * counts. Each is replayed with vanilla's own cost and enchantment
 * selection code, exactly as EnchantmentMenu.slotsChanged does; usually a
 * single seed reproduces all of it.
 *
 * Paper shares one random generator between all entities, which stops
 * predicting the next seed (after an enchant), not this: the current seed
 * is still in the menu, and the offers still follow from it.
 */
public final class EnchantCrack
{
	private EnchantCrack()
	{}
	
	/** What the client sees of the table. */
	public record Offers(int seedLow16, ItemStack item, int[] costs,
		int[] clueIds, int[] clueLevels)
	{
		public boolean any()
		{
			return costs[0] > 0 || costs[1] > 0 || costs[2] > 0;
		}
	}
	
	/** A seed (and bookshelf count) that reproduces the offers. */
	public record Candidate(int seed, int bookshelves)
	{}
	
	/** Every seed and bookshelf count matching the offers. */
	public static List<Candidate> crack(Offers o, RegistryAccess registries)
	{
		return crack(o, registries, -1);
	}
	
	/**
	 * Every seed matching the offers; {@code knownShelves} 0-15 limits the
	 * search to that bookshelf count, -1 tries them all.
	 */
	public static List<Candidate> crack(Offers o, RegistryAccess registries,
		int knownShelves)
	{
		List<Candidate> out = new ArrayList<>();
		if(!o.any() || o.item().isEmpty())
			return out;
		Optional<HolderSet.Named<Enchantment>> table = registries
			.lookupOrThrow(Registries.ENCHANTMENT)
			.get(EnchantmentTags.IN_ENCHANTING_TABLE);
		if(table.isEmpty())
			return out;
		IdMap<Holder<Enchantment>> ids =
			registries.lookupOrThrow(Registries.ENCHANTMENT).asHolderIdMap();
		RandomSource random = RandomSource.create(0L);
		int low = o.seedLow16() & 0xFFFF;
		int from = knownShelves < 0 ? 0 : knownShelves;
		int to = knownShelves < 0 ? 15 : knownShelves;
		for(int shelves = from; shelves <= to; shelves++)
			for(int high = 0; high < 0x10000; high++)
			{
				int seed = high << 16 | low;
				if(costsMatch(random, seed, shelves, o)
					&& cluesMatch(random, seed, o, table.get(), ids))
					out.add(new Candidate(seed, shelves));
			}
		return out;
	}
	
	/**
	 * The candidate seeds that also explain these offers (a different item
	 * on the same seed narrows the set down). Each seed is re-matched over
	 * every bookshelf count, or only {@code knownShelves} if given.
	 */
	public static List<Candidate> filter(List<Candidate> candidates, Offers o,
		RegistryAccess registries, int knownShelves)
	{
		List<Candidate> out = new ArrayList<>();
		Optional<HolderSet.Named<Enchantment>> table = registries
			.lookupOrThrow(Registries.ENCHANTMENT)
			.get(EnchantmentTags.IN_ENCHANTING_TABLE);
		if(table.isEmpty() || !o.any())
			return out;
		IdMap<Holder<Enchantment>> ids =
			registries.lookupOrThrow(Registries.ENCHANTMENT).asHolderIdMap();
		RandomSource random = RandomSource.create(0L);
		java.util.Set<Integer> seen = new java.util.HashSet<>();
		for(Candidate c : candidates)
		{
			if(!seen.add(c.seed()) || (c.seed() & 0xFFFF) != o.seedLow16())
				continue;
			for(int shelves = 0; shelves <= 15; shelves++)
			{
				if(knownShelves >= 0 && shelves != knownShelves)
					continue;
				if(costsMatch(random, c.seed(), shelves, o)
					&& cluesMatch(random, c.seed(), o, table.get(), ids))
				{
					out.add(new Candidate(c.seed(), shelves));
					break;
				}
			}
		}
		return out;
	}
	
	/** EnchantmentMenu.slotsChanged, the cost part. */
	private static boolean costsMatch(RandomSource random, int seed,
		int shelves, Offers o)
	{
		random.setSeed(seed);
		for(int i = 0; i < 3; i++)
		{
			int cost =
				EnchantmentHelper.getEnchantmentCost(random, i, shelves, o.item());
			if(cost < i + 1)
				cost = 0;
			if(cost != o.costs()[i])
				return false;
		}
		return true;
	}
	
	/** EnchantmentMenu.slotsChanged, the clue part. */
	private static boolean cluesMatch(RandomSource random, int seed, Offers o,
		HolderSet.Named<Enchantment> table, IdMap<Holder<Enchantment>> ids)
	{
		for(int i = 0; i < 3; i++)
		{
			if(o.costs()[i] <= 0)
				continue;
			List<EnchantmentInstance> list =
				list(random, seed, i, o.costs()[i], o.item(), table);
			if(list.isEmpty())
			{
				if(o.clueIds()[i] != -1)
					return false;
				continue;
			}
			EnchantmentInstance clue = list.get(random.nextInt(list.size()));
			if(ids.getId(clue.enchantment()) != o.clueIds()[i]
				|| clue.level() != o.clueLevels()[i])
				return false;
		}
		return true;
	}
	
	/**
	 * EnchantmentMenu.getEnchantmentList: everything the button applies
	 * (the clue is just one of these).
	 */
	private static List<EnchantmentInstance> list(RandomSource random,
		int seed, int slot, int cost, ItemStack item,
		HolderSet.Named<Enchantment> table)
	{
		random.setSeed(seed + slot);
		List<EnchantmentInstance> list =
			EnchantmentHelper.selectEnchantment(random, item, cost, table.stream());
		if(item.is(Items.BOOK) && list.size() > 1)
			list.remove(random.nextInt(list.size()));
		return list;
	}
	
	/** The full result of each button for a known seed (empty if none). */
	public static List<List<EnchantmentInstance>> results(int seed,
		int[] costs, ItemStack item, RegistryAccess registries)
	{
		List<List<EnchantmentInstance>> out = new ArrayList<>();
		Optional<HolderSet.Named<Enchantment>> table = registries
			.lookupOrThrow(Registries.ENCHANTMENT)
			.get(EnchantmentTags.IN_ENCHANTING_TABLE);
		RandomSource random = RandomSource.create(0L);
		for(int i = 0; i < 3; i++)
			out.add(costs[i] <= 0 || table.isEmpty() ? List.of()
				: list(random, seed, i, costs[i], item, table.get()));
		return out;
	}
	
	/**
	 * Offers this seed gives the item with this many bookshelves (costs
	 * only), to re-find the shelf count when only the item changed.
	 */
	public static int[] costs(int seed, int shelves, ItemStack item)
	{
		RandomSource random = RandomSource.create(seed);
		int[] c = new int[3];
		for(int i = 0; i < 3; i++)
		{
			c[i] = EnchantmentHelper.getEnchantmentCost(random, i, shelves, item);
			if(c[i] < i + 1)
				c[i] = 0;
		}
		return c;
	}
}
