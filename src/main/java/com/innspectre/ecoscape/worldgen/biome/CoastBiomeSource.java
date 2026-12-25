package com.innspectre.ecoscape.worldgen.biome;

import java.util.stream.Stream;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.coast.ReliefCoast;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

/**
 * {@code ecoscape:coast_biomes}: another biome source (vanilla's multi-noise in Ecoscape's presets) with the coast's
 * own biomes laid over it where the relief's coast plan says so ({@link ReliefCoast}). The climate parameters can't
 * say "rock foreshore", so the plan places these directly:
 * <ul>
 *   <li><b>rock pools</b> ({@code rock_pools}) on rock foreshores and the shallows off them
 *   ({@link ReliefCoast#rockPools}), between {@link #BELOW_SEA} below and {@link #ABOVE_SEA} above sea level, so
 *   caves under the shore keep their biomes.</li>
 * </ul>
 * Without a relief map (the noise-continent world types) this is the wrapped source unchanged.
 */
public final class CoastBiomeSource extends BiomeSource {
	public static final MapCodec<CoastBiomeSource> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			BiomeSource.CODEC.fieldOf("biome_source").forGetter(CoastBiomeSource::delegate),
			Biome.CODEC.fieldOf("rock_pools").forGetter(CoastBiomeSource::rockPools),
			Codec.INT.optionalFieldOf("sea_level", 63).forGetter(CoastBiomeSource::seaLevel)
	).apply(i, CoastBiomeSource::new));

	private static final int BELOW_SEA = 24;
	private static final int ABOVE_SEA = 16;

	private final BiomeSource delegate;
	private final Holder<Biome> rockPools;
	private final int seaLevel;

	/** The last sampler's coast (finding it walks the sampler tree by reflection). */
	private record Found(Climate.Sampler sampler, ReliefCoast coast) {
	}

	private volatile Found found;

	public CoastBiomeSource(BiomeSource delegate, Holder<Biome> rockPools, int seaLevel) {
		this.delegate = delegate;
		this.rockPools = rockPools;
		this.seaLevel = seaLevel;
	}

	public static void register() {
		Identifier id = Ecoscape.id("coast_biomes");
		if (!BuiltInRegistries.BIOME_SOURCE.containsKey(id)) {
			Registry.register(BuiltInRegistries.BIOME_SOURCE, id, CODEC);
		}
	}

	public BiomeSource delegate() {
		return delegate;
	}

	public Holder<Biome> rockPools() {
		return rockPools;
	}

	public int seaLevel() {
		return seaLevel;
	}

	@Override
	protected MapCodec<CoastBiomeSource> codec() {
		return CODEC;
	}

	@Override
	protected Stream<Holder<Biome>> collectPossibleBiomes() {
		return Stream.concat(delegate.possibleBiomes().stream(), Stream.of(rockPools));
	}

	@Override
	public BiomeResolver createResolver(Climate.Sampler sampler) {
		return wrap(delegate.createResolver(sampler), sampler);
	}

	@Override
	public BiomeResolver createResolverForChunk(Climate.Sampler sampler, int minQuartX, int minQuartY, int minQuartZ,
			int quartSizeX, int quartSizeY, int quartSizeZ) {
		BiomeResolver inner = delegate.createResolverForChunk(sampler, minQuartX, minQuartY, minQuartZ, quartSizeX,
				quartSizeY, quartSizeZ);
		ReliefCoast coast = coastOf(sampler);
		if (coast == null) {
			return inner;
		}
		// One answer per column, filled as asked (a chunk resolver is used by one thread).
		int minY = QuartPos.fromBlock(seaLevel - BELOW_SEA);
		int maxY = QuartPos.fromBlock(seaLevel + ABOVE_SEA);
		byte[] columns = new byte[quartSizeX * quartSizeZ];
		return (quartX, quartY, quartZ) -> {
			if (quartY >= minY && quartY <= maxY) {
				int dx = quartX - minQuartX;
				int dz = quartZ - minQuartZ;
				boolean pools;
				if (dx >= 0 && dz >= 0 && dx < quartSizeX && dz < quartSizeZ) {
					int index = dz * quartSizeX + dx;
					if (columns[index] == 0) {
						columns[index] = (byte) (rockPoolsAt(coast, quartX, quartZ) ? 2 : 1);
					}
					pools = columns[index] == 2;
				} else {
					pools = rockPoolsAt(coast, quartX, quartZ);
				}
				if (pools) {
					return rockPools;
				}
			}
			return inner.getNoiseBiome(quartX, quartY, quartZ);
		};
	}

	/** Rock pools at a quart column, read at its centre block. */
	private static boolean rockPoolsAt(ReliefCoast coast, int quartX, int quartZ) {
		return coast.rockPools(QuartPos.toBlock(quartX) + 2, QuartPos.toBlock(quartZ) + 2);
	}

	private BiomeResolver wrap(BiomeResolver inner, Climate.Sampler sampler) {
		ReliefCoast coast = coastOf(sampler);
		if (coast == null) {
			return inner;
		}
		int minQuartY = QuartPos.fromBlock(seaLevel - BELOW_SEA);
		int maxQuartY = QuartPos.fromBlock(seaLevel + ABOVE_SEA);
		ColumnMemo memo = new ColumnMemo();
		return (quartX, quartY, quartZ) -> {
			if (quartY >= minQuartY && quartY <= maxQuartY && memo.rockPools(coast, quartX, quartZ)) {
				return rockPools;
			}
			return inner.getNoiseBiome(quartX, quartY, quartZ);
		};
	}

	private ReliefCoast coastOf(Climate.Sampler sampler) {
		Found current = found;
		if (current == null || current.sampler() != sampler) {
			current = new Found(sampler, ContinentMapFunction.reliefCoastOf(sampler.continentalness().sampler()));
			found = current;
		}
		return current.coast();
	}

	/**
	 * The last column's answer, for single lookups (structures, locate, other mods) that walk up a column. Swapped as
	 * one immutable value, so a resolver shared between threads stays correct.
	 */
	private static final class ColumnMemo {
		private record Last(long key, boolean value) {
		}

		private volatile Last last;

		boolean rockPools(ReliefCoast coast, int quartX, int quartZ) {
			long key = (long) quartX << 32 | (quartZ & 0xFFFFFFFFL);
			Last current = last;
			if (current != null && current.key() == key) {
				return current.value();
			}
			boolean value = rockPoolsAt(coast, quartX, quartZ);
			last = new Last(key, value);
			return value;
		}
	}
}
