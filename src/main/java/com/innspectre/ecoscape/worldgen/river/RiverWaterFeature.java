package com.innspectre.ecoscape.worldgen.river;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.density.ContinentMapFunction;
import com.innspectre.ecoscape.worldgen.relief.ReliefMap;
import com.innspectre.ecoscape.worldgen.relief.RiverNetwork;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.material.Fluids;

/**
 * {@code ecoscape:river_water}: fills the relief map's river channels and lakes with water, over one chunk, after the
 * terrain ({@code ecoscape:rivers} has carved the channels). Water goes into air from the water's top down to the
 * bed; the bed gets gravel, sand, clay or mud. Where the water steps down (riffles, small falls) the top water is
 * ticked so it flows on. Vanilla's freezing later turns it to ice in cold biomes. Does nothing without a relief map.
 */
public final class RiverWaterFeature implements Feature {
	public static final MapCodec<RiverWaterFeature> CODEC = MapCodec.unit(new RiverWaterFeature());
	public static final ResourceKey<Feature> FEATURE_KEY = ResourceKey.create(Registries.FEATURE,
			Ecoscape.id("river_water"));
	public static final ResourceKey<PlacedFeature> PLACED_FEATURE_KEY = ResourceKey.create(Registries.PLACED_FEATURE,
			Ecoscape.id("river_water"));
	/** Mud flats: ground up to this many blocks above the estuary's water. */
	private static final int MUDFLAT_ABOVE = 2;
	/** How far below the water's top the fill may reach (deepest channel 5, lakes deeper). */
	private static final int MAX_FILL = 48;

	private record Cached(RandomState state, ReliefMap relief) {
	}

	private static volatile Cached cached;

	public static void register() {
		Registry.register(BuiltInRegistries.FEATURE_TYPE, Ecoscape.id("river_water"), CODEC);
	}

	@Override
	public MapCodec<RiverWaterFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator chunkGenerator, RandomSource random, BlockPos origin) {
		ReliefMap relief = relief(level, chunkGenerator);
		if (relief == null) {
			return false;
		}
		RiverNetwork rivers = relief.rivers();
		int seaLevel = chunkGenerator.getSeaLevel();
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int minY = level.getMinY();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean changed = false;
		int[] tops = new int[256];
		for (int dz = 0; dz < 16; dz++) {
			for (int dx = 0; dx < 16; dx++) {
				int x = minX + dx;
				int z = minZ + dz;
				RiverNetwork.Column column = rivers.column(x, z, seaLevel);
				tops[dz * 16 + dx] = Integer.MIN_VALUE;
				if (!column.water) {
					if (column.mudflat) {
						changed |= mudflat(level, pos, x, z, column.mudflatTop, minY, random);
					}
					continue;
				}
				int top = column.waterTop;
				boolean lake = column.lake;
				boolean estuary = column.estuary;
				float across = column.across;
				float steep = column.steep;
				int filled = 0;
				for (int y = top - 1; y >= Math.max(minY, top - MAX_FILL); y--) {
					pos.set(x, y, z);
					BlockState state = level.getBlockState(pos);
					if (state.isAir()) {
						level.setBlock(pos, Blocks.WATER.defaultBlockState(), 2);
						filled++;
						continue;
					}
					if (state.getFluidState().is(Fluids.WATER)) {
						continue;
					}
					if (filled > 0 || y < top - 1) {
						Block bed = bed(lake, estuary, across, steep, top - y, random);
						if (bed != null && isNaturalGround(state)) {
							level.setBlock(pos, bed.defaultBlockState(), 2);
						}
					}
					break;
				}
				if (filled > 0) {
					tops[dz * 16 + dx] = top;
					changed = true;
				}
			}
		}
		// Steps: top water next to air at the same height flows on (down the next riffle or fall).
		for (int dz = 0; dz < 16; dz++) {
			for (int dx = 0; dx < 16; dx++) {
				int top = tops[dz * 16 + dx];
				if (top == Integer.MIN_VALUE) {
					continue;
				}
				pos.set(minX + dx, top - 1, minZ + dz);
				for (Direction direction : Direction.Plane.HORIZONTAL) {
					BlockPos side = pos.relative(direction);
					if (level.getBlockState(side).isAir()) {
						level.scheduleTick(pos.immutable(), Fluids.WATER, 0);
						break;
					}
				}
			}
		}
		return changed;
	}

	/**
	 * An estuary bank by the water: the top two blocks of natural ground within a few blocks above the water become mud
	 * (some sand and clay), and the grass on it goes.
	 */
	private static boolean mudflat(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int waterTop,
			int minY, RandomSource random) {
		// From just above the highest mud flat down: the ground's surface must be below the start (open above it).
		boolean open = false;
		for (int y = waterTop + MUDFLAT_ABOVE + 1; y >= Math.max(minY, waterTop - 4); y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			if (state.isAir() || !state.getFluidState().isEmpty() || state.canBeReplaced()) {
				if (!state.isAir() && state.getFluidState().isEmpty()) {
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
				}
				open = true;
				continue;
			}
			if (!open || !isNaturalGround(state)) {
				return false;
			}
			boolean changed = false;
			for (int k = 0; k < 2; k++) {
				BlockState at = level.getBlockState(pos.set(x, y - k, z));
				if (!isNaturalGround(at)) {
					break;
				}
				float roll = random.nextFloat();
				Block block = roll < 0.7F ? Blocks.MUD : roll < 0.9F ? Blocks.SAND : Blocks.CLAY;
				changed |= level.setBlock(pos, block.defaultBlockState(), 2);
			}
			return changed;
		}
		return false;
	}

	/** The bed block for water this deep: gravel in fast upland streams, sand and gravel in lowland rivers, clay and
	 * mud in lakes and slow water, mud flats in estuaries; {@code null} keeps what is there. */
	private static Block bed(boolean lake, boolean estuary, float across, float steep, int depth,
			RandomSource random) {
		float roll = random.nextFloat();
		if (estuary) {
			// Mud flats at the edges, sand and mud in the channel.
			if (across > 0.6F) {
				return roll < 0.65F ? Blocks.MUD : roll < 0.9F ? Blocks.SAND : Blocks.CLAY;
			}
			return roll < 0.5F ? Blocks.SAND : roll < 0.8F ? Blocks.MUD : Blocks.GRAVEL;
		}
		if (lake) {
			if (depth <= 2) {
				return roll < 0.5F ? Blocks.SAND : roll < 0.8F ? Blocks.GRAVEL : null;
			}
			return roll < 0.45F ? Blocks.MUD : roll < 0.75F ? Blocks.CLAY : Blocks.GRAVEL;
		}
		if (steep > 0.6F) {
			return roll < 0.75F ? Blocks.GRAVEL : null;
		}
		if (across > 0.7F) {
			return roll < 0.45F ? Blocks.SAND : roll < 0.6F ? Blocks.MUD : null;
		}
		return roll < 0.5F ? Blocks.GRAVEL : roll < 0.85F ? Blocks.SAND : Blocks.CLAY;
	}

	private static boolean isNaturalGround(BlockState state) {
		return state.is(BlockTags.SUBSTRATE_OVERWORLD) || state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL)
				|| state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.CLAY)
				|| state.is(BlockTags.TERRACOTTA) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.SANDSTONE);
	}

	/** The world's relief map ({@code null}: not a finite Ecoscape world). */
	private static ReliefMap relief(WorldGenLevel level, ChunkGenerator chunkGenerator) {
		if (!(chunkGenerator instanceof NoiseBasedChunkGenerator generator)) {
			return null;
		}
		RandomState state = level.getLevel().getChunkSource().randomState();
		Cached current = cached;
		if (current == null || current.state() != state) {
			DensitySampler continents = state.getSampler(generator.generatorSettings().value().noiseRouter()
					.continents());
			current = new Cached(state, ContinentMapFunction.reliefOf(continents));
			cached = current;
		}
		return current.relief();
	}
}
