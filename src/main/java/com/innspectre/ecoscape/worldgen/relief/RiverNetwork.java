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
 *   <li><b>Banks</b>: just above the water next to the channel, rising to the natural ground over a floodplain (flat
 *   ground: up to {@link #MAX_FLOODPLAIN} blocks) or a short cut bank (steep ground: {@link #MIN_BANK}).</li>
 *   <li><b>Lakes</b> ({@link FlowErosion#lakes}): water up to just below the spill level, wherever the ground is
 *   lower, within a cell of the hollow; a rim keeps it in a cell further out.</li>
 * </ul>
 * Built from the map alone (deterministic), so a map read from the disk cache gets the same network.
 */
public final class RiverNetwork {
	static final double WIDTH_EXAGGERATION = 3.0;
	static final float MAX_WIDTH = 24.0F;
	static final float MIN_BANK = 2.0F;
	static final float MAX_FLOODPLAIN = 16.0F;
	/** Metres per block and km² per cell (one cell = 8 blocks of 17.5 m). */
	private static final double M_PER_BLOCK = 17.5;
	private static final double KM2_PER_CELL = Math.pow(ReliefLibrary.CELL_BLOCKS * M_PER_BLOCK / 1000.0, 2);
	/** Index bucket size in blocks; lookups search ±{@link #SEARCH} buckets. */
	private static final int BUCKET = 16;
	private static final int SEARCH = 2;
	/** Meanders: noise cell (blocks) and how far the course swings (blocks, before the flatness factor). */
	private static final double MEANDER_SCALE = 56.0;
	/** Slope (blocks per block) above which ground counts as steep: no floodplain, no meanders. */
	private static final double STEEP = 0.25;
	/** Course smoothing: cells along the river each way; course points every this many blocks. */
	private static final int SMOOTH = 2;
	private static final double SAMPLE_SPACING = 0.5;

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
	/** Cells with a river (land, enough drainage, not a lake). */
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
		/** River: how far across the channel (0 centre … 1 edge); steepness of the ground there (0 flat … 1). */
		public float across;
		public float steep;

		void clear() {
			water = false;
			lake = false;
			waterTop = Integer.MIN_VALUE;
			floorTop = Integer.MAX_VALUE;
			capTop = Integer.MAX_VALUE;
			leveeTop = Integer.MIN_VALUE;
			across = 1.0F;
			steep = 0.0F;
		}

		public boolean any() {
			return water || floorTop != Integer.MAX_VALUE || capTop != Integer.MAX_VALUE
					|| leveeTop != Integer.MIN_VALUE;
		}
	}

	private static final ThreadLocal<Column> COLUMN = ThreadLocal.withInitial(Column::new);

	RiverNetwork(ReliefMap map, float[] e, int nx, int nz, WorldPeriod period, long seed) {
		this.periodX = period.x();
		this.periodZ = period.z();
		this.nx = nx;
		this.nz = nz;
		this.cellX = (double) periodX / nx;
		this.cellZ = (double) periodZ / nz;
		int n = nx * nz;

		FlowErosion.Routing routing = FlowErosion.route(e, nx, nz);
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
			river[c] = e[c] > FlowErosion.SEA && area[c] >= FlowErosion.STREAM_AREA && lakeId[c] < 0;
			if (river[c]) {
				double widthM = 2.5 * Math.sqrt(area[c] * KM2_PER_CELL);
				width[c] = (float) Math.clamp(widthM / M_PER_BLOCK * WIDTH_EXAGGERATION, 1.0, MAX_WIDTH);
			}
		}

		// Water levels (blocks above sea): 1 below the ground, never rising downstream (upstream first) ...
		float[] level = new float[n];
		for (int c = 0; c < n; c++) {
			level[c] = river[c] ? Math.max(0.0F, e[c] - 1.0F) : 0.0F;
		}
		int[] order = routing.order();
		for (int i = routing.count() - 1; i >= 0; i--) {
			int c = order[i];
			int r = receiver[c];
			if (r < 0 || !river[r]) {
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

		// Course samples.
		PeriodicGradientNoise meander = new PeriodicGradientNoise(seed + 71, MEANDER_SCALE, period);
		Samples samples = new Samples();
		for (int c = 0; c < n; c++) {
			if (!river[c] || receiver[c] < 0) {
				continue;
			}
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
			float w1 = width[c];
			float w2 = river[r] ? width[r] : width[c];
			int water1 = (int) Math.floor(level[c]);
			int water2 = river[r] ? (int) Math.floor(level[r]) : water1;
			float flat1 = 1.0F - steep[c];
			int steps = (int) Math.ceil(Math.hypot(x2 - x1, z2 - z1) / SAMPLE_SPACING);
			for (int s = 0; s < steps; s++) {
				double t = (double) s / steps;
				double px = catmullRom(x0, x1, x2, x3, t);
				double pz = catmullRom(z0, z1, z2, z3, t);
				double tx = catmullRomSlope(x0, x1, x2, x3, t);
				double tz = catmullRomSlope(z0, z1, z2, z3, t);
				double len = Math.hypot(tx, tz);
				float w = (float) (w1 + (w2 - w1) * t);
				if (len > 1.0e-6) {
					// Meanders: swing sideways on flat ground, more for wider rivers.
					double swing = (2.0 + 0.8 * w) * flat1 * flat1
							* meander.sample((int) Math.floor(px), (int) Math.floor(pz));
					px += -tz / len * swing;
					pz += tx / len * swing;
				}
				int water = t < 0.5 ? water1 : water2;
				int depth = (int) Math.clamp(Math.round(1.0 + w / 5.0), 1, 5);
				float bank = (float) (MIN_BANK + (Math.min(MAX_FLOODPLAIN, 2.0 * w) - MIN_BANK) * flat1);
				samples.add(wrap(px, periodX), wrap(pz, periodZ), w / 2.0F, bank, water, depth);
			}
		}
		this.count = samples.size;
		this.sx = Arrays.copyOf(samples.x, count);
		this.sz = Arrays.copyOf(samples.z, count);
		this.sHalf = Arrays.copyOf(samples.half, count);
		this.sBank = Arrays.copyOf(samples.bank, count);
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
		this.map = map;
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
						}
						out.floorTop = Math.min(out.floorTop, floor);
					} else {
						// On the bank: just above the water at the channel, up to the natural ground at the edge.
						double t = (d - half) / bank;
						double s = t * t * (3.0 - 2.0 * t);
						int bankFloor = waterTop + 1;
						int cap = (int) Math.ceil(bankFloor + Math.max(0.0, natural - bankFloor) * s);
						out.capTop = Math.min(out.capTop, cap);
						if (t < 0.6) {
							out.leveeTop = Math.max(out.leveeTop, waterTop);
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
		short[] water = new short[1 << 16];
		byte[] depth = new byte[1 << 16];
		int size;

		void add(float px, float pz, float h, float b, int w, int d) {
			if (size == x.length) {
				int grown = size * 2;
				x = Arrays.copyOf(x, grown);
				z = Arrays.copyOf(z, grown);
				half = Arrays.copyOf(half, grown);
				bank = Arrays.copyOf(bank, grown);
				water = Arrays.copyOf(water, grown);
				depth = Arrays.copyOf(depth, grown);
			}
			x[size] = px;
			z[size] = pz;
			half[size] = h;
			bank[size] = b;
			water[size] = (short) w;
			depth[size] = (byte) d;
			size++;
		}
	}
}
