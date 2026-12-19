package com.innspectre.ecoscape.worldgen.coast;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Which blocks count as natural rock for the detail pass, and each rock's slab and stairs.
 *
 * <p>A rock's slab and stairs are {@code <id>_slab} / {@code <id>_stairs} when they exist; rocks without their own
 * use the closest-looking family ({@link #FAMILY}); rocks with neither get no slab or stair detail.
 */
public final class RockBlocks {
	/** The terrain's own rock, which coastal cliffs recolour with their layers. */
	private static final Set<Block> BASE_ROCK = Set.of(Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE,
			Blocks.TUFF, Blocks.DEEPSLATE);

	/** Natural rock that can get slabs and stairs on its steps (plus every cliff style's layer blocks). */
	private static final Set<Block> NATURAL_ROCK = Set.of(Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE,
			Blocks.ANDESITE, Blocks.TUFF, Blocks.DEEPSLATE, Blocks.CALCITE, Blocks.SANDSTONE, Blocks.RED_SANDSTONE,
			Blocks.SMOOTH_SANDSTONE, Blocks.SMOOTH_RED_SANDSTONE, Blocks.SMOOTH_BASALT, Blocks.BASALT,
			Blocks.PACKED_MUD, Blocks.COBBLESTONE, Blocks.MOSSY_COBBLESTONE, Blocks.BLACKSTONE, Blocks.DRIPSTONE_BLOCK);

	/** Rocks without a slab of their own: the family whose slab and stairs look closest. */
	private static final Map<String, String> FAMILY = Map.of(
			"deepslate", "cobbled_deepslate",
			"calcite", "polished_diorite",
			"smooth_basalt", "polished_deepslate",
			"basalt", "polished_deepslate",
			"polished_basalt", "polished_deepslate",
			"packed_mud", "mud_brick",
			"dripstone_block", "tuff");

	private record Shapes(Optional<Block> slab, Optional<Block> stairs) {
	}

	private static final Map<Block, Shapes> SHAPES = new ConcurrentHashMap<>();

	public static boolean isBaseRock(BlockState state) {
		return BASE_ROCK.contains(state.getBlock());
	}

	public static boolean isNaturalRock(BlockState state) {
		Block block = state.getBlock();
		if (NATURAL_ROCK.contains(block)) {
			return true;
		}
		for (CliffStyle style : CliffStyles.current().styles()) {
			for (CliffStyle.Layer layer : style.layers()) {
				if (layer.block() == block) {
					return true;
				}
			}
		}
		return false;
	}

	/** A bottom (or top) slab of this rock, waterlogged if asked, or {@code null} if there is none. */
	public static BlockState slab(Block rock, boolean top, boolean waterlogged) {
		return shapes(rock).slab().map(block -> {
			BlockState state = block.defaultBlockState();
			if (state.hasProperty(SlabBlock.TYPE)) {
				state = state.setValue(SlabBlock.TYPE, top
						? net.minecraft.world.level.block.state.properties.SlabType.TOP
						: net.minecraft.world.level.block.state.properties.SlabType.BOTTOM);
			}
			if (state.hasProperty(SlabBlock.WATERLOGGED)) {
				state = state.setValue(SlabBlock.WATERLOGGED, waterlogged);
			}
			return state;
		}).orElse(null);
	}

	/** Bottom stairs of this rock rising towards {@code facing}, or {@code null} if there are none. */
	public static BlockState stairs(Block rock, net.minecraft.core.Direction facing, boolean waterlogged) {
		return shapes(rock).stairs().map(block -> {
			BlockState state = block.defaultBlockState();
			if (state.hasProperty(StairBlock.FACING)) {
				state = state.setValue(StairBlock.FACING, facing);
			}
			if (state.hasProperty(StairBlock.WATERLOGGED)) {
				state = state.setValue(StairBlock.WATERLOGGED, waterlogged);
			}
			return state;
		}).orElse(null);
	}

	private static Shapes shapes(Block rock) {
		return SHAPES.computeIfAbsent(rock, block -> {
			Identifier id = BuiltInRegistries.BLOCK.getKey(block);
			String base = FAMILY.getOrDefault(id.getPath(), id.getPath());
			return new Shapes(lookup(id.withPath(base + "_slab")), lookup(id.withPath(base + "_stairs")));
		});
	}

	private static Optional<Block> lookup(Identifier id) {
		return BuiltInRegistries.BLOCK.getOptional(id);
	}

	private RockBlocks() {
	}
}
