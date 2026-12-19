package com.innspectre.ecoscape.worldgen.continent;

/**
 * Special island types. Ordinary islands come from {@link ContinentField}'s island lattice; a special type replaces
 * one of them now and then, and some types are guaranteed per world.
 *
 * <p>Each type is placed in deep ocean only (its centre must be at least {@link #DEEP_OCEAN_LANDNESS} from any
 * continent), and what it does to the terrain is up to the code that reads
 * {@link ContinentField#islandInfluence(IslandType, int, int)}: a mushroom island pulls continentalness down into
 * vanilla's mushroom-fields band.
 *
 * <p>Adding a type: a constant here, plus its effect where the influence is read.
 *
 * @param latticeChance   share of ordinary-island spots in deep ocean that become this type
 * @param guaranteedFinite how many are guaranteed in a finite world (placed in the open ocean, as far from land as
 *                         possible)
 * @param guaranteedPerRegion how many are guaranteed per region of an infinite world (see
 *                         {@link ContinentField#GUARANTEE_REGION_CELLS})
 * @param minRadius       radius range, blocks
 */
public enum IslandType {
	/** Vanilla mushroom fields: continentalness below -1.05. */
	MUSHROOM(0.04, 1, 1, 130.0, 110.0);

	/** Landness at or below which a spot counts as deep, open ocean (continentalness about -0.8). */
	public static final double DEEP_OCEAN_LANDNESS = -2.0;

	private final double latticeChance;
	private final int guaranteedFinite;
	private final int guaranteedPerRegion;
	private final double minRadius;
	private final double radiusRange;

	IslandType(double latticeChance, int guaranteedFinite, int guaranteedPerRegion, double minRadius,
			double radiusRange) {
		if (!(latticeChance >= 0.0 && latticeChance <= 1.0) || guaranteedFinite < 0 || guaranteedPerRegion < 0
				|| !(minRadius > 0.0) || !(radiusRange >= 0.0)) {
			throw new IllegalArgumentException("Invalid island type settings for " + name());
		}
		this.latticeChance = latticeChance;
		this.guaranteedFinite = guaranteedFinite;
		this.guaranteedPerRegion = guaranteedPerRegion;
		this.minRadius = minRadius;
		this.radiusRange = radiusRange;
	}

	public double latticeChance() {
		return latticeChance;
	}

	public int guaranteedFinite() {
		return guaranteedFinite;
	}

	public int guaranteedPerRegion() {
		return guaranteedPerRegion;
	}

	/** A radius from a roll in {@code [0, 1)}. */
	public double radius(double roll) {
		return minRadius + radiusRange * roll;
	}
}
