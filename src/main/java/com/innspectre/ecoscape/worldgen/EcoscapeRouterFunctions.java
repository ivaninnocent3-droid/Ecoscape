package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;

import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.NoiseRouterData;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.OverworldFunctionSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * Named density functions ({@code data/ecoscape/worldgen/density_function/}) that Ecoscape's overworld noise router
 * is built from. Written by datagen.
 *
 * <p>{@link #CONTINENTS} is the continent map. The terrain stack on top of it (offset, factor, jaggedness, depth,
 * sloped cheese, surface level, final density) is vanilla's, built by vanilla's own
 * {@link NoiseRouterData#registerTerrainNoises} under {@code ecoscape:overworld/*} names, exactly as vanilla builds its
 * large-biomes and amplified variants. Temperature, vegetation and erosion are still vanilla's (until milestones 2–3).
 */
public final class EcoscapeRouterFunctions {
	public static final ResourceKey<DensityFunction> CONTINENTS = key("overworld/continents");

	/** The function names Ecoscape's overworld uses: vanilla climate (for now), Ecoscape continents and terrain. */
	public static final OverworldFunctionSet<ResourceKey<DensityFunction>> OVERWORLD_FUNCTIONS = new OverworldFunctionSet<>(
			NoiseRouterData.OVERWORLD_FUNCTIONS.temperature(),
			NoiseRouterData.OVERWORLD_FUNCTIONS.vegetation(),
			CONTINENTS,
			NoiseRouterData.OVERWORLD_FUNCTIONS.erosion(),
			key("overworld/offset"),
			key("overworld/factor"),
			key("overworld/jaggedness"),
			key("overworld/depth"),
			key("overworld/sloped_cheese"),
			key("overworld/preliminary_surface_level"),
			key("overworld/chunk_surface_level"),
			key("overworld/final_density"));

	/** Vanilla's jagged peaks noise, as vanilla's bootstrap defines it. */
	private static final double JAGGED_XZ_SCALE = 1500.0;

	public static void bootstrap(BootstrapContext<DensityFunction> context) {
		HolderGetter<NormalNoise> noises = context.lookup(Registries.NOISE);
		HolderGetter<DensityFunction> functions = context.lookup(Registries.DENSITY_FUNCTION);

		DensityFunction detail = DensityFunctions.noise(noises.getOrThrow(EcoscapeNoises.CONTINENT_DETAIL), 1.0, 0.0);
		DensityFunction continents = NoiseRouterData.registerAndWrap(context, CONTINENTS,
				DensityFunctions.cache(ContinentMapFunction.withDefaults(detail)));

		DensityFunction erosion = NoiseRouterData.getFunction(functions, OVERWORLD_FUNCTIONS.erosion());
		DensityFunction jaggedNoise = DensityFunctions.noise(noises.getOrThrow(Noises.JAGGED), JAGGED_XZ_SCALE, 0.0);
		NoiseRouterData.registerTerrainNoises(context, functions, noises, jaggedNoise, continents, erosion,
				OVERWORLD_FUNCTIONS, false);
	}

	private static ResourceKey<DensityFunction> key(String path) {
		return ResourceKey.create(Registries.DENSITY_FUNCTION, Ecoscape.id(path));
	}

	private EcoscapeRouterFunctions() {
	}
}
