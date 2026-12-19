package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.RockDetailFeature;
import com.innspectre.ecoscape.worldgen.density.CoastCliffFunction;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.innspectre.ecoscape.worldgen.density.TerrainErosionFunction;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

/**
 * Ecoscape's density function types (and its feature type, which datagen needs as well). Every type here must obey the periodicity contract in PLAN.md.
 *
 * <p>Registered in both the game and the datagen JVM.
 */
public final class EcoscapeDensityFunctions {
	private static boolean registered;

	public static synchronized void register() {
		if (registered) {
			return;
		}
		registered = true;
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("continent_map"),
				ContinentMapFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("terrain_erosion"),
				TerrainErosionFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("coast_cliffs"),
				CoastCliffFunction.CODEC);
		RockDetailFeature.register();
	}

	private EcoscapeDensityFunctions() {
	}
}
