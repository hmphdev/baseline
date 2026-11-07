package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.baseline.client.event.Events;
import com.baseline.client.mixin.OptionInstanceAccessor;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Text;
import com.baseline.client.setting.Toggle;
import com.baseline.client.xray.OreKind;
import com.baseline.client.xray.OreSim;

import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Shows ores through walls.
 *
 * The chunk mesher is told every block outside the enabled ores is air
 * ({@link #override}), so the ores are real, cached geometry and the
 * per-frame cost does not grow with their number. Servers with anti-xray
 * (Paper) hide most ores, or mix in fake ones.
 *
 * World seed mode doesn't trust the server's blocks at all: with the
 * world's seed it re-runs vanilla's ore generation for each chunk
 * ({@link OreSim}) and draws those ores instead, as long as the block
 * there hasn't been dug out.
 *
 * Both modes work in the background on a time budget (at most a couple of
 * milliseconds per tick, nearest chunks first) and cache each chunk once.
 */
public final class XRay extends Module
{
	/** Work per tick, nanoseconds. */
	private static final long BUDGET = 2_000_000L;
	/** Normal mode rescans a chunk this often (blocks change). */
	private static final int RESCAN_TICKS = 100;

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
	/**
	 * Seed mode, read by the mesher threads: per chunk, block position to
	 * {@link OreKind} ordinal. Published as an immutable snapshot, rebuilt on
	 * the client thread when a result lands.
	 */
	private final Long2ObjectOpenHashMap<Long2ByteMap> oreIndexBuild =
		new Long2ObjectOpenHashMap<>();
	private volatile Long2ObjectOpenHashMap<Long2ByteMap> oreIndex =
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
	private ClientLevel cachedFor;
	private Long cachedSeed;
	private boolean cachedMode;
	private int tick;
	private long workNanos;
	private int workChunks;

	public XRay()
	{
		super("XRay", "Shows ores through walls (optionally from the seed).",
			Category.RENDER);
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
		ready = false;
		fullbright(false);
		repaint();
		clear();
	}

	/**
	 * What the chunk mesher should see at {@code pos}: null for the real
	 * block, otherwise the block to draw instead. Called from the mesher's
	 * worker threads, so it only reads settings and the published index.
	 */
	public static BlockState override(BlockState real, BlockPos pos)
	{
		XRay x = active;
		return x == null ? null : x.decide(real, pos);
	}

	private BlockState decide(BlockState real, BlockPos pos)
	{
		if(!seedMode.on())
		{
			OreKind k = OreKind.of(real);
			return k != null && show.get(k).on() ? null
				: Blocks.AIR.defaultBlockState();
		}
		if(!simReady())
			return null;
		Long2ByteMap m = oreIndex.get(chunkKey(pos.getX() >> 4,
			pos.getZ() >> 4));
		byte id = m == null ? -1 : m.getOrDefault(pos.asLong(), (byte)-1);
		if(id < 0)
			return Blocks.AIR.defaultBlockState();
		OreKind k = OreKind.values()[id];
		// the client still says the ore is there, so it wasn't dug out
		if(!show.get(k).on() || real.isAir()
			|| !real.getFluidState().isEmpty())
			return Blocks.AIR.defaultBlockState();
		if(OreKind.of(real) == k)
			return null;
		boolean nether = mc.level != null
			&& mc.level.dimension().equals(Level.NETHER);
		return k.displayState(pos.getY(), nether);
	}

	/** Seed mode can only draw what it was able to simulate. */
	private static volatile boolean ready;

	private boolean simReady()
	{
		return ready;
	}

	/** True while the module is on (the mesher hides fluids then). */
	public static boolean active()
	{
		return active != null;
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

	/** Changes with the mode, the enabled ores and seed readiness. */
	private int paintKey()
	{
		int key = seedMode.on() ? 1 : 0;
		for(OreKind k : OreKind.values())
			if(show.get(k).on())
				key |= 2 << k.ordinal();
		if(seedMode.on() && simReady())
			key |= 1 << 30;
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
		oreIndexBuild.clear();
		oreIndex = new Long2ObjectOpenHashMap<>();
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
			return String.valueOf(oreIndex.size());
		}
		return null;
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

	/** True if the mesher draws an ore at this block (for tests). */
	public boolean isShown(BlockPos pos)
	{
		BlockState real = mc.level == null
			? Blocks.AIR.defaultBlockState() : mc.level.getBlockState(pos);
		BlockState drawn = decide(real, pos);
		return OreKind.isOre(drawn != null ? drawn : real);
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
			ready = false;
			cachedFor = null;
			return;
		}
		boolean useSeed = seedMode.on();
		Long s = useSeed ? seedValue() : null;
		if(useSeed)
			OreSim.load();
		ready = useSeed && OreSim.ready() && s != null
			&& OreSim.supports(level.dimension());
		int paint = paintKey();
		if(paint != paintedFor)
		{
			paintedFor = paint;
			repaint();
		}
		if(level != cachedFor || useSeed != cachedMode
			|| useSeed && !java.util.Objects.equals(s, cachedSeed))
		{
			clear();
			OreSim.reset();
			cachedFor = level;
			cachedMode = useSeed;
			cachedSeed = s;
		}
		if(useSeed && !ready)
			return;

		int r = mc.options.renderDistance().get();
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
			{
				veins.put(key, (OreSim.ChunkOres)done[2]);
				reindex(key);
				dirtyChunk(level, keyX(key), keyZ(key));
			}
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
		long key = chunkKey(x, z);
		chunks.put(key, ores);
		reindex(key);
		dirtyChunk(level, x, z);
		return true;
	}

	/**
	 * Rebuilds the {@link #oreIndex} view of one chunk: the simulated ores
	 * plus the big veins. The snapshot is copied so mesher threads can read
	 * it without a lock while the client thread keeps changing the source
	 * maps.
	 */
	private void reindex(long key)
	{
		Long2ByteOpenHashMap m = new Long2ByteOpenHashMap();
		for(OreSim.ChunkOres c : new OreSim.ChunkOres[]{
			chunks.get(key), veins.get(key)})
			if(c != null)
				for(int i = 0; i < c.size(); i++)
					m.put(c.pos()[i], c.kind()[i]);
		oreIndexBuild.put(key, m);
		oreIndex = new Long2ObjectOpenHashMap<>(oreIndexBuild);
	}

	/** Repaints a chunk after its seed ores arrived. */
	private void dirtyChunk(ClientLevel level, int x, int z)
	{
		level.setSectionRangeDirty(x, level.getMinSectionY(), z,
			x, level.getMaxSectionY(), z);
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
		if(oreIndexBuild.keySet().removeIf(k -> Math.abs(keyX(k) - pcx) > keep
			|| Math.abs(keyZ(k) - pcz) > keep))
			oreIndex = new Long2ObjectOpenHashMap<>(oreIndexBuild);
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
