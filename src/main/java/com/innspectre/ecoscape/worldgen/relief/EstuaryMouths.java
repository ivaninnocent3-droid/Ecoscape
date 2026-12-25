package com.innspectre.ecoscape.worldgen.relief;

import java.util.Arrays;

/**
 * Wide river mouths, carved into the map's heights before the coast is traced (so the coastline, its beaches and
 * the rivers all follow them). Every river at least {@link RiverNetwork#ESTUARY_MIN_WIDTH} wide that reaches the sea
 * gets a funnel of sea along its last cells: as wide as its estuary's mouth ({@link RiverNetwork}) where it starts,
 * opening out to {@link #MOUTH_FACTOR} × the river's width at the coast (real estuaries widen roughly
 * exponentially seawards), carried a little way out to sea so the headlands either side are cut back, and edged by a
 * gentle bank, so the coastline curves smoothly into the mouth instead of meeting the channel at a corner.
 *
 * <p>Deterministic, from the heights alone: a map read from the disk cache (which stores the heights from before the
 * carve) gets the same mouths.
 */
final class EstuaryMouths {
	/** Mouth width at the coast: this many times the river's width, at least the estuary mouth + {@link #MIN_OPENING}. */
	static final double MOUTH_FACTOR = 10.0;
	static final double MIN_OPENING = 24.0;
	static final double MAX_MOUTH = 200.0;
	/** Out to sea the mouth opens out by this much more (a bay), facing the open sea seen within {@link #SEA_LOOK}. */
	static final double BAY_FLARE = 0.5;
	static final int SEA_LOOK = 8;
	/** Funnel length: this many times the mouth's width (blocks), within the cell bounds. */
	static final double LENGTH_FACTOR = 1.5;
	static final int MIN_CELLS = 5;
	static final int MAX_CELLS = 30;
	/** The funnel stops where the valley floor is this high (blocks): no wide mouth in a gorge. */
	static final float MAX_FLOOR = 8.0F;
	/**
	 * Depth below sea level of the funnel's floor: at the coast and where it starts (blocks), reached
	 * {@link #SHELVE} blocks down per block in from its edge. Deep enough that the terrain's detail (±3) doesn't stand
	 * out of the water as islands and dry flats (in-game test 10: a floor 0.3–2 blocks down did).
	 */
	static final double MOUTH_DEPTH = 8.0;
	static final double HEAD_DEPTH = 4.0;
	static final double SHELVE = 0.6;
	/** Banks: ground beside the funnel rises at most this much per cell (blocks), over this many cells. */
	static final double BANK_RISE = 2.0;
	static final double BANK_CELLS = 4.0;
	/** Funnel course: centres averaged with this many cells either way; stamps every this many cells. */
	private static final int SMOOTH = 2;
	private static final double STEP = 0.5;

	private static final double M_PER_BLOCK = 17.5;
	private static final double KM2_PER_CELL = Math.pow(ReliefLibrary.CELL_BLOCKS * M_PER_BLOCK / 1000.0, 2);

	/** The carved heights and the cells in a mouth (for the coast: river mouths get beaches, not cliffs or rocks). */
	/**
	 * @param pin the drainage before carving (cell → the cell it flowed into): the rivers keep it afterwards, so each
	 *            arrives at its funnel's head. Routed again on the carved map, a river on a flat valley floor could
	 *            take another way across it and meet the mouth from the side (in-game test 14: a dead-end lobe and a
	 *            kink where the river met the mouth).
	 */
	record Result(float[] height, boolean[] mouth, int count, int[] pin) {
	}

	private EstuaryMouths() {
	}

	/** Carves the mouths into a copy of {@code h} (blocks above sea level, {@code nx × nz} cells). */
	static Result carve(float[] h, int nx, int nz) {
		int n = nx * nz;
		FlowErosion.Routing routing = FlowErosion.mergeParallel(FlowErosion.route(h, nx, nz), h, nx, nz);
		int[] receiver = routing.receiver();
		float[] area = routing.area();
		int[] mainUp = new int[n];
		Arrays.fill(mainUp, -1);
		for (int c = 0; c < n; c++) {
			int r = receiver[c];
			if (h[c] > FlowErosion.SEA && area[c] >= FlowErosion.STREAM_AREA && r >= 0 && h[r] > FlowErosion.SEA
					&& (mainUp[r] < 0 || area[c] > area[mainUp[r]])) {
				mainUp[r] = c;
			}
		}
		float[] out = h.clone();
		boolean[] mouth = new boolean[n];
		int count = 0;
		int[] chain = new int[MAX_CELLS + SMOOTH + 1];
		for (int c = 0; c < n; c++) {
			int r = receiver[c];
			if (h[c] <= FlowErosion.SEA || area[c] < FlowErosion.STREAM_AREA || r < 0 || h[r] > FlowErosion.SEA) {
				continue;
			}
			double width = Math.clamp(2.5 * Math.sqrt(area[c] * KM2_PER_CELL) / M_PER_BLOCK
					* RiverNetwork.WIDTH_EXAGGERATION, 1.0, RiverNetwork.MAX_WIDTH);
			if (width < RiverNetwork.ESTUARY_MIN_WIDTH) {
				continue;
			}
			double head = Math.min(width * (1.0 + RiverNetwork.ESTUARY_FLARE), 2.0 * RiverNetwork.MAX_HALF);
			double mouthWidth = Math.min(MAX_MOUTH, Math.max(MOUTH_FACTOR * width, head + MIN_OPENING));
			int length = (int) Math.clamp(Math.round(mouthWidth * LENGTH_FACTOR / ReliefLibrary.CELL_BLOCKS),
					MIN_CELLS, MAX_CELLS);
			// The river upstream from the coast (main branch), while the valley floor stays low.
			int cells = 0;
			int low = -1;   // the last cell of the low valley floor, counted from the coast
			boolean high = false;
			for (int k = c; k >= 0 && cells < chain.length; k = mainUp[k]) {
				high |= h[k] > MAX_FLOOR;
				if (!high) {
					low = cells;
				}
				chain[cells++] = k;
			}
			int reach = Math.min(length, low);
			if (reach < 1) {
				continue;
			}
			count++;
			carveOne(out, mouth, nx, nz, chain, cells, reach, length, r, head, mouthWidth);
		}
		return new Result(out, mouth, count, receiver);
	}

	private static void carveOne(float[] out, boolean[] mouth, int nx, int nz, int[] chain, int cells, int reach,
			int length, int sea, double head, double mouthWidth) {
		// Course points (cell units, unwrapped around the coast cell), smoothed along the river.
		double ox = chain[0] % nx + 0.5;
		double oz = chain[0] / nx + 0.5;
		double[] px = new double[reach + 1];
		double[] pz = new double[reach + 1];
		for (int i = 0; i <= reach; i++) {
			double sx = 0.0;
			double sz = 0.0;
			int used = 0;
			for (int j = Math.max(0, i - SMOOTH); j <= Math.min(cells - 1, i + SMOOTH); j++) {
				sx += delta(chain[j] % nx + 0.5 - ox, nx);
				sz += delta(chain[j] / nx + 0.5 - oz, nz);
				used++;
			}
			px[i] = sx / used;
			pz[i] = sz / used;
		}
		// Out to sea: towards the open sea around the coast cell (so the mouth cuts straight through the shore instead
		// of leaving a spit where the river meets the coast at a slant), bent a little the river's way.
		double rx = delta(sea % nx + 0.5 - ox, nx) - px[Math.min(2, reach)];
		double rz = delta(sea / nx + 0.5 - oz, nz) - pz[Math.min(2, reach)];
		double rn = Math.max(1.0e-6, Math.hypot(rx, rz));
		double wx = 0.0;
		double wz = 0.0;
		int cx0 = chain[0] % nx;
		int cz0 = chain[0] / nx;
		for (int j = -SEA_LOOK; j <= SEA_LOOK; j++) {
			for (int i = -SEA_LOOK; i <= SEA_LOOK; i++) {
				double d = Math.hypot(i, j);
				if (d < 0.5 || d > SEA_LOOK || out[Grids.wrap(cz0 + j, nz) * nx + Grids.wrap(cx0 + i, nx)] > FlowErosion.SEA) {
					continue;
				}
				wx += i / d;
				wz += j / d;
			}
		}
		double wn = Math.hypot(wx, wz);
		double dx = 0.3 * rx / rn + (wn > 1.0e-6 ? 0.7 * wx / wn : 0.7 * rx / rn);
		double dz = 0.3 * rz / rn + (wn > 1.0e-6 ? 0.7 * wz / wn : 0.7 * rz / rn);
		double norm = Math.max(1.0e-6, Math.hypot(dx, dz));
		dx /= norm;
		dz /= norm;
		double halfMouth = mouthWidth / 2.0 / ReliefLibrary.CELL_BLOCKS;
		double halfHead = head / 2.0 / ReliefLibrary.CELL_BLOCKS;
		double outward = halfMouth * (1.0 + BAY_FLARE) + 1.0;
		// Stamp from the furthest point out to sea up to the funnel's head. k: cells from the coast cell along the
		// course (negative out to sea).
		double k = -outward;
		while (k <= reach) {
			double x;
			double z;
			if (k < 0.0) {
				x = px[0] - dx * k;
				z = pz[0] - dz * k;
			} else {
				int i = Math.min(reach - 1, (int) Math.floor(k));
				double t = k - i;
				x = px[i] + (px[i + 1] - px[i]) * t;
				z = pz[i] + (pz[i + 1] - pz[i]) * t;
			}
			double f = Math.clamp(1.0 - k / length, 0.0, 1.0);
			double half = k < 0.0 ? halfMouth * (1.0 + BAY_FLARE * -k / outward)
					: halfHead + (halfMouth - halfHead) * f * f;
			double depth = HEAD_DEPTH + (MOUTH_DEPTH - HEAD_DEPTH) * f;
			stamp(out, mouth, nx, nz, ox + x, oz + z, half, depth);
			k += STEP;
		}
	}

	/** One disc of the funnel at cell position {@code (cx, cz)}: sea within {@code half}, then a rising bank. */
	private static void stamp(float[] out, boolean[] mouth, int nx, int nz, double cx, double cz, double half,
			double depth) {
		double reach = half + BANK_CELLS;
		int x0 = (int) Math.floor(cx - reach);
		int x1 = (int) Math.ceil(cx + reach);
		int z0 = (int) Math.floor(cz - reach);
		int z1 = (int) Math.ceil(cz + reach);
		for (int z = z0; z <= z1; z++) {
			for (int x = x0; x <= x1; x++) {
				double d = Math.hypot(x + 0.5 - cx, z + 0.5 - cz);
				if (d > reach) {
					continue;
				}
				int c = Grids.wrap(z, nz) * nx + Grids.wrap(x, nx);
				double target;
				if (d < half) {
					double in = (half - d) * ReliefLibrary.CELL_BLOCKS;
					target = FlowErosion.SEA - 0.05 - Math.min(depth, 0.5 + SHELVE * in);
					mouth[c] = true;
				} else {
					target = FlowErosion.SEA - 0.05 + (d - half) * BANK_RISE;
					if (d < half + 1.0) {
						mouth[c] = true;
					}
				}
				if (target < out[c]) {
					out[c] = (float) target;
				}
			}
		}
	}

	private static double delta(double d, int size) {
		return d - size * Math.rint(d / size);
	}
}
