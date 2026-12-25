package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.RockDetailFeature;
import com.innspectre.ecoscape.worldgen.density.CoastCliffFunction;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.innspectre.ecoscape.worldgen.density.ReliefChoiceFunction;
import com.innspectre.ecoscape.worldgen.density.ReliefFunction;
import com.innspectre.ecoscape.worldgen.density.ReliefShapeFunction;
import com.innspectre.ecoscape.worldgen.density.RiverFunction;
import com.innspectre.ecoscape.worldgen.river.RiverWaterFeature;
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
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("relief"), ReliefFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("relief_shape"),
				ReliefShapeFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("rivers"), RiverFunction.CODEC);
		Registry.register(BuiltInRegistries.DENSITY_FUNCTION_TYPE, Ecoscape.id("relief_choice"),
				ReliefChoiceFunction.CODEC);
		RockDetailFeature.register();
		RiverWaterFeature.register();
		com.innspectre.ecoscape.worldgen.coast.RockPoolsFeature.register();
		com.innspectre.ecoscape.worldgen.biome.CoastBiomeSource.register();
	}

	private EcoscapeDensityFunctions() {
	}
}
