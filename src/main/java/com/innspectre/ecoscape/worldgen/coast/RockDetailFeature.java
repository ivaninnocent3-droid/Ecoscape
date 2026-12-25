package com.innspectre.ecoscape.worldgen.coast;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.ContinentalnessProfile;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * {@code ecoscape:rock_detail}: {@link RockDetail} over one chunk (cliff layers, slabs, stairs, overhang lips and
 * rubble on coasts; slabs and stairs on rocky steps everywhere else). Runs first (raw generation), before trees and
 * plants. Does nothing outside Ecoscape worlds (no continent map in the noise router).
 */
public final class RockDetailFeature implements Feature {
	public static final MapCodec<RockDetailFeature> CODEC = MapCodec.unit(new RockDetailFeature());
	public static final ResourceKey<Feature> FEATURE_KEY = ResourceKey.create(Registries.FEATURE,
			Ecoscape.id("rock_detail"));
	public static final ResourceKey<PlacedFeature> PLACED_FEATURE_KEY = ResourceKey.create(Registries.PLACED_FEATURE,
			Ecoscape.id("rock_detail"));

	private record Cached(RandomState state, ContinentField field, DensitySampler continents) {
	}

	private static volatile Cached cached;

	public static void register() {
		Registry.register(BuiltInRegistries.FEATURE_TYPE, Ecoscape.id("rock_detail"), CODEC);
	}

	@Override
	public MapCodec<RockDetailFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator chunkGenerator, RandomSource random, BlockPos origin) {
		Cached world = world(level, chunkGenerator);
		if (world == null || world.field() == null) {
			return false;
		}
		DensitySampler continents = world.continents();
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int seaLevel = chunkGenerator.getSeaLevel();
		Heightmap.Types heightmap = Heightmap.Types.OCEAN_FLOOR_WG;
		// With a relief map, the relief's coast plans the coast (the same plans the terrain used).
		ReliefCoast reliefCoast = ContinentMapFunction.reliefCoastOf(continents);
		RockDetail.ColumnSource source = reliefCoast != null
				? (x, z) -> reliefCoast.plan(x, z, seaLevel)
				: RockDetail.worldSource(world.field().coast(), (x, z) -> ContinentalnessProfile.landness(
						continents.sampleValue(SamplerContext.EMPTY_UNCACHED, x, 0, z)), seaLevel);
		return RockDetail.decorate(level, minX, minZ, minX + 15, minZ + 15, seaLevel, heightmap, source, random);
	}

	/** The relief's coast in an Ecoscape relief world, else {@code null}. */
	public static ReliefCoast reliefCoast(WorldGenLevel level, ChunkGenerator chunkGenerator) {
		Cached world = world(level, chunkGenerator);
		return world == null || world.field() == null ? null : ContinentMapFunction.reliefCoastOf(world.continents());
	}

	/** The world's continent field and map sampler ({@code null} field: not an Ecoscape world). */
	private static Cached world(WorldGenLevel level, ChunkGenerator chunkGenerator) {
		if (!(chunkGenerator instanceof NoiseBasedChunkGenerator generator)) {
			return null;
		}
		RandomState state = level.getLevel().getChunkSource().randomState();
		Cached current = cached;
		if (current == null || current.state() != state) {
			DensitySampler continents = state.getSampler(generator.generatorSettings().value().noiseRouter()
					.continents());
			current = new Cached(state, ContinentMapFunction.fieldOf(continents), continents);
			cached = current;
		}
		return current;
	}
}
