package com.innspectre.ecoscape.client;

import net.fabricmc.fabric.api.datagen.v1.DataGeneratorEntrypoint;
import net.fabricmc.fabric.api.datagen.v1.FabricDataGenerator;

import net.minecraft.core.RegistrySetBuilder;
import net.minecraft.core.registries.Registries;

import com.innspectre.ecoscape.worldgen.EcoscapeDensityFunctions;
import com.innspectre.ecoscape.worldgen.EcoscapeFeatures;
import com.innspectre.ecoscape.worldgen.EcoscapeNoiseSettings;
import com.innspectre.ecoscape.worldgen.EcoscapeNoises;
import com.innspectre.ecoscape.worldgen.EcoscapeRouterFunctions;

/**
 * Generates Ecoscape's worldgen JSON (noises, density functions, noise
 * settings) into src/main/generated. World presets are
 * hand-written (see EcoscapeWorldPresets).
 */
public class EcoscapeDataGenerator implements DataGeneratorEntrypoint {
	@Override
	public void onInitializeDataGenerator(FabricDataGenerator fabricDataGenerator) {
		// Custom density function types must exist in the datagen JVM too.
		EcoscapeDensityFunctions.register();
		FabricDataGenerator.Pack pack = fabricDataGenerator.createPack();
		pack.addProvider(EcoscapeWorldgenProvider::new);
	}

	@Override
	public void buildRegistry(RegistrySetBuilder registryBuilder) {
		registryBuilder.add(Registries.NOISE, EcoscapeNoises::bootstrap);
		registryBuilder.add(Registries.DENSITY_FUNCTION, EcoscapeRouterFunctions::bootstrap);
		registryBuilder.add(Registries.NOISE_SETTINGS, EcoscapeNoiseSettings::bootstrap);
		registryBuilder.add(Registries.FEATURE, EcoscapeFeatures::bootstrapFeatures);
		registryBuilder.add(Registries.PLACED_FEATURE, EcoscapeFeatures::bootstrapPlaced);
	}
}
