package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.worldgen.coast.RockDetailFeature;
import com.innspectre.ecoscape.worldgen.coast.RockPoolsFeature;
import com.innspectre.ecoscape.worldgen.river.RiverWaterFeature;

import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.data.worldgen.placement.PlacementUtils;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * Ecoscape's features and placed features, written by datagen. The rock detail runs once per chunk at the chunk's
 * corner (no placement modifiers) and covers the whole chunk itself; so do the river water and the rock pools (listed
 * in the rock pools biome's JSON, not added by a biome modification).
 */
public final class EcoscapeFeatures {
	public static void bootstrapFeatures(BootstrapContext<Feature> context) {
		context.register(RockDetailFeature.FEATURE_KEY, new RockDetailFeature());
		context.register(RiverWaterFeature.FEATURE_KEY, new RiverWaterFeature());
		context.register(RockPoolsFeature.FEATURE_KEY, new RockPoolsFeature());
	}

	public static void bootstrapPlaced(BootstrapContext<PlacedFeature> context) {
		PlacementUtils.register(context, RockDetailFeature.PLACED_FEATURE_KEY,
				context.lookup(Registries.FEATURE).getOrThrow(RockDetailFeature.FEATURE_KEY));
		PlacementUtils.register(context, RiverWaterFeature.PLACED_FEATURE_KEY,
				context.lookup(Registries.FEATURE).getOrThrow(RiverWaterFeature.FEATURE_KEY));
		PlacementUtils.register(context, RockPoolsFeature.PLACED_FEATURE_KEY,
				context.lookup(Registries.FEATURE).getOrThrow(RockPoolsFeature.FEATURE_KEY));
	}

	private EcoscapeFeatures() {
	}
}
