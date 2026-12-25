package com.innspectre.ecoscape.worldgen.relief;

import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/**
 * Rolling hills on flat land (in-game test 15: "slightly too flat, a bit dull; biomes like windswept gravelly hills
 * should be hilly"). The real terrain the relief is quilted from is smooth at the map's 8-block cells where it is
 * gentle, and biomes take their erosion from the local relief, so the flattest ground got the "windswept" erosion band
 * and stood flat.
 *
 * <p>Added to the heights before mouths, coasts and rivers are traced, so they all follow the hills. Amplitude:
 * <ul>
 *   <li>by flatness (the same local relief the biome erosion comes from, measured before the hills): none in real
 *   hill and mountain country, {@link #BASE} blocks on flat ground, up to {@link #BASE} + {@link #WINDSWEPT} where
 *   the erosion is in vanilla's windswept band, so those biomes stand on hills;</li>
 *   <li>varied over large patches, so some plains stay gentle;</li>
 *   <li>faded out near the coast, along streams and rivers (from the drainage of the heights before the hills: valley
 *   floors stay flat, so rivers keep their floodplains) and just above sea level.</li>
 * </ul>
 * Biome erosion is still computed from the heights before the hills, so the biomes don't move.
 */
final class Hills {
	/** Hill amplitude on flat ground, blocks (half the crest-to-hollow height). */
	static final double BASE = 5.0;
	/** Extra amplitude in the windswept erosion band. */
	static final double WINDSWEPT = 7.0;
	/** Vanilla's erosion band 5 (0.45 … 0.55), where windswept biomes are picked. */
	private static final double WINDSWEPT_MID = 0.5;
	private static final double WINDSWEPT_HALF = 0.07;
	/** Flatness: no hills at or below this erosion (real relief), full from {@link #FLAT_FULL}. */
	private static final double FLAT_NONE = 0.2;
	private static final double FLAT_FULL = 0.42;
	/** Hill sizes (noise cell sizes, blocks) and the patch size the amplitude varies over. */
	private static final double LARGE = 220.0;
	private static final double SMALL = 95.0;
	private static final double PATCH = 1100.0;
	/** Scales the two-octave hill noise (spread about 0.23) so the amplitude is a typical hill's height. */
	private static final double NOISE_SCALE = 4.4;
	/** The patch noise's spread (about 0.3) scaled to about ±1. */
	private static final double PATCH_SCALE = 3.0;
	/** Valleys kept flat: drainage of at least this many cells (a river, not every brook). */
	private static final float VALLEY_AREA = 1000.0F;
	/** Fades: cells from the sea, cells from a stream, blocks above sea level. */
	private static final double COAST_FROM = 3.0;
	private static final double COAST_SPAN = 8.0;
	private static final double STREAM_FROM = 2.0;
	private static final double STREAM_SPAN = 4.0;
	private static final double LOW_FROM = 1.0;
	private static final double LOW_SPAN = 4.0;

	private Hills() {
	}

	/** The biome erosion for a cell from its local relief (blocks) and height (see {@link ReliefMap}). */
	static double erosion(float range, float height) {
		double e = 0.6 - range / 45.0 - Math.max(0.0, height - 100.0) / 150.0;
		return Math.clamp(e, -1.0, 1.0);
	}

	/** The heights with hills added (a copy); {@code range} is the local relief before them. */
	static float[] apply(float[] h, float[] range, int nx, int nz, WorldPeriod period, long seed) {
		int n = h.length;
		boolean[] sea = new boolean[n];
		for (int k = 0; k < n; k++) {
			sea[k] = h[k] <= FlowErosion.SEA;
		}
		float[] toSea = Grids.distance(sea, nx, nz, true);
		float[] area = FlowErosion.route(h, nx, nz).area();
		boolean[] stream = new boolean[n];
		for (int k = 0; k < n; k++) {
			stream[k] = !sea[k] && area[k] >= VALLEY_AREA;
		}
		float[] toStream = Grids.distance(stream, nx, nz, true);
		PeriodicGradientNoise large = new PeriodicGradientNoise(seed + 101, LARGE, period);
		PeriodicGradientNoise small = new PeriodicGradientNoise(seed + 103, SMALL, period);
		PeriodicGradientNoise patch = new PeriodicGradientNoise(seed + 107, PATCH, period);
		double cellX = (double) period.x() / nx;
		double cellZ = (double) period.z() / nz;
		float[] out = h.clone();
		for (int k = 0; k < n; k++) {
			if (sea[k]) {
				continue;
			}
			double e = erosion(range[k], h[k]);
			double flat = smoothstep((e - FLAT_NONE) / (FLAT_FULL - FLAT_NONE));
			if (flat <= 0.0) {
				continue;
			}
			double windswept = 1.0 - Math.clamp(Math.abs(e - WINDSWEPT_MID) / WINDSWEPT_HALF, 0.0, 1.0);
			double amp = flat * (BASE + WINDSWEPT * smoothstep(windswept));
			amp *= smoothstep((toSea[k] - COAST_FROM) / COAST_SPAN)
					* smoothstep((toStream[k] - STREAM_FROM) / STREAM_SPAN)
					* smoothstep((h[k] - LOW_FROM) / LOW_SPAN);
			if (amp <= 0.0) {
				continue;
			}
			int x = (int) Math.floor(((k % nx) + 0.5) * cellX);
			int z = (int) Math.floor(((k / nx) + 0.5) * cellZ);
			amp *= 0.55 + 0.45 * Math.clamp(0.5 + 0.5 * PATCH_SCALE * patch.sample(x, z), 0.0, 1.0);
			double hill = NOISE_SCALE * (0.65 * large.sample(x, z) + 0.35 * small.sample(x, z));
			// Hollows half as deep as the hills are high (rounded hills on a gentler floor), never down to the sea.
			double lift = hill >= 0.0 ? hill : 0.5 * hill;
			out[k] = (float) Math.max(Math.min(h[k], 1.5), h[k] + amp * lift);
		}
		return out;
	}

	private static double smoothstep(double t) {
		double c = Math.clamp(t, 0.0, 1.0);
		return c * c * (3.0 - 2.0 * c);
	}
}
