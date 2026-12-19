package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.density.CoastCliffFunction;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.innspectre.ecoscape.worldgen.density.TerrainErosionFunction;

import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.BootstrapContext;
import net.minecraft.data.worldgen.TerrainProvider;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.NoiseRouterData;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.OverworldFunctionSet;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunctions;
import net.minecraft.world.level.levelgen.densityfunction.op.SplineFunction;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * Named density functions ({@code data/ecoscape/worldgen/density_function/}) that Ecoscape's overworld noise router
 * is built from. Written by datagen.
 *
 * <ul>
 *   <li>{@link #CONTINENTS}: the continent map (continents, islands, mushroom islands, mountain-range lift).</li>
 *   <li>{@link #EROSION}: {@link TerrainErosionFunction}: flatter than vanilla, with guaranteed mountain ranges.</li>
 *   <li>{@link #RIDGES} / {@link #RIDGES_FOLDED}: vanilla's ridge noise ("weirdness" and peaks-and-valleys).</li>
 *   <li>{@code final_density}: {@link CoastCliffFunction} (sea cliffs) over {@link #BASE_DENSITY}.</li>
 *   <li>The terrain stack (offset, factor, jaggedness, depth, sloped cheese, surface level, base density): vanilla's
 *   {@code NoiseRouterData.registerTerrainNoises}, rebuilt here line for line, so it can use Ecoscape's ridges.</li>
 * </ul>
 * Scale: erosion, ridges and the jagged peaks noise are {@link #HORIZONTAL_SCALE} × wider than vanilla, and terrain
 * above sea level is 1 + {@link #VERTICAL_STRETCH} × taller (the offset spline's positive part), so landforms are a little
 * larger than vanilla's without being oversized. Temperature and vegetation are still vanilla's (milestone 3).
 */
public final class EcoscapeRouterFunctions {
	public static final ResourceKey<DensityFunction> CONTINENTS = key("overworld/continents");
	public static final ResourceKey<DensityFunction> EROSION = key("overworld/erosion");
	public static final ResourceKey<DensityFunction> RIDGES = key("overworld/ridges");
	public static final ResourceKey<DensityFunction> RIDGES_FOLDED = key("overworld/ridges_folded");
	/** Vanilla's offset spline alone (height above sea level in 128-block units), before the vertical stretch. */
	public static final ResourceKey<DensityFunction> HEIGHT = key("overworld/height");
	/** Vanilla's final density (terrain, caves, structures' beardifier), before the sea cliffs. */
	public static final ResourceKey<DensityFunction> BASE_DENSITY = key("overworld/base_density");
	private static final int SEA_LEVEL = 63;

	/** The function names Ecoscape's overworld uses: vanilla climate (for now), Ecoscape continents and terrain. */
	public static final OverworldFunctionSet<ResourceKey<DensityFunction>> OVERWORLD_FUNCTIONS = new OverworldFunctionSet<>(
			NoiseRouterData.OVERWORLD_FUNCTIONS.temperature(),
			NoiseRouterData.OVERWORLD_FUNCTIONS.vegetation(),
			CONTINENTS,
			EROSION,
			key("overworld/offset"),
			key("overworld/factor"),
			key("overworld/jaggedness"),
			key("overworld/depth"),
			key("overworld/sloped_cheese"),
			key("overworld/preliminary_surface_level"),
			key("overworld/chunk_surface_level"),
			key("overworld/final_density"));

	/** Landforms are this much wider than vanilla's. */
	public static final double HORIZONTAL_SCALE = 1.25;
	/** Terrain above sea level is this much taller than vanilla's (1 + this). */
	public static final float VERTICAL_STRETCH = 0.15F;

	/** Vanilla's biome-noise xz scale (erosion, ridges) and jagged peaks scale. */
	private static final double VANILLA_NOISE_XZ_SCALE = 0.25;
	private static final double VANILLA_JAGGED_XZ_SCALE = 1500.0;

	public static void bootstrap(BootstrapContext<DensityFunction> context) {
		HolderGetter<NormalNoise> noises = context.lookup(Registries.NOISE);
		HolderGetter<DensityFunction> functions = context.lookup(Registries.DENSITY_FUNCTION);
		DensityFunction shiftX = NoiseRouterData.getFunction(functions, NoiseRouterData.SHIFT_X);
		DensityFunction shiftZ = NoiseRouterData.getFunction(functions, NoiseRouterData.SHIFT_Z);
		double xzScale = VANILLA_NOISE_XZ_SCALE / HORIZONTAL_SCALE;

		DensityFunction detail = DensityFunctions.noise(noises.getOrThrow(EcoscapeNoises.CONTINENT_DETAIL), 1.0, 0.0);
		DensityFunction continents = NoiseRouterData.registerAndWrap(context, CONTINENTS,
				DensityFunctions.cache(ContinentMapFunction.withDefaults(detail)));

		DensityFunction erosionNoise = DensityFunctions.shiftedNoise2d(shiftX, shiftZ, xzScale,
				noises.getOrThrow(Noises.EROSION));
		DensityFunction erosion = NoiseRouterData.registerAndWrap(context, EROSION,
				DensityFunctions.cache(TerrainErosionFunction.withDefaults(continents, erosionNoise)));

		DensityFunction ridges = NoiseRouterData.registerAndWrap(context, RIDGES, DensityFunctions.cache(
				DensityFunctions.shiftedNoise2d(shiftX, shiftZ, xzScale, noises.getOrThrow(Noises.RIDGE))));
		DensityFunction ridgesFolded = NoiseRouterData.registerAndWrap(context, RIDGES_FOLDED,
				NoiseRouterData.peaksAndValleys(ridges));

		DensityFunction jaggedNoise = DensityFunctions.noise(noises.getOrThrow(Noises.JAGGED),
				VANILLA_JAGGED_XZ_SCALE / HORIZONTAL_SCALE, 0.0);
		registerTerrain(context, functions, noises, jaggedNoise, continents, erosion, ridges, ridgesFolded);
	}

	/**
	 * Vanilla's {@code NoiseRouterData.registerTerrainNoises} (26.3), not amplified, with two changes: the
	 * weirdness/ridges coordinates are Ecoscape's, and the offset spline's positive part is scaled by
	 * {@link #VERTICAL_STRETCH} (positive part × 1.15).
	 */
	private static void registerTerrain(BootstrapContext<DensityFunction> context,
			HolderGetter<DensityFunction> functions, HolderGetter<NormalNoise> noises, DensityFunction jaggedNoise,
			DensityFunction continentsFunction, DensityFunction erosionFunction, DensityFunction weirdnessFunction,
			DensityFunction ridgesFunction) {
		OverworldFunctionSet<ResourceKey<DensityFunction>> names = OVERWORLD_FUNCTIONS;
		SplineFunction.Coordinate continents = new SplineFunction.Coordinate(continentsFunction);
		SplineFunction.Coordinate erosion = new SplineFunction.Coordinate(erosionFunction);
		SplineFunction.Coordinate weirdness = new SplineFunction.Coordinate(weirdnessFunction);
		SplineFunction.Coordinate ridges = new SplineFunction.Coordinate(ridgesFunction);

		// Height above sea level, in units of 128 blocks; the positive part is stretched.
		DensityFunction height = NoiseRouterData.registerAndWrap(context, HEIGHT, DensityFunctions.cache(
				DensityFunctions.spline(TerrainProvider.overworldOffset(continents, erosion, ridges, false))));
		DensityFunction scaledHeight = DensityFunctions.add(height, DensityFunctions.mul(
				DensityFunctions.constant(VERTICAL_STRETCH), DensityFunctions.max(height, DensityFunctions.zero())));
		DensityFunction offset = NoiseRouterData.registerAndWrap(context, names.offset(),
				NoiseRouterData.splineWithBlending(
						DensityFunctions.add(DensityFunctions.constant(NoiseRouterData.GLOBAL_OFFSET), scaledHeight),
						DensityFunctions.blendOffset()));
		DensityFunction factor = NoiseRouterData.registerAndWrap(context, names.factor(),
				NoiseRouterData.splineWithBlending(DensityFunctions.spline(
						TerrainProvider.overworldFactor(continents, erosion, weirdness, ridges, false)),
						NoiseRouterData.BLENDING_FACTOR));
		DensityFunction depth = NoiseRouterData.registerAndWrap(context, names.depth(),
				NoiseRouterData.offsetToDepth(offset));
		DensityFunction unscaledJaggedness = NoiseRouterData.registerAndWrap(context, names.jaggedness(),
				NoiseRouterData.splineWithBlending(DensityFunctions.spline(
						TerrainProvider.overworldJaggedness(continents, erosion, weirdness, ridges, false)),
						NoiseRouterData.BLENDING_JAGGEDNESS));
		DensityFunction jaggedness = DensityFunctions.cache(
				DensityFunctions.mul(unscaledJaggedness, jaggedNoise.halfNegative()));
		DensityFunction initialDensity = NoiseRouterData.noiseGradientDensity(factor,
				DensityFunctions.add(depth, jaggedness));
		DensityFunction slopedCheese = NoiseRouterData.registerAndWrap(context, names.slopedCheese(),
				DensityFunctions.cache(DensityFunctions.add(initialDensity,
						NoiseRouterData.getFunction(functions, NoiseRouterData.BASE_3D_NOISE_OVERWORLD))));
		DensityFunction surfaceLevel = NoiseRouterData.registerAndWrap(context, names.preliminarySurfaceLevel(),
				NoiseRouterData.preliminarySurfaceLevel(offset, factor, false));
		context.register(names.chunkSurfaceLevel(), DensityFunctions.interpolated(surfaceLevel, 16, 1));
		DensityFunction surfaceWithEntrances = DensityFunctions.min(slopedCheese,
				NoiseRouterData.getFunction(functions, NoiseRouterData.ENTRANCES).mul(5.0F));
		DensityFunction caves = DensityFunctions.rangeChoice(slopedCheese, -1000000.0F,
				NoiseRouterData.SURFACE_DENSITY_THRESHOLD, surfaceWithEntrances,
				NoiseRouterData.underground(functions, noises, slopedCheese));
		DensityFunction baseDensity = NoiseRouterData.registerAndWrap(context, BASE_DENSITY, DensityFunctions.add(
				DensityFunctions.min(NoiseRouterData.postProcess(NoiseRouterData.slideOverworld(false, caves), 4, 8),
						NoiseRouterData.getFunction(functions, NoiseRouterData.NOODLE)),
				DensityFunctions.beardifier()));
		// Sea cliffs are cut in last, block by block (not interpolated), so ledges stay sharp.
		context.register(names.finalDensity(), new CoastCliffFunction(baseDensity, continentsFunction, SEA_LEVEL));
	}

	private static ResourceKey<DensityFunction> key(String path) {
		return ResourceKey.create(Registries.DENSITY_FUNCTION, Ecoscape.id(path));
	}

	private EcoscapeRouterFunctions() {
	}
}
