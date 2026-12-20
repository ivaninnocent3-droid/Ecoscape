package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.CoastPlan;
import com.innspectre.ecoscape.worldgen.coast.ReliefCoast;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.ContinentalnessProfile;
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
 * {@code ecoscape:coast_cliffs}: shapes the coast into beaches and sea cliffs, over {@code input} (the rest of the
 * final density). The name is kept from when it only made cliffs.
 *
 * <p>Per column it works out a {@link CoastPlan} (distance from the coastline, beach or cliff, the cliff style) and
 * lets it set each block: forced rock, forced open, or {@code input} unchanged, so inland terrain stays as it is.
 * It isn't interpolated like vanilla's terrain (4 × 8 × 4 cells), so ledges and notches are exact to the block.
 * Mushroom islands are left alone (their continentalness is below the profile, so they are never measured).
 *
 * <p>With a relief map (finite worlds) the plan comes from the relief's own coast instead ({@link ReliefCoast}):
 * cliffs on high coasts, beaches on low ones.
 */
public record CoastCliffFunction(DensityFunction input, DensityFunction continents, int seaLevel)
		implements DensityFunction {
	public static final MapCodec<CoastCliffFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(CoastCliffFunction::input),
			DensityFunction.CODEC.fieldOf("continents").forGetter(CoastCliffFunction::continents),
			Codec.intRange(-64, 320).optionalFieldOf("sea_level", 63).forGetter(CoastCliffFunction::seaLevel)
	).apply(i, CoastCliffFunction::new));

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler continentSampler = continents.compileSampler(context);
		ContinentField field = ContinentMapFunction.fieldOf(continentSampler);
		ReliefCoast reliefCoast = ContinentMapFunction.reliefCoastOf(continentSampler);
		if (field == null) {
			Ecoscape.LOGGER.warn("ecoscape:coast_cliffs: 'continents' is not a continent map; no cliffs.");
		}
		return new Sampler(input.compileSampler(context), continentSampler, field, reliefCoast, seaLevel);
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
		return Interval.encapsulating(in, Interval.of(CoastPlan.OPEN, CoastPlan.ROCK));
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Y | AXIS_Z;
	}

	@Override
	public MapCodec<CoastCliffFunction> codec() {
		return CODEC;
	}

	/** {@code reliefCoast}: the relief map's coast (finite worlds), used instead of measuring the continent map. */
	private record Sampler(DensitySampler input, DensitySampler continents, ContinentField field,
			ReliefCoast reliefCoast, int seaLevel) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			input.sampleVolume(context, outputBuffer, volume);
			if (field == null) {
				return;
			}
			for (int z = 0; z < volume.sizeZ(); z++) {
				for (int x = 0; x < volume.sizeX(); x++) {
					CoastPlan plan = plan(context, volume.blockX(x), volume.blockZ(z));
					if (plan == CoastPlan.NONE) {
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
			return plan(context, blockX, blockZ).apply(blockY, base);
		}

		private CoastPlan plan(SamplerContext context, int x, int z) {
			PlanCache cache = CACHE.get();
			int slot = (int) (mixKey(x, z) & (PlanCache.SIZE - 1));
			long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
			if (cache.owner[slot] == this && cache.keys[slot] == key) {
				return cache.plans[slot];
			}
			CoastPlan plan = reliefCoast != null ? reliefCoast.plan(x, z, seaLevel)
					: CoastPlan.compute(field.coast(),
							(px, pz) -> ContinentalnessProfile.landness(continents.sampleValue(context, px, 0, pz)), x,
							z, seaLevel);
			cache.owner[slot] = this;
			cache.keys[slot] = key;
			cache.plans[slot] = plan;
			return plan;
		}

		private static long mixKey(int x, int z) {
			long h = x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL;
			return h ^ (h >>> 29);
		}
	}

	/** Per-thread cache of column plans: vanilla samples a column in many small volumes. */
	private static final class PlanCache {
		static final int SIZE = 1024;
		final Object[] owner = new Object[SIZE];
		final long[] keys = new long[SIZE];
		final CoastPlan[] plans = new CoastPlan[SIZE];
	}

	private static final ThreadLocal<PlanCache> CACHE = ThreadLocal.withInitial(PlanCache::new);
}
