package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.ReliefCoast;
import com.innspectre.ecoscape.worldgen.relief.ReliefMap;
import com.innspectre.ecoscape.worldgen.relief.RiverNetwork;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/**
 * {@code ecoscape:relief}: one terrain parameter from the world's relief map ({@link ReliefMap}, finite worlds), or
 * {@code fallback} where there is none (infinite worlds, too-small worlds): then it compiles to {@code fallback}
 * itself, at no cost.
 *
 * <p>{@code continents} must be the continent map ({@code ecoscape:continent_map}), which owns the relief map.
 * Modes (all 2D):
 * <ul>
 *   <li>{@code height}: height above sea level in 128-block units (replaces the offset spline);</li>
 *   <li>{@code factor}: terrain factor, high on lowland (the heightmap rules), lower on mountains (more 3D noise
 *   crags);</li>
 *   <li>{@code jaggedness}: 0 (the relief has its own peaks);</li>
 *   <li>{@code erosion}: biome erosion from local relief (vanilla's beach value on beaches);</li>
 *   <li>{@code weirdness}: {@code fallback} (the ridge noise) moved out of the narrow band around 0 where vanilla
 *   puts river biomes (the relief carves its own rivers), and into the low slice on beaches.</li>
 * </ul>
 */
public record ReliefFunction(Mode mode, DensityFunction fallback, DensityFunction continents)
		implements DensityFunction {
	public static final MapCodec<ReliefFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			Mode.CODEC.fieldOf("mode").forGetter(ReliefFunction::mode),
			DensityFunction.CODEC.fieldOf("fallback").forGetter(ReliefFunction::fallback),
			DensityFunction.CODEC.fieldOf("continents").forGetter(ReliefFunction::continents)
	).apply(i, ReliefFunction::new));

	/** Vanilla's river-biome band: |weirdness| below this. */
	private static final float RIVER_BAND = 0.05F;
	/** The overworld's sea level (river columns are relative to it). */
	private static final int SEA_LEVEL = 63;
	/** Beaches: |weirdness| in vanilla's low slice (0.05 … 0.267). */
	private static final float BEACH_WEIRDNESS_MIN = 0.07F;
	private static final float BEACH_WEIRDNESS_SPAN = 0.18F;
	private static final float LOWLAND_FACTOR = 6.0F;
	private static final float MOUNTAIN_FACTOR = 3.5F;

	public enum Mode implements StringRepresentable {
		HEIGHT("height", -0.6F, 2.6F),
		/**
		 * The height the ground really ends up at, for the biome depth: {@link #HEIGHT} lowered to rivers' trims (banks
		 * cut down, beds). Biomes sampled from the untrimmed height took a steep valley side cut 8–10 blocks down for
		 * underground (dripstone caves in the open, in-game test 14).
		 */
		BIOME_HEIGHT("biome_height", -0.6F, 2.6F),
		FACTOR("factor", MOUNTAIN_FACTOR, LOWLAND_FACTOR),
		JAGGEDNESS("jaggedness", 0.0F, 0.0F),
		EROSION("erosion", -1.0F, 1.0F),
		WEIRDNESS("weirdness", -1.0F, 1.0F);

		public static final Codec<Mode> CODEC = StringRepresentable.fromEnum(Mode::values);
		private final String name;
		private final float min;
		private final float max;

		Mode(String name, float min, float max) {
			this.name = name;
			this.min = min;
			this.max = max;
		}

		@Override
		public String getSerializedName() {
			return name;
		}
	}

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler continentSampler = continents.compileSampler(context);
		ReliefMap relief = ContinentMapFunction.reliefOf(continentSampler);
		if (relief == null && ContinentMapFunction.fieldOf(continentSampler) == null) {
			Ecoscape.LOGGER.warn("ecoscape:relief ({}): 'continents' is not a continent map; using the fallback.",
					mode.getSerializedName());
		}
		DensitySampler fallbackSampler = fallback.compileSampler(context);
		if (relief == null) {
			return fallbackSampler;
		}
		return new Sampler(mode, relief, ContinentMapFunction.reliefCoastOf(continentSampler), fallbackSampler);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newFallback = rule.rewrite(fallback);
		DensityFunction newContinents = rule.rewrite(continents);
		return newFallback == fallback && newContinents == continents ? this
				: new ReliefFunction(mode, newFallback, newContinents);
	}

	@Override
	public Interval range() {
		return Interval.encapsulating(fallback.range(), Interval.of(mode.min, mode.max));
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Z;
	}

	@Override
	public MapCodec<ReliefFunction> codec() {
		return CODEC;
	}

	private record Sampler(Mode mode, ReliefMap relief, ReliefCoast coast, DensitySampler fallback)
			implements DensitySampler {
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

		private float column(SamplerContext context, int x, int y, int z) {
			return switch (mode) {
				case HEIGHT -> (float) (relief.height(x, z) / 128.0);
				case BIOME_HEIGHT -> {
					double h = relief.height(x, z);
					RiverNetwork.Column c = relief.rivers().column(x, z, SEA_LEVEL);
					int trim = Math.min(c.capTop, c.floorTop);
					if (trim != Integer.MAX_VALUE) {
						h = Math.min(h, trim - (SEA_LEVEL + 0.5));
					}
					yield (float) (h / 128.0);
				}
				case FACTOR -> {
					double mountain = Math.clamp(relief.height(x, z) / 150.0, 0.0, 1.0);
					yield (float) (LOWLAND_FACTOR + mountain * (MOUNTAIN_FACTOR - LOWLAND_FACTOR));
				}
				case JAGGEDNESS -> 0.0F;
				case EROSION -> {
					double e = relief.erosion(x, z);
					double beach = coast == null ? 0.0 : coast.beachness(x, z);
					if (beach <= 0.0) {
						yield (float) e;
					}
					// Sand beaches into the beach band, rock platforms into the stony shore band.
					yield (float) (e + beach * (coast.shoreErosion(x, z) - e));
				}
				case WEIRDNESS -> {
					float w = fallback.sampleValue(context, x, y, z);
					float a = Math.min(Math.abs(w), 1.0F);
					float out = Math.copySign(RIVER_BAND + a * (1.0F - RIVER_BAND), w);
					double beach = coast == null ? 0.0 : coast.beachness(x, z);
					if (beach > 0.0) {
						// Beaches: into the low slice, where vanilla's coast band is beach whatever the weirdness's sign.
						float low = Math.copySign(BEACH_WEIRDNESS_MIN + a * BEACH_WEIRDNESS_SPAN, w);
						out += (float) (beach * (low - out));
					}
					yield out;
				}
			};
		}
	}
}
