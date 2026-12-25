package com.innspectre.ecoscape.worldgen.coast;

import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;
import com.innspectre.ecoscape.worldgen.relief.ReliefMap;

/**
 * The coast of a relief map ({@link ReliefMap}, finite worlds): which stretches are cliffs and which are beaches,
 * for the terrain ({@link CoastPlan}, via {@code ecoscape:coast_cliffs}), the block pass ({@link RockDetail}) and the
 * biome parameters (continentalness, erosion, weirdness), so all of them agree.
 *
 * <p>Cliff or beach follows the land, like real coasts:
 * <ul>
 *   <li><b>Cliffs</b>, more likely the higher the land near the sea: a sheer face from the sea to the cliff top
 *   (10–20 blocks on low coasts, just above the land on high ones, at most 50), then the land's own biome on top (never the coast band, so no beach or
 *   stony shore up there), the top sloping back down to the land behind.</li>
 *   <li><b>Beaches</b> elsewhere, wide on open coasts and narrow in sheltered inlets, laid to the beach profile, and always get the beach biome (snowy beach in the
 *   cold, desert in the heat): continentalness in vanilla's coast band, erosion and weirdness where vanilla puts
 *   beaches.</li>
 *   <li>Behind a beach: dunes where the land is low (beach biome through them), a steep bank where it is higher.
 *   Where beach turns to cliff the beach continues in front of the face, narrowing to nothing as the cliff grows,
 *   and the bank behind the beach rises to the lowest cliff's top.</li>
 *   <li>Headlands lean towards cliffs and bays towards beaches; river mouths are always beaches (a cove, not a slot
 *   through the cliff). The rest is decided by the coast's regional noise ({@link CoastField#cliffness}).</li>
 * </ul>
 * The coastline is the relief's, traced smoothly and wobbled by a few blocks so it doesn't follow the map's grid.
 */
public final class ReliefCoast {
	/** Columns further out to sea / inland than this have no coast plan. */
	private static final double SEA_REACH = 45.0;
	/** Half the step for the coast-distance gradient (finding the nearest coastline point), blocks. */
	private static final int GRADIENT_STEP = 2;
	private static final double LAND_REACH = 220.0;
	/** Coastline wobble: blocks, and noise cell size. */
	private static final double EDGE_WOBBLE = 3.0;
	private static final double EDGE_SCALE = 24.0;
	/**
	 * Cliff signal: land height (blocks) where the height alone is undecided, and per how many blocks it decides.
	 * Coastal land is low at this scale (median about 3 blocks within 24 of the sea, 90% below 8), so this is a lean,
	 * not a rule.
	 */
	private static final double CLIFF_HEIGHT_MID = 4.0;
	private static final double CLIFF_HEIGHT_SPAN = 3.0;
	private static final double NOISE_WEIGHT = 0.8;
	private static final double HEADLAND_WEIGHT = 2.4;
	private static final double RIVER_WEIGHT = 3.0;
	private static final double SIGNAL_SCALE = 0.4;
	/**
	 * Cliff height: a little above the land near the sea ({@link #CLIFF_ABOVE_LAND}), or on low coasts
	 * {@link #LOW_COAST_CLIFF} ± regional variation (noise cell {@link #HEIGHT_SCALE}), within these bounds. On low
	 * coasts the cliff top slopes back down to the land behind.
	 */
	private static final double CLIFF_ABOVE_LAND = 3.0;
	private static final double LOW_COAST_CLIFF = 14.0;
	private static final double CLIFF_HEIGHT_VARIATION = 6.0;
	private static final double HEIGHT_SCALE = 700.0;
	private static final double MIN_CLIFF_HEIGHT = 10.0;
	private static final double MAX_CLIFF_HEIGHT = 50.0;
	/** Landness on a beach (mid coast band) and over how many blocks behind it the land's own value takes over. */
	private static final double BEACH_LANDNESS = -0.06;
	private static final double BEACH_BLEND = 10.0;
	/** The beach biome reaches this far out to sea, fading out by {@link #BEACH_SEA_FADE} further. */
	private static final double BEACH_SEA = 20.0;
	private static final double BEACH_SEA_FADE = 10.0;
	/** Erosion on beaches (vanilla's beach band, index 4). */
	public static final double BEACH_EROSION = 0.25;
	/**
	 * Beach width follows exposure: the full width ({@link CoastField#beachWidth}, 10–24 blocks) where at least
	 * {@link #EXPOSED} of the surroundings is sea (an open coast), down to {@link #SHELTERED_WIDTH} of it in inlets
	 * and narrow channels (sea share {@link #SHELTERED} or less).
	 */
	private static final double EXPOSED = 0.45;
	private static final double SHELTERED = 0.15;
	private static final double SHELTERED_WIDTH = 0.25;
	/**
	 * Back of the beach. Dunes where the land behind is low, a steep bank where it is higher
	 * ({@link #BANK_LAND} ± {@link #BANK_LAND_SPAN} blocks, ± regional noise), always a bank next to a cliff
	 * (cliffness from {@link #BANK_NEAR_CLIFF} up to {@link CoastField#CLIFF}), rising there towards the lowest cliff's
	 * top so beach-backing bank and cliff meet.
	 */
	private static final double BANK_LAND = 6.0;
	private static final double BANK_LAND_SPAN = 3.0;
	private static final double BANK_NOISE = 0.8;
	private static final double BANK_NEAR_CLIFF = 0.3;
	/** Dunes: width 10–22 blocks, crest 2–6 blocks (taller where exposed), hummocks on a {@link #DUNE_SCALE} noise. */
	private static final double DUNE_MIN_WIDTH = 10.0;
	private static final double DUNE_WIDTH_SPAN = 12.0;
	private static final double DUNE_MIN_HEIGHT = 2.0;
	private static final double DUNE_HEIGHT_SPAN = 4.0;
	private static final double DUNE_SCALE = 14.0;
	/**
	 * Foreshore (what lies in front of the land edge), chosen per stretch of coast from a {@link #FORE_SCALE} noise u
	 * (0 … 1): low coasts are beach below {@link #LOW_ROCKS}, rocks above; cliffs are beach below
	 * {@link #CLIFF_BEACH}, rocks below {@link #CLIFF_OPEN}, open water above, both shifted down by up to
	 * {@link #EXPOSED_SHIFT} on exposed coasts (more rock and open water). Shares blend over {@link #FORE_BLEND} of u,
	 * so widths change gradually along the coast. River mouths are always beach.
	 */
	private static final double FORE_SCALE = 350.0;
	private static final double FORE_SPREAD = 0.9;
	private static final double LOW_ROCKS = 0.75;
	private static final double CLIFF_BEACH = 0.6;
	private static final double CLIFF_OPEN = 0.86;
	private static final double EXPOSED_SHIFT = 0.12;
	private static final double FORE_BLEND = 0.1;
	/** Rock platforms: 4–12 blocks wide. */
	/**
	 * Sea share (within the relief's exposure radius) below which a shore is too sheltered for a rock platform, and
	 * over how much more it fully gets one. Open coasts are about 0.4–0.6; a narrow inlet about 0.14.
	 */
	private static final double ROCK_SHELTERED = 0.2;
	private static final double ROCK_EXPOSED_SPAN = 0.15;
	private static final double ROCK_MIN_WIDTH = 4.0;
	private static final double ROCK_WIDTH_SPAN = 8.0;
	/** Erosion on rock platforms (vanilla's stony shore band, index 1). */
	public static final double STONY_EROSION = -0.55;
	/** Behind a bank the beach biome stops within this many blocks. */
	private static final double BANK_BLEND = 2.0;
	/** Inland landness: blocks inland per unit. */
	private static final double INLAND_BLOCKS = 500.0;
	private static final double MIN_LAND_LANDNESS = 0.005;

	/** Rock pools reach this far out to sea from the waterline, blocks. */
	private static final double POOL_SEA = 18.0;
	/** The foreshore's rock share (of beach, rocks and open water) that makes rock pools. */
	private static final double POOL_ROCKS = 0.5;
	/** Regional rock type and the strike of its beds (rock lines), blocks per noise cell. */
	private static final double GEOLOGY_SCALE = 900.0;
	private static final double STRIKE_SCALE = 1400.0;

	private final ReliefMap relief;
	private final CoastField coast;
	private final PeriodicGradientNoise wobble;
	private final PeriodicGradientNoise heightNoise;
	private final PeriodicGradientNoise bankNoise;
	private final PeriodicGradientNoise duneNoise;
	private final PeriodicGradientNoise duneWidthNoise;
	private final PeriodicGradientNoise foreNoise;
	private final PeriodicGradientNoise rockWidthNoise;
	private final PeriodicGradientNoise geologyNoise;
	private final long seed;
	private final WorldPeriod period;
	private final PeriodicGradientNoise strikeNoise;

	public ReliefCoast(ReliefMap relief, CoastField coast, long seed, WorldPeriod period) {
		this.relief = relief;
		this.coast = coast;
		this.seed = seed;
		this.period = period;
		this.wobble = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 83), EDGE_SCALE, period);
		this.heightNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 89), HEIGHT_SCALE, period);
		this.bankNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 97), 400.0, period);
		this.duneNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 101), DUNE_SCALE, period);
		this.duneWidthNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 103), 160.0, period);
		this.foreNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 109), FORE_SCALE, period);
		this.rockWidthNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 113), 60.0, period);
		this.geologyNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 127), GEOLOGY_SCALE, period);
		this.strikeNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 131), STRIKE_SCALE, period);
	}

	/**
	 * Whether {@code (x, z)} is in the rock pools biome: the sea in front of a rocky stretch of shore, from the
	 * waterline up to {@link #POOL_SEA} blocks out, on low and cliff coasts alike. The land behind keeps its beach. River
	 * mouths and sheltered water are never rocky.
	 */
	public boolean rockPools(int x, int z) {
		double d = distance(x, z);
		if (d < -POOL_SEA * 1.2 || d >= 0.0) {
			return false;
		}
		// Ragged edges: the reach out to sea and the rock share where a stretch ends both wander.
		double rag = wobble.sample(x + 7919, z - 7919);
		if (d < -POOL_SEA * (0.9 + 0.3 * rag)) {
			return false;
		}
		long anchor = anchor(x, z, d);
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		double[] fore = foreshore(ax, az, cliffnessAt(ax, az));
		return fore[1] >= POOL_ROCKS + 0.15 * rag;
	}

	/** The world seed this coast was built from (for features with their own noises). */
	public long seed() {
		return seed;
	}

	/** The world's period (finite worlds wrap; features' noises must too). */
	public WorldPeriod period() {
		return period;
	}

	/** 0 … 1: the regional rock type of the shore (see {@code RockPoolsFeature}). */
	public double geology(int x, int z) {
		return Math.clamp(0.5 + 0.7 * geologyNoise.sample(x, z), 0.0, 1.0);
	}

	/**
	 * The strike of the rock beds at {@code (x, z)}: the direction rock lines run, radians, in 15° steps. Stepped
	 * because the lines are laid out by projecting world coordinates onto it: a smoothly turning angle would swing
	 * lines thousands of blocks from the origin round by many blocks. Where the step changes the beds meet at an
	 * angle, like across a fault.
	 */
	public double strike(int x, int z) {
		double angle = Math.PI * (1.0 + Math.clamp(1.5 * strikeNoise.sample(x, z), -1.0, 1.0));
		double step = Math.PI / 12.0;
		return Math.rint(angle / step) * step;
	}

	/** Distance from the coastline, blocks, positive inland. */
	public double distance(int x, int z) {
		return relief.coastDistance(x, z) + EDGE_WOBBLE * wobble.sample(x, z);
	}

	/**
	 * The nearest point of the coastline to {@code (x, z)}, {@code d} blocks from it: the column moved down the
	 * coast-distance gradient, packed as {@code x << 32 | z}. The shore's character (cliff or beach, cliff height, dunes
	 * or bank) is read there, so a whole profile from the sea to the land has one: read at the column, the coast top
	 * (which grows inland) would turn beaches into cliffs, and dunes into banks, partway up.
	 */
	private long anchor(int x, int z, double d) {
		double gx = distance(x + GRADIENT_STEP, z) - distance(x - GRADIENT_STEP, z);
		double gz = distance(x, z + GRADIENT_STEP) - distance(x, z - GRADIENT_STEP);
		double length = Math.sqrt(gx * gx + gz * gz);
		if (length > 1.0E-6) {
			x = (int) Math.round(x - gx / length * d);
			z = (int) Math.round(z - gz / length * d);
		}
		return (long) x << 32 | (z & 0xFFFFFFFFL);
	}

	private static int anchorX(long anchor) {
		return (int) (anchor >> 32);
	}

	private static int anchorZ(long anchor) {
		return (int) anchor;
	}

	/** 0 … 1: how much the coast at {@code (x, z)} is cliff (cliff from {@link CoastField#CLIFF}). */
	public double cliffness(int x, int z) {
		long anchor = anchor(x, z, distance(x, z));
		return cliffnessAt(anchorX(anchor), anchorZ(anchor));
	}

	/** Cliffness at a coastline point. */
	private double cliffnessAt(int x, int z) {
		double signal = (relief.coastTop(x, z) - CLIFF_HEIGHT_MID) / CLIFF_HEIGHT_SPAN
				+ NOISE_WEIGHT * 2.0 * (coast.cliffness(x, z) - 0.5)
				+ HEADLAND_WEIGHT * (0.5 - relief.landShare(x, z))
				- RIVER_WEIGHT * relief.riverNear(x, z);
		return Math.clamp(CoastField.CLIFF + SIGNAL_SCALE * signal, 0.0, 1.0);
	}

	/** The cliff height at {@code (x, z)}, blocks above sea level, before the variation along the coast. */
	public double cliffHeight(int x, int z) {
		long anchor = anchor(x, z, distance(x, z));
		return cliffHeightAt(anchorX(anchor), anchorZ(anchor));
	}

	/** Cliff height at a coastline point. */
	private double cliffHeightAt(int x, int z) {
		double variation = CLIFF_HEIGHT_VARIATION * Math.clamp(1.6 * heightNoise.sample(x, z), -1.0, 1.0);
		double height = Math.max(relief.coastTop(x, z) + CLIFF_ABOVE_LAND, LOW_COAST_CLIFF + variation);
		return Math.clamp(height, MIN_CLIFF_HEIGHT, MAX_CLIFF_HEIGHT);
	}

	/** The terrain plan for the column. */
	public CoastPlan plan(int x, int z, int seaLevel) {
		double d = distance(x, z);
		if (d < -SEA_REACH || d > LAND_REACH) {
			return CoastPlan.NONE;
		}
		long anchor = anchor(x, z, d);
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		double cliffness = cliffnessAt(ax, az);
		double cliffHeight = cliffHeightAt(ax, az);
		double[] fore = landForeshore(ax, az, cliffness);
		double width = foreshoreWidth(x, z, ax, az, fore);
		double rockShare = rockShare(fore);
		double natural = seaLevel + 0.5 + relief.height(x, z);
		double nearCliff = nearCliff(cliffness);
		double bankTop = natural
				+ nearCliff * Math.max(0.0, CoastPlan.thresholdCliffTop(seaLevel, cliffHeight) - natural);
		double hummock = Math.clamp(0.6 + 0.7 * duneNoise.sample(x, z), 0.1, 1.0);
		// Dunes need sand: behind rocks the land edge is a bank.
		double bankWeight = Math.max(bankWeightAt(ax, az, cliffness),
				CoastField.smoothstep((rockShare - 0.3) / 0.4));
		CoastPlan.Shore shore = new CoastPlan.Shore(width, natural, duneWidth(x, z),
				DUNE_MIN_HEIGHT + DUNE_HEIGHT_SPAN * openness(x, z), hummock, bankWeight, bankTop, rockShare);
		return CoastPlan.planned(coast, x, z, seaLevel, d, cliffness, cliffHeight, shore);
	}

	/** The foreshore at a coastline point: shares of beach, rocks and open water (summing to 1). */
	private double[] foreshore(int ax, int az, double cliffness) {
		double u = Math.clamp(0.5 + FORE_SPREAD * foreNoise.sample(ax, az), 0.0, 1.0);
		double shift = EXPOSED_SHIFT * openness(ax, az);
		double lowBeach = 1.0 - above(u, LOW_ROCKS);
		double cliffBeach = 1.0 - above(u, CLIFF_BEACH - shift);
		double cliffOpen = above(u, CLIFF_OPEN - shift);
		// Low coasts become cliffs as cliffness passes the threshold; blend across it so widths don't jump.
		double c = CoastField.smoothstep((cliffness - CoastField.CLIFF + 0.1) / 0.2);
		double beach = lowBeach + c * (cliffBeach - lowBeach);
		double open = c * cliffOpen;
		double river = CoastField.smoothstep((relief.riverNear(ax, az) - 0.3) / 0.4);
		beach += (1.0 - beach) * river;
		open *= 1.0 - river;
		// Rock platforms (and their rock pools) need waves: in sheltered water (narrow inlets, drowned valleys,
		// lagoons) the rock share becomes beach.
		double waves = CoastField.smoothstep((relief.seaShare(ax, az) - ROCK_SHELTERED) / ROCK_EXPOSED_SPAN);
		double rocks = Math.max(0.0, 1.0 - beach - open);
		beach += rocks * (1.0 - waves);
		rocks *= waves;
		return new double[] {beach, rocks, open};
	}

	/**
	 * The foreshore the terrain gets: rocky stretches keep their beach on land (in-game test 9: rock pools belong in
	 * the sea, not in place of the beach), so the rock share becomes beach. {@link #foreshore} itself still says
	 * where the shore is rocky, for {@link #rockPools}.
	 */
	private double[] landForeshore(int ax, int az, double cliffness) {
		double[] fore = foreshore(ax, az, cliffness);
		return new double[] {fore[0] + fore[1], 0.0, fore[2]};
	}

	private static double above(double u, double threshold) {
		return CoastField.smoothstep((u - threshold) / FORE_BLEND + 0.5);
	}

	/** Width of the foreshore (blocks): the beach's width, a rock platform's, or nothing for open water. */
	private double foreshoreWidth(int x, int z, int ax, int az, double[] fore) {
		double rocks = ROCK_MIN_WIDTH + ROCK_WIDTH_SPAN * (0.5 + 0.5 * Math.clamp(1.6 * rockWidthNoise.sample(ax, az),
				-1.0, 1.0));
		return fore[0] * beachWidth(x, z) + fore[1] * rocks;
	}

	/** Width of the foreshore (beach or rock platform) in front of the land edge at {@code (x, z)}, blocks. */
	public double foreshoreWidth(int x, int z) {
		long anchor = anchor(x, z, distance(x, z));
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		return foreshoreWidth(x, z, ax, az, landForeshore(ax, az, cliffnessAt(ax, az)));
	}

	/** 0 sand … 1 rock, among the foreshore's beach and rocks. */
	private static double rockShare(double[] fore) {
		double solid = fore[0] + fore[1];
		return solid > 1.0e-6 ? fore[1] / solid : 0.0;
	}

	/**
	 * The erosion the biome map should have on this column's shore: the beach band on sand, the stony shore band on
	 * rock platforms (blended by their shares). Weighted by {@link #beachness} where used.
	 */
	public double shoreErosion(int x, int z) {
		long anchor = anchor(x, z, distance(x, z));
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		double rock = rockShare(landForeshore(ax, az, cliffnessAt(ax, az)));
		return BEACH_EROSION + (STONY_EROSION - BEACH_EROSION) * rock;
	}

	/** 0 … 1: how open to the sea the shore is (sea share {@link #SHELTERED} … {@link #EXPOSED}). */
	private double openness(int x, int z) {
		return Math.clamp((relief.seaShare(x, z) - SHELTERED) / (EXPOSED - SHELTERED), 0.0, 1.0);
	}

	/** 0 … 1 as cliffness rises from {@link #BANK_NEAR_CLIFF} to {@link CoastField#CLIFF}. */
	private static double nearCliff(double cliffness) {
		return CoastField.smoothstep((cliffness - BANK_NEAR_CLIFF) / (CoastField.CLIFF - BANK_NEAR_CLIFF));
	}

	/** 0 dunes … 1 bank behind the beach at {@code (x, z)} (one value for the whole beach profile). */
	public double bankWeight(int x, int z) {
		long anchor = anchor(x, z, distance(x, z));
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		return bankWeightAt(ax, az, cliffnessAt(ax, az));
	}

	/** 0 dunes … 1 bank at a coastline point of the given cliffness. */
	private double bankWeightAt(int x, int z, double cliffness) {
		double signal = (relief.coastTop(x, z) - BANK_LAND) / BANK_LAND_SPAN + BANK_NOISE * bankNoise.sample(x, z);
		return Math.max(CoastField.smoothstep(0.5 + 0.5 * signal), nearCliff(cliffness));
	}

	private double duneWidth(int x, int z) {
		return DUNE_MIN_WIDTH + DUNE_WIDTH_SPAN * (0.5 + 0.5 * Math.clamp(1.6 * duneWidthNoise.sample(x, z), -1.0, 1.0));
	}

	/**
	 * 1 … 0: how much the beach biome continues {@code d} blocks from the waterline: through the beach and its dunes,
	 * then fading over {@link #BEACH_BLEND}; behind a bank it stops within {@link #BANK_BLEND}.
	 */
	private double beachBehind(int x, int z, double d, long anchor, double cliffness) {
		int ax = anchorX(anchor);
		int az = anchorZ(anchor);
		double[] fore = landForeshore(ax, az, cliffness);
		double rock = rockShare(fore);
		boolean dunes = rock < 0.5 && bankWeightAt(ax, az, cliffness) < 0.5;
		double end = foreshoreWidth(x, z, ax, az, fore) + (dunes ? duneWidth(x, z) : 0.0);
		return 1.0 - CoastField.smoothstep((d - end) / (dunes ? BEACH_BLEND : BANK_BLEND));
	}

	/** Beach width at {@code (x, z)}, blocks from the waterline to the back of the beach. */
	public double beachWidth(int x, int z) {
		return coast.beachWidth(x, z) * (SHELTERED_WIDTH + (1.0 - SHELTERED_WIDTH) * openness(x, z));
	}

	/** Landness for the biome map (see {@link com.innspectre.ecoscape.worldgen.continent.ContinentalnessProfile}). */
	public double landness(int x, int z) {
		double d = distance(x, z);
		if (d < 0.0) {
			double sea = -0.125 + 0.011 * Math.min(relief.height(x, z), 0.0);
			if (d < -(BEACH_SEA + BEACH_SEA_FADE)) {
				return sea;
			}
			long anchor = anchor(x, z, d);
			if (cliffnessAt(anchorX(anchor), anchorZ(anchor)) >= CoastField.CLIFF) {
				return sea;
			}
			// Beaches: the coast band (beach biome) reaches out over the shallows, so the shore's first blocks are
			// beach rather than ocean (which vanilla would grass where it is dry).
			double t = CoastField.smoothstep((-d - BEACH_SEA) / BEACH_SEA_FADE);
			return BEACH_LANDNESS + t * (sea - BEACH_LANDNESS);
		}
		double inland = Math.max(MIN_LAND_LANDNESS, d / INLAND_BLOCKS);
		if (d > LAND_REACH) {
			return inland;
		}
		long anchor = anchor(x, z, d);
		double cliffness = cliffnessAt(anchorX(anchor), anchorZ(anchor));
		if (cliffness >= CoastField.CLIFF) {
			return inland;
		}
		double t = 1.0 - beachBehind(x, z, d, anchor, cliffness);
		return BEACH_LANDNESS + t * (inland - BEACH_LANDNESS);
	}

	/**
	 * 0 … 1: how much the column is beach for the biome parameters (1 from the shallows to the back of the beach,
	 * fading out behind it and further out to sea; 0 on cliff coasts and away from the coast).
	 */
	public double beachness(int x, int z) {
		double d = distance(x, z);
		if (d < -(BEACH_SEA + BEACH_SEA_FADE) || d > LAND_REACH) {
			return 0.0;
		}
		double sea = 1.0 - CoastField.smoothstep((-d - BEACH_SEA) / BEACH_SEA_FADE);
		if (sea <= 0.0) {
			return 0.0;
		}
		long anchor = anchor(x, z, d);
		double cliffness = cliffnessAt(anchorX(anchor), anchorZ(anchor));
		if (cliffness >= CoastField.CLIFF) {
			return 0.0;
		}
		return Math.max(0.0, Math.min(sea, beachBehind(x, z, d, anchor, cliffness)));
	}
}
