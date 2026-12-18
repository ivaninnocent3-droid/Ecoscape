package com.innspectre.ecoscape.compat.exoticworlds;

import com.exoticworlds.api.v2.feature.FeatureV2;
import com.exoticworlds.api.v2.feature.NoiseMomentV2;
import com.exoticworlds.api.v2.feature.NoiseV2;
import com.exoticworlds.api.v2.geometry.LoopSpansV2;
import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.period.PeriodCapture;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

import net.minecraft.core.Direction;

/**
 * A feature that changes nothing: when Exotic Worlds compiles an {@code ecoscape:} noise onto the loop, it reports
 * the world's spans to the {@link PeriodCapture} the compiling Ecoscape density function has open.
 */
final class PeriodProbeFeature extends FeatureV2 implements NoiseMomentV2 {
	static final PeriodProbeFeature INSTANCE = new PeriodProbeFeature();

	private static final int BLOCKS_PER_CHUNK = 16;

	private PeriodProbeFeature() {
		super(Ecoscape.id("period_probe"));
	}

	@Override
	public double[] layerFactors(NoiseV2 noise) {
		if (noise.getNoise().unwrapKey().map(key -> key.identifier().getNamespace().equals(Ecoscape.MOD_ID))
				.orElse(false)) {
			PeriodCapture.report(periodOf(noise.getGeometry().getSpans()));
		}
		return NoiseMomentV2.super.layerFactors(noise);
	}

	private static WorldPeriod periodOf(LoopSpansV2 spans) {
		if (spans.skewChunks() != 0) {
			// A skewed torus needs f(x, z + period.z) == f(x + skew, z); the continent map doesn't support that yet.
			Ecoscape.LOGGER.warn("Ecoscape terrain doesn't support a skewed world shape (skew {} chunks): the "
					+ "north/south edge will not line up.", spans.skewChunks());
		}
		int x = spans.isLooped(Direction.Axis.X) ? spans.getWidthChunks(Direction.Axis.X) * BLOCKS_PER_CHUNK : 0;
		int z = spans.isLooped(Direction.Axis.Z) ? spans.getWidthChunks(Direction.Axis.Z) * BLOCKS_PER_CHUNK : 0;
		return new WorldPeriod(x, z);
	}
}
