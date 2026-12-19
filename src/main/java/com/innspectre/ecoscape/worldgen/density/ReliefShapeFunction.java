package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.relief.ReliefMap;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

import java.util.Optional;

/**
 * {@code ecoscape:relief_shape}: keeps vanilla's 3D noise and caves from undoing the relief map (finite worlds; elsewhere
 * it compiles to {@code input} itself).
 *
 * <ul>
 *   <li><b>No floating land:</b> nothing is solid more than {@link #ROOF} blocks above the relief surface (the 3D
 *   noise still roughens the surface below that).</li>
 *   <li><b>A sealed top layer:</b> with {@code terrain} given (the terrain density without caves), the top
 *   {@link #SEAL_START} blocks under the relief surface use the terrain, solid from {@link #FLOOR} blocks down (no
 *   hollows under a thin crust), and caves ({@code input}) fade in by {@link #SEAL_END} blocks down. Without
 *   {@code terrain} (noodle caves), {@code input} is just kept solid in that layer.</li>
 *   <li><b>Some entrances:</b> where a coarse periodic noise is high (about a tenth of the land, in patches) the seal
 *   is lifted and caves open to the surface as in vanilla.</li>
 * </ul>
 * The surface is {@code sea_level + 0.5 + relief height}, where vanilla's depth gradient puts it for the relief's
 * offset.
 */
public record ReliefShapeFunction(DensityFunction input, Optional<DensityFunction> terrain,
		DensityFunction continents, int seaLevel) implements DensityFunction {
	public static final MapCodec<ReliefShapeFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(ReliefShapeFunction::input),
			DensityFunction.CODEC.optionalFieldOf("terrain").forGetter(ReliefShapeFunction::terrain),
			DensityFunction.CODEC.fieldOf("continents").forGetter(ReliefShapeFunction::continents),
			Codec.INT.fieldOf("sea_level").forGetter(ReliefShapeFunction::seaLevel)
	).apply(i, ReliefShapeFunction::new));

	/** Most solid ground allowed above the relief surface, in blocks. */
	static final float ROOF = 3.0F;
	/** Under the relief surface: always solid below this depth while sealed. */
	static final float FLOOR = 3.0F;
	/** Caves start fading in at this depth and are fully there at {@link #SEAL_END}. */
	static final float SEAL_START = 6.0F;
	static final float SEAL_END = 12.0F;
	/** Density change per block of the roof and floor limits. */
	private static final float SLOPE = 0.1F;
	/** Entrance patches: noise cell size (blocks) and the band over which the seal lifts. */
	private static final double ENTRANCE_SCALE = 160.0;
	private static final double ENTRANCE_FROM = 0.42;
	private static final double ENTRANCE_TO = 0.6;
	/** The value that keeps noodle caves closed. */
	private static final float SOLID = 1.0F;

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler continentSampler = continents.compileSampler(context);
		DensitySampler inputSampler = input.compileSampler(context);
		ReliefMap relief = ContinentMapFunction.reliefOf(continentSampler);
		ContinentField field = ContinentMapFunction.fieldOf(continentSampler);
		if (relief == null || field == null) {
			return inputSampler;
		}
		DensitySampler terrainSampler = terrain.map(t -> t.compileSampler(context)).orElse(null);
		PeriodicGradientNoise entrances = new PeriodicGradientNoise(field.seed() + 61, ENTRANCE_SCALE, field.period());
		return new Sampler(inputSampler, terrainSampler, relief, entrances, seaLevel + 0.5F);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newInput = rule.rewrite(input);
		Optional<DensityFunction> newTerrain = terrain.map(rule::rewrite);
		DensityFunction newContinents = rule.rewrite(continents);
		boolean same = newInput == input && newContinents == continents
				&& (terrain.isEmpty() || newTerrain.get() == terrain.get());
		return same ? this : new ReliefShapeFunction(newInput, newTerrain, newContinents, seaLevel);
	}

	@Override
	public Interval range() {
		Interval in = input.range();
		Interval out = terrain.map(t -> Interval.encapsulating(in, t.range())).orElse(in);
		return Interval.encapsulating(out, Interval.of(-64.0F, SOLID));
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Y | AXIS_Z;
	}

	@Override
	public MapCodec<ReliefShapeFunction> codec() {
		return CODEC;
	}

	/** The per-block rule (no Minecraft classes, so tests can use it without a bootstrap). */
	static final class Rule {
		private Rule() {
		}

		/**
		 * @param value   the caved density ({@code input})
		 * @param terrain the density without caves, or NaN (seal by keeping {@code value} solid instead)
		 */
		static float shape(float value, float terrain, int y, float surface, float open) {
			float depth = surface - y;
			float roof = (ROOF - (y - surface)) * SLOPE;   // negative more than ROOF above the surface
			// How far caves are let in: 0 in the sealed top layer, 1 deep down or in an entrance patch.
			float caves = Math.clamp((depth - SEAL_START) / (SEAL_END - SEAL_START), 0.0F, 1.0F);
			caves = caves + open * (1.0F - caves);
			float result;
			if (caves >= 1.0F) {
				result = value;
			} else if (Float.isNaN(terrain)) {
				result = value + (1.0F - caves) * (Math.max(value, SOLID) - value);
			} else {
				float floor = (depth - FLOOR) * SLOPE;   // positive more than FLOOR below the surface
				float sealed = Math.max(terrain, floor * (1.0F - open));
				result = sealed + caves * (value - sealed);
			}
			return Math.min(result, roof);
		}
	}

	private record Sampler(DensitySampler input, DensitySampler terrain, ReliefMap relief,
			PeriodicGradientNoise entrances, float surfaceBase) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			input.sampleVolume(context, outputBuffer, volume);
			ScopedDensityBuffer terrainBuffer = null;
			try {
				if (terrain != null) {
					terrainBuffer = context.acquireBuffer(volume);
					terrain.sampleVolume(context, terrainBuffer, volume);
				}
				for (int z = 0; z < volume.sizeZ(); z++) {
					int blockZ = volume.blockZ(z);
					for (int x = 0; x < volume.sizeX(); x++) {
						int blockX = volume.blockX(x);
						float surface = surface(blockX, blockZ);
						float open = openness(blockX, blockZ);
						for (int y = 0; y < volume.sizeY(); y++) {
							int index = volume.indexUnchecked(x, y, z);
							float t = terrainBuffer == null ? Float.NaN : terrainBuffer.get(index);
							outputBuffer.set(index, Rule.shape(outputBuffer.get(index), t, volume.blockY(y), surface, open));
						}
					}
				}
			} finally {
				if (terrainBuffer != null) {
					terrainBuffer.close();
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float value = input.sampleValue(context, blockX, blockY, blockZ);
			float t = terrain == null ? Float.NaN : terrain.sampleValue(context, blockX, blockY, blockZ);
			return Rule.shape(value, t, blockY, surface(blockX, blockZ), openness(blockX, blockZ));
		}

		private float surface(int x, int z) {
			return surfaceBase + (float) relief.height(x, z);
		}

		/** 1 where caves may open to the surface (entrance patches), 0 where the top layer is sealed. */
		private float openness(int x, int z) {
			double n = entrances.sample(x, z);
			double f = Math.clamp((n - ENTRANCE_FROM) / (ENTRANCE_TO - ENTRANCE_FROM), 0.0, 1.0);
			return (float) (f * f * (3.0 - 2.0 * f));
		}
	}
}
