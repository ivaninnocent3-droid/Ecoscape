package com.innspectre.ecoscape.worldgen.continent;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.ConcurrentHashMap;

import com.innspectre.ecoscape.worldgen.coast.CoastField;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/**
 * The macro land/ocean field: "landness" {@code t} per block column. {@code t > 0} is land, {@code t < 0} sea; the
 * scale is roughly "a third of a continent's radius" per unit, so it grows with distance from the coast.
 *
 * <h2>Continents</h2>
 * Each continent has a centre, a radius and two lobes (offset circles, for length and peninsulas). Fractal noise is
 * added to its landness (bays, peninsulas, offshore fragments), and everything is measured at a domain-warped point,
 * so coastlines and borders curve. Inland
 * relief noise keeps the interior from being concentric rings. Every continent is clipped to its own Voronoi region: land
 * falls off towards the bisector with the next continent, so two continents are always at least
 * {@link Settings#oceanGap()} blocks apart, however large they are.
 * <ul>
 *   <li><b>Finite world</b> (both axes loop): exactly {@link Settings#finiteContinents()} continents, the first
 *   centred on the origin, the others placed as far apart as the torus allows. Radii come from
 *   {@link Settings#landFraction()} and the world's area.</li>
 *   <li><b>Infinite world</b> (or an axis that doesn't loop): a lattice of {@link Settings#continentSpacing()}-block
 *   cells, each holding a continent with probability {@link Settings#continentChance()} (the origin's cell always
 *   does, centred near the origin). Empty cells become open ocean.</li>
 * </ul>
 *
 * <h2>Mountain ranges</h2>
 * Every continent gets one mountain range: a curved band (a quadratic Bézier 0.9–1.2 continent radii long, which is
 * roughly 1000–1400 visible blocks on an 8192 world; half-width 170–270 blocks with ±35% noise, full strength out to
 * 0.6 of it and gone at 1.6) through its interior, fading out towards the coast and over the last 15% at each end. {@link #mountains} gives its strength 0 … 1; it also lifts the landness, so the
 * range sits on far-inland continentalness. The erosion function reads the strength and turns it into mountains.
 *
 * <h2>Islands</h2>
 * A sparse lattice of small islands (radius 40–160 blocks) over the ocean, {@link Settings#islandChance()} per
 * 768-block cell. In deep ocean a lattice island can instead be a special {@link IslandType}; each type is also
 * guaranteed: so many per finite world (in the open ocean, as far from land as possible), so many per region of
 * {@link #GUARANTEE_REGION_CELLS} × {@link #GUARANTEE_REGION_CELLS} continent cells in an infinite world.
 * {@link #islandInfluence} gives a type's strength 0 … 1.
 *
 * <p>Everything wraps with {@link WorldPeriod}, exactly, for block coordinates (coordinates are wrapped as integers
 * first; distances use the nearest copy; lattices have a whole number of cells per period). Immutable and
 * thread-safe.
 */
public final class ContinentField {
	/** Tuning, as it comes from the density function's JSON. */
	public record Settings(double landFraction, int finiteContinents, double continentSpacing, double continentChance,
			double islandChance, double oceanGap) {
		public Settings {
			if (!(landFraction > 0.0 && landFraction < 1.0)) {
				throw new IllegalArgumentException("Land fraction must be in (0, 1): " + landFraction);
			}
			if (finiteContinents < 1) {
				throw new IllegalArgumentException("Need at least one continent: " + finiteContinents);
			}
			if (!(continentSpacing >= 1024.0)) {
				throw new IllegalArgumentException("Continent spacing must be at least 1024: " + continentSpacing);
			}
			if (!(continentChance > 0.0 && continentChance <= 1.0)) {
				throw new IllegalArgumentException("Continent chance must be in (0, 1]: " + continentChance);
			}
			if (!(islandChance >= 0.0 && islandChance <= 1.0)) {
				throw new IllegalArgumentException("Island chance must be in [0, 1]: " + islandChance);
			}
			if (!(oceanGap >= 0.0)) {
				throw new IllegalArgumentException("Ocean gap must not be negative: " + oceanGap);
			}
		}
	}

	/** A continent: a main circle plus lobes (offsets from the centre) that give it peninsulas and length. */
	private record Site(double x, double z, double radius, double[] lobeDx, double[] lobeDz, double[] lobeRadius,
			Range range) {
	}

	/**
	 * A mountain range: a quadratic Bézier from {@code a} through control point {@code c} to {@code b}, as offsets
	 * from the continent centre, with {@link #RANGE_SEGMENTS} + 1 points precomputed.
	 */
	private record Range(double[] px, double[] pz, double halfWidth) {
	}

	/** A special island at a fixed place (guaranteed ones). */
	public record SpecialIsland(IslandType type, double x, double z, double radius) {
	}

	/** Landness where no continent is near (open ocean). */
	private static final double OPEN_OCEAN = -4.0;
	/**
	 * Fractal noise added to a continent's landness (in landness units, where the coast is 3 units from the centre):
	 * bays, peninsulas and offshore fragments all along the coast.
	 */
	private static final double SHAPE = 3.2;
	/** Domain warp (moves the sample point before any distance is measured), as a fraction of the mean radius. */
	private static final double DOMAIN_WARP = 0.35;
	private static final int LOBES = 2;
	private static final double LOBE_MIN_OFFSET = 0.5;
	private static final double LOBE_OFFSET_RANGE = 0.3;
	private static final double LOBE_MIN_RADIUS = 0.35;
	private static final double LOBE_RADIUS_RANGE = 0.25;
	/**
	 * How far a continent typically reaches, in radii (lobes reach up to 1.4, but only in a few directions). A
	 * continent's radius is capped so this reach stays clear of the gap with its nearest neighbour; where a lobe still
	 * reaches the gap, the ragged border cuts it.
	 */
	private static final double REACH = 1.1;
	/** Lobes add area; the mean radius is scaled by this so the land fraction still roughly holds. */
	private static final double LOBE_AREA_COMPENSATION = 0.87;
	/** Inland relief amplitude (landness units). */
	private static final double RELIEF = 0.5;
	/** Landness per block near the bisector between continents: how fast the sea deepens towards the gap. */
	private static final double GAP_SLOPE = 1.0 / 300.0;
	/**
	 * Extra ocean added along the border between two continents, in blocks, varying with noise between 0 and this. It
	 * only ever widens the gap, so a continent cut by the border gets a ragged coast instead of a straight one.
	 */
	private static final double GAP_RAGGEDNESS = 700.0;
	/** Continent centres sit in this middle share of their lattice cell (infinite worlds). */
	private static final double JITTER_MIN = 0.15;
	private static final double JITTER_SPAN = 0.70;
	/** The origin's continent is centred within ± this share of a cell of the origin. */
	private static final double ORIGIN_JITTER = 0.05;
	/** Radius spread around the mean: × [1 - SPREAD, 1 + SPREAD]. */
	private static final double RADIUS_SPREAD = 0.2;
	/** A continent is never shrunk below this radius by its neighbours (the border clips it instead). */
	private static final double MIN_RADIUS = 400.0;
	private static final int PLACEMENT_CANDIDATES = 1024;
	/** In a finite world the gap is at most this share of the distance between the closest two continents. */
	private static final double MAX_GAP_SHARE = 0.3;

	private static final double ISLAND_CELL = 768.0;
	private static final double ISLAND_MIN_RADIUS = 40.0;
	private static final double ISLAND_RADIUS_RANGE = 120.0;
	private static final double ISLAND_WARP = 0.3;
	/** Blocks per landness unit around islands (steep shelves). */
	private static final double ISLAND_SCALE = 60.0;

	/** Mountain range geometry, as shares of the continent radius unless noted. */
	private static final double RANGE_CENTRE_OFFSET = 0.12;
	private static final double RANGE_MIN_HALF_LENGTH = 0.45;
	private static final double RANGE_HALF_LENGTH_SPAN = 0.15;
	private static final double RANGE_BEND = 0.2;
	/** Half-width in blocks (before noise), and at most this share of the radius. */
	private static final double RANGE_MIN_HALF_WIDTH = 170.0;
	private static final double RANGE_HALF_WIDTH_SPAN = 100.0;
	private static final double RANGE_MAX_HALF_WIDTH_SHARE = 0.3;
	private static final double RANGE_WIDTH_NOISE = 0.35;
	/** Full strength out to this share of the half-width, none from {@link #RANGE_OUTER}. */
	private static final double RANGE_CORE = 0.6;
	private static final double RANGE_OUTER = 1.6;
	/** The ends fade over this share of the length. */
	private static final double RANGE_END_FADE = 0.15;
	/** Ranges fade out where the continent's own landness is below these (towards the coast). */
	private static final double RANGE_INLAND_START = 0.1;
	private static final double RANGE_INLAND_FULL = 0.6;
	/** Landness added at full range strength (lifts the range onto far-inland continentalness). */
	private static final double RANGE_LIFT = 1.2;
	private static final int RANGE_SEGMENTS = 16;

	/** Infinite worlds: special islands are guaranteed per square of this many continent cells. */
	public static final int GUARANTEE_REGION_CELLS = 2;
	private static final int GUARANTEE_CANDIDATES_FINITE = 2048;
	private static final int GUARANTEE_CANDIDATES_REGION = 64;
	/** Special islands keep this share of a region (or the world) away from its edges. */
	private static final double GUARANTEE_MARGIN = 0.1;
	/** Influence is full inside this share of the radius's falloff: 1 at the radius minus half of it. */
	private static final double ISLAND_INFLUENCE_FALLOFF = 0.5;
	/** Ordinary islands keep this much open water from a guaranteed special island. */
	private static final double GUARANTEE_CLEARANCE = 150.0;

	private static final double SPAWN_MARGIN = 0.6;
	private static final double SPAWN_RADIUS = 1200.0;

	private final long seed;
	private final Settings settings;
	private final WorldPeriod period;
	private final boolean finite;
	/** The guaranteed ocean between continents: the setting, or less in a small finite world. */
	private double oceanGap;

	/** Finite worlds: the continents. */
	private final Site[] sites;
	/** Infinite worlds: the continent lattice. */
	private final int cellsX;
	private final int cellsZ;
	private final double cellSizeX;
	private final double cellSizeZ;
	private final double meanRadius;

	private final int islandCellsX;
	private final int islandCellsZ;
	private final double islandCellSizeX;
	private final double islandCellSizeZ;

	/** Continent shape noise (see {@link #SHAPE}). */
	private final PeriodicGradientNoise[] warp;
	private final PeriodicGradientNoise[] domainWarpX;
	private final PeriodicGradientNoise[] domainWarpZ;
	private final double domainWarp;
	private final PeriodicGradientNoise[] relief;
	private final PeriodicGradientNoise[] gapNoise;
	private final PeriodicGradientNoise islandWarp;
	private final PeriodicGradientNoise[] rangeNoise;
	private final double spawnBump;

	/** Finite worlds: the guaranteed special islands. */
	private final SpecialIsland[] guaranteed;
	/** Infinite worlds: guaranteed special islands per region, as offsets from the region's corner. */
	private final int regionsX;
	private final int regionsZ;
	private final double regionSizeX;
	private final double regionSizeZ;
	private final ConcurrentHashMap<Long, SpecialIsland[]> regionIslands = new ConcurrentHashMap<>();
	/** Cliffs and beaches along the coasts of this world. */
	private final CoastField coast;

	public ContinentField(long seed, Settings settings, WorldPeriod period) {
		this.seed = seed;
		this.settings = settings;
		this.period = period;
		this.finite = period.loopsX() && period.loopsZ();
		this.oceanGap = settings.oceanGap();

		this.warp = octaves(seed ^ 0x1D8E4E27C47D124FL, period, 1600.0, 800.0, 400.0, 200.0);
		this.domainWarpX = octaves(seed ^ 0x6A09E667F3BCC909L, period, 2400.0, 1200.0);
		this.domainWarpZ = octaves(seed ^ 0xBB67AE8584CAA73BL, period, 2400.0, 1200.0);
		this.relief = octaves(seed ^ 0x2545F4914F6CDD1DL, period, 1000.0, 500.0);
		this.gapNoise = octaves(seed ^ 0x9B05688C2B3E6C1FL, period, 900.0, 450.0, 225.0);
		this.islandWarp = new PeriodicGradientNoise(seed ^ 0x5851F42D4C957F2DL, 120.0, period);
		this.rangeNoise = octaves(seed ^ 0x14292967D5A0E4A1L, period, 600.0, 300.0);
		this.coast = new CoastField(seed ^ 0x2F2D1C4B7A6E5D39L, period);

		if (finite) {
			this.sites = placeFiniteContinents();
			this.cellsX = 0;
			this.cellsZ = 0;
			this.cellSizeX = 0.0;
			this.cellSizeZ = 0.0;
			this.meanRadius = 0.0;
			double sum = 0.0;
			for (Site site : sites) {
				sum += site.radius();
			}
			this.domainWarp = DOMAIN_WARP * sum / sites.length;
		} else {
			this.sites = new Site[0];
			double spacing = settings.continentSpacing();
			this.cellsX = period.cellsX(spacing);
			this.cellsZ = period.cellsZ(spacing);
			this.cellSizeX = cellsX == 0 ? spacing : (double) period.x() / cellsX;
			this.cellSizeZ = cellsZ == 0 ? spacing : (double) period.z() / cellsZ;
			// Land share ≈ chance × π r² / cell area.
			this.meanRadius = LOBE_AREA_COMPENSATION * Math.sqrt(settings.landFraction() * cellSizeX * cellSizeZ
					/ (settings.continentChance() * Math.PI));
			this.domainWarp = DOMAIN_WARP * meanRadius;
		}

		this.islandCellsX = period.cellsX(ISLAND_CELL);
		this.islandCellsZ = period.cellsZ(ISLAND_CELL);
		this.islandCellSizeX = islandCellsX == 0 ? ISLAND_CELL : (double) period.x() / islandCellsX;
		this.islandCellSizeZ = islandCellsZ == 0 ? ISLAND_CELL : (double) period.z() / islandCellsZ;

		double regionSize = GUARANTEE_REGION_CELLS * settings.continentSpacing();
		this.regionsX = period.cellsX(regionSize);
		this.regionsZ = period.cellsZ(regionSize);
		this.regionSizeX = regionsX == 0 ? regionSize : (double) period.x() / regionsX;
		this.regionSizeZ = regionsZ == 0 ? regionSize : (double) period.z() / regionsZ;
		this.guaranteed = finite ? placeGuaranteedFinite() : new SpecialIsland[0];

		double atOrigin = landnessWithoutSpawn(0, 0);
		this.spawnBump = Math.max(0.0, SPAWN_MARGIN - atOrigin);
	}

	/** Cliffs and beaches along this world's coasts. */
	public CoastField coast() {
		return coast;
	}

	/** Finite worlds: the guaranteed special islands (empty in an infinite world). */
	public List<SpecialIsland> guaranteedIslands() {
		return List.of(guaranteed);
	}

	/** Finite worlds: continent {@code k}'s centre {x, z} and radius (for tests and debugging). */
	public double[] continent(int k) {
		Site site = sites[k];
		return new double[] {site.x(), site.z(), site.radius()};
	}

	/** The guaranteed width of ocean between two continents, in blocks. */
	public double oceanGap() {
		return oceanGap;
	}

	/** The number of continents in a finite world, or -1 in an infinite one. */
	public int finiteContinentCount() {
		return finite ? sites.length : -1;
	}

	public long seed() {
		return seed;
	}

	public Settings settings() {
		return settings;
	}

	public WorldPeriod period() {
		return period;
	}

	/** Landness and mountain-range strength at {@code (x, z)} from one evaluation: {@code out[0]}, {@code out[1]}. */
	public void sample(int x, int z, double[] out) {
		Eval eval = new Eval(true);
		double px = period.loopsX() ? Math.floorMod(x, period.x()) : x;
		double pz = period.loopsZ() ? Math.floorMod(z, period.z()) : z;
		double t = continent(x, z, eval);
		if (settings.islandChance() > 0.0) {
			t = Math.max(t, islands(px, pz, x, z));
		}
		out[0] = withSpawnBump(t, x, z);
		out[1] = eval.mountains;
	}

	/** Landness at block column {@code (x, z)}: positive on land, negative at sea. */
	public double landness(int x, int z) {
		return withSpawnBump(landnessWithoutSpawn(x, z), x, z);
	}

	private double withSpawnBump(double t, int x, int z) {
		if (spawnBump > 0.0) {
			double dx = wrappedDistance(x, period.x());
			double dz = wrappedDistance(z, period.z());
			t += spawnBump * Math.exp(-(dx * dx + dz * dz) / (SPAWN_RADIUS * SPAWN_RADIUS));
		}
		return t;
	}

	/** Mountain-range strength at {@code (x, z)}: 0 outside any range, 1 on its crest. */
	public double mountains(int x, int z) {
		Eval eval = new Eval(true);
		continent(x, z, eval);
		return eval.mountains;
	}

	private double landnessWithoutSpawn(int x, int z) {
		double px = period.loopsX() ? Math.floorMod(x, period.x()) : x;
		double pz = period.loopsZ() ? Math.floorMod(z, period.z()) : z;
		double continent = continent(x, z, new Eval(true));
		double island = settings.islandChance() > 0.0 ? islands(px, pz, x, z) : OPEN_OCEAN;
		return Math.max(continent, island);
	}

	/** What a continent evaluation reports besides landness. */
	private static final class Eval {
		/** Clamp landness at {@link #OPEN_OCEAN} (off when ranking spots by how deep they are). */
		final boolean clampOcean;
		/** Cut bays in (off for the probes that check a bay leads to the sea). */
		final boolean bays;
		double mountains;

		Eval(boolean clampOcean) {
			this(clampOcean, true);
		}

		Eval(boolean clampOcean, boolean bays) {
			this.clampOcean = clampOcean;
			this.bays = bays;
		}
	}

	/** Landness from the continents alone (no islands, no spawn bump). */
	private double continent(int x, int z, Eval eval) {
		double px = period.loopsX() ? Math.floorMod(x, period.x()) : x;
		double pz = period.loopsZ() ? Math.floorMod(z, period.z()) : z;
		// Continents are measured at a warped point, so coastlines and the borders between continents curve.
		double wx = px + domainWarp * fbm(domainWarpX, x, z);
		double wz = pz + domainWarp * fbm(domainWarpZ, x, z);
		return finite ? finiteContinents(wx, wz, x, z, eval) : latticeContinents(wx, wz, x, z, eval);
	}

	// ---- Continents ----

	/** How far downhill {@link #seaward} looks for the sea, and the step used to find which way is downhill. */
	private static final double BAY_LOOKAHEAD = 250.0;
	private static final int BAY_SLOPE_STEP = 16;

	/**
	 * 1 if the land at {@code (x, z)} falls away to the sea within {@link #BAY_LOOKAHEAD} blocks, fading to 0 if the
	 * point that far downhill is still well inland. Keeps bays joined to the sea: a dip in the land far from the
	 * coast falls away to its own bottom, not to the sea, so it doesn't become a lake.
	 */
	private double seaward(int x, int z) {
		Eval probe = new Eval(true, false);
		double t0 = continent(x, z, probe);
		double gx = continent(x + BAY_SLOPE_STEP, z, probe) - t0;
		double gz = continent(x, z + BAY_SLOPE_STEP, probe) - t0;
		double g = Math.hypot(gx, gz);
		if (g < 1.0E-9) {
			return 0.0;
		}
		int px = (int) Math.round(x - BAY_LOOKAHEAD * gx / g);
		int pz = (int) Math.round(z - BAY_LOOKAHEAD * gz / g);
		double ahead = continent(px, pz, probe);
		return 1.0 - smoothstep((ahead - 0.1) / 0.5);
	}

	/** Nearest and second-nearest continent, as offsets from the point (nearest copy). */
	private static final class Nearest {
		double dx1;
		double dz1;
		double d1 = Double.POSITIVE_INFINITY;
		Site site1;
		double dx2;
		double dz2;
		double d2 = Double.POSITIVE_INFINITY;

		void offer(double dx, double dz, Site site) {
			double d = Math.sqrt(dx * dx + dz * dz);
			if (d < d1) {
				dx2 = dx1;
				dz2 = dz1;
				d2 = d1;
				dx1 = dx;
				dz1 = dz;
				d1 = d;
				site1 = site;
			} else if (d < d2) {
				dx2 = dx;
				dz2 = dz;
				d2 = d;
			}
		}
	}

	private double finiteContinents(double px, double pz, int x, int z, Eval eval) {
		Nearest nearest = new Nearest();
		for (Site site : sites) {
			nearest.offer(nearestCopy(site.x() - px, period.x()), nearestCopy(site.z() - pz, period.z()), site);
		}
		return continentLandness(nearest, x, z, eval);
	}

	private double latticeContinents(double px, double pz, int x, int z, Eval eval) {
		Nearest nearest = new Nearest();
		int ci = (int) Math.floor(px / cellSizeX + 0.5);
		int cj = (int) Math.floor(pz / cellSizeZ + 0.5);
		int nearestI = 0;
		int nearestJ = 0;
		double[] centre = new double[2];
		for (int j = cj - 2; j <= cj + 2; j++) {
			for (int i = ci - 2; i <= ci + 2; i++) {
				if (!latticeCentre(i, j, centre)) {
					continue;
				}
				double before = nearest.d1;
				nearest.offer(centre[0] - px, centre[1] - pz, null);
				if (nearest.d1 != before) {
					nearestI = i;
					nearestJ = j;
				}
			}
		}
		if (nearest.d1 != Double.POSITIVE_INFINITY) {
			nearest.site1 = latticeSite(nearestI, nearestJ);
		}
		return continentLandness(nearest, x, z, eval);
	}

	/** The centre of lattice cell {@code (i, j)}'s continent into {@code out}; false if the cell has none. */
	private boolean latticeCentre(int i, int j, double[] out) {
		int wi = WorldPeriod.wrapCell(i, cellsX);
		int wj = WorldPeriod.wrapCell(j, cellsZ);
		boolean origin = wi == 0 && wj == 0;
		if (!origin && unit(hash(seed, wi, wj, 1)) >= settings.continentChance()) {
			return false;
		}
		if (origin) {
			out[0] = (i + ORIGIN_JITTER * (2.0 * unit(hash(seed, wi, wj, 2)) - 1.0)) * cellSizeX;
			out[1] = (j + ORIGIN_JITTER * (2.0 * unit(hash(seed, wi, wj, 3)) - 1.0)) * cellSizeZ;
		} else {
			out[0] = (i - 0.5 + JITTER_MIN + JITTER_SPAN * unit(hash(seed, wi, wj, 2))) * cellSizeX;
			out[1] = (j - 0.5 + JITTER_MIN + JITTER_SPAN * unit(hash(seed, wi, wj, 3))) * cellSizeZ;
		}
		return true;
	}

	private double continentLandness(Nearest nearest, int x, int z, Eval eval) {
		if (nearest.d1 == Double.POSITIVE_INFINITY) {
			return OPEN_OCEAN;
		}
		Site site = nearest.site1;
		double radius = site.radius();
		double scale = radius / 3.0;
		double t = (radius - nearest.d1) / scale;
		for (int k = 0; k < site.lobeRadius().length; k++) {
			// Offsets from the point to the lobe centre (the site offset is point → centre).
			double lx = nearest.dx1 + site.lobeDx()[k];
			double lz = nearest.dz1 + site.lobeDz()[k];
			double lobeRadius = site.lobeRadius()[k];
			t = Math.max(t, (lobeRadius - Math.sqrt(lx * lx + lz * lz)) / scale);
		}
		t += SHAPE * fbm(warp, x, z);
		// Bays and coves cut into the coast, only where the land falls away to the sea.
		if (eval.bays && coast.bayMayCut(t)) {
			double b = coast.bay(x, z);
			if (b > 0.0) {
				t = coast.withBays(t, b * seaward(x, z));
			}
		}
		if (t > 0.0) {
			t += RELIEF * fbm(relief, x, z) * Math.min(1.0, t / 1.5);
		}
		if (t > RANGE_INLAND_START) {
			// The point relative to the centre is minus the site offset.
			double strength = rangeStrength(site.range(), -nearest.dx1, -nearest.dz1, x, z)
					* smoothstep((t - RANGE_INLAND_START) / (RANGE_INLAND_FULL - RANGE_INLAND_START));
			eval.mountains = strength;
			t += RANGE_LIFT * strength;
		}
		if (nearest.d2 != Double.POSITIVE_INFINITY) {
			// Exact distance to the bisector between the two nearest centres.
			double ex = nearest.dx2 - nearest.dx1;
			double ez = nearest.dz2 - nearest.dz1;
			double between = Math.sqrt(ex * ex + ez * ez);
			if (between > 0.0) {
				double toBisector = (nearest.d2 * nearest.d2 - nearest.d1 * nearest.d1) / (2.0 * between);
				double ragged = GAP_RAGGEDNESS * 0.5 * (1.0 + Math.clamp(fbm(gapNoise, x, z), -1.0, 1.0));
				double limit = (toBisector - oceanGap / 2.0 - ragged) * GAP_SLOPE;
				if (limit < t) {
					// Cut by the border: the range fades with the land.
					eval.mountains *= smoothstep(limit / RANGE_INLAND_FULL);
					t = limit;
				}
			}
		}
		return eval.clampOcean ? Math.max(t, OPEN_OCEAN) : t;
	}

	/** Range strength 0 … 1 at offset {@code (ox, oz)} from the continent centre. */
	private double rangeStrength(Range range, double ox, double oz, int x, int z) {
		double[] px = range.px();
		double[] pz = range.pz();
		double best = Double.POSITIVE_INFINITY;
		double bestU = 0.0;
		for (int k = 0; k < RANGE_SEGMENTS; k++) {
			double sx = px[k + 1] - px[k];
			double sz = pz[k + 1] - pz[k];
			double lengthSq = sx * sx + sz * sz;
			double f = lengthSq == 0.0 ? 0.0 : Math.clamp(((ox - px[k]) * sx + (oz - pz[k]) * sz) / lengthSq, 0.0, 1.0);
			double ex = ox - (px[k] + f * sx);
			double ez = oz - (pz[k] + f * sz);
			double d = ex * ex + ez * ez;
			if (d < best) {
				best = d;
				bestU = (k + f) / RANGE_SEGMENTS;
			}
		}
		double halfWidth = range.halfWidth() * (1.0 + RANGE_WIDTH_NOISE * fbm(rangeNoise, x, z));
		double across = smoothstep((RANGE_OUTER - Math.sqrt(best) / halfWidth) / (RANGE_OUTER - RANGE_CORE));
		double ends = smoothstep(Math.min(bestU, 1.0 - bestU) / RANGE_END_FADE);
		return across * ends;
	}

	/** A range for a continent of this radius, from six rolls in {@code [0, 1)}. */
	private static Range range(double radius, double[] rolls) {
		double angle = 2.0 * Math.PI * rolls[0];
		double offsetAngle = 2.0 * Math.PI * rolls[1];
		double offset = RANGE_CENTRE_OFFSET * radius * rolls[2];
		double mx = Math.cos(offsetAngle) * offset;
		double mz = Math.sin(offsetAngle) * offset;
		double halfLength = radius * (RANGE_MIN_HALF_LENGTH + RANGE_HALF_LENGTH_SPAN * rolls[3]);
		double bend = RANGE_BEND * radius * (2.0 * rolls[4] - 1.0);
		double halfWidth = Math.min(RANGE_MIN_HALF_WIDTH + RANGE_HALF_WIDTH_SPAN * rolls[5],
				RANGE_MAX_HALF_WIDTH_SHARE * radius);
		double ux = Math.cos(angle);
		double uz = Math.sin(angle);
		double ax = mx - ux * halfLength;
		double az = mz - uz * halfLength;
		double bx = mx + ux * halfLength;
		double bz = mz + uz * halfLength;
		// The curve's midpoint is (a + 2c + b) / 4, so a control point 2 × bend off the chord bends it by bend.
		double cx = mx - uz * 2.0 * bend;
		double cz = mz + ux * 2.0 * bend;
		double[] px = new double[RANGE_SEGMENTS + 1];
		double[] pz = new double[RANGE_SEGMENTS + 1];
		for (int k = 0; k <= RANGE_SEGMENTS; k++) {
			double u = (double) k / RANGE_SEGMENTS;
			double v = 1.0 - u;
			px[k] = v * v * ax + 2.0 * u * v * cx + u * u * bx;
			pz[k] = v * v * az + 2.0 * u * v * cz + u * u * bz;
		}
		return new Range(px, pz, halfWidth);
	}

	/** The first continent on the origin, the rest as far from the others as the torus allows. */
	private Site[] placeFiniteContinents() {
		int count = settings.finiteContinents();
		SplittableRandom random = new SplittableRandom(seed ^ 0x3C6EF372FE94F82BL);
		double area = (double) period.x() * period.z();
		double meanRadiusFinite = Math.sqrt(settings.landFraction() * area / (count * Math.PI));
		double[] xs = new double[count];
		double[] zs = new double[count];
		for (int k = 1; k < count; k++) {
			double bestScore = -1.0;
			for (int c = 0; c < PLACEMENT_CANDIDATES; c++) {
				double cx = random.nextDouble() * period.x();
				double cz = random.nextDouble() * period.z();
				double score = Double.POSITIVE_INFINITY;
				for (int other = 0; other < k; other++) {
					double dx = nearestCopy(cx - xs[other], period.x());
					double dz = nearestCopy(cz - zs[other], period.z());
					score = Math.min(score, dx * dx + dz * dz);
				}
				if (score > bestScore) {
					bestScore = score;
					xs[k] = cx;
					zs[k] = cz;
				}
			}
		}
		double[] nearestNeighbour = new double[count];
		double closest = Double.POSITIVE_INFINITY;
		for (int k = 0; k < count; k++) {
			// Its nearest neighbour, counting its own copies one lap away.
			nearestNeighbour[k] = Math.min(period.x(), period.z());
			for (int other = 0; other < count; other++) {
				if (other != k) {
					nearestNeighbour[k] = Math.min(nearestNeighbour[k], Math.hypot(
							nearestCopy(xs[other] - xs[k], period.x()), nearestCopy(zs[other] - zs[k], period.z())));
				}
			}
			closest = Math.min(closest, nearestNeighbour[k]);
		}
		this.oceanGap = Math.min(settings.oceanGap(), MAX_GAP_SHARE * closest);
		Site[] placed = new Site[count];
		for (int k = 0; k < count; k++) {
			double radius = capRadius(LOBE_AREA_COMPENSATION * meanRadiusFinite
					* (1.0 + RADIUS_SPREAD * (2.0 * random.nextDouble() - 1.0)), nearestNeighbour[k]);
			double[] dx = new double[LOBES];
			double[] dz = new double[LOBES];
			double[] r = new double[LOBES];
			for (int l = 0; l < LOBES; l++) {
				lobe(radius, random.nextDouble(), random.nextDouble(), random.nextDouble(), dx, dz, r, l);
			}
			double[] rolls = new double[6];
			for (int roll = 0; roll < rolls.length; roll++) {
				rolls[roll] = random.nextDouble();
			}
			placed[k] = new Site(xs[k], zs[k], radius, dx, dz, r, range(radius, rolls));
		}
		return placed;
	}

	/** Cell {@code (i, j)}'s continent (it must have one), its radius capped by its nearest neighbour. */
	private Site latticeSite(int i, int j) {
		double[] centre = new double[2];
		latticeCentre(i, j, centre);
		double x = centre[0];
		double z = centre[1];
		int wi = WorldPeriod.wrapCell(i, cellsX);
		int wj = WorldPeriod.wrapCell(j, cellsZ);
		double nearestNeighbour = Double.POSITIVE_INFINITY;
		double[] other = new double[2];
		for (int nj = j - 1; nj <= j + 1; nj++) {
			for (int ni = i - 1; ni <= i + 1; ni++) {
				if ((ni != i || nj != j) && latticeCentre(ni, nj, other)) {
					nearestNeighbour = Math.min(nearestNeighbour, Math.hypot(other[0] - x, other[1] - z));
				}
			}
		}
		double radius = capRadius(meanRadius * (1.0 + RADIUS_SPREAD * (2.0 * unit(hash(seed, wi, wj, 4)) - 1.0)),
				nearestNeighbour);
		double[] dx = new double[LOBES];
		double[] dz = new double[LOBES];
		double[] r = new double[LOBES];
		for (int l = 0; l < LOBES; l++) {
			lobe(radius, unit(hash(seed, wi, wj, 20 + 3 * l)), unit(hash(seed, wi, wj, 21 + 3 * l)),
					unit(hash(seed, wi, wj, 22 + 3 * l)), dx, dz, r, l);
		}
		double[] rolls = new double[6];
		for (int roll = 0; roll < rolls.length; roll++) {
			rolls[roll] = unit(hash(seed, wi, wj, 40 + roll));
		}
		return new Site(x, z, radius, dx, dz, r, range(radius, rolls));
	}

	/** {@code radius}, shrunk if needed so the continent's reach stays clear of the border with its neighbour. */
	private double capRadius(double radius, double nearestNeighbour) {
		double room = (nearestNeighbour - oceanGap) / (2.0 * REACH);
		return Math.max(Math.min(radius, room), Math.min(radius, MIN_RADIUS));
	}

	private static void lobe(double radius, double angleRoll, double offsetRoll, double radiusRoll, double[] dx,
			double[] dz, double[] r, int index) {
		double angle = 2.0 * Math.PI * angleRoll;
		double offset = radius * (LOBE_MIN_OFFSET + LOBE_OFFSET_RANGE * offsetRoll);
		dx[index] = Math.cos(angle) * offset;
		dz[index] = Math.sin(angle) * offset;
		r[index] = radius * (LOBE_MIN_RADIUS + LOBE_RADIUS_RANGE * radiusRoll);
	}

	// ---- Islands ----

	private double islands(double px, double pz, int x, int z) {
		int ci = (int) Math.floor(px / islandCellSizeX);
		int cj = (int) Math.floor(pz / islandCellSizeZ);
		double best = OPEN_OCEAN;
		for (int j = cj - 1; j <= cj + 1; j++) {
			for (int i = ci - 1; i <= ci + 1; i++) {
				int wi = WorldPeriod.wrapCell(i, islandCellsX);
				int wj = WorldPeriod.wrapCell(j, islandCellsZ);
				if (unit(hash(seed, wi, wj, 11)) >= settings.islandChance()) {
					continue;
				}
				double sx = (i + 0.25 + 0.5 * unit(hash(seed, wi, wj, 12))) * islandCellSizeX;
				double sz = (j + 0.25 + 0.5 * unit(hash(seed, wi, wj, 13))) * islandCellSizeZ;
				if (latticeType(wi, wj, sx, sz) != null || nearGuaranteed(sx, sz)) {
					// A special island instead (see islandInfluence), or too close to a guaranteed one.
					continue;
				}
				double radius = ISLAND_MIN_RADIUS + ISLAND_RADIUS_RANGE * unit(hash(seed, wi, wj, 14));
				double dx = sx - px;
				double dz = sz - pz;
				double distorted = Math.sqrt(dx * dx + dz * dz) + ISLAND_WARP * radius * islandWarp.sample(x, z);
				best = Math.max(best, (radius - distorted) / ISLAND_SCALE);
			}
		}
		return best;
	}

	// ---- Special islands ----

	/**
	 * How strongly a special island type shapes {@code (x, z)}: 1 over most of the island, falling to 0 at its
	 * radius (with a warped outline).
	 */
	public double islandInfluence(IslandType type, int x, int z) {
		double px = period.loopsX() ? Math.floorMod(x, period.x()) : x;
		double pz = period.loopsZ() ? Math.floorMod(z, period.z()) : z;
		double best = 0.0;
		if (finite) {
			for (SpecialIsland island : guaranteed) {
				if (island.type() == type) {
					best = Math.max(best, influence(island.radius(), nearestCopy(island.x() - px, period.x()),
							nearestCopy(island.z() - pz, period.z()), x, z));
				}
			}
		} else {
			int ri = (int) Math.floor(px / regionSizeX);
			int rj = (int) Math.floor(pz / regionSizeZ);
			for (int j = rj - 1; j <= rj + 1; j++) {
				for (int i = ri - 1; i <= ri + 1; i++) {
					for (SpecialIsland island : regionIslands(i, j)) {
						if (island.type() == type) {
							best = Math.max(best, influence(island.radius(), i * regionSizeX + island.x() - px,
									j * regionSizeZ + island.z() - pz, x, z));
						}
					}
				}
			}
		}
		if (settings.islandChance() > 0.0) {
			int ci = (int) Math.floor(px / islandCellSizeX);
			int cj = (int) Math.floor(pz / islandCellSizeZ);
			for (int j = cj - 1; j <= cj + 1; j++) {
				for (int i = ci - 1; i <= ci + 1; i++) {
					int wi = WorldPeriod.wrapCell(i, islandCellsX);
					int wj = WorldPeriod.wrapCell(j, islandCellsZ);
					if (unit(hash(seed, wi, wj, 11)) >= settings.islandChance()) {
						continue;
					}
					double sx = (i + 0.25 + 0.5 * unit(hash(seed, wi, wj, 12))) * islandCellSizeX;
					double sz = (j + 0.25 + 0.5 * unit(hash(seed, wi, wj, 13))) * islandCellSizeZ;
					if (latticeType(wi, wj, sx, sz) == type) {
						best = Math.max(best, influence(type.radius(unit(hash(seed, wi, wj, 14))), sx - px, sz - pz,
								x, z));
					}
				}
			}
		}
		return best;
	}

	/** Whether an ordinary island centred here would overlap a guaranteed special island. */
	private boolean nearGuaranteed(double sx, double sz) {
		double margin = ISLAND_MIN_RADIUS + ISLAND_RADIUS_RANGE + GUARANTEE_CLEARANCE;
		if (finite) {
			for (SpecialIsland island : guaranteed) {
				if (Math.hypot(nearestCopy(island.x() - sx, period.x()), nearestCopy(island.z() - sz, period.z()))
						< island.radius() + margin) {
					return true;
				}
			}
			return false;
		}
		int ri = (int) Math.floor(sx / regionSizeX);
		int rj = (int) Math.floor(sz / regionSizeZ);
		for (int j = rj - 1; j <= rj + 1; j++) {
			for (int i = ri - 1; i <= ri + 1; i++) {
				for (SpecialIsland island : regionIslands(i, j)) {
					if (Math.hypot(i * regionSizeX + island.x() - sx, j * regionSizeZ + island.z() - sz)
							< island.radius() + margin) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private double influence(double radius, double dx, double dz, int x, int z) {
		double distorted = Math.sqrt(dx * dx + dz * dz) + ISLAND_WARP * radius * islandWarp.sample(x, z);
		return smoothstep((radius - distorted) / (ISLAND_INFLUENCE_FALLOFF * radius));
	}

	/**
	 * The special type of the lattice island in cell {@code (wi, wj)} centred at {@code (sx, sz)}, or {@code null}
	 * for an ordinary island. The cheap roll comes first; only a hit pays for the deep-ocean check.
	 */
	private IslandType latticeType(int wi, int wj, double sx, double sz) {
		double roll = unit(hash(seed, wi, wj, 15));
		for (IslandType type : IslandType.values()) {
			if (roll < type.latticeChance()) {
				return isDeepOcean(sx, sz) ? type : null;
			}
			roll -= type.latticeChance();
		}
		return null;
	}

	private boolean isDeepOcean(double x, double z) {
		return continent((int) Math.floor(x), (int) Math.floor(z), new Eval(true)) <= IslandType.DEEP_OCEAN_LANDNESS;
	}

	/** The deepest of {@code count} candidates (unclamped continent landness), or {@code null} if none is deep. */
	private double[] deepestSpot(double minX, double minZ, double sizeX, double sizeZ, int count,
			SplittableRandom random, List<SpecialIsland> avoid) {
		double[] best = null;
		double bestScore = IslandType.DEEP_OCEAN_LANDNESS;
		for (int c = 0; c < count; c++) {
			double x = minX + sizeX * (GUARANTEE_MARGIN + (1.0 - 2.0 * GUARANTEE_MARGIN) * random.nextDouble());
			double z = minZ + sizeZ * (GUARANTEE_MARGIN + (1.0 - 2.0 * GUARANTEE_MARGIN) * random.nextDouble());
			double score = continent((int) Math.floor(x), (int) Math.floor(z), new Eval(false));
			for (SpecialIsland other : avoid) {
				// Keep guaranteed islands apart: a near one counts as land.
				double d = Math.hypot(nearestCopy(other.x() - x, period.x()), nearestCopy(other.z() - z, period.z()));
				score = Math.max(score, 3.0 - d / 1000.0);
			}
			if (score < bestScore) {
				bestScore = score;
				best = new double[] {x, z};
			}
		}
		return best;
	}

	private SpecialIsland[] placeGuaranteedFinite() {
		SplittableRandom random = new SplittableRandom(seed ^ 0x510E527FADE682D1L);
		List<SpecialIsland> placed = new ArrayList<>();
		for (IslandType type : IslandType.values()) {
			for (int n = 0; n < type.guaranteedFinite(); n++) {
				double[] spot = deepestSpot(0.0, 0.0, period.x(), period.z(), GUARANTEE_CANDIDATES_FINITE, random,
						placed);
				if (spot != null) {
					placed.add(new SpecialIsland(type, spot[0], spot[1], type.radius(random.nextDouble())));
				}
			}
		}
		return placed.toArray(SpecialIsland[]::new);
	}

	/** Infinite worlds: region {@code (i, j)}'s guaranteed islands, positions relative to the region's corner. */
	private SpecialIsland[] regionIslands(int i, int j) {
		int wi = WorldPeriod.wrapCell(i, regionsX);
		int wj = WorldPeriod.wrapCell(j, regionsZ);
		long key = ((long) wi << 32) | (wj & 0xFFFFFFFFL);
		return regionIslands.computeIfAbsent(key, k -> {
			SplittableRandom random = new SplittableRandom(hash(seed, wi, wj, 60));
			double minX = wi * regionSizeX;
			double minZ = wj * regionSizeZ;
			List<SpecialIsland> placed = new ArrayList<>();
			List<SpecialIsland> absolute = new ArrayList<>();
			for (IslandType type : IslandType.values()) {
				for (int n = 0; n < type.guaranteedPerRegion(); n++) {
					double[] spot = deepestSpot(minX, minZ, regionSizeX, regionSizeZ, GUARANTEE_CANDIDATES_REGION,
							random, absolute);
					if (spot != null) {
						double radius = type.radius(random.nextDouble());
						absolute.add(new SpecialIsland(type, spot[0], spot[1], radius));
						placed.add(new SpecialIsland(type, spot[0] - minX, spot[1] - minZ, radius));
					}
				}
			}
			return placed.toArray(SpecialIsland[]::new);
		});
	}

	// ---- Helpers ----

	private static double smoothstep(double t) {
		double f = Math.clamp(t, 0.0, 1.0);
		return f * f * (3.0 - 2.0 * f);
	}

	private static PeriodicGradientNoise[] octaves(long seed, WorldPeriod period, double... cellSizes) {
		PeriodicGradientNoise[] noises = new PeriodicGradientNoise[cellSizes.length];
		for (int k = 0; k < cellSizes.length; k++) {
			noises[k] = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 0x632BE59BD9B4E019L * (k + 1)),
					cellSizes[k], period);
		}
		return noises;
	}

	/** Octaves with halving amplitude, normalised to about ±1. */
	private static double fbm(PeriodicGradientNoise[] noises, int x, int z) {
		double value = 0.0;
		double amplitude = 1.0;
		double sum = 0.0;
		for (PeriodicGradientNoise noise : noises) {
			value += amplitude * noise.sample(x, z);
			sum += amplitude;
			amplitude *= 0.5;
		}
		return value / sum;
	}

	private static long hash(long seed, int i, int j, int salt) {
		return PeriodicGradientNoise.mix(seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL
				+ salt * 0xD1B54A32D192ED03L);
	}

	/** A hash as a double in {@code [0, 1)}. */
	private static double unit(long hash) {
		return (hash >>> 11) * 0x1.0p-53;
	}

	/** The shortest signed offset along an axis, through the seam where that is shorter. */
	private static double nearestCopy(double delta, int axisPeriod) {
		if (axisPeriod == 0) {
			return delta;
		}
		return delta - axisPeriod * Math.rint(delta / axisPeriod);
	}

	/** Distance from 0 along an axis, through the seam where that is shorter. */
	private static double wrappedDistance(int coordinate, int axisPeriod) {
		if (axisPeriod == 0) {
			return Math.abs((double) coordinate);
		}
		int wrapped = Math.floorMod(coordinate, axisPeriod);
		return Math.min(wrapped, axisPeriod - wrapped);
	}
}
