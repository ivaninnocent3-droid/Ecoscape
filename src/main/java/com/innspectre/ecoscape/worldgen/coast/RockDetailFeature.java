package com.innspectre.ecoscape.worldgen.coast;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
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

	private record Cached(RandomState state, ContinentField field) {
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
		ContinentField field = field(level, chunkGenerator);
		if (field == null) {
			return false;
		}
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int seaLevel = chunkGenerator.getSeaLevel();
		Heightmap.Types heightmap = Heightmap.Types.OCEAN_FLOOR_WG;
		return RockDetail.decorate(level, minX, minZ, minX + 15, minZ + 15, seaLevel, heightmap,
				RockDetail.worldSource(level, field.coast(), heightmap, seaLevel), random);
	}

	/** The world's continent field, or {@code null} if this isn't an Ecoscape world. */
	private static ContinentField field(WorldGenLevel level, ChunkGenerator chunkGenerator) {
		if (!(chunkGenerator instanceof NoiseBasedChunkGenerator generator)) {
			return null;
		}
		RandomState state = level.getLevel().getChunkSource().randomState();
		Cached current = cached;
		if (current == null || current.state() != state) {
			current = new Cached(state, ContinentMapFunction.fieldOf(
					state.getSampler(generator.generatorSettings().value().noiseRouter().continents())));
			cached = current;
		}
		return current.field();
	}
}
