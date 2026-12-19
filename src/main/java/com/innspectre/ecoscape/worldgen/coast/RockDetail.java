package com.innspectre.ecoscape.worldgen.coast;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The block-detail pass on rock, after the terrain: used by world generation ({@link RockDetailFeature}, one chunk
 * at a time) and by the cliff preview command.
 *
 * <p>Beach columns (from the {@link CoastPlan}): sand over sandstone, out into the shallows and up to a few blocks
 * above sea level.
 *
 * <p>Coastal cliff columns (cliff plans near the coastline):
 * <ol>
 *   <li>the terrain's plain rock on the exposed face (and one block in) takes the style's layer for its height;</li>
 *   <li>sand left on a cliff top by the beach surface rules becomes grass and dirt;</li>
 *   <li>slabs and stairs on steps all the way up the face;</li>
 *   <li>upside-down slabs on the undersides of overhang edges;</li>
 *   <li>rubble at the foot: slabs, rock, cobblestone and gravel, waterlogged where under water.</li>
 * </ol>
 * Every other column with natural rock on top (mountains, crags, hills): slabs and stairs on 1-block steps of the
 * surface, at {@link #INLAND_DETAIL}.
 *
 * <p>Writes only inside {@code [minX, maxX] × [minZ, maxZ]}; reads one block around it.
 */
public final class RockDetail {
	/** Slab, stair and lip chances away from coastal cliffs (no rubble inland). */
	public static final CliffStyle.Detail INLAND_DETAIL = new CliffStyle.Detail(0.45F, 0.35F, 0.0F, 0.0F);
	private static final double RUBBLE_SCALE = 0.25;
	/** Cliff detail (layers, steps, lips, rubble) only this far inland of the coastline. */
	private static final double CLIFF_DETAIL_REACH = 40.0;
	/** Sand reaches this far behind the back of the beach (on the cut-back slope, below {@link #SAND_TOP}). */
	private static final double SAND_BEHIND = 12.0;
	/** Sand only up to this many blocks above sea level; higher ground behind a beach keeps its grass. */
	private static final int SAND_TOP = 4;
	private static final int SAND_DEPTH = 4;
	private static final int SANDSTONE_DEPTH = 2;

	/** What the coast does at each column. */
	@FunctionalInterface
	public interface ColumnSource {
		CoastPlan plan(int x, int z);
	}

	/** The usual source in a world: the same plan the terrain was shaped with. */
	public static ColumnSource worldSource(CoastField coast, CoastPlan.Landness landness, int seaLevel) {
		return (x, z) -> CoastPlan.compute(coast, landness, x, z, seaLevel);
	}

	/** Runs the pass over the area. Returns whether anything changed. */
	public static boolean decorate(WorldGenLevel level, int minX, int minZ, int maxX, int maxZ, int seaLevel,
			Heightmap.Types heightmap, ColumnSource source, RandomSource random) {
		boolean changed = false;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		CoastField.Column[] columns = new CoastField.Column[(maxX - minX + 1) * (maxZ - minZ + 1)];
		for (int z = minZ; z <= maxZ; z++) {
			for (int x = minX; x <= maxX; x++) {
				CoastPlan plan = source.plan(x, z);
				int index = (z - minZ) * (maxX - minX + 1) + x - minX;
				if (plan.kind() == CoastPlan.Kind.CLIFF && plan.d() <= CLIFF_DETAIL_REACH) {
					columns[index] = plan.column();
				} else if (plan.kind() == CoastPlan.Kind.BEACH
						&& plan.d() <= plan.beachWidth() + SAND_BEHIND) {
					changed |= sand(level, pos, x, z, level.getHeight(heightmap, x, z) - 1, seaLevel);
				}
			}
		}
		for (int z = minZ; z <= maxZ; z++) {
			for (int x = minX; x <= maxX; x++) {
				CoastField.Column column = columns[(z - minZ) * (maxX - minX + 1) + x - minX];
				int top = level.getHeight(heightmap, x, z) - 1;
				if (column != null) {
					int ceiling = Math.max(top, seaLevel + (int) Math.ceil(column.height())) + 1;
					changed |= recolour(level, pos, x, z, seaLevel - 10, ceiling, column, minX, minZ, maxX, maxZ);
					changed |= grassOnTop(level, pos, x, z, top, seaLevel);
				}
			}
		}
		for (int z = minZ; z <= maxZ; z++) {
			for (int x = minX; x <= maxX; x++) {
				CoastField.Column column = columns[(z - minZ) * (maxX - minX + 1) + x - minX];
				int top = level.getHeight(heightmap, x, z) - 1;
				if (column != null) {
					CliffStyle.Detail detail = column.style().detail();
					int ceiling = Math.max(top, seaLevel + (int) Math.ceil(column.height())) + 1;
					for (int y = seaLevel - 2; y <= ceiling; y++) {
						changed |= step(level, pos, x, y, z, detail, random);
					}
					for (int y = seaLevel + 2; y <= ceiling; y++) {
						changed |= lip(level, pos, x, y, z, detail, random);
					}
					changed |= rubble(level, pos, x, z, top, seaLevel, heightmap, column, detail, random);
				} else if (top >= seaLevel) {
					changed |= step(level, pos, x, top + 1, z, INLAND_DETAIL, random);
				}
			}
		}
		return changed;
	}

	/** Exposed plain rock (and the block behind it) takes the cliff's layer for its height. */
	private static boolean recolour(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int fromY,
			int toY, CoastField.Column column, int minX, int minZ, int maxX, int maxZ) {
		boolean changed = false;
		for (int y = fromY; y <= toY; y++) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			if (!RockBlocks.isBaseRock(state) || !exposed(level, x, y, z)) {
				continue;
			}
			changed |= setLayer(level, pos.set(x, y, z), column);
			for (Direction direction : Direction.values()) {
				int nx = x + direction.getStepX();
				int nz = z + direction.getStepZ();
				if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) {
					continue;
				}
				BlockPos behind = new BlockPos(nx, y + direction.getStepY(), nz);
				if (RockBlocks.isBaseRock(level.getBlockState(behind))) {
					changed |= setLayer(level, behind, column);
				}
			}
		}
		return changed;
	}

	private static boolean setLayer(WorldGenLevel level, BlockPos pos, CoastField.Column column) {
		Block block = column.layer(pos.getY()).block();
		if (level.getBlockState(pos).is(block)) {
			return false;
		}
		return level.setBlock(pos, block.defaultBlockState(), 2);
	}

	private static boolean exposed(WorldGenLevel level, int x, int y, int z) {
		for (Direction direction : Direction.values()) {
			BlockState neighbour = level.getBlockState(new BlockPos(x + direction.getStepX(), y + direction.getStepY(),
					z + direction.getStepZ()));
			if (neighbour.isAir() || !neighbour.getFluidState().isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A beach column: the top {@link #SAND_DEPTH} blocks become sand and the next {@link #SANDSTONE_DEPTH} sandstone,
	 * replacing soil, gravel, clay and plain rock (stopping at anything else, such as red sand or ores). Under water
	 * too, so the shallows are sandy.
	 */
	private static boolean sand(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top,
			int seaLevel) {
		if (top > seaLevel + SAND_TOP || top < seaLevel - 16) {
			return false;
		}
		boolean changed = false;
		for (int y = top; y > top - SAND_DEPTH - SANDSTONE_DEPTH; y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));
			Block block = y > top - SAND_DEPTH ? Blocks.SAND : Blocks.SANDSTONE;
			if (state.is(block)) {
				continue;
			}
			if (!state.is(BlockTags.DIRT) && !state.is(Blocks.GRAVEL) && !state.is(Blocks.CLAY)
					&& !RockBlocks.isBaseRock(state) && !state.is(Blocks.SAND) && !state.is(Blocks.SANDSTONE)) {
				break;
			}
			changed |= level.setBlock(pos, block.defaultBlockState(), 2);
		}
		return changed;
	}

	/** Beach sand on a cliff top (well above the sea) becomes grass with dirt under it. */
	private static boolean grassOnTop(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top,
			int seaLevel) {
		if (top < seaLevel + 5 || !level.getBlockState(pos.set(x, top, z)).is(Blocks.SAND)) {
			return false;
		}
		level.setBlock(pos, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
		for (int y = top - 1; y >= top - 4; y--) {
			BlockState below = level.getBlockState(pos.set(x, y, z));
			if (below.is(Blocks.SAND) || below.is(Blocks.SANDSTONE)) {
				level.setBlock(pos, Blocks.DIRT.defaultBlockState(), 2);
			}
		}
		return true;
	}

	/**
	 * A slab or stairs in the open block {@code (x, y, z)} if it sits on natural rock with rock beside it: stairs
	 * rising towards a single rock neighbour, a slab in a notch.
	 */
	private static boolean step(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z,
			CliffStyle.Detail detail, RandomSource random) {
		BlockState here = level.getBlockState(pos.set(x, y, z));
		boolean water = here.getFluidState().is(FluidTags.WATER) && here.getFluidState().isSource();
		if (!here.isAir() && !water) {
			return false;
		}
		BlockState below = level.getBlockState(pos.set(x, y - 1, z));
		if (!RockBlocks.isNaturalRock(below)) {
			return false;
		}
		BlockState above = level.getBlockState(pos.set(x, y + 1, z));
		if (!above.isAir() && above.getFluidState().isEmpty()) {
			return false;
		}
		Direction wall = null;
		Block wallRock = null;
		int walls = 0;
		for (Direction direction : Direction.Plane.HORIZONTAL) {
			pos.set(x + direction.getStepX(), y, z + direction.getStepZ());
			BlockState neighbour = level.getBlockState(pos);
			if (!neighbour.isAir() && neighbour.getFluidState().isEmpty()
					&& neighbour.isCollisionShapeFullBlock(level, pos)) {
				walls++;
				wall = direction;
				if (RockBlocks.isNaturalRock(neighbour)) {
					wallRock = neighbour.getBlock();
				}
			}
		}
		if (walls == 0) {
			return false;
		}
		Block rock = below.getBlock();
		BlockState placed = null;
		if (walls == 1 && random.nextFloat() < detail.stairs()) {
			placed = RockBlocks.stairs(rock, wall, water);
			if (placed == null && wallRock != null) {
				placed = RockBlocks.stairs(wallRock, wall, water);
			}
		}
		if (placed == null && random.nextFloat() < detail.slabs()) {
			placed = RockBlocks.slab(rock, false, water);
			if (placed == null && wallRock != null) {
				placed = RockBlocks.slab(wallRock, false, water);
			}
		}
		return placed != null && level.setBlock(pos.set(x, y, z), placed, 2);
	}

	/** The underside of an overhang's edge: a rock block with open air below and beside it becomes a top slab. */
	private static boolean lip(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int y, int z,
			CliffStyle.Detail detail, RandomSource random) {
		if (detail.lips() <= 0.0F) {
			return false;
		}
		BlockState here = level.getBlockState(pos.set(x, y, z));
		if (!RockBlocks.isNaturalRock(here) || !level.getBlockState(pos.set(x, y - 1, z)).isAir()
				|| !RockBlocks.isNaturalRock(level.getBlockState(pos.set(x, y + 1, z)))) {
			return false;
		}
		boolean openSide = false;
		for (Direction direction : Direction.Plane.HORIZONTAL) {
			if (level.getBlockState(pos.set(x + direction.getStepX(), y, z + direction.getStepZ())).isAir()) {
				openSide = true;
				break;
			}
		}
		if (!openSide || random.nextFloat() >= detail.lips()) {
			return false;
		}
		BlockState slab = RockBlocks.slab(here.getBlock(), true, false);
		return slab != null && level.setBlock(pos.set(x, y, z), slab, 2);
	}

	/** Loose rock on the shore or sea floor at the foot of a cliff. */
	private static boolean rubble(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int top,
			int seaLevel, Heightmap.Types heightmap, CoastField.Column column, CliffStyle.Detail detail,
			RandomSource random) {
		if (top > seaLevel || random.nextFloat() >= detail.rubble() * RUBBLE_SCALE) {
			return false;
		}
		boolean nearWall = false;
		for (int distance = 1; distance <= 3 && !nearWall; distance++) {
			for (Direction direction : Direction.Plane.HORIZONTAL) {
				if (level.getHeight(heightmap, x + direction.getStepX() * distance,
						z + direction.getStepZ() * distance) - 1 >= seaLevel + 5) {
					nearWall = true;
					break;
				}
			}
		}
		if (!nearWall) {
			return false;
		}
		BlockState spot = level.getBlockState(pos.set(x, top + 1, z));
		boolean water = spot.getFluidState().is(FluidTags.WATER);
		if (!spot.isAir() && !(water && spot.getFluidState().isSource())) {
			return false;
		}
		Block rock = column.layer(top + 1).block();
		float roll = random.nextFloat();
		BlockState placed;
		if (roll < 0.4F) {
			placed = RockBlocks.slab(rock, false, water);
		} else if (roll < 0.65F) {
			placed = rock.defaultBlockState();
		} else if (roll < 0.85F) {
			placed = (water ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE).defaultBlockState();
		} else {
			return level.setBlock(pos.set(x, top, z), Blocks.GRAVEL.defaultBlockState(), 2);
		}
		return placed != null && level.setBlock(pos.set(x, top + 1, z), placed, 2);
	}

	private RockDetail() {
	}
}
