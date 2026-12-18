package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;

/**
 * Ecoscape's density function types. Every type here must obey the periodicity contract in PLAN.md.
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
	}

	private EcoscapeDensityFunctions() {
	}
}
