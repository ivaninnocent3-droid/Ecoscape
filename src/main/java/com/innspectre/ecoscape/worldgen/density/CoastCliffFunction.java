package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.CoastField;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.ContinentalnessProfile;
import com.innspectre.ecoscape.worldgen.continent.IslandType;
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

/**
 * {@code ecoscape:coast_cliffs}: cuts sea cliffs into the terrain ({@code input}, the rest of the final density).
 *
 * <p>Per column it estimates {@code d}, the distance from the coastline (landness over its gradient, from the
 * continent map at the column and 4 blocks east and south), asks the world's {@link CoastField} how much the coast
 * here is cliff and which style, and then for each block:
 * <ul>
 *   <li>seaward of the cliff face and above the sea floor: air (or water, below sea level);</li>
 *   <li>behind the face and below the cliff top: rock;</li>
 *   <li>anywhere else: {@code input} unchanged, so inland hills stay as they are.</li>
 * </ul>
 * Where the coast turns to beach the cliff's height fades to nothing. It isn't interpolated like vanilla's terrain
 * (which works in 4 × 8 × 4 cells), so ledges and notches are exact to the block. Mushroom islands get no cliffs.
 */
public record CoastCliffFunction(DensityFunction input, DensityFunction continents, int seaLevel)
		implements DensityFunction {
	public static final MapCodec<CoastCliffFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(CoastCliffFunction::input),
			DensityFunction.CODEC.fieldOf("continents").forGetter(CoastCliffFunction::continents),
			Codec.intRange(-64, 320).optionalFieldOf("sea_level", 63).forGetter(CoastCliffFunction::seaLevel)
	).apply(i, CoastCliffFunction::new));

	/** Density set inside the cliff (rock) and in front of it (open). */
	private static final float ROCK = 0.4F;
	private static final float OPEN = -0.4F;

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler continentSampler = continents.compileSampler(context);
		ContinentField field = ContinentMapFunction.fieldOf(continentSampler);
		if (field == null) {
			Ecoscape.LOGGER.warn("ecoscape:coast_cliffs: 'continents' is not a continent map; no cliffs.");
		}
		return new Sampler(input.compileSampler(context), continentSampler, field, seaLevel);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newInput = rule.rewrite(input);
		DensityFunction newContinents = rule.rewrite(continents);
		return newInput == input && newContinents == continents ? this
				: new CoastCliffFunction(newInput, newContinents, seaLevel);
	}

	@Override
	public Interval range() {
		Interval in = input.range();
		return Interval.encapsulating(in, Interval.of(OPEN, ROCK));
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Y | AXIS_Z;
	}

	@Override
	public MapCodec<CoastCliffFunction> codec() {
		return CODEC;
	}

	/** One column's cliff: the coast distance, how strongly cliff, and the one or two styles' columns. */
	private record Plan(double d, double strength, CoastField.Column first, CoastField.Column second,
			double secondWeight, double top, int seaLevel, int maxY) {
		static final Plan NONE = new Plan(0, 0, null, null, 0, 0, 0, 0);

		float apply(int y, float base) {
			if (y > maxY || y < seaLevel - 12) {
				return base;
			}
			double face = first.face(y);
			if (second != null) {
				face += secondWeight * (second.face(y) - face);
			}
			if (d < face) {
				// In front of the face: open down to near the sea floor (shallower where the cliff fades out).
				double carveFloor = seaLevel - 4 + (1.0 - strength) * 6.0;
				return y >= carveFloor ? Math.min(base, OPEN) : base;
			}
			return y < top ? Math.max(base, ROCK) : base;
		}
	}

	private record Sampler(DensitySampler input, DensitySampler continents, ContinentField field, int seaLevel)
			implements DensitySampler {
		/** Start measuring only this close to the coast (landness, roughly a third of a continent radius per unit). */
		private static final double LANDNESS_MIN = -0.6;
		private static final double LANDNESS_MAX = 1.0;
		/** How far out to sea the cliff can reach (open water in front of the face, rubble). */
		private static final double SEAWARD = 30.0;
		private static final int PROBE = 4;

		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			input.sampleVolume(context, outputBuffer, volume);
			if (field == null) {
				return;
			}
			for (int z = 0; z < volume.sizeZ(); z++) {
				for (int x = 0; x < volume.sizeX(); x++) {
					Plan plan = plan(context, volume.blockX(x), volume.blockZ(z));
					if (plan == Plan.NONE) {
						continue;
					}
					for (int y = 0; y < volume.sizeY(); y++) {
						int index = volume.indexUnchecked(x, y, z);
						outputBuffer.set(index, plan.apply(volume.blockY(y), outputBuffer.get(index)));
					}
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float base = input.sampleValue(context, blockX, blockY, blockZ);
			if (field == null) {
				return base;
			}
			Plan plan = plan(context, blockX, blockZ);
			return plan == Plan.NONE ? base : plan.apply(blockY, base);
		}

		private Plan plan(SamplerContext context, int x, int z) {
			PlanCache cache = CACHE.get();
			int slot = (int) (mixKey(x, z) & (PlanCache.SIZE - 1));
			long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
			if (cache.owner[slot] == this && cache.keys[slot] == key) {
				return cache.plans[slot];
			}
			Plan plan = computePlan(context, x, z);
			cache.owner[slot] = this;
			cache.keys[slot] = key;
			cache.plans[slot] = plan;
			return plan;
		}

		private Plan computePlan(SamplerContext context, int x, int z) {
			double t0 = ContinentalnessProfile.landness(continents.sampleValue(context, x, 0, z));
			if (t0 < LANDNESS_MIN || t0 > LANDNESS_MAX) {
				return Plan.NONE;
			}
			CoastField coast = field.coast();
			double cliffness = coast.cliffness(x, z);
			if (cliffness < 0.02) {
				return Plan.NONE;
			}
			double tx = ContinentalnessProfile.landness(continents.sampleValue(context, x + PROBE, 0, z));
			double tz = ContinentalnessProfile.landness(continents.sampleValue(context, x, 0, z + PROBE));
			double gradient = Math.hypot(tx - t0, tz - t0) / PROBE;
			if (gradient < 1.0E-6) {
				return Plan.NONE;
			}
			double d = t0 / gradient;
			if (d < -SEAWARD) {
				return Plan.NONE;
			}
			CoastField.StyleMix mix = coast.styles(x, z);
			if (mix == null) {
				return Plan.NONE;
			}
			CoastField.Column first = coast.column(mix.first(), x, z, seaLevel);
			CoastField.Column second = mix.secondWeight() > 0.0 ? coast.column(mix.second(), x, z, seaLevel) : null;
			double reach = second == null ? first.reach() : Math.max(first.reach(), second.reach());
			if (d > reach || field.islandInfluence(IslandType.MUSHROOM, x, z) > 0.0) {
				return Plan.NONE;
			}
			double strength = cliffness * smoothstepUnit((d + SEAWARD) / 10.0);
			double top = first.top(d);
			double height = first.height();
			if (second != null) {
				top += mix.secondWeight() * (second.top(d) - top);
				height = Math.max(height, second.height());
			}
			// The cliff's height fades with its strength, so it sinks into the beach rather than ending in a wall.
			top = seaLevel + 1.0 + (top - seaLevel - 1.0) * strength;
			return new Plan(d, strength, first, second, mix.secondWeight(), top, seaLevel,
					seaLevel + (int) Math.ceil(height) + 6);
		}

		private static long mixKey(int x, int z) {
			long h = x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL;
			return h ^ (h >>> 29);
		}
	}

	private static double smoothstepUnit(double t) {
		double f = Math.clamp(t, 0.0, 1.0);
		return f * f * (3.0 - 2.0 * f);
	}

	/** Per-thread cache of column plans: vanilla samples a column in many small volumes. */
	private static final class PlanCache {
		static final int SIZE = 1024;
		final Object[] owner = new Object[SIZE];
		final long[] keys = new long[SIZE];
		final Plan[] plans = new Plan[SIZE];
	}

	private static final ThreadLocal<PlanCache> CACHE = ThreadLocal.withInitial(PlanCache::new);
}
