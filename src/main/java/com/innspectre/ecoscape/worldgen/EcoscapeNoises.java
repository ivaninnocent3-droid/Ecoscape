package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;

import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * Ecoscape's noise parameters, written by datagen to {@code data/ecoscape/worldgen/noise/}.
 *
 * <p>Any noise in the {@code ecoscape} namespace that a density function compiles through a vanilla
 * {@code minecraft:noise} child also acts as a period probe in finite worlds (see {@code PeriodCapture}).
 */
public final class EcoscapeNoises {
	/** Coastline detail for the continent map; also its period probe. */
	public static final ResourceKey<NormalNoise> CONTINENT_DETAIL = key("continent_detail");

	public static void bootstrap(BootstrapContext<NormalNoise> context) {
		// Mid-frequency octaves: bays and headlands of a few hundred blocks, not whole continents.
		context.register(CONTINENT_DETAIL, NormalNoise.createParity(-8, 1.0, 1.0, 0.5, 0.25));
	}

	private static ResourceKey<NormalNoise> key(String path) {
		return ResourceKey.create(Registries.NOISE, Ecoscape.id(path));
	}

	private EcoscapeNoises() {
	}
}
