package com.innspectre.ecoscape.worldgen.density;

import com.innspectre.ecoscape.worldgen.relief.ReliefMap;
import com.innspectre.ecoscape.worldgen.relief.RiverNetwork;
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
 * {@code ecoscape:rivers}: carves the relief map's rivers into the terrain, block by block (not interpolated, so
 * brooks one block wide stay sharp), and shapes their banks and lake rims (see {@link RiverNetwork}). The water
 * itself is filled in afterwards by {@code ecoscape:river_water}. Without a relief map it compiles to {@code input}.
 *
 * <ul>
 *   <li>Channel: air from the bed up.</li>
 *   <li>Banks: no higher than the bank profile (floodplain or cut bank); solid up to the water's top near the
 *   channel, so the water never spills.</li>
 *   <li>Lake rims: solid up to the lake's surface.</li>
 * </ul>
 * Raised ground (banks, rims) only reaches {@link #RAISE_DEPTH} blocks down, so caves below are left alone.
 */
public record RiverFunction(DensityFunction input, DensityFunction continents, int seaLevel)
		implements DensityFunction {
	public static final MapCodec<RiverFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("input").forGetter(RiverFunction::input),
			DensityFunction.CODEC.fieldOf("continents").forGetter(RiverFunction::continents),
			Codec.INT.fieldOf("sea_level").forGetter(RiverFunction::seaLevel)
	).apply(i, RiverFunction::new));

	/** Density change per block of the carving and raising planes. */
	private static final float SLOPE = 0.3F;
	private static final int RAISE_DEPTH = 6;

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler inputSampler = input.compileSampler(context);
		ReliefMap relief = ContinentMapFunction.reliefOf(continents.compileSampler(context));
		return relief == null ? inputSampler : new Sampler(inputSampler, relief.rivers(), seaLevel);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newInput = rule.rewrite(input);
		DensityFunction newContinents = rule.rewrite(continents);
		return newInput == input && newContinents == continents ? this
				: new RiverFunction(newInput, newContinents, seaLevel);
	}

	@Override
	public Interval range() {
		return Interval.encapsulating(input.range(), Interval.of(-64.0F, 64.0F));
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return AXIS_X | AXIS_Y | AXIS_Z;
	}

	@Override
	public MapCodec<RiverFunction> codec() {
		return CODEC;
	}

	/** The carving rule for one block (Minecraft-free, for tests). */
	static float shape(float density, int y, int floorTop, int capTop, int leveeTop) {
		float d = density;
		if (floorTop != Integer.MAX_VALUE) {
			d = Math.min(d, (floorTop - 0.5F - y) * SLOPE);
		}
		if (capTop != Integer.MAX_VALUE) {
			d = Math.min(d, (capTop - 0.5F - y) * SLOPE);
		}
		if (leveeTop != Integer.MIN_VALUE && y > leveeTop - RAISE_DEPTH) {
			d = Math.max(d, (leveeTop + 0.5F - y) * SLOPE);
		}
		return d;
	}

	private record Sampler(DensitySampler input, RiverNetwork rivers, int seaLevel) implements DensitySampler {
		@Override
		public void sampleVolume(SamplerContext context, DensityBuffer outputBuffer, DensityVolume volume) {
			input.sampleVolume(context, outputBuffer, volume);
			for (int z = 0; z < volume.sizeZ(); z++) {
				for (int x = 0; x < volume.sizeX(); x++) {
					int slot = lookup(volume.blockX(x), volume.blockZ(z));
					ColumnCache cache = CACHE.get();
					if (!cache.any[slot]) {
						continue;
					}
					int floorTop = cache.floorTop[slot];
					int capTop = cache.capTop[slot];
					int leveeTop = cache.leveeTop[slot];
					for (int y = 0; y < volume.sizeY(); y++) {
						int index = volume.indexUnchecked(x, y, z);
						outputBuffer.set(index,
								shape(outputBuffer.get(index), volume.blockY(y), floorTop, capTop, leveeTop));
					}
				}
			}
		}

		@Override
		public float sampleValue(SamplerContext context, int blockX, int blockY, int blockZ) {
			float base = input.sampleValue(context, blockX, blockY, blockZ);
			int slot = lookup(blockX, blockZ);
			ColumnCache cache = CACHE.get();
			return cache.any[slot]
					? shape(base, blockY, cache.floorTop[slot], cache.capTop[slot], cache.leveeTop[slot]) : base;
		}

		/** The cache slot holding column {@code (x, z)}, filled from the network if it isn't there. */
		private int lookup(int x, int z) {
			ColumnCache cache = CACHE.get();
			long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
			long h = key * 0x9E3779B97F4A7C15L;
			int slot = (int) (h >>> (64 - ColumnCache.BITS));
			if (cache.owner[slot] != this || cache.keys[slot] != key) {
				RiverNetwork.Column column = rivers.column(x, z, seaLevel);
				cache.owner[slot] = this;
				cache.keys[slot] = key;
				cache.any[slot] = column.any();
				cache.floorTop[slot] = column.floorTop;
				cache.capTop[slot] = column.capTop;
				cache.leveeTop[slot] = column.leveeTop;
			}
			return slot;
		}
	}

	/** Per-thread direct-mapped cache of column lookups (density is sampled column by column, slice by slice). */
	private static final ThreadLocal<ColumnCache> CACHE = ThreadLocal.withInitial(ColumnCache::new);

	private static final class ColumnCache {
		static final int BITS = 12;
		static final int SIZE = 1 << BITS;
		final Object[] owner = new Object[SIZE];
		final long[] keys = new long[SIZE];
		final boolean[] any = new boolean[SIZE];
		final int[] floorTop = new int[SIZE];
		final int[] capTop = new int[SIZE];
		final int[] leveeTop = new int[SIZE];
	}
}
