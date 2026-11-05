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
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;

/** XRay seed mode: worldgen data, configured-feature era (to 26.2). */
public final class OreCompat
{
	private OreCompat()
	{}
	
	/** Vanilla's built-in worldgen registries (no server needed). */
	public static HolderLookup.Provider lookup()
	{
		return VanillaRegistries.createLookup();
	}
	
	/** The vein settings of an ore feature, null for anything else. */
	public static OreSim.Vein vein(PlacedFeature placed)
	{
		ConfiguredFeature<?, ?> cf = placed.feature().value();
		if(!(cf.config() instanceof OreConfiguration oc))
			return null;
		boolean scattered = cf.feature() instanceof ScatteredOreFeature;
		if(!scattered && !(cf.feature() instanceof OreFeature))
			return null;
		List<OreSim.Target> targets = oc.targetStates.stream()
			.map(t -> new OreSim.Target((s, p, r) -> t.target.test(s, r),
				t.state))
			.toList();
		return new OreSim.Vein(oc.size, oc.discardChanceOnAirExposure,
			scattered, targets);
	}
	
	public static RandomState randomState(
		Holder<NoiseGeneratorSettings> settings, HolderLookup.Provider lookup,
		long seed)
	{
		return RandomState.create(settings.value(),
			lookup.lookupOrThrow(Registries.NOISE), seed);
	}
	
	/** Vanilla's noise pass (terrain, aquifers, ore veins) into a chunk. */
	public static void terrain(ChunkGenerator generator, RandomState state,
		StructureManager structures, ChunkAccess chunk, long seed)
	{
		generator.fillFromNoise(Blender.empty(), state, structures, chunk)
			.join();
	}

	/** Runs one placement modifier (eagerly, in vanilla's order). */
	public static void modify(PlacementModifier mod, PlacementContext ctx,
		RandomSource random, BlockPos pos, Consumer<BlockPos> out)
	{
		mod.getPositions(ctx, random, pos).forEach(out);
	}
}
