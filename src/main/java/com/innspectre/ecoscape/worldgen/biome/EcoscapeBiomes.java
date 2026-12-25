package com.innspectre.ecoscape.worldgen.biome;

import com.innspectre.ecoscape.Ecoscape;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/**
 * Ecoscape's own biomes. Their JSON is hand-written in {@code data/ecoscape/worldgen/biome/} (based on the vanilla
 * biome named in each one's notes, with the same feature order, which vanilla requires across biomes); the coast
 * places them ({@link CoastBiomeSource}).
 */
public final class EcoscapeBiomes {
	/** Rock foreshores and the shallows off them: stony shore's settings, with {@code ecoscape:rock_pools}. */
	public static final ResourceKey<Biome> ROCK_POOLS = ResourceKey.create(Registries.BIOME,
			Ecoscape.id("rock_pools"));

	private EcoscapeBiomes() {
	}
}
