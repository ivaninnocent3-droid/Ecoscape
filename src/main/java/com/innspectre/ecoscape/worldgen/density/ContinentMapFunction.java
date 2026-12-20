package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.ReliefCoast;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.ContinentalnessProfile;
import com.innspectre.ecoscape.worldgen.continent.IslandType;
import com.innspectre.ecoscape.worldgen.period.PeriodCapture;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;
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

/**
 * {@code ecoscape:continent_map}: the macro continent/ocean map, as vanilla continentalness (2D, x and z only).
 *
 * <p>Landness comes from a {@link ContinentField} (separate continents with ocean between them, small islands;
 * periodic over the world), plus {@code detail_strength} × {@code detail} for coastline detail, then goes through
 * {@link ContinentalnessProfile}.
 *
 * <p>{@code detail} must be a vanilla {@code minecraft:noise} over an {@code ecoscape:} noise: Exotic Worlds makes it
 * periodic by itself, and compiling it is how the world period is learnt (see {@link PeriodCapture}).
 *
 * <p>In a finite world big enough for it, the map also builds the world's relief ({@link ReliefMap}), and then its
 * output follows the relief's coastline instead (distance to the coast, sea depth), with beaches in the coast band
 * and cliff tops out of it ({@link ReliefCoast}).
 *
 * <p>JSON fields (all optional except {@code detail}): {@code land_fraction}, {@code finite_continents},
 * {@code continent_spacing} and {@code continent_chance} (infinite worlds), {@code island_chance},
 * {@code ocean_gap}, {@code detail_strength}. See {@link ContinentField.Settings}.
 */
public record ContinentMapFunction(DensityFunction detail, float landFraction, int finiteContinents,
		float continentSpacing, float continentChance, float islandChance, float oceanGap, float detailStrength)
		implements DensityFunction {
	public static final float DEFAULT_LAND_FRACTION = 0.25F;
	public static final int DEFAULT_FINITE_CONTINENTS = 3;
	public static final float DEFAULT_CONTINENT_SPACING = 8192.0F;
	public static final float DEFAULT_CONTINENT_CHANCE = 0.8F;
	public static final float DEFAULT_ISLAND_CHANCE = 0.12F;
	public static final float DEFAULT_OCEAN_GAP = 1200.0F;
	public static final float DEFAULT_DETAIL_STRENGTH = 0.25F;

	public static final MapCodec<ContinentMapFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("detail").forGetter(ContinentMapFunction::detail),
			Codec.floatRange(0.05F, 0.7F).optionalFieldOf("land_fraction", DEFAULT_LAND_FRACTION)
					.forGetter(ContinentMapFunction::landFraction),
			Codec.intRange(1, 12).optionalFieldOf("finite_continents", DEFAULT_FINITE_CONTINENTS)
					.forGetter(ContinentMapFunction::finiteContinents),
			Codec.floatRange(2048.0F, 65536.0F).optionalFieldOf("continent_spacing", DEFAULT_CONTINENT_SPACING)
					.forGetter(ContinentMapFunction::continentSpacing),
			Codec.floatRange(0.1F, 1.0F).optionalFieldOf("continent_chance", DEFAULT_CONTINENT_CHANCE)
					.forGetter(ContinentMapFunction::continentChance),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("island_chance", DEFAULT_ISLAND_CHANCE)
					.forGetter(ContinentMapFunction::islandChance),
			Codec.floatRange(0.0F, 8192.0F).optionalFieldOf("ocean_gap", DEFAULT_OCEAN_GAP)
					.forGetter(ContinentMapFunction::oceanGap),
			Codec.floatRange(0.0F, 2.0F).optionalFieldOf("detail_strength", DEFAULT_DETAIL_STRENGTH)
					.forGetter(ContinentMapFunction::detailStrength)
	).apply(i, ContinentMapFunction::new));

	/** The function with every setting at its default. */
	public static ContinentMapFunction withDefaults(DensityFunction detail) {
		return new ContinentMapFunction(detail, DEFAULT_LAND_FRACTION, DEFAULT_FINITE_CONTINENTS,
				DEFAULT_CONTINENT_SPACING, DEFAULT_CONTINENT_CHANCE, DEFAULT_ISLAND_CHANCE, DEFAULT_OCEAN_GAP,
				DEFAULT_DETAIL_STRENGTH);
	}

	public ContinentField.Settings settings() {
		return new ContinentField.Settings(landFraction, finiteContinents, continentSpacing, continentChance,
				islandChance, oceanGap);
	}

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		PeriodCapture.Result<DensitySampler> compiled = PeriodCapture.capture(() -> detail.compileSampler(context));
		WorldPeriod period = compiled.period();
		long seed = context.createRandom(Ecoscape.id("continent_map")).nextLong();
		ContinentField field = new ContinentField(seed, settings(), period);
		if (field.finiteContinentCount() > 0) {
			Ecoscape.LOGGER.info("Continent map compiled ({}, {} continents).", period, field.finiteContinentCount());
		} else {
			Ecoscape.LOGGER.info("Continent map compiled ({}, a continent every ~{} blocks).", period,
					continentSpacing);
		}
		ReliefMap relief = ReliefMap.forField(field);
		ReliefCoast coast = relief == null ? null : new ReliefCoast(relief, field.coast(), field.seed(), period);
		return new Sampler(field, relief, coast, compiled.value(), detailStrength);
	}

	/**
	 * The continent field behind a compiled continent map, looking through wrappers ({@link #find}), or
	 * {@code null} if {@code sampler} isn't one. Lets the terrain functions share the continents' layout (mountain
	 * ranges) without a second copy of the settings.
	 */
	public static ContinentField fieldOf(DensitySampler sampler) {
		Sampler map = find(sampler, 0);
		return map == null ? null : map.field();
	}

	/**
	 * The relief map behind a compiled continent map (finite worlds; see {@link ReliefMap}), or {@code null} if
	 * there is none or {@code sampler} isn't a continent map.
	 */
	public static ReliefMap reliefOf(DensitySampler sampler) {
		Sampler map = find(sampler, 0);
		return map == null ? null : map.relief();
	}

	/**
	 * The relief map's coast (cliffs and beaches; see {@link ReliefCoast}) behind a compiled continent map, or
	 * {@code null} if there is no relief map or {@code sampler} isn't a continent map.
	 */
	public static ReliefCoast reliefCoastOf(DensitySampler sampler) {
		Sampler map = find(sampler, 0);
		return map == null ? null : map.coast();
	}

	/**
	 * Finds the continent map under the wrappers the compiler puts around a sampler: vanilla's cache, slices (a 2D
	 * function used by a 3D one), context-bound samplers, and any other mod's wrapper that is a record holding the
	 * sampler it wraps.
	 */
	private static Sampler find(DensitySampler sampler, int depth) {
		if (sampler instanceof Sampler map) {
			return map;
		}
		if (sampler == null || depth >= 8 || !(sampler instanceof Record)) {
			return null;
		}
		for (java.lang.reflect.RecordComponent component : sampler.getClass().getRecordComponents()) {
			if (!DensitySampler.class.isAssignableFrom(component.getType())) {
				continue;
			}
			try {
				java.lang.reflect.Method accessor = component.getAccessor();
				accessor.setAccessible(true);
				Sampler found = find((DensitySampler) accessor.invoke(sampler), depth + 1);
				if (found != null) {
					return found;
				}
			} catch (ReflectiveOperationException | RuntimeException e) {
				// Not readable: not a wrapper we can see through.
			}
		}
		return null;
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newDetail = rule.rewrite(detail);
		return newDetail == detail ? this
				: new ContinentMapFunction(newDetail, landFraction, finiteContinents, continentSpacing,
						continentChance, islandChance, oceanGap, detailStrength);
	}

	@Override
	public Interval range() {
		return Interval.of(ContinentalnessProfile.MIN, ContinentalnessProfile.MAX);
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Z;
	}

	@Override
	public MapCodec<ContinentMapFunction> codec() {
		return CODEC;
	}

	/** Public so other Ecoscape functions can find the field (see {@link #fieldOf}). */
	public record Sampler(ContinentField field, ReliefMap relief, ReliefCoast coast, DensitySampler detail,
			float detailStrength)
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

		private float column(SamplerContext context, int blockX, int blockY, int blockZ) {
			if (relief != null) {
				return (float) ContinentalnessProfile.withMushroom(
						ContinentalnessProfile.continentalness(coast.landness(blockX, blockZ)),
						field.islandInfluence(IslandType.MUSHROOM, blockX, blockZ));
			}
			double landness = field.landness(blockX, blockZ);
			if (detailStrength > 0.0F) {
				landness += detailStrength * detail.sampleValue(context, blockX, blockY, blockZ);
			}
			double continentalness = ContinentalnessProfile.continentalness(landness);
			return (float) ContinentalnessProfile.withMushroom(continentalness,
					field.islandInfluence(IslandType.MUSHROOM, blockX, blockZ));
		}
	}
}
