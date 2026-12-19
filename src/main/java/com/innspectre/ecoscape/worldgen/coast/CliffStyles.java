package com.innspectre.ecoscape.worldgen.coast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.innspectre.ecoscape.Ecoscape;
import com.mojang.serialization.Codec;
import com.mojang.serialization.Dynamic;

import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.resources.FileToIdConverter;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * The cliff styles: built-in ones plus datapack files {@code data/<namespace>/ecoscape/cliff_styles/<name>.json}
 * (the file's id is the style's id). A file with a built-in style's id replaces it; {@code "disabled": true} removes
 * a style. Reloaded with {@code /reload}, so new chunks (and {@code /ecoscape cliff}) pick up changes at once.
 *
 * <p>Thread-safe: worldgen threads read an immutable snapshot.
 */
public final class CliffStyles {
	private static final String DIRECTORY = "ecoscape/cliff_styles";

	/** The built-in styles, by id. */
	public static final Map<Identifier, CliffStyle> DEFAULTS = defaults();

	private static volatile Snapshot current = new Snapshot(DEFAULTS);

	/** Styles sorted by id (deterministic choice), with their total weight. */
	public record Snapshot(Map<Identifier, CliffStyle> byId, List<Identifier> ids, List<CliffStyle> styles,
			int totalWeight) {
		Snapshot(Map<Identifier, CliffStyle> byId) {
			this(byId, List.copyOf(new TreeMap<>(byId).keySet()), byIdSorted(byId), totalWeight(byId));
		}

		private static List<CliffStyle> byIdSorted(Map<Identifier, CliffStyle> byId) {
			return List.copyOf(new TreeMap<>(byId).values());
		}

		private static int totalWeight(Map<Identifier, CliffStyle> byId) {
			int sum = 0;
			for (CliffStyle style : byId.values()) {
				sum += style.weight();
			}
			return sum;
		}

		/** A style picked by weight from a roll in {@code [0, 1)}, or {@code null} if no style has weight. */
		public CliffStyle pick(double roll) {
			if (totalWeight <= 0) {
				return null;
			}
			double target = roll * totalWeight;
			for (CliffStyle style : styles) {
				target -= style.weight();
				if (target < 0.0) {
					return style;
				}
			}
			return styles.getLast();
		}
	}

	public static Snapshot current() {
		return current;
	}

	public static CliffStyle get(Identifier id) {
		return current.byId().get(id);
	}

	public static void registerReloader() {
		ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(Ecoscape.id("cliff_styles"), new Listener());
	}

	private static final class Listener extends SimpleJsonResourceReloadListener<Dynamic<?>> {
		private Listener() {
			super(Codec.PASSTHROUGH, FileToIdConverter.json(DIRECTORY));
		}

		@Override
		protected void apply(Map<Identifier, Dynamic<?>> files, ResourceManager manager, ProfilerFiller profiler) {
			Map<Identifier, CliffStyle> merged = new TreeMap<>(DEFAULTS);
			for (Map.Entry<Identifier, Dynamic<?>> file : new TreeMap<>(files).entrySet()) {
				try {
					if (file.getValue().get("disabled").asBoolean(false)) {
						merged.remove(file.getKey());
					} else {
						merged.put(file.getKey(), CliffStyle.CODEC.codec().parse(file.getValue())
								.getOrThrow(IllegalArgumentException::new));
					}
				} catch (RuntimeException e) {
					Ecoscape.LOGGER.error("Skipping invalid cliff style {}: {}", file.getKey(), e.getMessage());
				}
			}
			current = new Snapshot(Collections.unmodifiableMap(merged));
			if (!files.isEmpty()) {
				Ecoscape.LOGGER.info("Cliff styles: {} ({} datapack file(s))", merged.keySet(), files.size());
			}
		}
	}

	private static Map<Identifier, CliffStyle> defaults() {
		Map<Identifier, CliffStyle> styles = new TreeMap<>();
		// Sedimentary.
		styles.put(Ecoscape.id("chalk"), new CliffStyle(CliffStyle.Rock.SEDIMENTARY, 3, 18, 30, 0.97F, 1, 1.0F, 2.0F,
				0.15F, 0.15F, layers(Blocks.CALCITE, 6, 0.55F, Blocks.DIORITE, 1, 0.9F), 0.0F, 0.1F, false,
				CliffStyle.Top.ROUNDED, new CliffStyle.Detail(0.25F, 0.15F, 0.2F, 0.6F)));
		styles.put(Ecoscape.id("layered_sandstone"), new CliffStyle(CliffStyle.Rock.SEDIMENTARY, 3, 12, 22, 0.85F, 4,
				2.0F, 3.0F, 0.3F, 0.25F, layers(Blocks.SANDSTONE, 3, 0.75F, Blocks.RED_SANDSTONE, 2, 0.45F,
						Blocks.SMOOTH_SANDSTONE, 1, 0.95F, Blocks.SANDSTONE, 2, 0.6F), 0.0F, 0.0F, false,
				CliffStyle.Top.SHARP, new CliffStyle.Detail(0.6F, 0.5F, 0.4F, 0.5F)));
		styles.put(Ecoscape.id("banded_mudstone"), new CliffStyle(CliffStyle.Rock.SEDIMENTARY, 2, 10, 18, 0.75F, 3,
				1.5F, 2.0F, 0.1F, 0.35F, layers(Blocks.TUFF, 2, 0.4F, Blocks.STONE, 3, 0.8F, Blocks.PACKED_MUD, 1, 0.3F,
						Blocks.ANDESITE, 2, 0.7F), 0.0F, 0.0F, false,
				CliffStyle.Top.CRUMBLING, new CliffStyle.Detail(0.5F, 0.4F, 0.3F, 0.7F)));
		// Igneous.
		styles.put(Ecoscape.id("granite_headland"), new CliffStyle(CliffStyle.Rock.IGNEOUS, 3, 16, 28, 0.9F, 2, 2.0F,
				1.0F, 0.25F, 0.3F, layers(Blocks.GRANITE, 6, 0.9F, Blocks.STONE, 2, 0.85F), 0.0F, 0.7F, false,
				CliffStyle.Top.SHARP, new CliffStyle.Detail(0.5F, 0.6F, 0.3F, 0.6F)));
		styles.put(Ecoscape.id("basalt_columns"), new CliffStyle(CliffStyle.Rock.IGNEOUS, 2, 12, 24, 1.0F, 0, 0.0F,
				1.0F, 0.2F, 0.1F, layers(Blocks.SMOOTH_BASALT, 4, 0.9F), 0.0F, 1.0F, true,
				CliffStyle.Top.SHARP, new CliffStyle.Detail(0.2F, 0.1F, 0.1F, 0.5F)));
		// Metamorphic.
		styles.put(Ecoscape.id("slate"), new CliffStyle(CliffStyle.Rock.METAMORPHIC, 2, 14, 26, 0.85F, 2, 1.0F, 2.0F,
				0.2F, 0.45F, layers(Blocks.DEEPSLATE, 3, 0.85F, Blocks.TUFF, 1, 0.45F, Blocks.ANDESITE, 2, 0.7F,
						Blocks.DEEPSLATE, 2, 0.85F), 35.0F, 0.2F, false,
				CliffStyle.Top.SHARP, new CliffStyle.Detail(0.4F, 0.5F, 0.3F, 0.6F)));
		return Collections.unmodifiableMap(styles);
	}

	/** Layers from (block, thickness, hardness) triples. */
	private static List<CliffStyle.Layer> layers(Object... spec) {
		List<CliffStyle.Layer> layers = new ArrayList<>();
		for (int i = 0; i < spec.length; i += 3) {
			layers.add(new CliffStyle.Layer((Block) spec[i], (Integer) spec[i + 1], (Float) spec[i + 2]));
		}
		return layers;
	}

	private CliffStyles() {
	}
}
