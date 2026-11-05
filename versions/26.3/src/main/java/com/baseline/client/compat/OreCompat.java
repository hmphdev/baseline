package com.baseline.client.compat;

import java.util.List;
import java.util.function.Consumer;

import com.baseline.client.xray.OreSim;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.AbstractOreFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;

/** XRay seed mode: worldgen data, 26.3 (features carry their settings). */
public final class OreCompat
{
	private OreCompat()
	{}
	
	/** Vanilla's built-in worldgen registries (no server needed). */
	public static HolderLookup.Provider lookup()
	{
		return VanillaRegistries.createWorldLookup();
	}
	
	/** The vein settings of an ore feature, null for anything else. */
	public static OreSim.Vein vein(PlacedFeature placed)
	{
		Feature f = placed.feature().value();
		if(!(f instanceof AbstractOreFeature ore))
			return null;
		List<OreSim.Target> targets = ore.targetStates().stream()
			.map(t -> new OreSim.Target(
				(s, p, r) -> t.target().test(s, p, r), t.state()))
			.toList();
		return new OreSim.Vein(ore.size(), ore.discardChanceOnAirExposure(),
			ore instanceof ScatteredOreFeature, targets);
	}
	
	public static RandomState randomState(
		Holder<NoiseGeneratorSettings> settings, HolderLookup.Provider lookup,
		long seed)
	{
		return RandomState.create(lookup.lookupOrThrow(Registries.NOISE), seed,
			settings.value());
	}
	
	/**
	 * Vanilla's terrain pass into a chunk. In 26.3 the ore veins are
	 * material rules, applied with the surface; carvers run too.
	 */
	public static void terrain(ChunkGenerator generator, RandomState state,
		StructureManager structures, ChunkAccess chunk, long seed)
	{
		BiomeManager biomes = new BiomeManager(
			generator.getBiomeSource().createUncachedResolver(state),
			BiomeManager.obfuscateSeed(seed));
		generator.buildTerrain(chunk, Blender.empty(), state, structures,
			biomes, null, java.util.Set.of()).join();
	}

	/** Runs one placement modifier (eagerly, in vanilla's order). */
	public static void modify(PlacementModifier mod, PlacementContext ctx,
		RandomSource random, BlockPos pos, Consumer<BlockPos> out)
	{
		mod.modify(ctx, random, pos, out);
	}
}
