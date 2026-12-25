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
	/**
	 * Parallel streams (see {@link #mergeParallel}): side by side always join; up to this many cells apart, a stream
	 * joins one at least {@link #MERGE_LARGER} times its size with no ground more than {@link #MERGE_RIDGE} blocks
	 * above both between them (a shared valley floor, not the next valley over).
	 */
	private static final int MERGE_REACH = 3;
	private static final float MERGE_LARGER = 2.0F;
	private static final float MERGE_RIDGE = 1.5F;
	/** The least a stream drops per cell, in blocks. */
	private static final float GRADE_STEP = 0.02F;
	/** Filled this much above the ground: part of a hollow. */
	private static final float HOLLOW = 0.05F;
	/**
	 * A hollow holds a lake from this many cells (8 cells ≈ 500 blocks²), this depth at its deepest and this mean
	 * depth, in blocks. Shallower hollows are filled to a plain (see {@link #fillShallowHollows}): at 2.5 deepest
	 * alone, lowland valleys a couple of blocks below their outlet became huge branching "lakes" a block deep, which
	 * the terrain's detail left mostly dry (2026-12-20).
	 */
	static final int LAKE_MIN_CELLS = 8;
	static final float LAKE_MIN_DEPTH = 6.0F;
	static final float LAKE_MIN_MEAN_DEPTH = 2.5F;
	/** Rounds of breaching (each drains the deepest pit of every hollow; later rounds reach pits within pits). */
	private static final int BREACH_ROUNDS = 3;
	/** Breach paths: cost per cell of length, against the cost per block of ground above the pit to dig through. */
	private static final double BREACH_LENGTH_COST = 0.05;
	/** Blur radius (cells) of the field that varies the breach length cost. */
	private static final int WANDER_RADIUS = 3;
	/** Filled hollows end this far below their spill level (the routing's filled surface), blocks. */
	private static final float FILL_BELOW = 0.3F;
	/** Lakes sit at least this high (lower hollows by the coast are left to the sea and the coast work). */
	private static final float MIN_LAKE_LEVEL = 2.0F;

	private FlowErosion() {
	}

	/**
	 * Erodes {@code h} in place over {@code passes} passes with erodibility {@code k}, and returns the drainage area
	 * (cells, land only; 0 at sea) of the final surface.
	 */
	static float[] erode(float[] h, int nx, int nz, double k, int passes) {
		// Breach first: erosion deepens whatever paths the water takes, and across a filled hollow those are straight
		// lines, which it would cut into straight valleys. The breach cuts count as erosion for the valley widening.
		float[] wander = wander(nx, nz);
		float[] before = h.clone();
		for (int round = 0; round < BREACH_ROUNDS; round++) {
			Routing routing = route(h, nx, nz);
			breachHollows(h, routing, lakes(h, routing, nx, nz), wander, nx, nz);
		}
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
		// Hollows the widening left: breached too, then whatever is left is filled, and streams graded. These cuts
		// are one cell wide; widened like the erosion's, so a river doesn't sit in a narrow trench below a terrace
		// (seen in game as a second, higher bank).
		float[] widened = h.clone();
		for (int round = 0; round < BREACH_ROUNDS; round++) {
			Routing routing = route(h, nx, nz);
			breachHollows(h, routing, lakes(h, routing, nx, nz), wander, nx, nz);
		}
		Routing last = route(h, nx, nz);
		Lakes lakes = lakes(h, last, nx, nz);
		fillShallowHollows(h, last, lakes);
		grade(h, last, lakes);
		widenValleys(widened, h, nx, nz);
		// The widening can lower a stream's neighbour below it: route and grade once more.
		Routing graded = route(h, nx, nz);
		grade(h, graded, lakes(h, graded, nx, nz));
		return route(h, nx, nz).area;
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
			double depthSum = 0.0;
			while (top > 0) {
				int c = stack[--top];
				cells[count++] = c;
				level = Math.min(level, filled[c]);
				depth = Math.max(depth, filled[c] - h[c]);
				depthSum += filled[c] - h[c];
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
			if (count >= LAKE_MIN_CELLS && depth >= LAKE_MIN_DEPTH && depthSum / count >= LAKE_MIN_MEAN_DEPTH
					&& level > MIN_LAKE_LEVEL) {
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
	 * Hollows too shallow for a lake are breached, as a river would cut through the sill: from each hollow's lowest
	 * cell, the cheapest way (least ground above the pit to dig through, then shortest) to a lower cell outside it or
	 * the sea, lowered to a steady descent. The hollow's floor keeps its shape, so water follows the valley's own low
	 * ground to the pit and out, instead of the straight lines a filled flat gives.
	 */
	private static void breachHollows(float[] h, Routing routing, Lakes lakes, float[] wander, int nx, int nz) {
		float[] filled = routing.filled;
		int n = h.length;
		int[] component = new int[n];
		Arrays.fill(component, -1);
		int[] stack = new int[n];
		java.util.List<Integer> pits = new java.util.ArrayList<>();
		for (int start = 0; start < n; start++) {
			if (component[start] >= 0 || !breachable(h, filled, lakes, start)) {
				continue;
			}
			int id = pits.size();
			int pit = start;
			int top = 0;
			stack[top++] = start;
			component[start] = id;
			while (top > 0) {
				int c = stack[--top];
				if (h[c] < h[pit]) {
					pit = c;
				}
				int x = c % nx;
				int y = c / nx;
				for (int d = 0; d < 8; d++) {
					int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
					if (component[m] < 0 && breachable(h, filled, lakes, m)) {
						component[m] = id;
						stack[top++] = m;
					}
				}
			}
			pits.add(pit);
		}
		// Least-cost search per pit; cells are stamped with the pit's search so the arrays are shared.
		int[] stamp = new int[n];
		Arrays.fill(stamp, -1);
		double[] cost = new double[n];
		int[] previous = new int[n];
		java.util.PriorityQueue<double[]> queue = new java.util.PriorityQueue<>((a, b) -> Double.compare(a[0], b[0]));
		for (int id = 0; id < pits.size(); id++) {
			int pit = pits.get(id);
			float floor = h[pit];
			queue.clear();
			stamp[pit] = id;
			cost[pit] = 0.0;
			previous[pit] = -1;
			queue.add(new double[] {0.0, pit});
			int exit = -1;
			while (!queue.isEmpty()) {
				double[] head = queue.poll();
				int c = (int) head[1];
				if (head[0] > cost[c]) {
					continue;
				}
				if (c != pit && component[c] != id && (h[c] <= SEA || h[c] < floor)) {
					exit = c;
					break;
				}
				int x = c % nx;
				int y = c / nx;
				for (int d = 0; d < 8; d++) {
					int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
					if (lakes.isLake(m)) {
						continue;
					}
					// Length cost varied by a smooth field, so paths over flat ground wander instead of running straight.
					double step = DIST[d] * (BREACH_LENGTH_COST + Math.max(0.0, h[m] - floor)) * (0.3 + 1.4 * wander[m]);
					double next = cost[c] + step;
					if (stamp[m] != id || next < cost[m]) {
						stamp[m] = id;
						cost[m] = next;
						previous[m] = c;
						queue.add(new double[] {next, m});
					}
				}
			}
			if (exit < 0) {
				continue;
			}
			// Lower the path to a steady descent from the pit to the exit (never raising).
			int length = 0;
			for (int c = previous[exit]; c != pit && c >= 0; c = previous[c]) {
				length++;
			}
			float target = Math.max(MIN_LAND, h[exit] > SEA ? h[exit] : MIN_LAND);
			int i = length;
			for (int c = previous[exit]; c != pit && c >= 0; c = previous[c]) {
				float t = (float) i / (length + 1);
				h[c] = Math.min(h[c], floor + (target - floor) * t);
				i--;
			}
		}
	}

	/** Rho8's per-cell number in [0, 1) (a hash of the cell, so the routing stays deterministic). */
	private static double rho(int c) {
		long z = c * 0xD1B54A32D192ED03L + 0x2545F4914F6CDD1DL;
		z = (z ^ (z >>> 32)) * 0x9E3779B97F4A7C15L;
		z ^= z >>> 29;
		return (z >>> 11) * 0x1.0p-53;
	}

	/** A smooth deterministic field, 0 … 1, varying over a few cells (breach path costs). */
	private static float[] wander(int nx, int nz) {
		float[] noise = new float[nx * nz];
		for (int c = 0; c < noise.length; c++) {
			long z = c * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
			z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
			z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
			noise[c] = ((z ^ (z >>> 31)) >>> 40) / (float) (1 << 24);
		}
		float[] smooth = Grids.blur(noise, nx, nz, WANDER_RADIUS, 2, true);
		float min = Float.MAX_VALUE;
		float max = -Float.MAX_VALUE;
		for (float v : smooth) {
			min = Math.min(min, v);
			max = Math.max(max, v);
		}
		for (int c = 0; c < smooth.length; c++) {
			smooth[c] = (smooth[c] - min) / Math.max(1.0e-6F, max - min);
		}
		return smooth;
	}

	private static boolean breachable(float[] h, float[] filled, Lakes lakes, int c) {
		return h[c] > SEA && !lakes.isLake(c) && filled[c] - h[c] > HOLLOW;
	}

	/**
	 * Hollows too shallow for a lake become plains: raised to just below the routing's filled surface (which falls
	 * gently towards the outlet), so they don't stay as dry pits. Streams then cut across them ({@link #grade}).
	 */
	private static void fillShallowHollows(float[] h, Routing routing, Lakes lakes) {
		float[] filled = routing.filled;
		for (int c = 0; c < h.length; c++) {
			if (h[c] > SEA && !lakes.isLake(c) && filled[c] - h[c] > HOLLOW) {
				h[c] = Math.max(h[c], filled[c] - FILL_BELOW);
			}
		}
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
		// Receivers: the steepest lower neighbour on the filled surface (the flood guarantees one exists). Rho8
		// (Fairfield & Leymarie 1991): a diagonal step counts as 2 − ρ long, ρ fixed per cell in [0, 1), so paths
		// average out to the true direction instead of running straight along the grid's 8 directions.
		for (int i = 0; i < count; i++) {
			int c = order[i];
			if (receiver[c] >= 0) {
				continue;
			}
			int x = c % nx;
			int y = c / nx;
			double diagonal = 2.0 - rho(c);
			double best = 0.0;
			for (int d = 0; d < 8; d++) {
				int m = Grids.wrap(y + DY[d], nz) * nx + Grids.wrap(x + DX[d], nx);
				if (h[m] <= SEA) {
					continue;
				}
				double drop = (filled[c] - filled[m]) / (d < 4 ? 1.0 : diagonal);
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

	/**
	 * Streams running side by side join: a stream cell next to another stream, or within {@link #MERGE_REACH} cells of
	 * a much larger one on the same valley floor (not its own course a few cells down, not flowing into it), is sent
	 * into it when it lies further down the routing order (so no loops), the largest and nearest first. On a flat valley floor the routing otherwise runs two or three streams down
	 * neighbouring grid rows, 8 blocks apart, for hundreds of blocks without meeting (in-game test 10). Returns a new
	 * routing with the drainage areas recounted; {@code h} is the map the routing was made from.
	 */
	static Routing mergeParallel(Routing routing, float[] h, int nx, int nz) {
		int n = nx * nz;
		int[] order = routing.order();
		int count = routing.count();
		float[] area = routing.area();
		int[] receiver = routing.receiver().clone();
		int[] pos = new int[n];
		java.util.Arrays.fill(pos, Integer.MAX_VALUE);
		for (int i = 0; i < count; i++) {
			pos[order[i]] = i;
		}
		for (int i = 0; i < count; i++) {
			int c = order[i];
			if (h[c] <= SEA || area[c] < STREAM_AREA || receiver[c] < 0) {
				continue;
			}
			int x = c % nx;
			int y = c / nx;
			int best = -1;
			double bestScore = 0.0;
			for (int dy = -MERGE_REACH; dy <= MERGE_REACH; dy++) {
				for (int dx = -MERGE_REACH; dx <= MERGE_REACH; dx++) {
					double dist = Math.hypot(dx, dy);
					if (dist < 0.5 || dist > MERGE_REACH + 0.5) {
						continue;
					}
					int m = Grids.wrap(y + dy, nz) * nx + Grids.wrap(x + dx, nx);
					boolean adjacent = Math.abs(dx) <= 1 && Math.abs(dy) <= 1;
					if (h[m] <= SEA || area[m] < STREAM_AREA || pos[m] >= pos[c] || receiver[m] == c
							|| !adjacent && area[m] < MERGE_LARGER * area[c]
							|| routing.filled()[m] > routing.filled()[c] + 0.5F
							|| downstreamWithin(receiver, c, m, MERGE_REACH + 2)
							|| !adjacent && ridgeBetween(h, nx, nz, x, y, dx, dy)) {
						continue;
					}
					double score = area[m] / dist;
					if (score > bestScore) {
						bestScore = score;
						best = m;
					}
				}
			}
			if (best >= 0) {
				receiver[c] = best;
			}
		}
		float[] merged = new float[n];
		for (int i = count - 1; i >= 0; i--) {
			int c = order[i];
			merged[c] += 1.0F;
			int r = receiver[c];
			if (r >= 0 && h[r] > SEA) {
				merged[r] += merged[c];
			}
		}
		return new Routing(order, count, receiver, merged, routing.filled());
	}

	/**
	 * The routing with some receivers fixed ({@code pin[c] >= 0}: land cell {@code c} flows into {@code pin[c]}), its
	 * order rebuilt (receivers first) and areas recounted. Pinned paths must each end in the sea, so no loop forms.
	 */
	static Routing pin(Routing routing, int[] pin, float[] h, int nx, int nz) {
		int n = h.length;
		int[] receiver = routing.receiver().clone();
		boolean any = false;
		for (int c = 0; c < n; c++) {
			if (pin[c] >= 0 && h[c] > SEA && receiver[c] != pin[c]) {
				receiver[c] = pin[c];
				any = true;
			}
		}
		if (!any) {
			return routing;
		}
		// Donors per cell (counting sort), then breadth first from the outlets.
		int[] start = new int[n + 1];
		for (int c = 0; c < n; c++) {
			if (h[c] > SEA && receiver[c] >= 0 && h[receiver[c]] > SEA) {
				start[receiver[c] + 1]++;
			}
		}
		for (int c = 0; c < n; c++) {
			start[c + 1] += start[c];
		}
		int[] donors = new int[start[n]];
		int[] fill = start.clone();
		for (int c = 0; c < n; c++) {
			if (h[c] > SEA && receiver[c] >= 0 && h[receiver[c]] > SEA) {
				donors[fill[receiver[c]]++] = c;
			}
		}
		int[] order = new int[n];
		int count = 0;
		for (int c = 0; c < n; c++) {
			if (h[c] > SEA && (receiver[c] < 0 || h[receiver[c]] <= SEA)) {
				order[count++] = c;
			}
		}
		for (int i = 0; i < count; i++) {
			int c = order[i];
			for (int k = start[c]; k < start[c + 1]; k++) {
				order[count++] = donors[k];
			}
		}
		if (count != routing.count()) {
			// A loop (shouldn't happen): keep the unpinned routing.
			return routing;
		}
		float[] area = new float[n];
		for (int i = count - 1; i >= 0; i--) {
			int c = order[i];
			area[c] += 1.0F;
			int r = receiver[c];
			if (r >= 0 && h[r] > SEA) {
				area[r] += area[c];
			}
		}
		return new Routing(order, count, receiver, area, routing.filled());
	}

	/** Whether ground between cell {@code (x, y)} and the cell {@code (dx, dy)} away rises above both ends. */
	private static boolean ridgeBetween(float[] h, int nx, int nz, int x, int y, int dx, int dy) {
		float top = Math.max(h[Grids.wrap(y, nz) * nx + Grids.wrap(x, nx)],
				h[Grids.wrap(y + dy, nz) * nx + Grids.wrap(x + dx, nx)]) + MERGE_RIDGE;
		int steps = Math.max(Math.abs(dx), Math.abs(dy));
		for (int s = 1; s < steps; s++) {
			int cx = x + Math.round((float) dx * s / steps);
			int cy = y + Math.round((float) dy * s / steps);
			if (h[Grids.wrap(cy, nz) * nx + Grids.wrap(cx, nx)] > top) {
				return true;
			}
		}
		return false;
	}

	/** Whether {@code target} is on {@code from}'s course within {@code steps} cells down. */
	private static boolean downstreamWithin(int[] receiver, int from, int target, int steps) {
		int k = from;
		for (int s = 0; s < steps && k >= 0; s++) {
			k = receiver[k];
			if (k == target) {
				return true;
			}
		}
		return false;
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
