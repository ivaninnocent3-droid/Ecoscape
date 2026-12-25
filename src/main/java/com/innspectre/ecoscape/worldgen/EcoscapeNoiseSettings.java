package com.innspectre.ecoscape.worldgen;

import java.util.List;
import java.util.Optional;

import com.innspectre.ecoscape.Ecoscape;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.data.worldgen.material.OverworldMaterialRules;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.OverworldBiomeBuilder;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseRouterData;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.OverworldFunctionSet;
import net.minecraft.world.level.levelgen.SpawnTargetPoint;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * {@code ecoscape:overworld} noise settings: vanilla's overworld settings (the same as vanilla's private
 * {@code NoiseGeneratorSettings.overworld}) with Ecoscape's router functions
 * ({@link EcoscapeRouterFunctions#OVERWORLD_FUNCTIONS}) and ridges ({@link EcoscapeRouterFunctions#RIDGES}).
 * Written by datagen.
 */
public final class EcoscapeNoiseSettings {
	public static final ResourceKey<NoiseGeneratorSettings> OVERWORLD =
			ResourceKey.create(Registries.NOISE_SETTINGS, Ecoscape.id("overworld"));

	private static final int SEA_LEVEL = 63;
	/** Vanilla's (package-private) {@code NoiseSettings.OVERWORLD_NOISE_SETTINGS}. */
	private static final NoiseSettings OVERWORLD_NOISE = NoiseSettings.create(-64, 384);

	public static void bootstrap(BootstrapContext<NoiseGeneratorSettings> context) {
		HolderGetter<DensityFunction> functions = context.lookup(Registries.DENSITY_FUNCTION);
		HolderGetter<NormalNoise> noises = context.lookup(Registries.NOISE);
		OverworldFunctionSet<ResourceKey<DensityFunction>> names = EcoscapeRouterFunctions.OVERWORLD_FUNCTIONS;

		Holder<DensityFunction> weirdness = functions.getOrThrow(EcoscapeRouterFunctions.RIDGES);
		List<SpawnTargetPoint> spawnTarget = new OverworldBiomeBuilder()
				.spawnTarget(names.map(functions::getOrThrow), weirdness);
		// Vanilla's NoiseRouterData.overworld, but with Ecoscape's ridges (biome weirdness matches the terrain).
		OverworldFunctionSet<DensityFunction> set = names.map(key -> NoiseRouterData.getFunction(functions, key));
		NoiseRouter router = new NoiseRouter(set.temperature(), set.vegetation(), set.continents(), set.erosion(),
				NoiseRouterData.getFunction(functions, EcoscapeRouterFunctions.BIOME_DEPTH),
				NoiseRouterData.getFunction(functions, EcoscapeRouterFunctions.RIDGES),
				set.chunkSurfaceLevel(), set.finalDensity());

		context.register(OVERWORLD, new NoiseGeneratorSettings(
				OVERWORLD_NOISE,
				Blocks.STONE.defaultBlockState(),
				Blocks.WATER.defaultBlockState(),
				router,
				context.lookup(Registries.MATERIAL_RULE).getOrThrow(OverworldMaterialRules.OVERWORLD),
				spawnTarget,
				SEA_LEVEL,
				false,
				Optional.of(NoiseRouterData.overworldAquifers(functions, noises, names)),
				false,
				new NoiseGeneratorSettings.DebugFunctions(List.of(
						new NoiseGeneratorSettings.DebugFunctionEntry("N", router.finalDensity()),
						new NoiseGeneratorSettings.DebugFunctionEntry("T", router.temperature()),
						new NoiseGeneratorSettings.DebugFunctionEntry("V", router.vegetation()),
						new NoiseGeneratorSettings.DebugFunctionEntry("C", router.continents()),
						new NoiseGeneratorSettings.DebugFunctionEntry("E", router.erosion()),
						new NoiseGeneratorSettings.DebugFunctionEntry("D", router.depth()),
						new NoiseGeneratorSettings.DebugFunctionEntry("W", router.ridges()),
						new NoiseGeneratorSettings.DebugFunctionEntry("PV",
								NoiseRouterData.peaksAndValleys(router.ridges())),
						new NoiseGeneratorSettings.DebugFunctionEntry("PS",
								NoiseRouterData.getFunction(functions, names.preliminarySurfaceLevel()))))));
	}

	private EcoscapeNoiseSettings() {
	}
}
