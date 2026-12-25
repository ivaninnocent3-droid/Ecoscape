package com.innspectre.ecoscape.worldgen.coast;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.biome.EcoscapeBiomes;
import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.mojang.serialization.MapCodec;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * {@code ecoscape:rock_pools}: the rocky shallows in front of a rocky shore, over one chunk, in the biome's
 * underwater columns only (the beach behind stays sand). A first version, to be worked on:
 * <ul>
 *   <li><b>Local rock</b>: the shallow floor becomes the region's rock ({@link Geology}: slate,
 *   grey stone, granite or limestone, from {@link ReliefCoast#geology}), with sand and gravel pockets on the deeper
 *   floor.</li>
 *   <li><b>Rock lines</b> in some stretches: the upturned edges of the rock beds, parallel lines along the beds'
 *   strike ({@link ReliefCoast#strike}), broken into reefs, standing up to two blocks out of the water.</li>
 *   <li><b>Boulders</b> scattered in the shallows, half in the water.</li>
 *   <li><b>Ores</b> showing in the rock: copper (in slate and granite, as on Cornish and Irish shores) and iron
 *   (ironstone, mostly in limestone), a little of each.</li>
 * </ul>
 * Runs after the rock detail and river water (local modifications), so the shore it starts from is final.
 */
public final class RockPoolsFeature implements Feature {
	public static final MapCodec<RockPoolsFeature> CODEC = MapCodec.unit(new RockPoolsFeature());
	public static final ResourceKey<Feature> FEATURE_KEY = ResourceKey.create(Registries.FEATURE,
			Ecoscape.id("rock_pools"));
	public static final ResourceKey<PlacedFeature> PLACED_FEATURE_KEY = ResourceKey.create(Registries.PLACED_FEATURE,
			Ecoscape.id("rock_pools"));

	/** Columns this far below the water's surface are left alone (and dry ones: the beach stays sand). */
	private static final int MAX_BELOW = 10;
	/** Blocks of the surface turned to local rock. */
	private static final int RESTONE_DEPTH = 3;
	/** Floor at least this deep gets sand and gravel pockets. */
	private static final int POCKET_DEPTH = 2;
	private static final float GRAVEL = 0.28F;
	private static final float SAND = 0.12F;

	/** Rock lines: stretches with lines, the gaps in them, and their spacing per rock type. */
	private static final double LINES_PRESENT = -0.1;
	private static final double LINE_GAPS = -0.35;
	private static final double LINE_WARP = 3.0;
	/** Lines and boulders stand in water at most this deep. */
	private static final int MAX_STANDING_DEPTH = 5;

	private static final float BOULDER = 0.045F;
	private static final float BIG_BOULDER = 0.35F;


	/** Regional rock types with their stones (weights) and ore chances per exposed block. */
	enum Geology {
		SLATE(new Block[] {Blocks.DEEPSLATE, Blocks.TUFF, Blocks.COBBLED_DEEPSLATE, Blocks.ANDESITE},
				new int[] {40, 35, 15, 10}, 0.022F, 0.006F),
		GREY(new Block[] {Blocks.STONE, Blocks.ANDESITE, Blocks.COBBLESTONE, Blocks.TUFF},
				new int[] {45, 35, 10, 10}, 0.012F, 0.010F),
		GRANITE(new Block[] {Blocks.GRANITE, Blocks.STONE, Blocks.ANDESITE, Blocks.DIORITE},
				new int[] {50, 25, 15, 10}, 0.025F, 0.006F),
		LIMESTONE(new Block[] {Blocks.CALCITE, Blocks.DIORITE, Blocks.STONE, Blocks.ANDESITE},
				new int[] {40, 25, 25, 10}, 0.004F, 0.015F);

		private final Block[] stones;
		private final int[] weights;
		private final int total;
		private final float copper;
		private final float iron;

		Geology(Block[] stones, int[] weights, float copper, float iron) {
			this.stones = stones;
			this.weights = weights;
			int sum = 0;
			for (int weight : weights) {
				sum += weight;
			}
			this.total = sum;
			this.copper = copper;
			this.iron = iron;
		}

		/** Bands of {@link ReliefCoast#geology}. */
		static Geology at(double value) {
			return value < 0.3 ? SLATE : value < 0.5 ? GREY : value < 0.75 ? GRANITE : LIMESTONE;
		}

		/** Rock-line spacing, blocks: thin slate beds close together, granite joints far apart. */
		double lineSpacing() {
			return switch (this) {
				case SLATE -> 5.0;
				case GREY -> 7.0;
				case GRANITE -> 9.0;
				case LIMESTONE -> 6.0;
			};
		}

		/** A block of this rock, now and then an ore (exposed: these blocks are at the surface). */
		BlockState stone(RandomSource random) {
			int roll = random.nextInt(total);
			Block stone = stones[stones.length - 1];
			for (int i = 0; i < stones.length; i++) {
				roll -= weights[i];
				if (roll < 0) {
					stone = stones[i];
					break;
				}
			}
			float ore = random.nextFloat();
			boolean deep = stone == Blocks.DEEPSLATE || stone == Blocks.COBBLED_DEEPSLATE || stone == Blocks.TUFF;
			if (ore < copper) {
				return (deep ? Blocks.DEEPSLATE_COPPER_ORE : Blocks.COPPER_ORE).defaultBlockState();
			}
			if (ore < copper + iron) {
				return (deep ? Blocks.DEEPSLATE_IRON_ORE : Blocks.IRON_ORE).defaultBlockState();
			}
			return stone.defaultBlockState();
		}
	}

	/** The feature's noises for one coast (rebuilt when the world changes). */
	private record Noises(ReliefCoast coast, PeriodicGradientNoise lines, PeriodicGradientNoise warp,
			PeriodicGradientNoise gaps, PeriodicGradientNoise lineHeight) {
		static Noises of(ReliefCoast coast) {
			long seed = coast.seed();
			return new Noises(coast,
					new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 211), 120.0, coast.period()),
					new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 223), 30.0, coast.period()),
					new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 227), 9.0, coast.period()),
					new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 229), 14.0, coast.period()));
		}
	}

	private static volatile Noises noises;

	public static void register() {
		Identifier id = Ecoscape.id("rock_pools");
		if (!BuiltInRegistries.FEATURE_TYPE.containsKey(id)) {
			Registry.register(BuiltInRegistries.FEATURE_TYPE, id, CODEC);
		}
	}

	@Override
	public MapCodec<RockPoolsFeature> codec() {
		return CODEC;
	}

	@Override
	public boolean place(WorldGenLevel level, ChunkGenerator chunkGenerator, RandomSource random, BlockPos origin) {
		ReliefCoast coast = RockDetailFeature.reliefCoast(level, chunkGenerator);
		if (coast == null) {
			return false;
		}
		Noises noise = noises;
		if (noise == null || noise.coast() != coast) {
			noise = Noises.of(coast);
			noises = noise;
		}
		int minX = origin.getX() & ~15;
		int minZ = origin.getZ() & ~15;
		int seaLevel = chunkGenerator.getSeaLevel();
		int waterTop = seaLevel - 1;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		// The columns in the biome, their surface (before this feature) and rock type.
		int[] tops = new int[256];
		Geology[] rock = new Geology[256];
		for (int dz = 0; dz < 16; dz++) {
			for (int dx = 0; dx < 16; dx++) {
				int x = minX + dx;
				int z = minZ + dz;
				int i = dz * 16 + dx;
				int top = level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) - 1;
				// Only under water: the beach behind stays sand (in-game test 9).
				if (top >= waterTop || top < waterTop - MAX_BELOW
						|| !level.getBiome(pos.set(x, seaLevel, z)).is(EcoscapeBiomes.ROCK_POOLS)) {
					continue;
				}
				tops[i] = top;
				// Borders between rock types interleave over a few blocks.
				rock[i] = Geology.at(coast.geology(x, z) + 0.08 * (hash(x, z) - 0.5));
			}
		}

		boolean changed = false;
		for (int i = 0; i < 256; i++) {
			if (rock[i] != null) {
				changed |= restone(level, pos, minX + (i & 15), minZ + (i >> 4), tops[i], waterTop, rock[i], random);
			}
		}
		boolean[] raised = new boolean[256];
		for (int i = 0; i < 256; i++) {
			if (rock[i] == null) {
				continue;
			}
			int x = minX + (i & 15);
			int z = minZ + (i >> 4);
			int lineTop = lineTop(noise, x, z, waterTop, rock[i]);
			if (lineTop > tops[i] && waterTop - tops[i] <= MAX_STANDING_DEPTH) {
				raised[i] = pile(level, pos, x, z, tops[i] + 1, lineTop, rock[i], random);
				changed |= raised[i];
			} else if (waterTop - tops[i] >= 0 && waterTop - tops[i] <= MAX_STANDING_DEPTH
					&& random.nextFloat() < BOULDER) {
				changed |= boulder(level, pos, x, z, waterTop, rock[i], random);
				raised[i] = true;
			}
		}
		return changed;
	}

	/** The surface's top blocks become the local rock; the deeper floor gets sand and gravel pockets. */
	private static boolean restone(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top,
			int waterTop, Geology rock, RandomSource random) {
		boolean changed = false;
		// From two above the frozen heightmap (the rock detail's boulders) down.
		for (int y = top + 2; y > top - RESTONE_DEPTH; y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			if (!isShoreGround(state)) {
				continue;
			}
			BlockState next = rock.stone(random);
			if (y == top && waterTop - top >= POCKET_DEPTH) {
				float roll = random.nextFloat();
				next = roll < GRAVEL ? Blocks.GRAVEL.defaultBlockState()
						: roll < GRAVEL + SAND ? Blocks.SAND.defaultBlockState() : next;
			}
			changed |= level.setBlock(pos, next, 2);
		}
		return changed;
	}

	/**
	 * The top of a rock line at the column, or {@link Integer#MIN_VALUE} for none. Lines run along the strike, a
	 * spacing apart (warped so they wander a little), one to two blocks wide, with gaps; their tops stand up to two
	 * blocks out of the water, lower at their edges.
	 */
	private static int lineTop(Noises noise, int x, int z, int waterTop, Geology rock) {
		if (noise.lines().sample(x, z) < LINES_PRESENT) {
			return Integer.MIN_VALUE;
		}
		double strike = noise.coast().strike(x, z);
		// Across the strike: the lines are where this is near a multiple of the spacing.
		double across = -x * Math.sin(strike) + z * Math.cos(strike) + LINE_WARP * noise.warp().sample(x, z);
		double spacing = rock.lineSpacing();
		double t = across / spacing;
		double off = Math.abs(t - Math.rint(t)) * spacing;
		double width = 0.6 + 0.5 * (0.5 + 0.5 * noise.lineHeight().sample(x + 977, z));
		if (off > width || noise.gaps().sample(x, z) < LINE_GAPS) {
			return Integer.MIN_VALUE;
		}
		double height = 1.0 + noise.lineHeight().sample(x, z) - 0.8 * off;
		return waterTop + (int) Math.round(Math.clamp(height, -1.0, 2.0));
	}

	/** A boulder in the shallows, its top at the water's surface or a block above: half in the water. */
	private static boolean boulder(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int waterTop,
			Geology rock, RandomSource random) {
		int radius = random.nextFloat() < BIG_BOULDER ? 2 : 1;
		int top = waterTop + random.nextInt(2) + (radius == 2 ? 1 : 0);
		boolean changed = false;
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				int d2 = dx * dx + dz * dz;
				if (d2 > radius * radius + (radius == 1 ? 0 : 1)) {
					continue;
				}
				// Lower towards the edge, and ragged.
				int columnTop = top - (d2 >= radius * radius ? 1 : 0) - (random.nextFloat() < 0.25F ? 1 : 0);
				int floor = floor(level, pos, x + dx, z + dz, top);
				if (floor != Integer.MIN_VALUE) {
					changed |= pile(level, pos, x + dx, z + dz, floor + 1, columnTop, rock, random);
				}
			}
		}
		return changed;
	}

	/** The highest solid block of a column below {@code from}, at most {@link #MAX_BELOW} down. */
	private static int floor(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int from) {
		for (int y = from; y >= from - MAX_BELOW - 2; y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			if (!state.isAir() && !state.is(Blocks.WATER) && !state.is(Blocks.SEAGRASS)
					&& !state.is(Blocks.TALL_SEAGRASS)) {
				return state.isSolid() ? y : Integer.MIN_VALUE;
			}
		}
		return Integer.MIN_VALUE;
	}

	/** Rock from {@code from} up to {@code to}, through water, seagrass and air only. */
	private static boolean pile(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int from, int to,
			Geology rock, RandomSource random) {
		boolean changed = false;
		for (int y = from; y <= to; y++) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			if (!state.isAir() && !state.is(Blocks.WATER) && !state.is(Blocks.SEAGRASS)
					&& !state.is(Blocks.TALL_SEAGRASS)) {
				break;
			}
			if (state.is(Blocks.TALL_SEAGRASS)) {
				// Don't leave half a plant.
				level.setBlock(pos.set(x, y + 1, z), Blocks.WATER.defaultBlockState(), 2);
				pos.set(x, y, z);
			}
			changed |= level.setBlock(pos, rock.stone(random), 2);
		}
		return changed;
	}

	/** Ground the shore pass may turn to rock: natural stone, soil, sand, gravel, clay and loose cobbles. */
	private static boolean isShoreGround(BlockState state) {
		return RockBlocks.isNaturalRock(state) || state.is(BlockTags.SUBSTRATE_OVERWORLD) || state.is(BlockTags.SAND)
				|| state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY) || state.is(Blocks.COBBLED_DEEPSLATE)
				|| state.is(Blocks.COPPER_ORE) || state.is(Blocks.IRON_ORE);
	}

	private static double hash(int x, int z) {
		long h = x * 0x9E3779B97F4A7C15L ^ z * 0xC2B2AE3D27D4EB4FL;
		h ^= h >>> 29;
		h *= 0xBF58476D1CE4E5B9L;
		h ^= h >>> 32;
		return (h & 0xFFFFFF) / (double) 0x1000000;
	}
}
