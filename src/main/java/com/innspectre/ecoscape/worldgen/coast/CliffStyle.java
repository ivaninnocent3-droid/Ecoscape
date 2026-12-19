package com.innspectre.ecoscape.worldgen.coast;

import java.util.List;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.Block;

/**
 * One kind of sea cliff, as numbers. Loaded from {@code data/<namespace>/ecoscape/cliff_styles/<name>.json} (see
 * {@link CliffStyles}); every field but {@code layers} is optional.
 *
 * <p>The rock type decides how the numbers are used:
 * <ul>
 *   <li>{@link Rock#SEDIMENTARY}: flat-lying layers. Soft layers wear back (by {@code 1 - hardness}), so hard bands
 *   stand out as ledges and overhangs; {@code ledges} add steps.</li>
 *   <li>{@link Rock#IGNEOUS}: massive rock cut by vertical joints ({@code jointing}) into blocky buttresses; with
 *   {@code columns}, into column-like pillars of different heights.</li>
 *   <li>{@link Rock#METAMORPHIC}: layers tilted by {@code dip} degrees and folded, worn into jagged ribs.</li>
 * </ul>
 *
 * @param rock       how the cliff is shaped (above)
 * @param weight     how often this style is chosen for a stretch of cliff coast
 * @param minHeight  cliff height above sea level, blocks (varies along the coast between min and max)
 * @param maxHeight  see minHeight
 * @param steepness  0 = a 45° bluff, 1 = a sheer wall
 * @param ledges     number of steps up the face
 * @param ledgeDepth how far each step sets the face back, blocks
 * @param undercut   how far the sea has cut in at the waterline, blocks
 * @param caves      0 … 1: how often sea caves open at the waterline
 * @param roughness  0 … 1: how jagged the face is
 * @param layers     the rock, bottom up from the sea floor, repeating
 * @param dip        layer tilt in degrees (mostly for metamorphic rock)
 * @param jointing   0 … 1: how strongly vertical joints cut the face (mostly igneous)
 * @param columns    pillar-like columns (igneous)
 * @param top        how the cliff top meets the land
 * @param detail     slab, stair and rubble detail
 */
public record CliffStyle(Rock rock, int weight, int minHeight, int maxHeight, float steepness, int ledges,
		float ledgeDepth, float undercut, float caves, float roughness, List<Layer> layers, float dip, float jointing,
		boolean columns, Top top, Detail detail) {

	public enum Rock implements StringRepresentable {
		SEDIMENTARY, IGNEOUS, METAMORPHIC;

		public static final Codec<Rock> CODEC = StringRepresentable.fromEnum(Rock::values);

		@Override
		public String getSerializedName() {
			return name().toLowerCase(java.util.Locale.ROOT);
		}
	}

	/** How the cliff top meets the land behind it. */
	public enum Top implements StringRepresentable {
		/** A sharp edge. */
		SHARP,
		/** The last few blocks round over. */
		ROUNDED,
		/** A long crumbling slope down to the edge. */
		CRUMBLING;

		public static final Codec<Top> CODEC = StringRepresentable.fromEnum(Top::values);

		@Override
		public String getSerializedName() {
			return name().toLowerCase(java.util.Locale.ROOT);
		}
	}

	/**
	 * One rock layer.
	 *
	 * @param block     the block (its slab and stairs are used for detail where they exist)
	 * @param thickness blocks
	 * @param hardness  0 … 1: soft layers wear back further
	 */
	public record Layer(Block block, int thickness, float hardness) {
		public static final Codec<Layer> CODEC = RecordCodecBuilder.create(i -> i.group(
				BuiltInRegistries.BLOCK.byNameCodec().fieldOf("block").forGetter(Layer::block),
				Codec.intRange(1, 32).optionalFieldOf("thickness", 2).forGetter(Layer::thickness),
				Codec.floatRange(0.0F, 1.0F).optionalFieldOf("hardness", 0.7F).forGetter(Layer::hardness)
		).apply(i, Layer::new));
	}

	/**
	 * Block detail added after the terrain, as chances per suitable spot.
	 *
	 * @param slabs  slabs on single-block steps and notches
	 * @param stairs stairs on step edges, rising towards the rock
	 * @param lips   upside-down slabs on the undersides of overhang edges
	 * @param rubble loose blocks and slabs at the cliff foot
	 */
	public record Detail(float slabs, float stairs, float lips, float rubble) {
		public static final Detail DEFAULT = new Detail(0.5F, 0.4F, 0.3F, 0.5F);
		public static final Codec<Detail> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.floatRange(0.0F, 1.0F).optionalFieldOf("slabs", DEFAULT.slabs()).forGetter(Detail::slabs),
				Codec.floatRange(0.0F, 1.0F).optionalFieldOf("stairs", DEFAULT.stairs()).forGetter(Detail::stairs),
				Codec.floatRange(0.0F, 1.0F).optionalFieldOf("lips", DEFAULT.lips()).forGetter(Detail::lips),
				Codec.floatRange(0.0F, 1.0F).optionalFieldOf("rubble", DEFAULT.rubble()).forGetter(Detail::rubble)
		).apply(i, Detail::new));
	}

	public static final MapCodec<CliffStyle> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			Rock.CODEC.optionalFieldOf("rock", Rock.SEDIMENTARY).forGetter(CliffStyle::rock),
			Codec.intRange(0, 1000).optionalFieldOf("weight", 1).forGetter(CliffStyle::weight),
			Codec.intRange(4, 80).optionalFieldOf("min_height", 12).forGetter(CliffStyle::minHeight),
			Codec.intRange(4, 80).optionalFieldOf("max_height", 24).forGetter(CliffStyle::maxHeight),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("steepness", 0.85F).forGetter(CliffStyle::steepness),
			Codec.intRange(0, 12).optionalFieldOf("ledges", 2).forGetter(CliffStyle::ledges),
			Codec.floatRange(0.0F, 8.0F).optionalFieldOf("ledge_depth", 1.5F).forGetter(CliffStyle::ledgeDepth),
			Codec.floatRange(0.0F, 8.0F).optionalFieldOf("undercut", 2.0F).forGetter(CliffStyle::undercut),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("caves", 0.2F).forGetter(CliffStyle::caves),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("roughness", 0.3F).forGetter(CliffStyle::roughness),
			Layer.CODEC.listOf(1, 32).fieldOf("layers").forGetter(CliffStyle::layers),
			Codec.floatRange(0.0F, 80.0F).optionalFieldOf("dip", 0.0F).forGetter(CliffStyle::dip),
			Codec.floatRange(0.0F, 1.0F).optionalFieldOf("jointing", 0.0F).forGetter(CliffStyle::jointing),
			Codec.BOOL.optionalFieldOf("columns", false).forGetter(CliffStyle::columns),
			Top.CODEC.optionalFieldOf("top", Top.SHARP).forGetter(CliffStyle::top),
			Detail.CODEC.optionalFieldOf("detail", Detail.DEFAULT).forGetter(CliffStyle::detail)
	).apply(i, CliffStyle::new));

	public CliffStyle {
		if (maxHeight < minHeight) {
			throw new IllegalArgumentException("max_height " + maxHeight + " is below min_height " + minHeight);
		}
		if (layers.isEmpty()) {
			throw new IllegalArgumentException("A cliff style needs at least one layer");
		}
		layers = List.copyOf(layers);
	}

	/** Total thickness of one repeat of the layers. */
	public int layerCycle() {
		int sum = 0;
		for (Layer layer : layers) {
			sum += layer.thickness();
		}
		return sum;
	}

	/** The layer at {@code level} blocks above the layers' base (repeating; negative levels wrap too). */
	public Layer layerAt(int level) {
		int cycle = layerCycle();
		int position = Math.floorMod(level, cycle);
		for (Layer layer : layers) {
			position -= layer.thickness();
			if (position < 0) {
				return layer;
			}
		}
		return layers.getLast();
	}
}
