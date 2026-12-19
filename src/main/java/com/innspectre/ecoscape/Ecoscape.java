package com.innspectre.ecoscape;

import com.innspectre.ecoscape.worldgen.coast.CliffStyles;
import com.innspectre.ecoscape.worldgen.coast.RockDetailFeature;
import com.innspectre.ecoscape.worldgen.relief.ReliefMap;
import com.innspectre.ecoscape.worldgen.river.RiverWaterFeature;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.innspectre.ecoscape.command.EcoscapeCommands;
import com.innspectre.ecoscape.worldgen.EcoscapeDensityFunctions;

/**
 * Ecoscape: terrain and world generation (continents, coasts, rivers,
 * climate). Ecohaven decorates whatever terrain this produces; neither
 * Ecohaven nor Ecology is required by Ecoscape. See PLAN.md.
 */
public class Ecoscape implements ModInitializer {
	public static final String MOD_ID = "ecoscape";

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/** Optional: needed only for the finite world type. */
	public static final String EXOTIC_WORLDS_ID = "exotic_worlds";

	@Override
	public void onInitialize() {
		EcoscapeDensityFunctions.register();
		// Relief maps take a while to build: keep them between sessions.
		ReliefMap.setCacheDirectory(FabricLoader.getInstance().getGameDir().resolve("ecoscape").resolve("relief"));
		CliffStyles.registerReloader();
		// Rock detail in every overworld biome; it does nothing outside Ecoscape worlds.
		BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.RAW_GENERATION,
				RockDetailFeature.PLACED_FEATURE_KEY);
		// River and lake water after it (finite relief worlds only).
		BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Decoration.RAW_GENERATION,
				RiverWaterFeature.PLACED_FEATURE_KEY);
		EcoscapeCommands.register();

		if (FabricLoader.getInstance().isModLoaded(EXOTIC_WORLDS_ID)) {
			// Separate class: it names Exotic Worlds classes, which must not load without the mod.
			com.innspectre.ecoscape.compat.exoticworlds.ExoticWorldsCompat.init();
		}

		LOGGER.info("Ecoscape initialised.");
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
