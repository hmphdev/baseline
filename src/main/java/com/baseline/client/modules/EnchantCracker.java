package com.baseline.client.modules;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.enchant.EnchantCrack;
import com.baseline.client.event.Events;
import com.baseline.client.gui.Theme;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentInstance;

/**
 * Shows exactly what every enchanting table button gives: all the
 * enchantments, not just the one clue. The table's seed is recovered from
 * what the server already sends ({@link EnchantCrack}); nothing extra is
 * sent and the table is used normally.
 *
 * The seed stays the same until you enchant something, so once it's known
 * any item you put in is shown at once; after an enchant it's cracked again
 * (a fraction of a second, off the main thread).
 */
public final class EnchantCracker extends Module
{
	private static final ExecutorService WORKER =
		Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "Baseline enchant cracker");
			t.setDaemon(true);
			return t;
		});

	/** What was last worked out, for the overlay and for tests. */
	public record State(String status, EnchantCrack.Offers offers,
		Integer seed, int shelves, int candidates,
		List<List<EnchantmentInstance>> results)
	{}

	private final AtomicReference<State> state =
		new AtomicReference<>(new State("Put an item in", null, null, 0, 0,
			List.of()));
	private String lastKey = "";
	private int stableTicks;
	private String crackedKey;
	/** The last seed found; valid until the low 16 bits change. */
	private volatile Integer knownSeed;

	public EnchantCracker()
	{
		super("EnchantCracker",
			"Shows every enchantment each enchanting table button gives.",
			Category.WORLD);
		Compat.screenOverlay(s -> s instanceof EnchantmentScreen,
			this::paint);
	}

	@Override
	protected void onEnable()
	{
		listen(Events.TickEnd.class, e -> tick());
	}

	public State state()
	{
		return state.get();
	}

	/** The last seed worked out, null if none (for tests). */
	public Integer knownSeed()
	{
		return knownSeed;
	}

	@Override
	public String suffix()
	{
		Integer s = knownSeed;
		return s == null ? null : String.format("%08X", s);
	}

	/** Seeds that fit everything seen since the last enchant. */
	private volatile List<EnchantCrack.Candidate> candidates;
	private net.minecraft.core.BlockPos tablePos;
	
	private void tick()
	{
		Screen screen = Compat.screen();
		if(!(screen instanceof EnchantmentScreen es) || mc.level == null)
		{
			lastKey = "";
			tablePos = null;
			return;
		}
		if(tablePos == null)
			tablePos = findTable();
		EnchantmentMenu menu = es.getMenu();
		EnchantCrack.Offers o = new EnchantCrack.Offers(
			menu.getEnchantmentSeed() & 0xFFFF, menu.getSlot(0).getItem().copy(),
			menu.costs.clone(), menu.enchantClue.clone(), menu.levelClue.clone());
		String key = key(o);
		// the offers arrive in several packets; wait until they settle
		if(!key.equals(lastKey))
		{
			lastKey = key;
			stableTicks = 0;
			return;
		}
		if(++stableTicks < 2 || key.equals(crackedKey))
			return;
		crackedKey = key;
		if(!o.any() || o.item().isEmpty())
		{
			state.set(new State("Put an item in", o, knownSeed, 0, 0, List.of()));
			return;
		}
		var registries = mc.level.registryAccess();
		int shelves = countShelves();
		if(shelves < 0)
		{
			// never guess the shelf count: a wrong one can still "fit"
			state.set(new State("Can't see the table", o, null, 0, 0,
				List.of()));
			return;
		}
		List<EnchantCrack.Candidate> before = candidates;
		state.set(new State("Cracking...", o, null, 0, 0, List.of()));
		WORKER.execute(() -> {
			List<EnchantCrack.Candidate> found = null;
			// same seed as before? then the new item narrows the old set
			if(before != null && !before.isEmpty()
				&& (before.get(0).seed() & 0xFFFF) == o.seedLow16())
				found = EnchantCrack.filter(before, o, registries, shelves);
			if(found == null || found.isEmpty())
				found = EnchantCrack.crack(o, registries, shelves);
			if(!key.equals(crackedKey))
				return; // the table changed meanwhile
			publish(o, found, registries);
		});
	}
	
	private void publish(EnchantCrack.Offers o,
		List<EnchantCrack.Candidate> found,
		net.minecraft.core.RegistryAccess registries)
	{
		candidates = found;
		if(found.isEmpty())
		{
			state.set(new State("No seed matches (modded server?)", o, null,
				0, 0, List.of()));
			return;
		}
		EnchantCrack.Candidate c = found.get(0);
		if(found.size() == 1)
			knownSeed = c.seed();
		// per button: shown if every fitting seed gives the same result
		List<List<EnchantmentInstance>> results = new java.util.ArrayList<>(
			EnchantCrack.results(c.seed(), o.costs(), o.item(), registries));
		boolean allKnown = true;
		for(EnchantCrack.Candidate other : found.subList(1,
			Math.min(found.size(), 256)))
		{
			List<List<EnchantmentInstance>> r = EnchantCrack
				.results(other.seed(), o.costs(), o.item(), registries);
			for(int i = 0; i < 3; i++)
				if(results.get(i) != null && !same(List.of(results.get(i)),
					List.of(r.get(i))))
				{
					results.set(i, null);
					allKnown = false;
				}
		}
		String status = found.size() == 1 ? "Cracked"
			: allKnown ? found.size() + " seeds fit, same result"
			: found.size() + " seeds fit: put in another item";
		state.set(new State(status, o, found.size() == 1 ? c.seed() : null,
			c.bookshelves(), found.size(), results));
	}
	
	/**
	 * The table this menu belongs to: the one under the crosshair, else the
	 * nearest within reach (menus only open in reach).
	 */
	private net.minecraft.core.BlockPos findTable()
	{
		if(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult bh
			&& isTable(bh.getBlockPos()))
			return bh.getBlockPos();
		net.minecraft.core.BlockPos eye = mc.player.blockPosition().above();
		net.minecraft.core.BlockPos best = null;
		double bestD = Double.MAX_VALUE;
		for(net.minecraft.core.BlockPos p : net.minecraft.core.BlockPos
			.betweenClosed(eye.offset(-6, -6, -6), eye.offset(6, 6, 6)))
			if(isTable(p))
			{
				double d = p.distToCenterSqr(mc.player.getEyePosition());
				if(d < bestD)
				{
					bestD = d;
					best = p.immutable();
				}
			}
		return best;
	}
	
	private boolean isTable(net.minecraft.core.BlockPos p)
	{
		return mc.level.getBlockState(p).getBlock()
			instanceof net.minecraft.world.level.block.EnchantingTableBlock;
	}
	
	/**
	 * Bookshelves around the table, with vanilla's own check (a power
	 * provider in the 5x2x5 ring, the block between it and the table a
	 * power transmitter). -1 if the table isn't known.
	 */
	private int countShelves()
	{
		if(tablePos == null || mc.level == null)
			return -1;
		int n = 0;
		for(net.minecraft.core.BlockPos off
			: net.minecraft.world.level.block.EnchantingTableBlock.BOOKSHELF_OFFSETS)
			if(net.minecraft.world.level.block.EnchantingTableBlock
				.isValidBookShelf(mc.level, tablePos, off))
				n++;
		return Math.min(n, 15);
	}
	
	private static boolean same(List<List<EnchantmentInstance>> a,
		List<List<EnchantmentInstance>> b)
	{
		if(a.size() != b.size())
			return false;
		for(int i = 0; i < a.size(); i++)
		{
			List<EnchantmentInstance> x = a.get(i), y = b.get(i);
			if(x.size() != y.size())
				return false;
			for(int j = 0; j < x.size(); j++)
				if(!x.get(j).enchantment().equals(y.get(j).enchantment())
					|| x.get(j).level() != y.get(j).level())
					return false;
		}
		return true;
	}

	private static String key(EnchantCrack.Offers o)
	{
		ItemStack item = o.item();
		return o.seedLow16() + "|" + item.getItem() + "|" + item.getCount() + "|"
			+ item.getComponents().hashCode() + "|" + Arrays.toString(o.costs())
			+ Arrays.toString(o.clueIds()) + Arrays.toString(o.clueLevels());
	}

	/** Names like "Sharpness III" for one button's result. */
	public static String describe(List<EnchantmentInstance> list)
	{
		if(list == null)
			return "?";
		StringBuilder sb = new StringBuilder();
		for(EnchantmentInstance e : list)
		{
			if(sb.length() > 0)
				sb.append(", ");
			sb.append(Enchantment.getFullname(e.enchantment(), e.level())
				.getString());
		}
		return sb.toString();
	}

	// ------------------------------------------------------------ overlay

	private void paint(Canvas c)
	{
		if(!isEnabled() || mc.getWindow() == null)
			return;
		State s = state.get();
		int sw = mc.getWindow().getGuiScaledWidth();
		int sh = mc.getWindow().getGuiScaledHeight();
		int lh = c.lineHeight() + 2;

		List<String[]> lines = new java.util.ArrayList<>();
		if(s.seed() != null)
		{
			lines.add(new String[]{String.format("Seed %08X", s.seed()),
				"head"});
			lines.add(new String[]{s.shelves() + " bookshelves", "dim"});
		}else
			lines.add(new String[]{s.status(), "head"});
		if(s.offers() != null)
			for(int i = 0; i < 3; i++)
			{
				if(i >= s.results().size() || s.offers().costs()[i] <= 0)
					continue;
				lines.add(new String[]{"Button " + (i + 1) + " - "
					+ s.offers().costs()[i] + " lvl", "slot"});
				List<EnchantmentInstance> r = s.results().get(i);
				if(r == null)
					lines.add(new String[]{" ? try another item", "ench"});
				else
					for(EnchantmentInstance e : r)
						lines.add(new String[]{" " + Enchantment
							.getFullname(e.enchantment(), e.level()).getString(),
							"ench"});
			}
		
		int w = 0;
		for(String[] l : lines)
			w = Math.max(w, c.textWidth(l[0]));
		w += 12;
		int h = lines.size() * lh + 8;
		// beside the 176x166 table window, on the side with more room,
		// shrunk to fit if needed (small screens, big GUI scale)
		int gx = (sw - 176) / 2, gy = (sh - 166) / 2;
		int room = Math.max(gx - 4, 0);
		float scale = Math.min(1F, Math.min(room / (float)w,
			(sh - 4) / (float)h));
		boolean left = room > 20;
		if(!left)
			scale = Math.min(1F, (sw - 4) / (float)w);
		scale = Math.max(scale, 0.5F);
		// the left side: toasts and effects sit on the right
		float px = left ? gx - 2 - w * scale : (sw - w * scale) / 2;
		float py = left ? Math.max(2, Math.min(gy, sh - 2 - h * scale)) : 2;
		c.push(px, py, scale);
		int x = 0, y = 0;
		c.roundRect(x, y, x + w, y + h, Theme.RADIUS, Theme.PANEL);
		c.outline(x, y, x + w, y + h, Theme.BORDER);
		int ty = y + 5;
		for(String[] l : lines)
		{
			int color = switch(l[1])
			{
				case "head" -> Theme.ACCENT_LIGHT;
				case "slot" -> Theme.TEXT;
				case "dim" -> Theme.TEXT_DIM;
				default -> Theme.TEXT_MID;
			};
			c.text(l[0], x + 6, ty, color, false);
			ty += lh;
		}
		c.pop();
	}
}
