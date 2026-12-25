package com.innspectre.ecoscape.worldgen.relief;

import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

import java.util.Arrays;

/**
 * Rivers and lakes on a relief map, from its drainage (see {@link FlowErosion}): what every block column needs to
 * carve a channel, shape the banks and fill water.
 *
 * <ul>
 *   <li><b>Rivers</b> start where {@link FlowErosion#STREAM_AREA} cells drain. Width follows real rivers (bankfull
 *   width ≈ 2.5 m × √(km² drained)), {@link #WIDTH_EXAGGERATION} × wider than true scale: brooks 1–2 blocks, big
 *   rivers up to {@link #MAX_WIDTH}. Depth 1 + width / 5, at most 5.</li>
 *   <li><b>Water level</b> in whole blocks: 1–2 blocks below the ground along the river, never rising downstream,
 *   at least the level of a lake it flows into, sea level at the mouth. Each drop of a block is a riffle or, on steep
 *   ground, a small fall.</li>
 *   <li><b>Course</b>: a Catmull-Rom curve through the cells (main upstream branch to the next cell down), swung
 *   sideways by a periodic noise on flat ground so lowland rivers meander.</li>
 *   <li><b>Banks</b>: just above the water next to the channel, then a side slope that only trims ground standing above
 *   it, out to where it clears the terrain (its detail included): about 45° for small streams in steep ground (a
 *   gully, not a slot), down to {@link #FLOODPLAIN_SLOPE} for big lowland rivers (a floodplain).</li>
 *   <li><b>Size along the course</b>: wider and shallower on flat ground, narrower on steep ground, and ±25% by a
 *   slow noise, so a river is not one width from bend to bend.</li>
 *   <li><b>Estuaries</b>: rivers at least {@link #ESTUARY_MIN_WIDTH} wide flare over their last
 *   {@link #ESTUARY_CELLS} cells (about 160 blocks) to up to {@link #ESTUARY_FLARE} + 1 times their width at the
 *   mouth, with the water
 *   at sea level, a block deeper, and low mud-flat banks.</li>
 *   <li><b>Lakes</b> ({@link FlowErosion#lakes}): water up to just below the spill level, wherever the ground is
 *   lower, within a cell of the hollow; a rim keeps it in a cell further out.</li>
 * </ul>
 * Built from the map alone (deterministic), so a map read from the disk cache gets the same network.
 */
public final class RiverNetwork {
	static final double WIDTH_EXAGGERATION = 3.0;
	static final float MAX_WIDTH = 24.0F;
	/** Bank side slopes (rise per block): a big river on flat ground … a small stream in steep ground. */
	static final double FLOODPLAIN_SLOPE = 0.12;
	static final double GULLY_SLOPE = 1.1;
	/** How far the bank slope reaches beyond the channel at most, and at least, blocks. */
	static final float MAX_REACH = 16.0F;
	static final float MIN_REACH = 2.0F;
	/** The terrain's detail stands up to about this far above the map's ground: banks trim up to there. */
	static final double DETAIL = 3.0;
	/** Estuaries: from this river width, over this many cells before the sea, flaring by this much at the mouth. */
	static final float ESTUARY_MIN_WIDTH = 3.0F;
	static final int ESTUARY_CELLS = 20;
	static final double ESTUARY_FLARE = 2.0;
	/** Estuary banks this close to the water are mud flats, blocks. */
	static final double MUDFLAT_REACH = 4.0;
	/**
	 * A mouth's channel runs on until the map's ground is this far below sea level (blocks): past the coastline, so
	 * it cuts through the shore's dry edge (the beach is laid from a wobbled coastline) instead of stopping behind a
	 * sand bar.
	 */
	private static final double MOUTH_END = -2.5;
	/** Half-width cap (blocks), so a channel and its bank stay within the lookup's reach. */
	static final float MAX_HALF = 20.0F;
	/** Width noise: cell (blocks) and strength (±). */
	private static final double WIDTH_NOISE_SCALE = 90.0;
	private static final double WIDTH_NOISE = 0.25;
	/** Metres per block and km² per cell (one cell = 8 blocks of 17.5 m). */
	private static final double M_PER_BLOCK = 17.5;
	private static final double KM2_PER_CELL = Math.pow(ReliefLibrary.CELL_BLOCKS * M_PER_BLOCK / 1000.0, 2);
	/** Index bucket size in blocks; lookups search ±{@link #SEARCH} buckets. */
	private static final int BUCKET = 16;
	private static final int SEARCH = 2;
	/** Meanders: noise cell (blocks) and how far the course swings (blocks, before the flatness factor). */
	private static final double MEANDER_SCALE = 56.0;
	/**
	 * A small wiggle every course swings by, even on steep ground (blocks, noise cell in blocks): on an even slope
	 * the routing runs straight along a grid row or diagonal, which no stream does.
	 */
	private static final double WIGGLE = 2.5;
	private static final double WIGGLE_SCALE = 28.0;
	/**
	 * Where side streams join: this far along the main river's next segment (0 … 1), the largest first and the
	 * others further down, so they meet it angled downstream and two from opposite banks don't meet at one point
	 * (which looks like one stream crossing the other).
	 */
	private static final float[] JOIN_AT = {0.45F, 0.9F};
	/** Over this share of a segment the main river widens after a side stream joins. */
	private static final float JOIN_WIDEN = 0.2F;
	/** Slope (blocks per block) above which ground counts as steep: no floodplain, no meanders. */
	private static final double STEEP = 0.25;
	/** Course smoothing: cells along the river each way; course points every this many blocks. */
	private static final int SMOOTH = 2;
	private static final double SAMPLE_SPACING = 0.5;
	/** Ground next to the channel is kept up to the water's top within this many blocks (holds the water in). */
	private static final double LEVEE_REACH = 4.0;

	private final ReliefMap map;
	private final int periodX;
	private final int periodZ;
	private final int nx;
	private final int nz;
	private final double cellX;
	private final double cellZ;

	// Course samples, about one per block along every river.
	private final float[] sx;
	private final float[] sz;
	private final float[] sHalf;
	private final float[] sBank;
	private final float[] sSlope;
	private final float[] sCurve;
	private final boolean[] sEstuary;
	/** Water: blocks above sea level of the water's top (exclusive), and depth. */
	private final short[] sWater;
	private final byte[] sDepth;
	private final int count;
	private final int bucketsX;
	private final int bucketsZ;
	private final int[] bucketStart;
	private final int[] bucketItems;

	// Lakes per cell.
	private final int[] lakeId;
	private final short[] lakeWater;
	private final int lakeCount;
	/** River cells whose water would rise downstream (should be none; see the tests). */
	final int risingSteps;
	/** Cells with a river (land, enough drainage; lake cells on the flow path too, where the lake has no water). */
	final boolean[] riverCells;

	/** What one block column holds. Reused per thread; read it before the next lookup. */
	public static final class Column {
		/** Inside a river channel or lake: water fills air below {@link #waterTop} (absolute y, exclusive). */
		public boolean water;
		public int waterTop;
		/** River channel: solid only below this y (the bed). Integer.MAX_VALUE: no carving. */
		public int floorTop;
		/** Banks: solid only below this y. Integer.MAX_VALUE: no cap. */
		public int capTop;
		/** Banks and lake rims: solid at least up to this y (inclusive). Integer.MIN_VALUE: none. */
		public int leveeTop;
		/** In a lake (rather than a river). */
		public boolean lake;
		/** In an estuary (a river's flared, sea-level mouth). */
		public boolean estuary;
		/** On an estuary's bank, near the water: a mud flat (its water's top in {@link #mudflatTop}). */
		public boolean mudflat;
		public int mudflatTop;
		/** River: how far across the channel (0 centre … 1 edge); steepness of the ground there (0 flat … 1). */
		public float across;
		public float steep;

		void clear() {
			water = false;
			lake = false;
			estuary = false;
			mudflat = false;
			mudflatTop = Integer.MIN_VALUE;
			waterTop = Integer.MIN_VALUE;
			floorTop = Integer.MAX_VALUE;
			capTop = Integer.MAX_VALUE;
			leveeTop = Integer.MIN_VALUE;
			across = 1.0F;
			steep = 0.0F;
		}

		public boolean any() {
			return water || mudflat || floorTop != Integer.MAX_VALUE || capTop != Integer.MAX_VALUE
					|| leveeTop != Integer.MIN_VALUE;
		}
	}

	private static final ThreadLocal<Column> COLUMN = ThreadLocal.withInitial(Column::new);

	RiverNetwork(ReliefMap map, float[] e, int[] pin, int nx, int nz, WorldPeriod period, long seed) {
		this.map = map;
		this.periodX = period.x();
		this.periodZ = period.z();
		this.nx = nx;
		this.nz = nz;
		this.cellX = (double) periodX / nx;
		this.cellZ = (double) periodZ / nz;
		int n = nx * nz;

		FlowErosion.Routing routing = FlowErosion.pin(
				FlowErosion.mergeParallel(FlowErosion.route(e, nx, nz), e, nx, nz), pin, e, nx, nz);
		FlowErosion.Lakes lakes = FlowErosion.lakes(e, routing, nx, nz);
		this.lakeId = lakes.id();
		this.lakeCount = lakes.count();
		this.lakeWater = new short[lakeCount];
		for (int l = 0; l < lakeCount; l++) {
			lakeWater[l] = (short) Math.max(0, (int) Math.floor(lakes.level()[l]));
		}

		int[] receiver = routing.receiver();
		float[] area = routing.area();
		boolean[] river = new boolean[n];
		this.riverCells = river;
		float[] width = new float[n];
		for (int c = 0; c < n; c++) {
			// Lake cells on the flow path count too (their water is the lake's): under the lake the lake's column wins,
			// but where the ground stands above its water (a sill, or a narrow arm: diagonal cells just under the
			// level with higher ground between) the channel carries the outflow on (in-game test 12: a 35-block gap).
			river[c] = e[c] > FlowErosion.SEA && area[c] >= FlowErosion.STREAM_AREA;
			if (river[c]) {
				double widthM = 2.5 * Math.sqrt(area[c] * KM2_PER_CELL);
				width[c] = (float) Math.clamp(widthM / M_PER_BLOCK * WIDTH_EXAGGERATION, 1.0, MAX_WIDTH);
			}
		}

		// Water levels (blocks above sea): 1 below the ground, never rising downstream (upstream first) ...
		float[] level = new float[n];
		for (int c = 0; c < n; c++) {
			// Lake cells: the lake's water, fixed (a deep cell's ground would put it below the lake).
			level[c] = !river[c] ? 0.0F : lakeId[c] >= 0 ? lakeWater[lakeId[c]] : Math.max(0.0F, e[c] - 1.0F);
		}
		int[] order = routing.order();
		for (int i = routing.count() - 1; i >= 0; i--) {
			int c = order[i];
			int r = receiver[c];
			if (r < 0 || !river[r] || lakeId[r] >= 0) {
				continue;
			}
			float from = river[c] ? level[c] : lakeId[c] >= 0 ? lakeWater[lakeId[c]] : Float.NaN;
			if (!Float.isNaN(from)) {
				level[r] = Math.min(level[r], from);
			}
		}
		// ... and never below the lake the river runs into (downstream first; keeps the order).
		float[] lakeBelow = new float[n];
		Arrays.fill(lakeBelow, Float.NEGATIVE_INFINITY);
		for (int i = 0; i < routing.count(); i++) {
			int c = order[i];
			int r = receiver[c];
			if (!river[c] || r < 0) {
				continue;
			}
			lakeBelow[c] = lakeId[r] >= 0 ? lakeWater[lakeId[r]] : river[r] ? lakeBelow[r] : Float.NEGATIVE_INFINITY;
			level[c] = Math.max(level[c], lakeBelow[c]);
		}

		// Estuaries: cells to the sea along the flow (downstream first), and how far into the estuary each cell is.
		int[] toSea = new int[n];
		float[] estuary = new float[n];
		for (int i = 0; i < routing.count(); i++) {
			int c = order[i];
			int r = receiver[c];
			toSea[c] = r < 0 || e[r] <= FlowErosion.SEA ? 1 : toSea[r] == 0 ? 0 : toSea[r] + 1;
			if (river[c] && width[c] >= ESTUARY_MIN_WIDTH && toSea[c] > 0 && toSea[c] <= ESTUARY_CELLS) {
				// A funnel: the flare grows towards the mouth (t^1.5 of the way in).
				double t = 1.0 - (toSea[c] - 1.0) / ESTUARY_CELLS;
				estuary[c] = (float) (t * Math.sqrt(t));
				level[c] = 0.0F;
			}
		}

		// Self-check: water never rises downstream (whole blocks, as placed).
		int rising = 0;
		for (int c = 0; c < n; c++) {
			int r = receiver[c];
			if (river[c] && r >= 0 && river[r] && Math.floor(level[r]) > Math.floor(level[c])) {
				rising++;
			}
		}
		this.risingSteps = rising;

		// Main upstream branch of every river cell (for the curve's tangent).
		int[] mainUp = new int[n];
		Arrays.fill(mainUp, -1);
		for (int c = 0; c < n; c++) {
			int r = receiver[c];
			if (river[c] && r >= 0 && river[r] && (mainUp[r] < 0 || area[c] > area[mainUp[r]])) {
				mainUp[r] = c;
			}
		}

		// The wet lake cell (largest flow) each river cell without a river upstream drains, if any: its channel starts
		// in the lake, so it meets the lake water instead of starting half a cell away from it.
		int[] lakeUp = new int[n];
		Arrays.fill(lakeUp, -1);
		for (int c = 0; c < n; c++) {
			int r = receiver[c];
			if (!river[c] && lakeId[c] >= 0 && r >= 0 && river[r] && mainUp[r] < 0
					&& (lakeUp[r] < 0 || area[c] > area[lakeUp[r]])) {
				lakeUp[r] = c;
			}
		}

		// Steepness per cell (0 flat … 1 steep), from the map's gradient.
		float[] steep = new float[n];
		for (int y = 0; y < nz; y++) {
			for (int x = 0; x < nx; x++) {
				int c = y * nx + x;
				if (!river[c]) {
					continue;
				}
				double gx = (e[y * nx + Grids.wrap(x + 1, nx)] - e[y * nx + Grids.wrap(x - 1, nx)]) / (2 * cellX);
				double gz = (e[Grids.wrap(y + 1, nz) * nx + x] - e[Grids.wrap(y - 1, nz) * nx + x]) / (2 * cellZ);
				steep[c] = (float) Math.clamp(Math.sqrt(gx * gx + gz * gz) / STEEP, 0.0, 1.0);
			}
		}

		// Smoothed course points: each river cell's centre averaged with up to SMOOTH cells along the river either way
		// (main upstream branch, and downstream), so courses don't follow the grid's 45° steps.
		float[] pathX = new float[n];
		float[] pathZ = new float[n];
		for (int c = 0; c < n; c++) {
			if (!river[c]) {
				continue;
			}
			double x0 = centreX(c);
			double z0 = centreZ(c);
			double sumX = 0.0;
			double sumZ = 0.0;
			double weight = 1.0;
			int up = c;
			int down = c;
			for (int s = 1; s <= SMOOTH; s++) {
				up = up >= 0 ? mainUp[up] : -1;
				down = down >= 0 && receiver[down] >= 0 && river[receiver[down]] ? receiver[down] : -1;
				double w = 1.0 - s / (SMOOTH + 1.0);
				if (up >= 0) {
					sumX += w * wrappedDelta(centreX(up) - x0, periodX);
					sumZ += w * wrappedDelta(centreZ(up) - z0, periodZ);
					weight += w;
				}
				if (down >= 0) {
					sumX += w * wrappedDelta(centreX(down) - x0, periodX);
					sumZ += w * wrappedDelta(centreZ(down) - z0, periodZ);
					weight += w;
				}
			}
			pathX[c] = (float) (x0 + sumX / weight);
			pathZ[c] = (float) (z0 + sumZ / weight);
		}

		// Meanders: each course point swings sideways (across the river's direction there) on flat ground, more for
		// wider rivers. The points move rather than the curve's samples, so a tributary's curve ends on the main
		// river's swung course instead of beside it.
		PeriodicGradientNoise meander = new PeriodicGradientNoise(seed + 71, MEANDER_SCALE, period);
		PeriodicGradientNoise wiggle = new PeriodicGradientNoise(seed + 79, WIGGLE_SCALE, period);
		float[] swungX = new float[n];
		float[] swungZ = new float[n];
		for (int c = 0; c < n; c++) {
			if (!river[c]) {
				continue;
			}
			int r = receiver[c];
			double ax = mainUp[c] >= 0 ? pathX[mainUp[c]] : pathX[c];
			double az = mainUp[c] >= 0 ? pathZ[mainUp[c]] : pathZ[c];
			double bx = r >= 0 ? pointX(r, river, pathX) : pathX[c];
			double bz = r >= 0 ? pointZ(r, river, pathZ) : pathZ[c];
			double tx = wrappedDelta(bx - ax, periodX);
			double tz = wrappedDelta(bz - az, periodZ);
			double len = Math.hypot(tx, tz);
			swungX[c] = pathX[c];
			swungZ[c] = pathZ[c];
			if (len > 1.0e-6) {
				float flat = 1.0F - steep[c];
				double swing = (3.0 + 0.8 * width[c]) * flat * flat
						* meander.sample((int) Math.floor(pathX[c]), (int) Math.floor(pathZ[c]))
						+ WIGGLE * Math.clamp(1.8 * wiggle.sample((int) Math.floor(pathX[c]), (int) Math.floor(pathZ[c])), -1.0, 1.0);
				swungX[c] = wrap(pathX[c] - tz / len * swing, periodX);
				swungZ[c] = wrap(pathZ[c] + tx / len * swing, periodZ);
			}
		}
		pathX = swungX;
		pathZ = swungZ;

		// Side streams (a river cell flowing into a river cell that isn't its main branch): where along the main river's
		// next segment each joins (joinAt), and the first join on each main segment (where it widens).
		float[] joinAt = new float[n];
		float[] widenAt = new float[n];
		Arrays.fill(joinAt, Float.NaN);
		Arrays.fill(widenAt, Float.NaN);
		{
			java.util.List<Integer> list = new java.util.ArrayList<>();
			for (int c = 0; c < n; c++) {
				int r = receiver[c];
				if (river[c] && r >= 0 && river[r] && mainUp[r] != c && receiver[r] >= 0) {
					list.add(c);
				}
			}
			// Largest first within each main cell.
			list.sort((a, b) -> Float.compare(area[b], area[a]));
			int[] rank = new int[n];
			for (int c : list) {
				int r = receiver[c];
				float t = JOIN_AT[Math.min(rank[r]++, JOIN_AT.length - 1)];
				joinAt[c] = t;
				widenAt[r] = Float.isNaN(widenAt[r]) ? t : Math.min(widenAt[r], t);
			}
		}

		// Course samples.
		PeriodicGradientNoise widthNoise = new PeriodicGradientNoise(seed + 73, WIDTH_NOISE_SCALE, period);
		Samples samples = new Samples();
		for (int c = 0; c < n; c++) {
			if (!river[c] || receiver[c] < 0) {
				continue;
			}
			int r = receiver[c];
			double[] ctl = controls(c, receiver, mainUp, river, pathX, pathZ);
			double x0 = ctl[0], z0 = ctl[1], x1 = ctl[2], z1 = ctl[3], x2 = ctl[4], z2 = ctl[5], x3 = ctl[6], z3 = ctl[7];
			boolean side = !Float.isNaN(joinAt[c]);
			if (side) {
				// End on the main river's course a little way down its next segment, heading the way it flows.
				double[] main = controls(r, receiver, mainUp, river, pathX, pathZ);
				double t = joinAt[c];
				double jx = catmullRom(main[0], main[2], main[4], main[6], t);
				double jz = catmullRom(main[1], main[3], main[5], main[7], t);
				double dx = catmullRomSlope(main[0], main[2], main[4], main[6], t);
				double dz = catmullRomSlope(main[1], main[3], main[5], main[7], t);
				double dl = Math.max(1.0e-6, Math.hypot(dx, dz));
				x2 = x1 + wrappedDelta(jx - x1, periodX);
				z2 = z1 + wrappedDelta(jz - z1, periodZ);
				double reach = Math.max(cellX, Math.hypot(x2 - x1, z2 - z1));
				x3 = x2 + dx / dl * reach;
				z3 = z2 + dz / dl * reach;
			}
			// A tributary keeps its own size to the junction (it would otherwise flare to the main river's width over
			// its last cell); the main branch grows into the next cell's size.
			// Width: the main inflow's until the first side stream joins this segment, then this cell's (which counts
			// the side streams' flow), widening over JOIN_WIDEN; without side streams it grows along the segment.
			boolean continues = river[r] && mainUp[r] == c;
			boolean mouth = e[r] <= FlowErosion.SEA;
			float wIn = mainUp[c] >= 0 ? width[mainUp[c]] : width[c];
			float wOut = width[c];
			float widen = widenAt[c];
			float est1 = estuary[c];
			float est2 = continues ? estuary[r] : mouth && est1 > 0.0F ? 1.0F : est1;
			int water1 = (int) Math.floor(level[c]);
			int water2 = river[r] ? (int) Math.floor(level[r]) : water1;
			if (side && joinAt[c] >= 0.5F && receiver[r] >= 0 && river[receiver[r]]) {
				// Joins the main river past its segment's midpoint, where its water is the next cell's.
				water2 = Math.min(water2, (int) Math.floor(level[receiver[r]]));
			}
			float flat1 = 1.0F - steep[c];
			int steps = (int) Math.ceil(Math.hypot(x2 - x1, z2 - z1) / SAMPLE_SPACING);
			// Out of a lake: a straight lead-in from the lake cell's centre to this cell's course point.
			int lead = 0;
			double lx = x1;
			double lz = z1;
			if (!side && lakeUp[c] >= 0) {
				lx = x1 + wrappedDelta(centreX(lakeUp[c]) - x1, periodX);
				lz = z1 + wrappedDelta(centreZ(lakeUp[c]) - z1, periodZ);
				lead = (int) Math.ceil(Math.hypot(x1 - lx, z1 - lz) / SAMPLE_SPACING);
			}
			for (int s = -lead; s < steps; s++) {
				double t = s < 0 ? 0.0 : (double) s / steps;
				double px;
				double pz;
				if (s < 0) {
					double u = (double) (s + lead) / lead;
					px = lx + (x1 - lx) * u;
					pz = lz + (z1 - lz) * u;
				} else {
					px = catmullRom(x0, x1, x2, x3, t);
					pz = catmullRom(z0, z1, z2, z3, t);
				}
				float w;
				if (side) {
					w = wOut;
				} else if (Float.isNaN(widen)) {
					w = (float) (wIn + (wOut - wIn) * t);
				} else {
					double grow = Math.clamp((t - widen) / JOIN_WIDEN, 0.0, 1.0);
					w = (float) (wIn + (wOut - wIn) * grow);
				}
				int water = t < 0.5 ? water1 : water2;
				float sx0 = wrap(px, periodX);
				float sz0 = wrap(pz, periodZ);
				if (mouth && map.height((int) Math.floor(sx0), (int) Math.floor(sz0)) < MOUTH_END) {
					// The channel ends a little past the coastline (through the beach's edge); beyond it is the sea.
					continue;
				}
				// Hydraulic shape at the same flow: wide and shallow on flat ground, narrow and deep on steep ground.
				double shape = (0.8 + 0.4 * flat1)
						* (1.0 + WIDTH_NOISE * widthNoise.sample((int) Math.floor(sx0), (int) Math.floor(sz0)));
				float est = (float) (est1 + (est2 - est1) * t);
				float local = (float) Math.max(1.0, w * shape * (1.0 + ESTUARY_FLARE * est));
				local = Math.min(local, 2.0F * MAX_HALF);
				int depth = (int) Math.clamp(Math.round(1.0 + w / 5.0 / Math.sqrt(shape) + est), 1, 6);
				// Bank: side slope from the size and the ground; reach until it clears the terrain's detail.
				double small = Math.clamp(local / MAX_WIDTH, 0.0, 1.0);
				double flatSlope = GULLY_SLOPE * 0.5 + (FLOODPLAIN_SLOPE - GULLY_SLOPE * 0.5) * small;
				double steepSlope = GULLY_SLOPE - 0.4 * small;
				double slope = steepSlope + (flatSlope - steepSlope) * flat1;
				slope += (FLOODPLAIN_SLOPE - slope) * est;
				double relief = map.height((int) Math.floor(sx0), (int) Math.floor(sz0)) + 0.5 + DETAIL - (water + 1);
				float reach = (float) Math.clamp(relief / slope, MIN_REACH, MAX_REACH);
				reach = Math.min(reach, SEARCH * BUCKET - 1.0F - local / 2.0F);
				// Where the slope can't climb to the terrain within the reach, it steepens (a curve, gentle by the
				// water): stopping short would leave a step up to untrimmed ground, a second bank above a bench.
				float curve = (float) Math.max(0.0, (relief - slope * reach) / (reach * reach));
				samples.add(sx0, sz0, local / 2.0F, reach, (float) slope, curve, water, depth, est > 0.3F);
			}
		}
		this.count = samples.size;
		this.sx = Arrays.copyOf(samples.x, count);
		this.sz = Arrays.copyOf(samples.z, count);
		this.sHalf = Arrays.copyOf(samples.half, count);
		this.sBank = Arrays.copyOf(samples.bank, count);
		this.sSlope = Arrays.copyOf(samples.slope, count);
		this.sCurve = Arrays.copyOf(samples.curve, count);
		this.sEstuary = Arrays.copyOf(samples.estuary, count);
		this.sWater = Arrays.copyOf(samples.water, count);
		this.sDepth = Arrays.copyOf(samples.depth, count);

		// Bucket index (CSR).
		this.bucketsX = Math.max(1, periodX / BUCKET);
		this.bucketsZ = Math.max(1, periodZ / BUCKET);
		int buckets = bucketsX * bucketsZ;
		this.bucketStart = new int[buckets + 1];
		int[] bucketOf = new int[count];
		for (int i = 0; i < count; i++) {
			bucketOf[i] = bucket(sx[i], sz[i]);
			bucketStart[bucketOf[i] + 1]++;
		}
		for (int b = 0; b < buckets; b++) {
			bucketStart[b + 1] += bucketStart[b];
		}
		this.bucketItems = new int[count];
		int[] fill = Arrays.copyOf(bucketStart, buckets);
		for (int i = 0; i < count; i++) {
			bucketItems[fill[bucketOf[i]]++] = i;
		}
	}

	/** Number of lakes and of course samples (about one per block of river). */
	public int lakeCount() {
		return lakeCount;
	}

	public int sampleCount() {
		return count;
	}

	/**
	 * What block column {@code (x, z)} holds (see {@link Column}), with sea level {@code seaLevel}. The result is
	 * reused by the next call on this thread.
	 */
	public Column column(int x, int z, int seaLevel) {
		Column out = COLUMN.get();
		out.clear();
		double px = Math.floorMod(x, periodX) + 0.5;
		double pz = Math.floorMod(z, periodZ) + 0.5;
		double natural = seaLevel + 0.5 + map.height(x, z);
		lake(out, px, pz, natural, seaLevel);
		if (out.lake) {
			return out;
		}
		int bx = (int) Math.floor(px / BUCKET);
		int bz = (int) Math.floor(pz / BUCKET);
		double bestAcross = Double.MAX_VALUE;
		for (int dz = -SEARCH; dz <= SEARCH; dz++) {
			int row = Grids.wrap(bz + dz, bucketsZ) * bucketsX;
			for (int dx = -SEARCH; dx <= SEARCH; dx++) {
				int b = row + Grids.wrap(bx + dx, bucketsX);
				for (int k = bucketStart[b]; k < bucketStart[b + 1]; k++) {
					int i = bucketItems[k];
					double ddx = wrappedDelta(sx[i] - px, periodX);
					double ddz = wrappedDelta(sz[i] - pz, periodZ);
					double d = Math.sqrt(ddx * ddx + ddz * ddz);
					// At least 0.8 either side, so a one-block brook is continuous between samples.
					float half = Math.max(sHalf[i], 0.8F);
					float bank = sBank[i];
					if (d > half + bank) {
						continue;
					}
					int waterTop = seaLevel + sWater[i];
					if (d <= half) {
						// In the channel: a rounded bed, deepest in the middle.
						double across = d / half;
						int floor = waterTop - Math.max(1, (int) Math.round(sDepth[i] * (1.0 - across * across)));
						if (across < bestAcross) {
							bestAcross = across;
							out.water = true;
							out.waterTop = waterTop;
							out.across = (float) across;
							out.estuary = sEstuary[i];
						}
						out.floorTop = Math.min(out.floorTop, floor);
					} else {
						// On the bank: just above the water at the channel, then the side slope (trims only what stands
						// above it).
						double off = d - half;
						int cap = (int) Math.ceil(waterTop + 1 + sSlope[i] * off + sCurve[i] * off * off);
						out.capTop = Math.min(out.capTop, cap);
						// Levees hold river water above lower ground; not in estuaries (at sea level, the sea holds it) nor
						// where the ground is already under the water (they made a bar across the mouth, in the sea).
						if (off < Math.min(LEVEE_REACH, 0.6 * bank) && !sEstuary[i] && natural >= waterTop - 1) {
							out.leveeTop = Math.max(out.leveeTop, waterTop);
						}
						if (sEstuary[i] && off < MUDFLAT_REACH) {
							out.mudflat = true;
							out.mudflatTop = Math.max(out.mudflatTop, waterTop);
						}
					}
				}
			}
		}
		if (out.water) {
			// A column can't be both bed and levee: water wins.
			out.leveeTop = Integer.MIN_VALUE;
			out.capTop = Math.min(out.capTop, out.floorTop);
			out.steep = steepAt(px, pz);
		}
		return out;
	}

	private void lake(Column out, double px, double pz, double natural, int seaLevel) {
		if (lakeCount == 0) {
			return;
		}
		int ci = (int) Math.floor(px / cellX);
		int cj = (int) Math.floor(pz / cellZ);
		int near = -1;
		int rim = -1;
		for (int dj = -2; dj <= 2 && near < 0; dj++) {
			for (int di = -2; di <= 2; di++) {
				int id = lakeId[Grids.wrap(cj + dj, nz) * nx + Grids.wrap(ci + di, nx)];
				if (id < 0) {
					continue;
				}
				if (Math.abs(di) <= 1 && Math.abs(dj) <= 1) {
					near = id;
					break;
				}
				rim = id;
			}
		}
		if (near >= 0) {
			int waterTop = seaLevel + lakeWater[near];
			if (natural < waterTop) {
				out.lake = true;
				out.water = true;
				out.waterTop = waterTop;
				// The bed at the map's ground, and at least a block under the water: the terrain's detail would
				// otherwise poke out of shallow water as dry patches.
				out.floorTop = waterTop - Math.max(1, (int) Math.round(waterTop - natural));
			}
		} else if (rim >= 0) {
			out.leveeTop = seaLevel + lakeWater[rim] - 1;
		}
	}

	private float steepAt(double px, double pz) {
		int x = (int) Math.floor(px);
		int z = (int) Math.floor(pz);
		double gx = (map.height(x + 4, z) - map.height(x - 4, z)) / 8.0;
		double gz = (map.height(x, z + 4) - map.height(x, z - 4)) / 8.0;
		return (float) Math.clamp(Math.sqrt(gx * gx + gz * gz) / STEEP, 0.0, 1.0);
	}

	private int bucket(float x, float z) {
		int bx = Math.min(bucketsX - 1, (int) (x / BUCKET));
		int bz = Math.min(bucketsZ - 1, (int) (z / BUCKET));
		return bz * bucketsX + bx;
	}

	/**
	 * Catmull-Rom control points of a river cell's segment to its receiver ({@code x0, z0, x1, z1, x2, z2, x3, z3}),
	 * unwrapped around the cell's own point: the main upstream branch before it (or a mirror), the receiver's point,
	 * and the point after that (or a mirror).
	 */
	private double[] controls(int c, int[] receiver, int[] mainUp, boolean[] river, float[] pathX, float[] pathZ) {
		int r = receiver[c];
		double x1 = pathX[c];
		double z1 = pathZ[c];
		double x2 = x1 + wrappedDelta(pointX(r, river, pathX) - x1, periodX);
		double z2 = z1 + wrappedDelta(pointZ(r, river, pathZ) - z1, periodZ);
		double x0;
		double z0;
		if (mainUp[c] >= 0) {
			x0 = x1 + wrappedDelta(pathX[mainUp[c]] - x1, periodX);
			z0 = z1 + wrappedDelta(pathZ[mainUp[c]] - z1, periodZ);
		} else {
			x0 = 2 * x1 - x2;
			z0 = 2 * z1 - z2;
		}
		double x3;
		double z3;
		if (river[r] && receiver[r] >= 0) {
			x3 = x2 + wrappedDelta(pointX(receiver[r], river, pathX) - x2, periodX);
			z3 = z2 + wrappedDelta(pointZ(receiver[r], river, pathZ) - z2, periodZ);
		} else {
			x3 = 2 * x2 - x1;
			z3 = 2 * z2 - z1;
		}
		return new double[] {x0, z0, x1, z1, x2, z2, x3, z3};
	}

	/** A cell's course point: smoothed for river cells, the centre otherwise (lakes, sea). */
	private double pointX(int c, boolean[] river, float[] pathX) {
		return river[c] ? pathX[c] : centreX(c);
	}

	private double pointZ(int c, boolean[] river, float[] pathZ) {
		return river[c] ? pathZ[c] : centreZ(c);
	}

	private double centreX(int c) {
		return (c % nx + 0.5) * cellX;
	}

	private double centreZ(int c) {
		return (c / nx + 0.5) * cellZ;
	}

	private static double wrappedDelta(double d, int period) {
		d = d - period * Math.floor(d / period);
		return d > period / 2.0 ? d - period : d;
	}

	private static float wrap(double v, int period) {
		double w = v - period * Math.floor(v / period);
		return (float) (w >= period ? 0.0 : w);
	}

	private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
		return 0.5 * (2 * p1 + (p2 - p0) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t
				+ (3 * p1 - p0 - 3 * p2 + p3) * t * t * t);
	}

	private static double catmullRomSlope(double p0, double p1, double p2, double p3, double t) {
		return 0.5 * ((p2 - p0) + 2 * (2 * p0 - 5 * p1 + 4 * p2 - p3) * t + 3 * (3 * p1 - p0 - 3 * p2 + p3) * t * t);
	}

	/** Growable sample arrays. */
	private static final class Samples {
		float[] x = new float[1 << 16];
		float[] z = new float[1 << 16];
		float[] half = new float[1 << 16];
		float[] bank = new float[1 << 16];
		float[] slope = new float[1 << 16];
		float[] curve = new float[1 << 16];
		boolean[] estuary = new boolean[1 << 16];
		short[] water = new short[1 << 16];
		byte[] depth = new byte[1 << 16];
		int size;

		void add(float px, float pz, float h, float b, float sl, float cu, int w, int d, boolean est) {
			if (size == x.length) {
				int grown = size * 2;
				x = Arrays.copyOf(x, grown);
				z = Arrays.copyOf(z, grown);
				half = Arrays.copyOf(half, grown);
				bank = Arrays.copyOf(bank, grown);
				slope = Arrays.copyOf(slope, grown);
				curve = Arrays.copyOf(curve, grown);
				estuary = Arrays.copyOf(estuary, grown);
				water = Arrays.copyOf(water, grown);
				depth = Arrays.copyOf(depth, grown);
			}
			x[size] = px;
			z[size] = pz;
			half[size] = h;
			bank[size] = b;
			slope[size] = sl;
			curve[size] = cu;
			estuary[size] = est;
			water[size] = (short) w;
			depth[size] = (byte) d;
			size++;
		}
	}
}
