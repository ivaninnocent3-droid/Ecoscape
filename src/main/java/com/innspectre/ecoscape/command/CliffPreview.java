package com.innspectre.ecoscape.command;

import com.innspectre.ecoscape.worldgen.coast.CliffStyle;
import com.innspectre.ecoscape.worldgen.coast.CoastField;
import com.innspectre.ecoscape.worldgen.coast.CoastPlan;
import com.innspectre.ecoscape.worldgen.coast.RockDetail;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * {@code /ecoscape cliff <style>}: builds a stretch of coast with one cliff style in front of the player, using the
 * same shape ({@link CoastField.Column}) and detail ({@link RockDetail}) code as world generation. The player stands
 * in the shallows, the face is {@link #SEA_WIDTH} blocks ahead, and the land runs on behind it. The sea surface is
 * at the player's feet. Meant for a flat creative test world: it clears its own box.
 */
final class CliffPreview {
	/** Along the coast. */
	static final int LENGTH = 80;
	/** Open water between the player and the coastline. */
	static final int SEA_WIDTH = 30;
	/** Land behind the coastline. */
	static final int LAND_WIDTH = 60;
	private static final int BELOW = 14;
	private static final int ABOVE = 10;

	/** The area built, in world coordinates. */
	record Result(int minX, int minZ, int maxX, int maxZ, int maxHeight) {
	}

	static Result build(ServerLevel level, BlockPos feet, Direction facing, CliffStyle style) {
		int seaLevel = feet.getY();
		CoastField coast = new CoastField(level.getSeed(), WorldPeriod.NONE);
		Direction side = facing.getClockWise();
		int maxHeight = style.maxHeight() + 4;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int minX = Integer.MAX_VALUE;
		int minZ = Integer.MAX_VALUE;
		int maxX = Integer.MIN_VALUE;
		int maxZ = Integer.MIN_VALUE;

		for (int forward = 0; forward < SEA_WIDTH + LAND_WIDTH; forward++) {
			double d = forward - SEA_WIDTH;
			for (int lateral = -LENGTH / 2; lateral < LENGTH / 2; lateral++) {
				int x = feet.getX() + facing.getStepX() * forward + side.getStepX() * lateral;
				int z = feet.getZ() + facing.getStepZ() * forward + side.getStepZ() * lateral;
				minX = Math.min(minX, x);
				minZ = Math.min(minZ, z);
				maxX = Math.max(maxX, x);
				maxZ = Math.max(maxZ, z);
				CoastField.Column column = coast.column(style, x, z, seaLevel);
				double top = column.top(d);
				// Plain coast underneath: a sea floor sloping down from the shore, low land behind it.
				int ground = d < 0 ? seaLevel - 3 - (int) Math.min(5.0, -d / 5.0) : seaLevel + 1;
				int highest = Integer.MIN_VALUE;
				for (int y = seaLevel - BELOW; y <= seaLevel + maxHeight + ABOVE; y++) {
					boolean rock;
					if (d < column.face(y)) {
						rock = y < seaLevel - 4 && y <= ground;
					} else {
						rock = y < top || y <= ground;
					}
					BlockState state = rock ? Blocks.STONE.defaultBlockState()
							: y < seaLevel ? Blocks.WATER.defaultBlockState() : Blocks.AIR.defaultBlockState();
					level.setBlock(pos.set(x, y, z), state, 2);
					if (rock) {
						highest = y;
					}
				}
				// A grass top, as the surface rules would give, wherever the top is above the sea.
				if (highest >= seaLevel) {
					level.setBlock(pos.set(x, highest, z), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
					for (int y = highest - 1; y >= highest - 2; y--) {
						if (level.getBlockState(pos.set(x, y, z)).is(Blocks.STONE)) {
							level.setBlock(pos, Blocks.DIRT.defaultBlockState(), 2);
						}
					}
				}
			}
		}

		// The detail pass treats every column of the strip as cliff coast.
		RandomSource random = RandomSource.create(level.getSeed() ^ feet.asLong());
		RockDetail.decorate(level, minX, minZ, maxX, maxZ, seaLevel, Heightmap.Types.OCEAN_FLOOR,
				(x, z) -> CoastPlan.cliffOnly(coast.column(style, x, z, seaLevel)), random);
		return new Result(minX, minZ, maxX, maxZ, maxHeight);
	}

	private CliffPreview() {
	}
}
