package com.innspectre.ecoscape.worldgen.continent;

/**
 * Maps landness ({@link ContinentField}) to vanilla continentalness,
 * which drives terrain height (offset spline) and biome choice. Landness 1 is about a third of a continent's radius
 * inland.
 *
 * <p>Vanilla bands: mushroom fields &lt; -1.05 ≤ deep ocean &lt; -0.455 ≤ ocean &lt; -0.19 ≤ coast &lt; -0.11 ≤
 * near inland &lt; 0.03 ≤ mid inland &lt; 0.3 ≤ far inland. The coastline sits at landness 0 = continentalness -0.11.
 * The curve is piecewise linear and monotone. It never goes below -1.04: open oceans between continents are wide
 * and deep, and vanilla turns continentalness below -1.05 into mushroom islands, which would fill them. Inland, mid
 * inland (0.03–0.3) gets most of the width.
 *
 * <p>Special islands go below that floor on purpose: {@link #withMushroom} pulls a mushroom island down to
 * {@link #MUSHROOM_CORE}, inside vanilla's mushroom band (land from about -1.09 down, biome below -1.05).
 */
public final class ContinentalnessProfile {
	private static final double[] LANDNESS = {-2.8, -0.45, -0.12, 0.0, 0.12, 1.0, 2.2, 3.5};
	private static final double[] CONTINENTALNESS = {-1.04, -0.455, -0.19, -0.11, 0.03, 0.30, 0.80, 1.0};

	/** Continentalness at the heart of a mushroom island. */
	public static final double MUSHROOM_CORE = -1.2;
	/** The lowest value the map produces (mushroom islands included). */
	public static final float MIN = (float) MUSHROOM_CORE;
	/** The lowest value of the plain landness profile. */
	public static final float PROFILE_MIN = (float) CONTINENTALNESS[0];
	public static final float MAX = (float) CONTINENTALNESS[CONTINENTALNESS.length - 1];

	public static double continentalness(double landness) {
		if (landness <= LANDNESS[0]) {
			return CONTINENTALNESS[0];
		}
		for (int i = 1; i < LANDNESS.length; i++) {
			if (landness <= LANDNESS[i]) {
				double f = (landness - LANDNESS[i - 1]) / (LANDNESS[i] - LANDNESS[i - 1]);
				return CONTINENTALNESS[i - 1] + f * (CONTINENTALNESS[i] - CONTINENTALNESS[i - 1]);
			}
		}
		return CONTINENTALNESS[CONTINENTALNESS.length - 1];
	}

	/**
	 * The inverse of {@link #continentalness}: landness for a continentalness between the profile's ends (clamped
	 * there). Used to measure distance to the coast from the continent map's output.
	 */
	public static double landness(double continentalness) {
		if (continentalness <= CONTINENTALNESS[0]) {
			return LANDNESS[0];
		}
		for (int i = 1; i < CONTINENTALNESS.length; i++) {
			if (continentalness <= CONTINENTALNESS[i]) {
				double f = (continentalness - CONTINENTALNESS[i - 1]) / (CONTINENTALNESS[i] - CONTINENTALNESS[i - 1]);
				return LANDNESS[i - 1] + f * (LANDNESS[i] - LANDNESS[i - 1]);
			}
		}
		return LANDNESS[LANDNESS.length - 1];
	}

	/** {@code continentalness} pulled towards {@link #MUSHROOM_CORE} by a mushroom island's influence (0 … 1). */
	public static double withMushroom(double continentalness, double influence) {
		return influence <= 0.0 ? continentalness : continentalness + influence * (MUSHROOM_CORE - continentalness);
	}

	private ContinentalnessProfile() {
	}
}
