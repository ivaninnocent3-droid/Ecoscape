package com.innspectre.ecoscape.compat.exoticworlds;

import java.util.List;
import java.util.Optional;

import com.exoticworlds.api.v1.gen.GenerationProbe;
import com.exoticworlds.api.v2.feature.FeaturesV2;
import com.exoticworlds.api.v2.geometry.LoopSpansV2;
import com.exoticworlds.api.v2.geometry.WorldGeometriesV2;
import com.exoticworlds.api.v2.shape.DimensionScopeV2;
import com.exoticworlds.api.v2.shape.ShapesV2;
import com.innspectre.ecoscape.Ecoscape;

import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.LevelStem;

/**
 * Exotic Worlds integration. Only reached after {@code FabricLoader.isModLoaded("exotic_worlds")}: this class (and
 * everything else in this package) names Exotic Worlds classes, which don't exist without the mod.
 */
public final class ExoticWorldsCompat {
	private static final int BLOCKS_PER_CHUNK = 16;

	/** One lap of a world that loops on both axes, in blocks: {@code [minX, minX + sizeX) × [minZ, minZ + sizeZ)}. */
	public record Lap(int minX, int minZ, int sizeX, int sizeZ) {
	}

	public static void init() {
		FeaturesV2.register(PeriodProbeFeature.INSTANCE);
		DimensionScopeV2 overworld = DimensionScopeV2.of(List.of(LevelStem.OVERWORLD));
		ShapesV2.attach(ShapesV2.TORUS, PeriodProbeFeature.INSTANCE, overworld);
		ShapesV2.attach(ShapesV2.CYLINDER, PeriodProbeFeature.INSTANCE, overworld);
		Ecoscape.LOGGER.info("Exotic Worlds found: finite Ecoscape worlds enabled.");
	}

	/** The level's lap, if it loops on both axes. */
	public static Optional<Lap> lapOf(ServerLevel level) {
		return WorldGeometriesV2.of(level).map(geometry -> geometry.getSpans())
				.filter(spans -> spans.isLooped(Direction.Axis.X) && spans.isLooped(Direction.Axis.Z))
				.map(ExoticWorldsCompat::lapOf);
	}

	private static Lap lapOf(LoopSpansV2 spans) {
		return new Lap(spans.getMinChunk(Direction.Axis.X) * BLOCKS_PER_CHUNK,
				spans.getMinChunk(Direction.Axis.Z) * BLOCKS_PER_CHUNK,
				spans.getWidthChunks(Direction.Axis.X) * BLOCKS_PER_CHUNK,
				spans.getWidthChunks(Direction.Axis.Z) * BLOCKS_PER_CHUNK);
	}

	/**
	 * Runs {@code body}, which samples the level's terrain outside chunk generation, the way the chunk map would: in a
	 * looping level, vanilla noises only wrap with the fold bound on the sampling thread.
	 */
	public static void sampleLikeChunkMap(ServerLevel level, Runnable body) {
		if (WorldGeometriesV2.of(level).isPresent()) {
			GenerationProbe.withFold(level, body);
		} else {
			body.run();
		}
	}

	private ExoticWorldsCompat() {
	}
}
