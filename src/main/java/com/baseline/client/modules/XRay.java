package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.baseline.client.event.Events;
import com.baseline.client.mixin.OptionInstanceAccessor;
import com.baseline.client.render.EspModule;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Text;
import com.baseline.client.setting.Toggle;
import com.baseline.client.xray.OreKind;
import com.baseline.client.xray.OreSim;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Shows ores through walls.
 *
 * Normal mode redraws the world with only the ore blocks the server sent:
 * the chunk mesher is told every other block is air ({@link #override}), so
 * the ores are real, cached geometry with no per-frame cost that grows with
 * their number. Servers with anti-xray (Paper) hide most of them, or mix in
 * fake ones.
 *
 * World seed mode doesn't trust the server's blocks at all: with the
 * world's seed it re-runs vanilla's ore generation for each chunk
 * ({@link OreSim}) and shows where the real ores are, as long as the block
 * there hasn't been dug out.
 *
 * Both modes work in the background on a time budget (at most a couple of
 * milliseconds per tick, nearest chunks first), cache each chunk once, and
 * draw only the nearest boxes, so they stay smooth on phones.
 */
public final class XRay extends EspModule
{
	/** Work per tick, nanoseconds. */
	private static final long BUDGET = 2_000_000L;
	private static final int REFRESH_TICKS = 10;
	/** Normal mode rescans a chunk this often (blocks change). */
	private static final int RESCAN_TICKS = 100;

	public enum Style
	{
		BOX("Box"),
		BOX_TRACERS("Box + tracers");

		private final String label;

		Style(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private final Toggle seedMode = add(new Toggle("World seed",
		"Work out where ores are from the world seed (vanilla generation)"
			+ " instead of trusting the blocks the server sends. Sees through"
			+ " Paper's anti-xray. Needs the right seed, and only matches"
			+ " vanilla worlds.",
		false));
	private final Text seed = add(new Text("Seed",
		"The world's seed: a number, or the text it was made from. Empty uses"
			+ " your own singleplayer world's seed.",
		"", 40).placeholder("this world")).visibleWhen(seedMode::on);
	private final Map<OreKind, Toggle> show = new EnumMap<>(OreKind.class);
	{
		for(OreKind k : OreKind.values())
			show.put(k, add(new Toggle(k.toString(), "Show " + k + " ore.",
				switch(k)
				{
					case COAL, COPPER, QUARTZ -> false;
					default -> true;
				})));
	}
	private final Slider range = add(new Slider("Range",
		"Furthest ore to show, in blocks. Larger ranges do more work.", 48, 16,
		128, 16)).visibleWhen(seedMode::on);
	private final Slider limit = add(new Slider("Max shown",
		"Only the nearest this many ores are drawn.", 300, 50, 1000, 50))
		.visibleWhen(seedMode::on);
	private final Choice<Style> style = add(new Choice<>("Style",
		"Box: a frame drawn on screen. Tracers: a line from the middle of the"
			+ " screen to each one.",
		Style.BOX)).visibleWhen(seedMode::on);
	private final Toggle fill = add(new Toggle("Fill",
		"Tint the inside of each box.", true)).visibleWhen(seedMode::on);

	/** The enabled XRay, read by the mesher threads. */
	private static volatile XRay active;
	/** Gamma to put back on disable, null while fullbright is off. */
	private Double savedGamma;
	/** Mode and ore toggles at the last repaint, to repaint on a change. */
	private int paintedFor = -1;

	/** Per chunk: ores from the seed (seed mode) or from the scan. */
	private final Long2ObjectOpenHashMap<OreSim.ChunkOres> chunks =
		new Long2ObjectOpenHashMap<>();
	/** Normal mode: tick each chunk was last scanned. */
	private final Long2ObjectOpenHashMap<int[]> scannedAt =
		new Long2ObjectOpenHashMap<>();
	/** Seed mode, overworld: the big copper and iron veins per chunk. */
	private final Long2ObjectOpenHashMap<OreSim.ChunkOres> veins =
		new Long2ObjectOpenHashMap<>();
	private final java.util.Set<Long> veinsPending = new java.util.HashSet<>();
	private final java.util.concurrent.ConcurrentLinkedQueue<Object[]> veinsDone =
		new java.util.concurrent.ConcurrentLinkedQueue<>();
	/** Bumped on every reset so late background results are dropped. */
	private int generation;
	private static final int MAX_PENDING = 3;
	private static final java.util.concurrent.ExecutorService WORKER =
		java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "Baseline XRay veins");
			t.setDaemon(true);
			t.setPriority(Thread.MIN_PRIORITY);
			return t;
		});
	/** Nearest ores, boxed once per refresh and reused every frame. */
	private List<EspTarget> shown = List.of();
	private boolean shownFill;
	private boolean shownTracers;
	private ClientLevel cachedFor;
	private Long cachedSeed;
	private boolean cachedMode;
	private int tick;
	private long workNanos;
	private int workChunks;

	public XRay()
	{
		super("XRay", "Shows ores through walls (optionally from the seed).");
	}

	@Override
	protected void onEnable()
	{
		if(seedMode.on())
			OreSim.load();
		active = this;
		fullbright(true);
		paintedFor = -1;
		listen(Events.TickEnd.class, e -> update());
	}

	@Override
	protected void onDisable()
	{
		active = null;
		fullbright(false);
		repaint();
		clear();
	}

	/**
	 * What the chunk mesher should see at {@code pos}: null for the real
	 * block, otherwise the block to draw instead. Called from the mesher's
	 * worker threads, so it only reads settings. World seed mode keeps its
	 * box overlay and leaves the world alone.
	 */
	public static BlockState override(BlockState real, BlockPos pos)
	{
		XRay x = active;
		return x == null || x.seedMode.on() ? null : x.decide(real);
	}

	private BlockState decide(BlockState real)
	{
		OreKind k = OreKind.of(real);
		if(k != null && show.get(k).on())
			return null;
		return Blocks.AIR.defaultBlockState();
	}

	/** True while the module is on (the mesher hides fluids then). */
	public static boolean active()
	{
		XRay x = active;
		return x != null && !x.seedMode.on();
	}

	/** Puts the player's own gamma back (game is closing). */
	public static void restoreGamma()
	{
		XRay x = active;
		if(x != null)
			x.fullbright(false);
	}

	@SuppressWarnings("unchecked")
	private void fullbright(boolean on)
	{
		var gamma = mc.options.gamma();
		if(on)
		{
			if(savedGamma == null)
				savedGamma = gamma.get();
			((OptionInstanceAccessor<Double>)(Object)gamma)
				.baseline$setValue(10.0);
		}else if(savedGamma != null)
		{
			gamma.set(savedGamma);
			savedGamma = null;
		}
	}

	/** Rebuilds every loaded section so it is meshed with the new rules. */
	private void repaint()
	{
		ClientLevel level = mc.level;
		if(level == null || mc.player == null)
			return;
		int r = mc.options.renderDistance().get() + 2;
		int sx = mc.player.getBlockX() >> 4, sz = mc.player.getBlockZ() >> 4;
		level.setSectionRangeDirty(sx - r, level.getMinSectionY(), sz - r,
			sx + r, level.getMaxSectionY(), sz + r);
	}

	/** Changes with the mode and the enabled ores. */
	private int paintKey()
	{
		int key = seedMode.on() ? 1 : 0;
		for(OreKind k : OreKind.values())
			if(show.get(k).on())
				key |= 2 << k.ordinal();
		return key;
	}

	private void clear()
	{
		generation++;
		veins.clear();
		veinsPending.clear();
		veinsDone.clear();
		chunks.clear();
		scannedAt.clear();
		shown = List.of();
	}

	@Override
	public String suffix()
	{
		if(seedMode.on())
		{
			String err = OreSim.error();
			if(err != null)
				return "error";
			if(!OreSim.ready())
				return "loading";
			if(seedValue() == null)
				return "no seed";
			if(mc.level != null && !OreSim.supports(mc.level.dimension()))
				return "n/a here";
		}
		return seedMode.on() ? String.valueOf(shown.size()) : null;
	}

	/** Number of ore boxes currently drawn (for tests). */
	public int count()
	{
		return shown.size();
	}

	/** Chunks with results (for tests). */
	public int chunkCount()
	{
		return chunks.size();
	}

	/** Average work per processed chunk so far, microseconds (for tests). */
	public double microsPerChunk()
	{
		return workChunks == 0 ? 0 : workNanos / 1000.0 / workChunks;
	}

	/** True if an ore box is drawn at this block (for tests). */
	public boolean isShown(BlockPos pos)
	{
		AABB box = new AABB(pos);
		for(EspTarget s : shown)
			if(s.box().equals(box))
				return true;
		return false;
	}
	
	/** True once a chunk has results (for tests). */
	public boolean hasChunk(int cx, int cz)
	{
		return chunks.containsKey(chunkKey(cx, cz));
	}
	
	/** Ores of the given kind known in a chunk (for tests). */
	public List<BlockPos> oresIn(int cx, int cz, OreKind kind)
	{
		List<BlockPos> out = new ArrayList<>();
		for(OreSim.ChunkOres c : new OreSim.ChunkOres[]{
			chunks.get(chunkKey(cx, cz)), veins.get(chunkKey(cx, cz))})
			if(c != null)
				for(int i = 0; i < c.size(); i++)
					if(c.kind()[i] == kind.ordinal())
						out.add(BlockPos.of(c.pos()[i]));
		return out;
	}
	
	/** Chunks whose veins are worked out (for tests). */
	public int veinChunkCount()
	{
		return veins.size();
	}

	/**
	 * The seed to simulate with: the typed one (a number, or text hashed the
	 * way vanilla does), else the singleplayer world's own seed.
	 */
	public Long seedValue()
	{
		String s = seed.get().strip();
		if(s.isEmpty())
			return OreSim.singleplayerSeed();
		try
		{
			return Long.parseLong(s);
		}catch(NumberFormatException e)
		{
			return (long)s.hashCode();
		}
	}

	// --------------------------------------------------------------- work

	private void update()
	{
		tick++;
		ClientLevel level = mc.level;
		if(level == null || mc.player == null)
		{
			clear();
			cachedFor = null;
			return;
		}
		int paint = paintKey();
		if(paint != paintedFor)
		{
			paintedFor = paint;
			repaint();
		}
		boolean useSeed = seedMode.on();
		Long s = useSeed ? seedValue() : null;
		if(level != cachedFor || useSeed != cachedMode
			|| useSeed && !java.util.Objects.equals(s, cachedSeed))
		{
			clear();
			OreSim.reset();
			cachedFor = level;
			cachedMode = useSeed;
			cachedSeed = s;
		}
		if(useSeed)
		{
			OreSim.load();
			if(s == null || !OreSim.supports(level.dimension()))
			{
				shown = List.of();
				return;
			}
		}

		int r = (int)Math.ceil(range.value() / 16);
		int pcx = mc.player.getBlockX() >> 4, pcz = mc.player.getBlockZ() >> 4;
		forgetFar(pcx, pcz, r + 2);

		long start = System.nanoTime();
		// rings outwards, nearest chunks first, until the budget is used
		outer:
		for(int ring = 0; ring <= r; ring++)
			for(int dx = -ring; dx <= ring; dx++)
				for(int dz = -ring; dz <= ring; dz++)
				{
					if(Math.max(Math.abs(dx), Math.abs(dz)) != ring)
						continue;
					if(System.nanoTime() - start > BUDGET)
						break outer;
					int x = pcx + dx, z = pcz + dz;
					long key = chunkKey(x, z);
					if(useSeed ? chunks.containsKey(key) : !rescanDue(key))
						continue;
					long t0 = System.nanoTime();
					boolean done = useSeed ? simulate(level, s, x, z)
						: scan(level, x, z);
					if(done)
					{
						workNanos += System.nanoTime() - t0;
						workChunks++;
					}
				}

		if(useSeed && OreSim.hasVeins(level.dimension()))
			updateVeins(level, s, pcx, pcz, r);
		
		// normal mode draws the world itself, so there are no boxes to build
		if(useSeed && tick % REFRESH_TICKS == 0)
			refresh(level, pcx, pcz, r, useSeed);
	}

	/**
	 * Veins come from vanilla's terrain pass, tens of milliseconds a chunk,
	 * so a background thread does them, nearest first, a few at a time.
	 */
	private void updateVeins(ClientLevel level, long s, int pcx, int pcz,
		int r)
	{
		for(Object[] done; (done = veinsDone.poll()) != null;)
		{
			long key = (Long)done[1];
			veinsPending.remove(key);
			if((Integer)done[0] == generation && done[2] != null)
				veins.put(key, (OreSim.ChunkOres)done[2]);
		}
		if(veinsPending.size() >= MAX_PENDING)
			return;
		var registries = level.registryAccess();
		int gen = generation;
		for(int ring = 0; ring <= r; ring++)
			for(int dx = -ring; dx <= ring; dx++)
				for(int dz = -ring; dz <= ring; dz++)
				{
					if(Math.max(Math.abs(dx), Math.abs(dz)) != ring)
						continue;
					int x = pcx + dx, z = pcz + dz;
					long key = chunkKey(x, z);
					if(veins.containsKey(key) || veinsPending.contains(key)
						|| OreSim.loaded(level, x, z) == null)
						continue;
					veinsPending.add(key);
					WORKER.execute(() -> {
						OreSim.ChunkOres res = null;
						try
						{
							res = OreSim.veins(s, x, z, registries);
						}catch(RuntimeException e)
						{
							org.slf4j.LoggerFactory.getLogger("Baseline")
								.warn("XRay veins failed for chunk " + x + ","
									+ z, e);
						}
						veinsDone.add(new Object[]{gen, key, res});
					});
					if(veinsPending.size() >= MAX_PENDING)
						return;
				}
	}
	
	private boolean rescanDue(long key)
	{
		int[] at = scannedAt.get(key);
		return at == null || tick - at[0] >= RESCAN_TICKS;
	}

	/** Seed mode: decorate once, after the chunk and its neighbours load. */
	private boolean simulate(ClientLevel level, long s, int x, int z)
	{
		for(int dx = -1; dx <= 1; dx++)
			for(int dz = -1; dz <= 1; dz++)
				if(OreSim.loaded(level, x + dx, z + dz) == null)
					return false;
		OreSim.ChunkOres ores = OreSim.simulate(level, s, x, z);
		if(ores == null)
			return false;
		chunks.put(chunkKey(x, z), ores);
		return true;
	}

	/** Normal mode: the ore blocks the client has, sections skipped fast. */
	private boolean scan(ClientLevel level, int x, int z)
	{
		LevelChunk c = OreSim.loaded(level, x, z);
		long key = chunkKey(x, z);
		scannedAt.put(key, new int[]{tick});
		if(c == null)
		{
			chunks.remove(key);
			return false;
		}
		it.unimi.dsi.fastutil.longs.LongArrayList pos =
			new it.unimi.dsi.fastutil.longs.LongArrayList();
		it.unimi.dsi.fastutil.bytes.ByteArrayList kind =
			new it.unimi.dsi.fastutil.bytes.ByteArrayList();
		LevelChunkSection[] sections = c.getSections();
		for(int i = 0; i < sections.length; i++)
		{
			LevelChunkSection sec = sections[i];
			if(sec.hasOnlyAir() || !sec.maybeHas(OreKind::isOre))
				continue;
			int baseY = c.getSectionYFromSectionIndex(i) << 4;
			for(int by = 0; by < 16; by++)
				for(int bz = 0; bz < 16; bz++)
					for(int bx = 0; bx < 16; bx++)
					{
						OreKind k = OreKind.of(sec.getBlockState(bx, by, bz));
						if(k == null)
							continue;
						pos.add(BlockPos.asLong((x << 4) + bx, baseY + by,
							(z << 4) + bz));
						kind.add((byte)k.ordinal());
					}
		}
		chunks.put(key, new OreSim.ChunkOres(pos.toLongArray(),
			kind.toByteArray()));
		return true;
	}

	private void forgetFar(int pcx, int pcz, int keep)
	{
		chunks.keySet().removeIf(k -> Math.abs(keyX(k) - pcx) > keep
			|| Math.abs(keyZ(k) - pcz) > keep);
		veins.keySet().removeIf(k -> Math.abs(keyX(k) - pcx) > keep
			|| Math.abs(keyZ(k) - pcz) > keep);
		scannedAt.keySet().removeIf(k -> Math.abs(keyX(k) - pcx) > keep
			|| Math.abs(keyZ(k) - pcz) > keep);
	}

	/**
	 * The nearest enabled ores in range. Seed mode leaves out blocks the
	 * client shows as dug out (air or liquid).
	 */
	private void refresh(ClientLevel level, int pcx, int pcz, int r,
		boolean useSeed)
	{
		boolean[] on = new boolean[OreKind.values().length];
		boolean any = false;
		for(OreKind k : OreKind.values())
			any |= on[k.ordinal()] = show.get(k).on();
		if(!any)
		{
			shown = List.of();
			return;
		}
		boolean filled = fill.on();
		boolean tracers = style.is(Style.BOX_TRACERS);
		double px = mc.player.getX(), py = mc.player.getEyeY(),
			pz = mc.player.getZ();
		double max = range.value() * range.value();
		List<long[]> found = new ArrayList<>();
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for(int x = pcx - r; x <= pcx + r; x++)
			for(int z = pcz - r; z <= pcz + r; z++)
			{
				for(OreSim.ChunkOres c : new OreSim.ChunkOres[]{
					chunks.get(chunkKey(x, z)), veins.get(chunkKey(x, z))})
				for(int i = 0; c != null && i < c.size(); i++)
				{
					if(!on[c.kind()[i]])
						continue;
					long p = c.pos()[i];
					double dx = BlockPos.getX(p) + 0.5 - px;
					double dy = BlockPos.getY(p) + 0.5 - py;
					double dz = BlockPos.getZ(p) + 0.5 - pz;
					double d2 = dx * dx + dy * dy + dz * dz;
					if(d2 > max)
						continue;
					if(useSeed)
					{
						BlockState st = level.getBlockState(m.set(p));
						if(st.isAir() || !st.getFluidState().isEmpty())
							continue;
					}
					found.add(new long[]{p, Double.doubleToRawLongBits(d2),
						c.kind()[i]});
				}
			}
		found.sort((a, b) -> Double.compare(Double.longBitsToDouble(a[1]),
			Double.longBitsToDouble(b[1])));
		int n = Math.min(found.size(), limit.intValue());
		List<EspTarget> out = new ArrayList<>(n);
		OreKind[] kinds = OreKind.values();
		for(int i = 0; i < n; i++)
		{
			long[] f = found.get(i);
			out.add(new EspTarget(new AABB(BlockPos.of(f[0])),
				kinds[(int)f[2]].color, null, -1, true, filled, tracers,
				Double.longBitsToDouble(f[1])));
		}
		shown = out;
		shownFill = filled;
		shownTracers = tracers;
	}

	@Override
	public void collect(float partialTick, List<EspTarget> out)
	{
		if(!seedMode.on())
			return;
		boolean filled = fill.on();
		boolean tracers = style.is(Style.BOX_TRACERS);
		if(filled != shownFill || tracers != shownTracers)
		{
			// a setting changed between refreshes: rebox the cached ores
			List<EspTarget> rebuilt = new ArrayList<>(shown.size());
			for(EspTarget t : shown)
				rebuilt.add(new EspTarget(t.box(), t.color(), null, -1, true,
					filled, tracers, t.distSq()));
			shown = rebuilt;
			shownFill = filled;
			shownTracers = tracers;
		}
		if(mc.player == null)
		{
			out.addAll(shown);
			return;
		}
		// Cheap frustum cull. The wide margin covers a third-person camera
		// and a box straddling the view plane; only clearly behind is dropped.
		Vec3 eye = mc.player.getEyePosition(partialTick);
		Vec3 look = mc.player.getViewVector(partialTick);
		for(EspTarget t : shown)
		{
			AABB b = t.box();
			double dx = (b.minX + b.maxX) * 0.5 - eye.x;
			double dy = (b.minY + b.maxY) * 0.5 - eye.y;
			double dz = (b.minZ + b.maxZ) * 0.5 - eye.z;
			if(dx * look.x + dy * look.y + dz * look.z > -4.0)
				out.add(t);
		}
	}

	private static long chunkKey(int x, int z)
	{
		return (long)x & 0xFFFFFFFFL | ((long)z & 0xFFFFFFFFL) << 32;
	}

	private static int keyX(long k)
	{
		return (int)k;
	}

	private static int keyZ(long k)
	{
		return (int)(k >>> 32);
	}
}
