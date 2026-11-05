package com.baseline.client.xray;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import com.baseline.client.compat.OreCompat;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.BiomeFilter;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;

/**
 * Re-runs vanilla's ore decoration for a chunk from the world seed, so ores
 * show up even when the server hides them (Paper anti-xray).
 *
 * The ore list, vein sizes, counts, height ranges and biome rules come from
 * vanilla's own worldgen data (built once, off the main thread), and the
 * placement modifiers are vanilla's own code. Per chunk this follows
 * vanilla's decoration order exactly: the same decoration and feature
 * seeds, the same feature indices, the same random calls. The vein shapes
 * are re-implemented here because vanilla's would write into the world.
 *
 * Generation-time blocks are read from the client's copy of the terrain;
 * ore blocks the client sees (real or fake) read as the stone they replaced.
 */
public final class OreSim
{
	private OreSim()
	{}

	/** A replace rule (stone, deepslate, netherrack...). */
	public interface Rule
	{
		boolean test(BlockState state, BlockPos pos, RandomSource random);
	}

	public record Target(Rule rule, BlockState state)
	{}

	/** An ore feature's own settings. */
	public record Vein(int size, float discard, boolean scattered,
		List<Target> targets)
	{}

	/** Ores found in one chunk's decoration: block positions and kinds. */
	public record ChunkOres(long[] pos, byte[] kind)
	{
		public int size()
		{
			return pos.length;
		}
	}

	private record Ore(PlacedFeature feature, int step, int index, Vein vein)
	{}

	/** Seed-independent data for one dimension. */
	private static final class Dim
	{
		final ChunkGenerator generator;
		final List<Ore> ores;
		final Map<ResourceKey<Biome>, BitSet> biomeOres;
		final boolean nether;
		PlacementContext[] contexts;
		ClientLevel contextsFor;

		final Holder<NoiseGeneratorSettings> settings;
		
		Dim(ChunkGenerator generator, List<Ore> ores,
			Map<ResourceKey<Biome>, BitSet> biomeOres, boolean nether,
			Holder<NoiseGeneratorSettings> settings)
		{
			this.settings = settings;
			this.generator = generator;
			this.ores = ores;
			this.biomeOres = biomeOres;
			this.nether = nether;
		}
	}

	private static volatile CompletableFuture<Map<ResourceKey<Level>, Dim>> data;

	/** Starts building the worldgen data in the background (once). */
	public static void load()
	{
		if(data == null)
			synchronized(OreSim.class)
			{
				if(data == null)
					data = CompletableFuture.supplyAsync(OreSim::build);
			}
	}

	public static boolean ready()
	{
		return data != null && data.isDone() && !data.isCompletedExceptionally();
	}

	/** Why loading failed, null while fine. */
	public static String error()
	{
		if(data == null || !data.isCompletedExceptionally())
			return null;
		try
		{
			data.join();
			return null;
		}catch(RuntimeException e)
		{
			Throwable t = e.getCause() != null ? e.getCause() : e;
			return t.toString();
		}
	}

	/** True if seed simulation covers this dimension. */
	public static boolean supports(ResourceKey<Level> dim)
	{
		return ready() && data.join().containsKey(dim);
	}

	/** Number of ore features simulated in a dimension (for tests). */
	public static int oreFeatures(ResourceKey<Level> dim)
	{
		Dim d = ready() ? data.join().get(dim) : null;
		return d == null ? 0 : d.ores.size();
	}

	private static HolderLookup.Provider lookup;
	
	private static Map<ResourceKey<Level>, Dim> build()
	{
		lookup = OreCompat.lookup();
		var params =
			lookup.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST);
		var noise = lookup.lookupOrThrow(Registries.NOISE_SETTINGS);
		Map<ResourceKey<Level>, Dim> out = new HashMap<>();
		out.put(Level.OVERWORLD,
			dim(params.getOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD),
				noise.getOrThrow(NoiseGeneratorSettings.OVERWORLD), false));
		out.put(Level.NETHER,
			dim(params.getOrThrow(MultiNoiseBiomeSourceParameterLists.NETHER),
				noise.getOrThrow(NoiseGeneratorSettings.NETHER), true));
		return out;
	}

	private static Dim dim(Holder<MultiNoiseBiomeSourceParameterList> preset,
		Holder<NoiseGeneratorSettings> settings, boolean nether)
	{
		BiomeSource source = MultiNoiseBiomeSource.createFromPreset(preset);
		ChunkGenerator generator = new NoiseBasedChunkGenerator(source, settings);
		// the same call (and biome order) vanilla's ChunkGenerator uses, so
		// every feature gets the index the server seeds it with
		List<Holder<Biome>> biomes = List.copyOf(source.possibleBiomes());
		List<FeatureSorter.StepFeatureData> steps =
			FeatureSorter.buildFeaturesPerStep(biomes,
				b -> b.value().getGenerationSettings().features(), true);

		List<Ore> ores = new ArrayList<>();
		for(int step = 0; step < steps.size(); step++)
		{
			FeatureSorter.StepFeatureData sd = steps.get(step);
			for(PlacedFeature f : sd.features())
			{
				Vein v = OreCompat.vein(f);
				if(v != null && kindOf(v) != null)
					ores.add(new Ore(f, step, sd.indexMapping().applyAsInt(f), v));
			}
		}
		ores.sort(Comparator.comparingInt(Ore::step)
			.thenComparingInt(Ore::index));

		Map<ResourceKey<Biome>, BitSet> biomeOres = new HashMap<>();
		for(Holder<Biome> b : biomes)
		{
			BitSet set = new BitSet();
			var gen = b.value().getGenerationSettings();
			for(int i = 0; i < ores.size(); i++)
				if(gen.hasFeature(ores.get(i).feature()))
					set.set(i);
			b.unwrapKey().ifPresent(k -> biomeOres.put(k, set));
		}
		return new Dim(generator, List.copyOf(ores), biomeOres, nether,
			settings);
	}

	private static OreKind kindOf(Vein v)
	{
		for(Target t : v.targets())
		{
			OreKind k = OreKind.of(t.state());
			if(k != null)
				return k;
		}
		return null;
	}

	// ---------------------------------------------------------- per chunk

	/**
	 * The ores vanilla places when decorating chunk (cx, cz), or null if the
	 * data isn't loaded or the dimension isn't supported. Main thread only
	 * (reads the client's chunks).
	 */
	public static ChunkOres simulate(ClientLevel level, long seed, int cx,
		int cz)
	{
		if(!ready())
			return null;
		Dim d = data.join().get(level.dimension());
		if(d == null)
			return null;
		if(d.contextsFor != level)
		{
			d.contexts = contexts(d, level, seed);
			d.contextsFor = level;
		}
		return new Sim(level, d, seed, cx, cz).run();
	}

	/** Forgets per-level state (call when the seed changes). */
	public static void reset()
	{
		if(ready())
			for(Dim d : data.join().values())
				d.contextsFor = null;
	}

	/**
	 * Placement contexts for the vanilla modifiers. They only need the
	 * level's height range; any other world access is refused (no ore
	 * modifier needs it), so a placement can never touch the client world.
	 */
	private static PlacementContext[] contexts(Dim d, ClientLevel level,
		long seed)
	{
		WorldGenLevel view = heightView(level, seed);
		PlacementContext[] out = new PlacementContext[d.ores.size()];
		for(int i = 0; i < out.length; i++)
			out[i] = new PlacementContext(view, d.generator,
				Optional.of(d.ores.get(i).feature()));
		return out;
	}

	/**
	 * A read-only stand-in WorldGenLevel. Methods the client level has are
	 * answered by it (height range, block reads); getSeed returns the seed;
	 * anything else (writes, server access) throws.
	 */
	private static WorldGenLevel heightView(ClientLevel level, long seed)
	{
		return (WorldGenLevel)Proxy.newProxyInstance(
			WorldGenLevel.class.getClassLoader(),
			new Class<?>[]{WorldGenLevel.class}, (proxy, m, args) -> {
				if(m.getDeclaringClass() == Object.class)
					return switch(m.getName())
					{
						case "equals" -> proxy == args[0];
						case "hashCode" -> System.identityHashCode(proxy);
						default -> "OreSim level view";
					};
				if(m.getDeclaringClass().isInstance(level))
					try
					{
						return m.invoke(level, args);
					}catch(InvocationTargetException e)
					{
						throw e.getCause();
					}
				if(m.getReturnType() == long.class && m.getParameterCount() == 0)
					return seed;
				throw new UnsupportedOperationException(m.toString());
			});
	}

	private static final class Sim
	{
		private static final BlockState AIR = Blocks.AIR.defaultBlockState();
		private static final BlockState STONE = Blocks.STONE.defaultBlockState();
		private static final BlockState DEEPSLATE =
			Blocks.DEEPSLATE.defaultBlockState();
		private static final BlockState NETHERRACK =
			Blocks.NETHERRACK.defaultBlockState();

		/** Non-ore blocks in Paper's default anti-xray list. */
		private static final java.util.Set<net.minecraft.world.level.block.Block> PAPER_FAKES =
			java.util.Set.of(Blocks.CHEST, Blocks.ENDER_CHEST, Blocks.OBSIDIAN,
				Blocks.CLAY, Blocks.MOSSY_COBBLESTONE);
		
		private final ClientLevel level;
		private final Dim d;
		private final long seed;
		private final int cx, cz, minY, maxY;
		private final WorldgenRandom random =
			new WorldgenRandom(new XoroshiroRandomSource(0L));
		private final LevelChunk[] near = new LevelChunk[25];
		private final boolean[] looked = new boolean[25];
		/** Blocks this decoration pass already placed. */
		private final Long2ObjectOpenHashMap<BlockState> placed =
			new Long2ObjectOpenHashMap<>();
		private final Long2IntOpenHashMap floors = new Long2IntOpenHashMap();
		private final LongArrayList outPos = new LongArrayList();
		private final ByteArrayList outKind = new ByteArrayList();
		private final BlockPos.MutableBlockPos probe =
			new BlockPos.MutableBlockPos();
		private final List<List<BlockPos>> scratch = new ArrayList<>();
		private int ore;

		Sim(ClientLevel level, Dim d, long seed, int cx, int cz)
		{
			this.level = level;
			this.d = d;
			this.seed = seed;
			this.cx = cx;
			this.cz = cz;
			this.minY = level.getMinY();
			this.maxY = level.getMinY() + level.getHeight();
			floors.defaultReturnValue(Integer.MIN_VALUE);
		}

		ChunkOres run()
		{
			// ChunkGenerator.applyBiomeDecoration: one decoration seed per
			// chunk, then each feature reseeded by its index and step
			long decoration =
				random.setDecorationSeed(seed, cx << 4, cz << 4);
			BitSet present = new BitSet();
			for(int dx = -1; dx <= 1; dx++)
				for(int dz = -1; dz <= 1; dz++)
				{
					LevelChunk c = chunk(cx + dx, cz + dz);
					if(c == null)
						continue;
					for(LevelChunkSection s : c.getSections())
						s.getBiomes().getAll(b -> b.unwrapKey()
							.map(d.biomeOres::get).ifPresent(present::or));
				}
			BlockPos origin = new BlockPos(cx << 4, minY, cz << 4);
			for(ore = present.nextSetBit(0); ore >= 0;
				ore = present.nextSetBit(ore + 1))
			{
				Ore o = d.ores.get(ore);
				random.setFeatureSeed(decoration, o.index(), o.step());
				try
				{
					place(o, 0, origin);
				}catch(UnsupportedOperationException e)
				{
					// a modifier wanted more of the world than we have;
					// leave this feature out rather than guess
				}
			}
			return new ChunkOres(outPos.toLongArray(), outKind.toByteArray());
		}

		/** Vanilla's placement: each modifier's output feeds the next. */
		private void place(Ore o, int step, BlockPos pos)
		{
			List<PlacementModifier> mods = o.feature().placement();
			if(step == mods.size())
			{
				if(o.vein().scattered())
					scattered(o.vein(), pos);
				else
					vein(o.vein(), pos);
				return;
			}
			PlacementModifier mod = mods.get(step);
			if(mod instanceof BiomeFilter)
			{
				if(inBiome(pos))
					place(o, step + 1, pos);
				return;
			}
			while(scratch.size() <= step)
				scratch.add(new ArrayList<>());
			List<BlockPos> next = scratch.get(step);
			next.clear();
			OreCompat.modify(mod, d.contexts[ore], random, pos, next::add);
			// copy: deeper steps reuse their own lists, not this one
			BlockPos[] list = next.toArray(new BlockPos[0]);
			for(BlockPos p : list)
				place(o, step + 1, p);
		}

		private boolean inBiome(BlockPos pos)
		{
			BitSet set = level.getBiome(pos).unwrapKey()
				.map(d.biomeOres::get).orElse(null);
			return set != null && set.get(ore);
		}

		// ------------------------------------------------------- features

		/** OreFeature.place. */
		private void vein(Vein v, BlockPos o)
		{
			RandomSource r = random;
			float angle = r.nextFloat() * (float)Math.PI;
			float spread = v.size() / 8.0F;
			int radius = Mth.ceil((v.size() / 16.0F * 2.0F + 1.0F) / 2.0F);
			double x0 = o.getX() + Math.sin(angle) * spread;
			double x1 = o.getX() - Math.sin(angle) * spread;
			double z0 = o.getZ() + Math.cos(angle) * spread;
			double z1 = o.getZ() - Math.cos(angle) * spread;
			double y0 = o.getY() + r.nextInt(3) - 2;
			double y1 = o.getY() + r.nextInt(3) - 2;
			int xs = o.getX() - Mth.ceil(spread) - radius;
			int ys = o.getY() - 2 - radius;
			int zs = o.getZ() - Mth.ceil(spread) - radius;
			int sizeXZ = 2 * (Mth.ceil(spread) + radius);
			int sizeY = 2 * (2 + radius);
			for(int x = xs; x <= xs + sizeXZ; x++)
				for(int z = zs; z <= zs + sizeXZ; z++)
					if(ys <= oceanFloor(x, z))
					{
						fill(v, x0, x1, z0, z1, y0, y1, xs, ys, zs, sizeXZ,
							sizeY);
						return;
					}
		}

		/** OreFeature.doPlace: overlapping spheres along a line. */
		private void fill(Vein v, double x0, double x1, double z0, double z1,
			double y0, double y1, int xs, int ys, int zs, int sizeXZ, int sizeY)
		{
			RandomSource r = random;
			int size = v.size();
			BitSet tested = new BitSet(sizeXZ * sizeY * sizeXZ);
			double[] ds = new double[size * 4];
			for(int i = 0; i < size; i++)
			{
				float t = (float)i / size;
				double x = Mth.lerp(t, x0, x1);
				double y = Mth.lerp(t, y0, y1);
				double z = Mth.lerp(t, z0, z1);
				double s = r.nextDouble() * size / 16.0;
				double rad = ((Mth.sin((float)Math.PI * t) + 1.0F) * s + 1.0)
					/ 2.0;
				ds[i * 4] = x;
				ds[i * 4 + 1] = y;
				ds[i * 4 + 2] = z;
				ds[i * 4 + 3] = rad;
			}
			// drop spheres swallowed by a bigger neighbour
			for(int a = 0; a < size - 1; a++)
			{
				if(ds[a * 4 + 3] <= 0.0)
					continue;
				for(int b = a + 1; b < size; b++)
				{
					if(ds[b * 4 + 3] <= 0.0)
						continue;
					double dx = ds[a * 4] - ds[b * 4];
					double dy = ds[a * 4 + 1] - ds[b * 4 + 1];
					double dz = ds[a * 4 + 2] - ds[b * 4 + 2];
					double dr = ds[a * 4 + 3] - ds[b * 4 + 3];
					if(dr * dr > dx * dx + dy * dy + dz * dz)
						if(dr > 0.0)
							ds[b * 4 + 3] = -1.0;
						else
							ds[a * 4 + 3] = -1.0;
				}
			}
			for(int i = 0; i < size; i++)
			{
				double rad = ds[i * 4 + 3];
				if(rad < 0.0)
					continue;
				double cxd = ds[i * 4], cyd = ds[i * 4 + 1], czd = ds[i * 4 + 2];
				int bx0 = Math.max(Mth.floor(cxd - rad), xs);
				int by0 = Math.max(Mth.floor(cyd - rad), ys);
				int bz0 = Math.max(Mth.floor(czd - rad), zs);
				int bx1 = Math.max(Mth.floor(cxd + rad), bx0);
				int by1 = Math.max(Mth.floor(cyd + rad), by0);
				int bz1 = Math.max(Mth.floor(czd + rad), bz0);
				for(int x = bx0; x <= bx1; x++)
				{
					double fx = (x + 0.5 - cxd) / rad;
					if(fx * fx >= 1.0)
						continue;
					for(int y = by0; y <= by1; y++)
					{
						double fy = (y + 0.5 - cyd) / rad;
						if(fx * fx + fy * fy >= 1.0)
							continue;
						for(int z = bz0; z <= bz1; z++)
						{
							double fz = (z + 0.5 - czd) / rad;
							if(fx * fx + fy * fy + fz * fz >= 1.0
								|| y < minY || y >= maxY)
								continue;
							int bit = x - xs + (y - ys) * sizeXZ
								+ (z - zs) * sizeXZ * sizeY;
							if(tested.get(bit))
								continue;
							tested.set(bit);
							if(!canWrite(x, z))
								continue;
							probe.set(x, y, z);
							BlockState here = state(x, y, z);
							for(Target t : v.targets())
								if(canPlace(v, here, t, probe))
								{
									set(x, y, z, t.state());
									break;
								}
						}
					}
				}
			}
		}

		/** ScatteredOreFeature.place (ancient debris). */
		private void scattered(Vein v, BlockPos o)
		{
			RandomSource r = random;
			int tries = r.nextInt(v.size() + 1);
			for(int i = 0; i < tries; i++)
			{
				int spread = Math.min(i, 7);
				int dx = Math.round((r.nextFloat() - r.nextFloat()) * spread);
				int dy = Math.round((r.nextFloat() - r.nextFloat()) * spread);
				int dz = Math.round((r.nextFloat() - r.nextFloat()) * spread);
				probe.set(o.getX() + dx, o.getY() + dy, o.getZ() + dz);
				BlockState here = state(probe.getX(), probe.getY(), probe.getZ());
				for(Target t : v.targets())
					if(canPlace(v, here, t, probe))
					{
						// WorldGenRegion.setBlock refuses outside the region
						if(canWrite(probe.getX(), probe.getZ()))
							set(probe.getX(), probe.getY(), probe.getZ(),
								t.state());
						break;
					}
			}
		}

		/** AbstractOreFeature.canPlaceOre (same random calls). */
		private boolean canPlace(Vein v, BlockState here, Target t,
			BlockPos.MutableBlockPos pos)
		{
			if(!t.rule().test(here, pos, random))
				return false;
			float discard = v.discard();
			boolean skipAirCheck = discard <= 0.0F ? true
				: discard >= 1.0F ? false : random.nextFloat() >= discard;
			return skipAirCheck || !nextToAir(pos);
		}

		private boolean nextToAir(BlockPos pos)
		{
			for(Direction dir : Direction.values())
			{
				int x = pos.getX() + dir.getStepX();
				int y = pos.getY() + dir.getStepY();
				int z = pos.getZ() + dir.getStepZ();
				if(state(x, y, z).isAir())
					return true;
			}
			return false;
		}

		/** WorldGenRegion.ensureCanWrite during decoration: 3x3 chunks. */
		private boolean canWrite(int x, int z)
		{
			return Math.abs((x >> 4) - cx) <= 1 && Math.abs((z >> 4) - cz) <= 1;
		}

		private void set(int x, int y, int z, BlockState state)
		{
			long key = BlockPos.asLong(x, y, z);
			placed.put(key, state);
			OreKind k = OreKind.of(state);
			if(k != null)
			{
				outPos.add(key);
				outKind.add((byte)k.ordinal());
			}
		}

		// ---------------------------------------------------------- reads

		/**
		 * The block at decoration time, as best the client knows: what this
		 * pass placed, else the client's block, with ores (real or fake)
		 * read as the stone they replaced.
		 */
		private BlockState state(int x, int y, int z)
		{
			if(y < minY || y >= maxY)
				return AIR;
			BlockState mine = placed.get(BlockPos.asLong(x, y, z));
			if(mine != null)
				return mine;
			LevelChunk c = chunk(x >> 4, z >> 4);
			if(c == null)
				return d.nether ? NETHERRACK : y < 0 ? DEEPSLATE : STONE;
			LevelChunkSection s = c.getSection(c.getSectionIndex(y));
			if(s.hasOnlyAir())
				return AIR;
			BlockState st = s.getBlockState(x & 15, y & 15, z & 15);
			if(OreKind.isOre(st))
				return d.nether ? NETHERRACK
					: OreKind.deepslate(st) ? DEEPSLATE : STONE;
			// cave decoration that comes after the ores and replaces stone
			// (lush caves, dripstone caves, the deep dark): it was stone
			// when the ores went in
			if(laterStone(st, x, y, z))
				return y < 0 ? DEEPSLATE : STONE;
			// Paper's fake-ore mode also scatters these through hidden stone;
			// it only fakes blocks closed in by opaque blocks on all sides
			if(PAPER_FAKES.contains(st.getBlock()) && !exposed(x, y, z))
				return d.nether ? NETHERRACK : y < 0 ? DEEPSLATE : STONE;
			return st;
		}
		
		private boolean laterStone(BlockState st, int x, int y, int z)
		{
			if(d.nether)
				return false;
			var b = st.getBlock();
			if(b == Blocks.MOSS_BLOCK || b == Blocks.DRIPSTONE_BLOCK
				|| b == Blocks.SCULK)
				return true;
			// clay pools in lush caves (river clay replaces dirt instead)
			return b == Blocks.CLAY && level.getBiome(probe2.set(x, y, z))
				.is(net.minecraft.world.level.biome.Biomes.LUSH_CAVES);
		}
		
		private final BlockPos.MutableBlockPos probe2 =
			new BlockPos.MutableBlockPos();
		
		/** Next to air, water or anything else see-through. */
		private boolean exposed(int x, int y, int z)
		{
			for(Direction dir : Direction.values())
			{
				int nx = x + dir.getStepX(), ny = y + dir.getStepY(),
					nz = z + dir.getStepZ();
				if(ny < minY || ny >= maxY)
					continue;
				LevelChunk c = chunk(nx >> 4, nz >> 4);
				if(c == null)
					continue;
				LevelChunkSection s = c.getSection(c.getSectionIndex(ny));
				if(s.hasOnlyAir()
					|| !s.getBlockState(nx & 15, ny & 15, nz & 15).canOcclude())
					return true;
			}
			return false;
		}

		/**
		 * OCEAN_FLOOR_WG height: one above the highest motion-blocking block
		 * (water doesn't count). Unloaded columns pass.
		 */
		private int oceanFloor(int x, int z)
		{
			long key = BlockPos.asLong(x, 0, z);
			int cached = floors.get(key);
			if(cached != Integer.MIN_VALUE)
				return cached;
			LevelChunk c = chunk(x >> 4, z >> 4);
			int floor = Integer.MAX_VALUE;
			if(c != null)
			{
				var opaque = Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
				int top = c.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15,
					z & 15);
				floor = minY;
				for(int y = Math.min(top, maxY - 1); y >= minY; y--)
				{
					LevelChunkSection s = c.getSection(c.getSectionIndex(y));
					if(s.hasOnlyAir())
					{
						y = (y & ~15);
						continue;
					}
					BlockState st = s.getBlockState(x & 15, y & 15, z & 15);
					if(opaque.test(st) && !laterSurface(st))
					{
						floor = y + 1;
						break;
					}
				}
			}
			floors.put(key, floor);
			return floor;
		}

		/**
		 * Blocks decoration adds after the ores (trees, huge mushrooms,
		 * pumpkins, frozen water, snow). They weren't there when the ore
		 * height check ran, so they don't count as ground.
		 */
		private static boolean laterSurface(BlockState st)
		{
			if(st.is(BlockTags.LOGS) || st.is(BlockTags.LEAVES))
				return true;
			var b = st.getBlock();
			return b == Blocks.ICE || b == Blocks.SNOW
				|| b == Blocks.BROWN_MUSHROOM_BLOCK
				|| b == Blocks.RED_MUSHROOM_BLOCK || b == Blocks.MUSHROOM_STEM
				|| b == Blocks.PUMPKIN || b == Blocks.MELON
				|| b == Blocks.CACTUS || b == Blocks.BAMBOO
				|| b == Blocks.BEE_NEST || b == Blocks.SUGAR_CANE
				|| b == Blocks.COCOA;
		}
		
		private LevelChunk chunk(int x, int z)
		{
			int dx = x - cx + 2, dz = z - cz + 2;
			if(dx < 0 || dx > 4 || dz < 0 || dz > 4)
				return loaded(level, x, z);
			int i = dx * 5 + dz;
			if(!looked[i])
			{
				looked[i] = true;
				near[i] = loaded(level, x, z);
			}
			return near[i];
		}
	}

	// ---------------------------------------------------------- ore veins
	
	/** Lowest and highest Y of the big copper and iron veins (vanilla). */
	private static final int VEIN_MIN_Y = -64, VEIN_HEIGHT = 128;
	/** A RandomState and the seed it was made for, published together. */
	private record Seeded(long seed, RandomState state)
	{}
	
	/**
	 * Only the vein worker thread (XRay's single background thread) uses
	 * this; the main thread's ore simulation never touches a RandomState.
	 * Each job reads the pair once, so a seed change mid-job can't mix two
	 * seeds. (RandomState is built for concurrent use anyway: vanilla
	 * shares one across all its worldgen threads, its caches are
	 * concurrent maps.)
	 */
	private static volatile Seeded seeded;
	
	/**
	 * The big copper and iron veins of chunk (cx, cz): vanilla's own terrain
	 * pass (noise, aquifers, veins) run on a scratch chunk, nothing else.
	 * Veins are part of the terrain itself, decided per block from the seed,
	 * so this is exact apart from blocks dug out later. Slow (tens of ms):
	 * call it from one background thread only; never touches the client
	 * world.
	 */
	public static ChunkOres veins(long seed, int cx, int cz,
		RegistryAccess registries)
	{
		if(!ready())
			return null;
		Dim d = data.join().get(Level.OVERWORLD);
		Seeded cur = seeded;
		if(cur == null || cur.seed() != seed)
			seeded = cur = new Seeded(seed,
				OreCompat.randomState(d.settings, lookup, seed));
		RandomState rs = cur.state();
		ProtoChunk chunk = new ProtoChunk(new ChunkPos(cx, cz),
			UpgradeData.EMPTY, LevelHeightAccessor.create(VEIN_MIN_Y,
				VEIN_HEIGHT),
			PalettedContainerFactory.create(registries), null);
		StructureManager structures = new StructureManager(
			noStructures(chunk), new WorldOptions(seed, false, false), null);
		OreCompat.terrain(d.generator, rs, structures, chunk, seed);
		
		LongArrayList pos = new LongArrayList();
		ByteArrayList kind = new ByteArrayList();
		LevelChunkSection[] sections = chunk.getSections();
		for(int i = 0; i < sections.length; i++)
		{
			LevelChunkSection sec = sections[i];
			if(sec.hasOnlyAir() || !sec.maybeHas(OreKind::isOre))
				continue;
			int baseY = chunk.getSectionYFromSectionIndex(i) << 4;
			for(int y = 0; y < 16; y++)
				for(int z = 0; z < 16; z++)
					for(int x = 0; x < 16; x++)
					{
						OreKind k = OreKind.of(sec.getBlockState(x, y, z));
						if(k == null)
							continue;
						pos.add(BlockPos.asLong((cx << 4) + x, baseY + y,
							(cz << 4) + z));
						kind.add((byte)k.ordinal());
					}
		}
		return new ChunkOres(pos.toLongArray(), kind.toByteArray());
	}
	
	/** Veins exist in the overworld only. */
	public static boolean hasVeins(ResourceKey<Level> dim)
	{
		return ready() && dim == Level.OVERWORLD;
	}
	
	/**
	 * Structure lookups for the terrain pass: every chunk is the scratch
	 * chunk, which has no structures (so no terrain bending around them).
	 */
	private static LevelAccessor noStructures(ChunkAccess chunk)
	{
		return (LevelAccessor)Proxy.newProxyInstance(
			LevelAccessor.class.getClassLoader(),
			new Class<?>[]{LevelAccessor.class}, (proxy, m, args) -> {
				if(m.getDeclaringClass() == Object.class)
					return switch(m.getName())
					{
						case "equals" -> proxy == args[0];
						case "hashCode" -> System.identityHashCode(proxy);
						default -> "OreSim structure view";
					};
				if(ChunkAccess.class.isAssignableFrom(m.getReturnType()))
					return chunk;
				throw new UnsupportedOperationException(m.toString());
			});
	}
	
	/** The client's chunk at (x, z), null if not loaded. */
	public static LevelChunk loaded(ClientLevel level, int x, int z)
	{
		return (LevelChunk)level.getChunkSource().getChunk(x, z,
			ChunkStatus.FULL, false);
	}

	/** The world seed of the singleplayer world, if this is one. */
	public static Long singleplayerSeed()
	{
		var server = Minecraft.getInstance().getSingleplayerServer();
		if(server == null)
			return null;
		return server.overworld().getSeed();
	}
}
