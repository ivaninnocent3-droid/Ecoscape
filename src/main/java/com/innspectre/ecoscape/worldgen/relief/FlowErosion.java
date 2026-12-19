package com.innspectre.ecoscape.worldgen.relief;

import java.util.Arrays;

/**
 * Flow-based (stream-power) erosion on a wrapping grid: water from every land cell is routed to the sea, and each
 * cell is cut down towards the cell it drains into in proportion to how much land drains through it. Large rivers
 * get long, gentle valleys; hillsides with little water above them barely change. The result is one connected
 * drainage network, also across the joins between pieces.
 *
 * <p>Each pass:
 * <ol>
 *   <li>Priority flood from the coast (land cells next to the sea) over the land, with a tiny rise per step: every
 *   hollow is filled for routing only, so water always reaches the sea. Cells come out in drainage order.</li>
 *   <li>Every land cell drains into its steepest lower neighbour on the filled surface (8 neighbours).</li>
 *   <li>Drainage area: each cell's own cell plus everything upstream.</li>
 *   <li>Implicit stream-power update (Braun &amp; Willett 2013, n = 1), downstream first:
 *   {@code h = (h + F·h_receiver) / (1 + F)} with {@code F = K·√area / distance}. Never raises a cell (hollows stay
 *   hollows: future lakes) and never lowers land into the sea.</li>
 * </ol>
 * Deterministic (no randomness; ties broken by neighbour order).
 */
final class FlowErosion {
	/** Neighbour offsets (8-connected) and distances in cells. */
	private static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1};
	private static final int[] DY = {0, 0, 1, -1, 1, -1, 1, -1};
	private static final double[] DIST = {1, 1, 1, 1, Math.sqrt(2), Math.sqrt(2), Math.sqrt(2), Math.sqrt(2)};
	/** The filled surface rises at least this much per cell (routing only). */
	private static final float FILL_STEP = 1.0e-3F;
	static final float SEA = 0.5F;
	/** Land stays at least this high. */
	private static final float MIN_LAND = 0.6F;
	/** How much of the neighbourhood's cut a valley side takes (see {@link #widenValleys}). */
	private static final float VALLEY_SPREAD = 2.0F;
	/** Streams: cells with at least this much land draining through them (200 cells of 140 m ≈ 4 km² real). */
	static final float STREAM_AREA = 200.0F;
	/** The least a stream drops per cell, in blocks. */
	private static final float GRADE_STEP = 0.02F;
	/** Filled this much above the ground: part of a hollow. */
	private static final float HOLLOW = 0.05F;
	/** A hollow holds a lake from this many cells (8 cells ≈ 500 blocks²) and this depth in blocks. */
	static final int LAKE_MIN_CELLS = 8;
	static final float LAKE_MIN_DEPTH = 2.5F;
	/** Lakes sit at least this high (lower hollows by the coast are left to the sea and the coast work). */
	private static final float MIN_LAKE_LEVEL = 2.0F;

	private FlowErosion() {
	}

	/**
	 * Erodes {@code h} in place over {@code passes} passes with erodibility {@code k}, and returns the drainage area
	 * (cells, land only; 0 at sea) of the final surface.
	 */
	static float[] erode(float[] h, int nx, int nz, double k, int passes) {
		float[] before = h.clone();
		for (int pass = 0; pass < passes; pass++) {
			Routing routing = route(h, nx, nz);
			int[] order = routing.order;
			int[] receiver = routing.receiver;
			float[] area = routing.area;
			for (int i = 0; i < routing.count; i++) {
				int c = order[i];
				int r = receiver[c];
				if (r < 0) {
					continue;
				}
				float hr = h[r] > SEA ? h[r] : SEA;
				if (hr >= h[c]) {
					continue;
				}
				double f = k * Math.sqrt(area[c]) / routing.distance(c, nx, nz);
				h[c] = (float) Math.max(MIN_LAND, (h[c] + f * hr) / (1.0 + f));
			}
		}
		widenValleys(before, h, nx, nz);
		Routing last = route(h, nx, nz);
		grade(h, last, lakes(h, last, nx, nz));
		return last.area;
	}

	/** Lakes: an id per cell (-1 for none) and each lake's water level (blocks above sea). */
	record Lakes(int[] id, float[] level) {
		int count() {
			return level.length;
		}

		boolean isLake(int cell) {
			return id[cell] >= 0;
		}
	}

	/**
	 * The hollows that hold lakes: connected cells the routing had to fill (filled above the ground), at least
	 * {@link #LAKE_MIN_CELLS} big and {@link #LAKE_MIN_DEPTH} deep, above sea level. The level is the hollow's
	 * spill height (where it would overflow).
	 */
	static Lakes lakes(float[] h, Routing routing, int nx, int nz) {
		float[] filled = routing.filled;
		int n = h.length;
		int[] id = new int[n];
		java.util.Arrays.fill(id, -1);
		boolean[] seen = new boolean[n];
		java.util.List<Float> levels = new java.util.ArrayList<>();
		int[] stack = new int[n];
		int[] cells = new int[n];
		for (int start = 0; start < n; start++) {
			if (seen[start] || h[start] <= SEA || filled[start] - h[start] <= HOLLOW) {
				continue;
			}
			int count = 0;
			int top = 0;
			stack[top++] = start;
			seen[start] = true;
			float level = Float.MAX_VALUE;
			float depth = 0.0F;
			while (top > 0) {
				int c = stack[--top];
				cells[count++] = c;
				level = Math.min(level, filled[c]);
				depth = Math.max(depth, filled[c] - h[c]);
				int x = c % nx;
				int y = c / nx;
				for (int d = 0; d < 8; d++) {
					int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
					if (!seen[m] && h[m] > SEA && filled[m] - h[m] > HOLLOW) {
						seen[m] = true;
						stack[top++] = m;
					}
				}
			}
			if (count >= LAKE_MIN_CELLS && depth >= LAKE_MIN_DEPTH && level > MIN_LAKE_LEVEL) {
				int lake = levels.size();
				levels.add(level);
				for (int i = 0; i < count; i++) {
					id[cells[i]] = lake;
				}
			}
		}
		float[] level = new float[levels.size()];
		for (int i = 0; i < level.length; i++) {
			level[i] = levels.get(i);
		}
		return new Lakes(id, level);
	}

	/**
	 * Makes every stream (drainage area of at least {@link #STREAM_AREA} cells) run downhill all the way to the sea:
	 * from source to mouth, each cell's receiver is lowered to just below it where needed (never raised). Hollows on
	 * a stream are cut through, except lakes ({@link #lakes}), which keep their hollow.
	 */
	private static void grade(float[] h, Routing routing, Lakes lakes) {
		for (int i = routing.count - 1; i >= 0; i--) {
			int c = routing.order[i];
			int r = routing.receiver[c];
			if (r < 0 || routing.area[c] < STREAM_AREA || h[r] <= SEA || lakes.isLake(r)) {
				continue;
			}
			// Out of a lake, streams start from the lake's level.
			float from = lakes.isLake(c) ? lakes.level()[lakes.id()[c]] : h[c];
			float limit = from - GRADE_STEP;
			if (h[r] > limit) {
				h[r] = Math.max(MIN_LAND, limit);
			}
		}
	}

	/**
	 * Channels are cut one cell wide; real valleys open out. The cut (height lost) is spread sideways, V-shaped:
	 * each land cell is cut at least {@link #VALLEY_SPREAD} × the blurred cut around it, so a channel gets banks
	 * sloping up over about two cells (16 blocks) on each side. The channel itself keeps its full cut.
	 */
	private static void widenValleys(float[] before, float[] h, int nx, int nz) {
		float[] cut = new float[h.length];
		for (int c = 0; c < h.length; c++) {
			cut[c] = Math.max(0.0F, before[c] - h[c]);
		}
		float[] spread = Grids.blur(cut, nx, nz, 1, 2, true);
		for (int c = 0; c < h.length; c++) {
			if (before[c] > SEA) {
				float wide = VALLEY_SPREAD * spread[c];
				if (wide > cut[c]) {
					h[c] = Math.max(Math.min(MIN_LAND, before[c]), before[c] - wide);
				}
			}
		}
	}

	/** Drainage order (downstream first), receivers and drainage areas of a surface. */
	record Routing(int[] order, int count, int[] receiver, float[] area, float[] filled) {
		double distance(int c, int nx, int nz) {
			int r = receiver[c];
			int dx = Math.abs(c % nx - r % nx);
			int dy = Math.abs(c / nx - r / nx);
			return dx != 0 && dy != 0 ? Math.sqrt(2) : 1.0;
		}
	}

	static Routing route(float[] h, int nx, int nz) {
		int n = nx * nz;
		float[] filled = new float[n];
		boolean[] done = new boolean[n];
		int[] receiver = new int[n];
		Arrays.fill(receiver, -1);
		Heap heap = new Heap(filled);
		// Outlets: land cells next to the sea drain into their lowest sea neighbour.
		for (int c = 0; c < n; c++) {
			if (h[c] <= SEA) {
				done[c] = true;
				continue;
			}
			int x = c % nx;
			int y = c / nx;
			int sea = -1;
			for (int d = 0; d < 8; d++) {
				int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
				if (h[m] <= SEA && (sea < 0 || h[m] < h[sea])) {
					sea = m;
				}
			}
			if (sea >= 0) {
				receiver[c] = sea;
				filled[c] = h[c];
				done[c] = true;
				heap.push(c);
			}
		}
		int[] order = new int[n];
		int count = 0;
		while (!heap.isEmpty()) {
			int c = heap.pop();
			order[count++] = c;
			int x = c % nx;
			int y = c / nx;
			for (int d = 0; d < 8; d++) {
				int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
				if (!done[m]) {
					done[m] = true;
					filled[m] = Math.max(h[m], filled[c] + FILL_STEP);
					heap.push(m);
				}
			}
		}
		// Receivers: the steepest lower neighbour on the filled surface (the flood guarantees one exists).
		for (int i = 0; i < count; i++) {
			int c = order[i];
			if (receiver[c] >= 0) {
				continue;
			}
			int x = c % nx;
			int y = c / nx;
			double best = 0.0;
			for (int d = 0; d < 8; d++) {
				int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
				if (h[m] <= SEA) {
					continue;
				}
				double drop = (filled[c] - filled[m]) / DIST[d];
				if (drop > best) {
					best = drop;
					receiver[c] = m;
				}
			}
		}
		// Drainage area, upstream first.
		float[] area = new float[n];
		for (int i = count - 1; i >= 0; i--) {
			int c = order[i];
			area[c] += 1.0F;
			int r = receiver[c];
			if (r >= 0 && h[r] > SEA) {
				area[r] += area[c];
			}
		}
		return new Routing(order, count, receiver, area, filled);
	}

	/** Binary min-heap of cell indices keyed by {@code key[cell]}, ties by index (deterministic). */
	private static final class Heap {
		private final float[] key;
		private int[] items = new int[1 << 16];
		private int size;

		Heap(float[] key) {
			this.key = key;
		}

		boolean isEmpty() {
			return size == 0;
		}

		void push(int c) {
			if (size == items.length) {
				items = Arrays.copyOf(items, size * 2);
			}
			int i = size++;
			while (i > 0) {
				int parent = (i - 1) >>> 1;
				if (!less(c, items[parent])) {
					break;
				}
				items[i] = items[parent];
				i = parent;
			}
			items[i] = c;
		}

		int pop() {
			int top = items[0];
			int last = items[--size];
			int i = 0;
			while (true) {
				int child = 2 * i + 1;
				if (child >= size) {
					break;
				}
				if (child + 1 < size && less(items[child + 1], items[child])) {
					child++;
				}
				if (!less(items[child], last)) {
					break;
				}
				items[i] = items[child];
				i = child;
			}
			if (size > 0) {
				items[i] = last;
			}
			return top;
		}

		private boolean less(int a, int b) {
			return key[a] < key[b] || (key[a] == key[b] && a < b);
		}
	}
}
