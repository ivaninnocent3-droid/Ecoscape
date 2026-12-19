package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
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
 * {@code ecoscape:terrain_erosion}: vanilla-style erosion (low = mountainous, high = flat), made flatter overall and
 * with guaranteed mountain ranges (2D, x and z only).
 *
 * <ul>
 *   <li>{@code erosion} (a vanilla noise, so Exotic Worlds wraps it) is mapped to
 *   {@code clamp(flatten_scale × e + flatten_bias, -1, 1)}. With the defaults (0.8, 0.2) vanilla's mountain erosion
 *   (below -0.375) only remains where the noise is below about -0.72, so hills and mountains outside the ranges
 *   cover roughly a third of what they do in vanilla.</li>
 *   <li>{@code continents} must be the continent map ({@code ecoscape:continent_map}, usually through its registered
 *   name). Its field's mountain-range strength {@code m} pulls erosion towards {@code range_erosion}:
 *   {@code e + m × (range_erosion - e)}. At -0.85 on far-inland continentalness, vanilla's offset spline keeps even
 *   the valleys at y 90–105 and lets peaks reach y 250, so a range is always real mountains.</li>
 * </ul>
 * If {@code continents} isn't a continent map, the ranges are left out (logged once per compile).
 */
public record TerrainErosionFunction(DensityFunction continents, DensityFunction erosion, float flattenScale,
		float flattenBias, float rangeErosion) implements DensityFunction {
	public static final float DEFAULT_FLATTEN_SCALE = 0.8F;
	public static final float DEFAULT_FLATTEN_BIAS = 0.2F;
	public static final float DEFAULT_RANGE_EROSION = -0.85F;

	public static final MapCodec<TerrainErosionFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("continents").forGetter(TerrainErosionFunction::continents),
			DensityFunction.CODEC.fieldOf("erosion").forGetter(TerrainErosionFunction::erosion),
			Codec.floatRange(0.1F, 2.0F).optionalFieldOf("flatten_scale", DEFAULT_FLATTEN_SCALE)
					.forGetter(TerrainErosionFunction::flattenScale),
			Codec.floatRange(-1.0F, 1.0F).optionalFieldOf("flatten_bias", DEFAULT_FLATTEN_BIAS)
					.forGetter(TerrainErosionFunction::flattenBias),
			Codec.floatRange(-1.0F, 1.0F).optionalFieldOf("range_erosion", DEFAULT_RANGE_EROSION)
					.forGetter(TerrainErosionFunction::rangeErosion)
	).apply(i, TerrainErosionFunction::new));

	public static TerrainErosionFunction withDefaults(DensityFunction continents, DensityFunction erosion) {
		return new TerrainErosionFunction(continents, erosion, DEFAULT_FLATTEN_SCALE, DEFAULT_FLATTEN_BIAS,
				DEFAULT_RANGE_EROSION);
	}

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		ContinentField field = ContinentMapFunction.fieldOf(continents.compileSampler(context));
		if (field == null) {
			Ecoscape.LOGGER.warn("ecoscape:terrain_erosion: 'continents' is not a continent map; no mountain ranges.");
		}
		return new Sampler(field, erosion.compileSampler(context), flattenScale, flattenBias, rangeErosion);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newContinents = rule.rewrite(continents);
		DensityFunction newErosion = rule.rewrite(erosion);
		return newContinents == continents && newErosion == erosion ? this
				: new TerrainErosionFunction(newContinents, newErosion, flattenScale, flattenBias, rangeErosion);
	}

	@Override
	public Interval range() {
		return Interval.of(-1.0F, 1.0F);
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Z;
	}

	@Override
	public MapCodec<TerrainErosionFunction> codec() {
		return CODEC;
	}

	private record Sampler(ContinentField field, DensitySampler erosion, float flattenScale, float flattenBias,
			float rangeErosion) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			int index = 0;
			int sizeY = volume.sizeY();
			int blockY = volume.blockY(0);
			for (int z = 0; z < volume.sizeZ(); z++) {
				int blockZ = volume.blockZ(z);
				for (int x = 0; x < volume.sizeX(); x++) {
					outputBuffer.setRange(index, sizeY, column(context, volume.blockX(x), blockY, blockZ));
					index += sizeY;
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			return column(context, blockX, blockY, blockZ);
		}

		private float column(SamplerContext context, int blockX, int blockY, int blockZ) {
			double e = Math.clamp(flattenScale * erosion.sampleValue(context, blockX, blockY, blockZ) + flattenBias,
					-1.0, 1.0);
			if (field != null) {
				double m = field.mountains(blockX, blockZ);
				e += m * (rangeErosion - e);
			}
			return (float) e;
		}
	}
}
