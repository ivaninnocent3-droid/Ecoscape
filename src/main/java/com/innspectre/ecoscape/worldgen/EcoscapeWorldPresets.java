package com.innspectre.ecoscape.worldgen;

import com.innspectre.ecoscape.Ecoscape;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.presets.WorldPreset;

/**
 * Ecoscape's world types. The JSON is hand-written in {@code data/ecoscape/worldgen/world_preset/}, because the
 * finite preset carries Exotic Worlds' {@code exotic_worlds:shape} field and a Fabric load condition.
 *
 * <ul>
 *   <li>{@link #ECOSCAPE}: infinite.</li>
 *   <li>{@link #ECOSCAPE_FINITE}: torus, only loaded when Exotic Worlds is installed.</li>
 * </ul>
 */
public final class EcoscapeWorldPresets {
	public static final ResourceKey<WorldPreset> ECOSCAPE = key("ecoscape");
	public static final ResourceKey<WorldPreset> ECOSCAPE_FINITE = key("ecoscape_finite");

	private static ResourceKey<WorldPreset> key(String path) {
		return ResourceKey.create(Registries.WORLD_PRESET, Ecoscape.id(path));
	}

	private EcoscapeWorldPresets() {
	}
}
