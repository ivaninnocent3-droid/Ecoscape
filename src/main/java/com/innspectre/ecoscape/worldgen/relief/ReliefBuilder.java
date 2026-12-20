package com.innspectre.ecoscape.worldgen.relief;

import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Builds a finite world's relief: a heightmap over the whole torus, one cell per {@link ReliefLibrary#CELL_BLOCKS}
 * blocks, quilted from pieces of real terrain ({@link ReliefLibrary}) and shaped by the continent map.
 *
 * <ol>
 *   <li><b>Guide</b>: the continent map's land/sea outline and mountain-range strength at every cell.</li>
 *   <li><b>Regions</b>: each continent is split into a few regions (warped Voronoi, about one per 2.5 million
 *   blocks²), each with a style (rias, highland, …); mountain ranges are "alpine".</li>
 *   <li><b>Quilting</b> (Efros–Freeman image quilting): slots in raster order, wrapping at the world's edges; for
 *   each, {@link #CANDIDATES} random windows × 8 orientations from the slot's style(s) are scored on how well they
 *   continue the terrain already placed, how well their coastline matches the guide's, and on reaching (but not
 *   overshooting) the height the mountain ranges ask for. One of the best 3 is cut in along minimum-error seams.</li>
 *   <li><b>Ramped joins</b>: the height step across each join between pieces is spread into a slope about
 *   {@link #RAMP_SIGMA} × 4 cells wide (Poisson solve by FFT), so mountains rise from foothills instead of standing
 *   up as walls where an alpine piece meets a lowland one; then a short feather over each join.</li>
 *   <li><b>Erosion</b>: flow-based ({@link FlowErosion}): every cell drains to the sea, and valleys are cut in
 *   proportion to the water through them, so the joins and pieces become one drainage network (the start of
 *   rivers).</li>
 *   <li>A placeholder sea floor (by distance from land) until coasts and shelves are built on this map.</li>
 * </ol>
 * Deterministic for a given continent field: every random choice comes from one sequential generator, and parallel
 * work never depends on scheduling.
 */
final class ReliefBuilder {
	/** Piece size and overlap, in cells (768 and 192 blocks). */
	static final int P = 96;
	static final int O = 24;
	private static final int CANDIDATES = 400;
	/** Box radius (2 passes) of the outline comparison: coarse, so real coastline detail wins over the guide's. */
	static final int MASK_BLUR = 4;
	private static final double W_MASK = 3.5;
	private static final double W_MOUNT = 2.0;
	static final double RAMP_SIGMA = 30.0;
	/** Stream-power erodibility and passes (see {@link FlowErosion}). */
	static final double EROSION_K = 0.1;
	static final int EROSION_PASSES = 5;
	/** Region warp: amplitude in cells, noise cell size in blocks. */
	private static final double WARP_CELLS = 70.0;
	private static final double WARP_SCALE = 2400.0;
	private static final int REGION_CELLS = 39_000;
	/** Coastal styles cover a band this many cells (320 blocks) wide along the coast, never a whole region. */
	private static final int COAST_BAND = 24;
	/** Envelope height away from mountain ranges, in blocks (about 1500 m: hill country keeps its real relief). */
	private static final float ENVELOPE_BASE = 100.0F;
	/** The chosen piece is one of this many best candidates (of 3200): enough choice that the smoothest, lowest
	 * pieces aren't always the ones taken. */
	private static final int PICK_AMONG = 16;
	/** Weight of being less hilly than the pool's typical window (squared shortfall as a share of it). Without
	 * it, matching the neighbours favours smooth pieces and hill country loses half its relief. */
	private static final double W_ROUGH = 2.0;
	private static final int MIN_REGION_LAND = 8_000;

	/** The smallest world (cells per axis) the builder works on: two pieces. */
	static final int MIN_CELLS = 2 * P;
	/** Sea patches smaller than this (cells; 5000 ≈ 560 blocks square) cut off from the ocean are filled. */
	static final int ENCLOSED_SEA_CELLS = 5000;
	/** Height of filled hollows, blocks above sea level. */
	static final float FILLED_HEIGHT = 1.0F;

	private ReliefBuilder() {
	}

	/** The finished heightmap and the styles map it was built with. */
	record Result(int nx, int nz, float[] e, byte[] styles, String[] styleNames, float[] drainage) {
	}

	/** How far {@link #build(ContinentField, Stage)} goes (diagnostics). */
	enum Stage { QUILTED, JOINED, ERODED }

	static Result build(ContinentField field) {
		return build(field, Stage.ERODED);
	}

	static Result build(ContinentField field, Stage stage) {
		WorldPeriod period = field.period();
		int nx = period.x() / ReliefLibrary.CELL_BLOCKS;
		int nz = period.z() / ReliefLibrary.CELL_BLOCKS;
		if (!period.loopsX() || !period.loopsZ() || nx < MIN_CELLS || nz < MIN_CELLS) {
			throw new IllegalArgumentException("Relief needs a finite world of at least " + MIN_CELLS * 8 + " blocks");
		}
		ReliefLibrary library = ReliefLibrary.get(P, MASK_BLUR);
		SplittableRandom rng = new SplittableRandom(field.seed() ^ 0x5EED_4E11EFL);
		double cellX = (double) period.x() / nx;
		double cellZ = (double) period.z() / nz;

		// 1. Guide.
		float[] land = new float[nx * nz];
		float[] mountains = new float[nx * nz];
		IntStream.range(0, nz).parallel().forEach(j -> {
			double[] out = new double[2];
			int z = (int) Math.floor((j + 0.5) * cellZ);
			for (int i = 0; i < nx; i++) {
				field.sample((int) Math.floor((i + 0.5) * cellX), z, out);
				land[j * nx + i] = out[0] > 0.0 ? 1.0F : 0.0F;
				mountains[j * nx + i] = (float) out[1];
			}
		});

		// 2. Regions.
		List<String> regionStyles = library.regionStyles();
		String[] styleNames = new String[regionStyles.size() + 1];
		regionStyles.toArray(styleNames);
		int alpine = regionStyles.size();
		styleNames[alpine] = ReliefLibrary.ALPINE;
		byte[] styles = regions(field, land, mountains, nx, nz, cellX, cellZ, regionStyles, alpine, rng);

		// 3. Quilting.
		float[] mask = Grids.blur(land, nx, nz, MASK_BLUR, 2, true);
		int[] owner = new int[nx * nz];
		float[] e = quilt(land, mask, styles, mountains, nx, nz, library, styleNames, alpine, owner, rng);

		// 4. Ramped joins and feathering.
		if (stage.compareTo(Stage.JOINED) >= 0) {
			rampSteps(e, owner, nx, nz, RAMP_SIGMA);
			blendSeams(e, owner, nx, nz);
		}

		// 5. Erosion.
		float[] drainage = stage.compareTo(Stage.ERODED) >= 0
				? FlowErosion.erode(e, nx, nz, EROSION_K, EROSION_PASSES)
				: new float[nx * nz];

		// 6. Basins below sea level with no way to the open sea become low land (the game would flood them with sea
		// water at sea level: ponds ringed by beaches). Then the sea floor.
		fillEnclosedSea(e, nx, nz);
		boolean[] isLand = new boolean[nx * nz];
		for (int k = 0; k < e.length; k++) {
			isLand[k] = e[k] > 0.5F;
		}
		float[] toLand = Grids.distance(isLand, nx, nz, true);
		for (int k = 0; k < e.length; k++) {
			if (!isLand[k]) {
				e[k] = ReliefLibrary.seaFloor(toLand[k]);
			}
		}
		return new Result(nx, nz, e, styles, styleNames, drainage);
	}

	/**
	 * Raises every connected patch of sea (height ≤ 0.5, 4-connected, wrapped) smaller than {@link #ENCLOSED_SEA_CELLS}
	 * to {@link #FILLED_HEIGHT}: inland hollows below sea level, cut off from the ocean.
	 */
	static void fillEnclosedSea(float[] e, int nx, int nz) {
		int n = nx * nz;
		boolean[] seen = new boolean[n];
		int[] stack = new int[n];
		int[] members = new int[n];
		for (int start = 0; start < n; start++) {
			if (seen[start] || e[start] > 0.5F) {
				continue;
			}
			int size = 0;
			int top = 0;
			stack[top++] = start;
			seen[start] = true;
			while (top > 0) {
				int k = stack[--top];
				members[size++] = k;
				int x = k % nx;
				int y = k / nx;
				int[] around = {y * nx + Grids.wrap(x + 1, nx), y * nx + Grids.wrap(x - 1, nx),
						Grids.wrap(y + 1, nz) * nx + x, Grids.wrap(y - 1, nz) * nx + x};
				for (int m : around) {
					if (!seen[m] && e[m] <= 0.5F) {
						seen[m] = true;
						stack[top++] = m;
					}
				}
			}
			if (size < ENCLOSED_SEA_CELLS) {
				for (int i = 0; i < size; i++) {
					e[members[i]] = FILLED_HEIGHT;
				}
			}
		}
	}

	// ------------------------------------------------------------------ regions

	private static byte[] regions(ContinentField field, float[] land, float[] mountains, int nx, int nz,
			double cellX, double cellZ, List<String> styleList, int alpine, SplittableRandom rng) {
		// Inland styles make regions; coastal ones (cliffs, dunes) only line a region's coast.
		List<Integer> inland = new ArrayList<>();
		List<Integer> coastal = new ArrayList<>();
		for (int s = 0; s < styleList.size(); s++) {
			(ReliefLibrary.COASTAL_STYLES.contains(styleList.get(s)) ? coastal : inland).add(s);
		}
		if (inland.isEmpty()) {
			inland.addAll(coastal);
		}
		int styleCount = inland.size();
		int[] component = new int[nx * nz];
		Arrays.fill(component, -1);
		List<int[]> components = new ArrayList<>();
		int[] stack = new int[nx * nz];
		for (int start = 0; start < land.length; start++) {
			if (land[start] == 0.0F || component[start] >= 0) {
				continue;
			}
			int id = components.size();
			int count = 0;
			int top = 0;
			int[] cells = new int[64];
			stack[top++] = start;
			component[start] = id;
			while (top > 0) {
				int k = stack[--top];
				if (count == cells.length) {
					cells = Arrays.copyOf(cells, count * 2);
				}
				cells[count++] = k;
				int x = k % nx;
				int y = k / nx;
				int[] next = {y * nx + Grids.wrap(x + 1, nx), y * nx + Grids.wrap(x - 1, nx),
						Grids.wrap(y + 1, nz) * nx + x, Grids.wrap(y - 1, nz) * nx + x};
				for (int n : next) {
					if (land[n] != 0.0F && component[n] < 0) {
						component[n] = id;
						stack[top++] = n;
					}
				}
			}
			components.add(Arrays.copyOf(cells, count));
		}
		// Region centres: farthest-point picks on each big enough landmass (the largest one always).
		int largest = 0;
		for (int c = 1; c < components.size(); c++) {
			if (components.get(c).length > components.get(largest).length) {
				largest = c;
			}
		}
		List<int[]> centres = new ArrayList<>();   // {x, y, style}
		for (int c = 0; c < components.size(); c++) {
			int[] cells = components.get(c);
			if (cells.length < MIN_REGION_LAND && c != largest) {
				continue;
			}
			int k = Math.clamp(Math.round(cells.length / (float) REGION_CELLS), 1, styleCount);
			int[] order = permutation(styleCount, rng);
			float[] nearest = new float[cells.length];
			Arrays.fill(nearest, Float.MAX_VALUE);
			int pick = cells[rng.nextInt(cells.length)];
			for (int r = 0; r < k; r++) {
				int px = pick % nx;
				int py = pick / nx;
				int inlandStyle = inland.get(order[r]);
				// The coast: a coastal style, or the region's own style if it has coasts of its own.
				boolean ownCoast = !ReliefLibrary.INLAND_ONLY_STYLES.contains(styleList.get(inlandStyle));
				int options = coastal.size() + (ownCoast ? 1 : 0);
				int pickCoast = options == 0 ? -1 : rng.nextInt(options);
				int coastStyle = pickCoast < 0 || pickCoast == coastal.size() ? inlandStyle : coastal.get(pickCoast);
				centres.add(new int[] {px, py, inlandStyle, coastStyle});
				int far = 0;
				for (int q = 0; q < cells.length; q++) {
					float d = wrappedSq(cells[q] % nx - px, cells[q] / nx - py, nx, nz);
					nearest[q] = Math.min(nearest[q], d);
					if (nearest[q] > nearest[far]) {
						far = q;
					}
				}
				pick = cells[far];
			}
		}
		byte[] styles = new byte[nx * nz];
		boolean[] sea = new boolean[nx * nz];
		for (int k = 0; k < sea.length; k++) {
			sea[k] = land[k] == 0.0F;
		}
		float[] toSea = Grids.distance(sea, nx, nz, true);
		if (centres.isEmpty()) {
			for (int k = 0; k < styles.length; k++) {
				styles[k] = (byte) (mountains[k] > 0.45F ? alpine : 0);
			}
			return styles;
		}
		WorldPeriod period = field.period();
		PeriodicGradientNoise warpX = new PeriodicGradientNoise(field.seed() + 41, WARP_SCALE, period);
		PeriodicGradientNoise warpZ = new PeriodicGradientNoise(field.seed() + 42, WARP_SCALE, period);
		int[][] cs = centres.toArray(new int[0][]);
		IntStream.range(0, nz).parallel().forEach(y -> {
			int bz = (int) Math.floor((y + 0.5) * cellZ);
			for (int x = 0; x < nx; x++) {
				int bx = (int) Math.floor((x + 0.5) * cellX);
				double wx = x + WARP_CELLS * warpX.sample(bx, bz);
				double wy = y + WARP_CELLS * warpZ.sample(bx, bz);
				int best = 0;
				double bestD = Double.MAX_VALUE;
				for (int c = 0; c < cs.length; c++) {
					double dx = wrappedDelta(wx - cs[c][0], nx);
					double dy = wrappedDelta(wy - cs[c][1], nz);
					double d = dx * dx + dy * dy;
					if (d < bestD) {
						bestD = d;
						best = c;
					}
				}
				int k = y * nx + x;
				int style = toSea[k] <= COAST_BAND ? cs[best][3] : cs[best][2];
				styles[k] = (byte) (mountains[k] > 0.45F ? alpine : style);
			}
		});
		return styles;
	}

	private static int[] permutation(int n, SplittableRandom rng) {
		int[] p = new int[n];
		for (int i = 0; i < n; i++) {
			p[i] = i;
		}
		for (int i = n - 1; i > 0; i--) {
			int j = rng.nextInt(i + 1);
			int t = p[i];
			p[i] = p[j];
			p[j] = t;
		}
		return p;
	}

	private static float wrappedSq(int dx, int dy, int nx, int nz) {
		float wx = (float) wrappedDelta(dx, nx);
		float wy = (float) wrappedDelta(dy, nz);
		return wx * wx + wy * wy;
	}

	private static double wrappedDelta(double d, int n) {
		d = d - n * Math.floor(d / n);
		return d > n / 2.0 ? d - n : d;
	}

	// ------------------------------------------------------------------ quilting

	/** Source cell (row, column) within a window for each piece cell, per orientation. */
	private static final int[][] ORIENT_ROW = new int[8][P * P];
	private static final int[][] ORIENT_COL = new int[8][P * P];

	static {
		for (int o = 0; o < 8; o++) {
			for (int r = 0; r < P; r++) {
				for (int c = 0; c < P; c++) {
					int u = r;
					int v = o >= 4 ? P - 1 - c : c;
					int sr;
					int sc;
					switch (o & 3) {
						case 0 -> { sr = u; sc = v; }
						case 1 -> { sr = v; sc = P - 1 - u; }
						case 2 -> { sr = P - 1 - u; sc = P - 1 - v; }
						default -> { sr = P - 1 - v; sc = u; }
					}
					ORIENT_ROW[o][r * P + c] = sr;
					ORIENT_COL[o][r * P + c] = sc;
				}
			}
		}
	}

	private static float[] quilt(float[] land, float[] mask, byte[] styles, float[] mountains, int nx, int nz,
			ReliefLibrary library, String[] styleNames, int alpine, int[] owner, SplittableRandom rng) {
		int slotsX = (int) Math.ceil(nx / (double) (P - O));
		int slotsZ = (int) Math.ceil(nz / (double) (P - O));
		float[] canvas = new float[nx * nz];
		Arrays.fill(canvas, Float.NaN);
		Arrays.fill(owner, -1);
		// Height envelope: 45 blocks anywhere, rising to 200 over about 1500 blocks around a range.
		float[] nearRange = Grids.blur(mountains, nx, nz, 60, 3, true);
		float maxNear = 1.0e-6F;
		for (float v : nearRange) {
			maxNear = Math.max(maxNear, v);
		}
		float[] envelope = new float[nx * nz];
		for (int k = 0; k < envelope.length; k++) {
			envelope[k] = ENVELOPE_BASE + 100.0F * Math.clamp(nearRange[k] / maxNear * 1.6F, 0.0F, 1.0F)
					+ 200.0F * mountains[k];
		}
		// Slots near land get pieces too, so coasts continue into the sea.
		float[] near = Grids.boxBlur(land, nx, nz, P / 2, true);
		int[] slotStyle = new int[slotsX * slotsZ];
		Arrays.fill(slotStyle, -1);
		int[] idx = new int[P * P];
		for (int sj = 0; sj < slotsZ; sj++) {
			for (int si = 0; si < slotsX; si++) {
				int x0 = (int) ((long) si * nx / slotsX);
				int y0 = (int) ((long) sj * nz / slotsZ);
				boolean nearLand = false;
				double landSum = 0.0;
				int[] counts = new int[styleNames.length];
				int landCells = 0;
				for (int r = 0; r < P; r++) {
					int row = Grids.wrap(y0 + r, nz) * nx;
					for (int c = 0; c < P; c++) {
						int k = row + Grids.wrap(x0 + c, nx);
						idx[r * P + c] = k;
						nearLand |= near[k] > 0.001F;
						landSum += land[k];
						if (land[k] > 0.0F) {
							counts[styles[k]]++;
							landCells++;
						}
					}
				}
				if (!nearLand) {
					continue;
				}
				double frac = landSum / (P * P);
				List<ReliefLibrary.Source> pool = new ArrayList<>();
				int style;
				if (landCells == 0) {
					int left = si > 0 ? slotStyle[sj * slotsX + si - 1] : -1;
					int up = sj > 0 ? slotStyle[(sj - 1) * slotsX + si] : -1;
					style = left >= 0 ? left : up >= 0 ? up : 0;
					pool.addAll(library.style(styleNames[style]));
				} else {
					int first = -1;
					int second = -1;
					for (int s = 0; s < counts.length; s++) {
						if (counts[s] == 0) {
							continue;
						}
						if (first < 0 || counts[s] > counts[first]) {
							second = first;
							first = s;
						} else if (second < 0 || counts[s] > counts[second]) {
							second = s;
						}
					}
					style = first;
					if (style == alpine && frac < 0.8) {
						int best = -1;
						for (int s = 0; s < alpine; s++) {
							if (counts[s] > 0 && (best < 0 || counts[s] > counts[best])) {
								best = s;
							}
						}
						style = best >= 0 ? best : 0;
					}
					pool.addAll(library.style(styleNames[style]));
					// On a border between regions, pieces may come from either style.
					if (second >= 0 && second != style && second != alpine && counts[second] >= 0.15 * landCells) {
						pool.addAll(library.style(styleNames[second]));
					}
					// The range is narrower than a piece: any slot it crosses may use mountain pieces.
					if (style != alpine && counts[alpine] >= 0.1 * landCells) {
						pool.addAll(library.style(ReliefLibrary.ALPINE));
					}
				}
				slotStyle[sj * slotsX + si] = style;
				if (pool.isEmpty()) {
					continue;
				}
				placeSlot(sj * slotsX + si, idx, frac, pool, canvas, owner, land, mask, mountains, envelope, rng);
			}
		}
		for (int k = 0; k < canvas.length; k++) {
			if (Float.isNaN(canvas[k])) {
				canvas[k] = -60.0F;
			}
		}
		return canvas;
	}

	private static void placeSlot(int slot, int[] idx, double frac, List<ReliefLibrary.Source> pool, float[] canvas,
			int[] owner, float[] land, float[] mask, float[] mountains, float[] envelope, SplittableRandom rng) {
		int n = P * P;
		float[] target = new float[n];
		float[] tmask = new float[n];
		float[] mtarget = new float[n];
		float[] env = new float[n];
		boolean[] filled = new boolean[n];
		int[] filledCells = new int[n];
		int[] mCells = new int[n];
		int[] lCells = new int[n];
		int nf = 0;
		int nm = 0;
		int nl = 0;
		double sum = 0.0;
		double sumSq = 0.0;
		for (int q = 0; q < n; q++) {
			int k = idx[q];
			target[q] = canvas[k];
			filled[q] = !Float.isNaN(canvas[k]);
			tmask[q] = mask[k];
			mtarget[q] = 170.0F * Math.clamp((mountains[k] - 0.2F) / 0.6F, 0.0F, 1.0F) * land[k];
			env[q] = envelope[k];
			if (filled[q]) {
				filledCells[nf++] = q;
				sum += target[q];
				sumSq += (double) target[q] * target[q];
			}
			if (mtarget[q] > 1.0F) {
				mCells[nm++] = q;
			}
			int r = q / P;
			int c = q % P;
			if (land[k] > 0.0F && (r & 1) == 0 && (c & 1) == 0) {
				lCells[nl++] = q;
			}
		}
		// Overlap differences count relative to how rugged the terrain already there is, so rough coasts can stay
		// rough instead of the smoothest piece always fitting best.
		double ovScale = 100.0 + (nf > 0 ? sumSq / nf - (sum / nf) * (sum / nf) : 0.0);

		// Candidates: windows of the right land share, drawn uniformly over all the pool's windows.
		double lo = frac > 0.95 ? 0.9 : frac - 0.2;
		double hi = frac > 0.95 ? 1.01 : frac + 0.2;
		int[] prefix = new int[pool.size() + 1];
		for (int s = 0; s < pool.size(); s++) {
			prefix[s + 1] = prefix[s] + pool.get(s).windows.length;
		}
		int total = prefix[pool.size()];
		if (total == 0) {
			return;
		}
		int[] candSource = new int[CANDIDATES];
		int[] candWindow = new int[CANDIDATES];
		int found = 0;
		for (int tries = 0; found < CANDIDATES && tries < CANDIDATES * 60; tries++) {
			int r = rng.nextInt(total);
			int s = sourceOf(prefix, r);
			int w = r - prefix[s];
			float share = pool.get(s).windowLand[w];
			if (share >= lo && share <= hi) {
				candSource[found] = s;
				candWindow[found++] = w;
			}
		}
		while (found < CANDIDATES) {
			int r = rng.nextInt(total);
			int s = sourceOf(prefix, r);
			candSource[found] = s;
			candWindow[found++] = r - prefix[s];
		}

		// The pool's typical hilliness: the median slope of the windows drawn (land share in range).
		float[] drawnSlopes = new float[CANDIDATES];
		for (int ci = 0; ci < CANDIDATES; ci++) {
			drawnSlopes[ci] = pool.get(candSource[ci]).windowSlope[candWindow[ci]];
		}
		float[] sortedSlopes = drawnSlopes.clone();
		Arrays.sort(sortedSlopes);
		double targetSlope = Math.max(sortedSlopes[CANDIDATES / 2], 1.0e-3);

		final int fnf = nf;
		final int fnm = nm;
		final int fnl = nl;
		double[] costs = new double[CANDIDATES * 8];
		IntStream.range(0, CANDIDATES).parallel().forEach(ci -> {
			ReliefLibrary.Source src = pool.get(candSource[ci]);
			int base = src.windows[candWindow[ci]];
			int w = src.w;
			for (int o = 0; o < 8; o++) {
				int[] rows = ORIENT_ROW[o];
				int[] cols = ORIENT_COL[o];
				double ov = 0.0;
				for (int f = 0; f < fnf; f++) {
					int q = filledCells[f];
					double d = src.e[base + rows[q] * w + cols[q]] - target[q];
					ov += d * d;
				}
				ov = fnf > 0 ? ov / fnf / ovScale : 0.0;
				double mk = 0.0;
				int mn = 0;
				for (int r = 0; r < P; r += 2) {
					for (int c = 0; c < P; c += 2) {
						int q = r * P + c;
						double d = src.mask[base + rows[q] * w + cols[q]] - tmask[q];
						mk += d * d;
						mn++;
					}
				}
				mk /= mn;
				double mount = 0.0;
				if (fnm > 0) {
					double s = 0.0;
					for (int m = 0; m < fnm; m++) {
						int q = mCells[m];
						double d = Math.max(mtarget[q] - src.e[base + rows[q] * w + cols[q]], 0.0);
						s += d * d;
					}
					mount += s / fnm / 900.0;
				}
				if (fnl > 0) {
					double s = 0.0;
					for (int l = 0; l < fnl; l++) {
						int q = lCells[l];
						double d = Math.max(src.e[base + rows[q] * w + cols[q]] - env[q], 0.0);
						s += d * d;
					}
					mount += s / fnl / 900.0;
				}
				double shortfall = Math.max(0.0, 1.0 - drawnSlopes[ci] / targetSlope);
				costs[ci * 8 + o] = ov + W_MASK * mk + W_MOUNT * mount + W_ROUGH * shortfall * shortfall;
			}
		});
		// One of the best few (ties by index, so the order never depends on threads).
		Integer[] order = new Integer[costs.length];
		for (int k = 0; k < order.length; k++) {
			order[k] = k;
		}
		Arrays.sort(order, (p, q) -> {
			int c = Double.compare(costs[p], costs[q]);
			return c != 0 ? c : Integer.compare(p, q);
		});
		int chosen = order[rng.nextInt(Math.min(PICK_AMONG, order.length))];
		ReliefLibrary.Source src = pool.get(candSource[chosen / 8]);
		int base = src.windows[candWindow[chosen / 8]];
		int o = chosen % 8;
		float[] cand = new float[n];
		double[] err = new double[n];
		for (int q = 0; q < n; q++) {
			cand[q] = src.e[base + ORIENT_ROW[o][q] * src.w + ORIENT_COL[o][q]];
			if (filled[q]) {
				double d = cand[q] - target[q];
				err[q] = d * d;
			}
		}
		boolean[] take = new boolean[n];
		Arrays.fill(take, true);
		// Left and top: cut wherever something is there (as in raster-order quilting). Right and bottom: only where
		// the band is mostly filled, i.e. this slot wraps round onto the first ones.
		if (bandFilled(filled, 0, O, 0, P) > 0) {
			int[] path = seamDown(err, 0, O);
			for (int r = 0; r < P; r++) {
				for (int c = 0; c < path[r]; c++) {
					take[r * P + c] = false;
				}
			}
		}
		if (bandFilled(filled, P - O, P, 0, P) > O * P / 2) {
			int[] path = seamDown(err, P - O, P);
			for (int r = 0; r < P; r++) {
				for (int c = P - O + path[r] + 1; c < P; c++) {
					take[r * P + c] = false;
				}
			}
		}
		if (bandFilled(filled, 0, P, 0, O) > 0) {
			int[] path = seamAcross(err, 0, O);
			for (int c = 0; c < P; c++) {
				for (int r = 0; r < path[c]; r++) {
					take[r * P + c] = false;
				}
			}
		}
		if (bandFilled(filled, 0, P, P - O, P) > O * P / 2) {
			int[] path = seamAcross(err, P - O, P);
			for (int c = 0; c < P; c++) {
				for (int r = P - O + path[c] + 1; r < P; r++) {
					take[r * P + c] = false;
				}
			}
		}
		for (int q = 0; q < n; q++) {
			if (take[q] || !filled[q]) {
				canvas[idx[q]] = cand[q];
				owner[idx[q]] = slot;
			}
		}
	}

	private static int sourceOf(int[] prefix, int r) {
		int s = Arrays.binarySearch(prefix, r);
		if (s >= 0) {
			while (s + 1 < prefix.length && prefix[s + 1] == r) {
				s++;
			}
			return s;
		}
		return -s - 2;
	}

	private static int bandFilled(boolean[] filled, int c0, int c1, int r0, int r1) {
		int count = 0;
		for (int r = r0; r < r1; r++) {
			for (int c = c0; c < c1; c++) {
				if (filled[r * P + c]) {
					count++;
				}
			}
		}
		return count;
	}

	/** Minimum-error path down the rows through columns {@code [c0, c1)}; the column (relative to c0) per row. */
	private static int[] seamDown(double[] err, int c0, int c1) {
		int cols = c1 - c0;
		double[] cost = new double[P * cols];
		for (int r = 0; r < P; r++) {
			for (int c = 0; c < cols; c++) {
				double best = 0.0;
				if (r > 0) {
					best = cost[(r - 1) * cols + c];
					if (c > 0) {
						best = Math.min(best, cost[(r - 1) * cols + c - 1]);
					}
					if (c < cols - 1) {
						best = Math.min(best, cost[(r - 1) * cols + c + 1]);
					}
				}
				cost[r * cols + c] = err[r * P + c0 + c] + best;
			}
		}
		return tracePath(cost, P, cols);
	}

	/** Minimum-error path across the columns through rows {@code [r0, r1)}; the row (relative to r0) per column. */
	private static int[] seamAcross(double[] err, int r0, int r1) {
		int rows = r1 - r0;
		double[] cost = new double[P * rows];
		for (int c = 0; c < P; c++) {
			for (int r = 0; r < rows; r++) {
				double best = 0.0;
				if (c > 0) {
					best = cost[(c - 1) * rows + r];
					if (r > 0) {
						best = Math.min(best, cost[(c - 1) * rows + r - 1]);
					}
					if (r < rows - 1) {
						best = Math.min(best, cost[(c - 1) * rows + r + 1]);
					}
				}
				cost[c * rows + r] = err[(r0 + r) * P + c] + best;
			}
		}
		return tracePath(cost, P, rows);
	}

	/** Backtracks a seam through {@code cost} ({@code steps} × {@code width}). */
	private static int[] tracePath(double[] cost, int steps, int width) {
		int[] path = new int[steps];
		int c = 0;
		for (int j = 1; j < width; j++) {
			if (cost[(steps - 1) * width + j] < cost[(steps - 1) * width + c]) {
				c = j;
			}
		}
		path[steps - 1] = c;
		for (int s = steps - 2; s >= 0; s--) {
			int best = c;
			for (int j = c - 1; j <= c + 1; j += 2) {
				if (j >= 0 && j < width && cost[s * width + j] < cost[s * width + best]) {
					best = j;
				}
			}
			c = best;
			path[s] = c;
		}
		return path;
	}

	// ------------------------------------------------------------------ joins

	/**
	 * Turns every height step at a join between pieces into a smooth slope, keeping the levels on both sides. The
	 * jump across each join edge (height difference minus the local slope) is integrated into a step field S (least
	 * squares: a Poisson solve on the torus by FFT), and {@code e + blur(S) − S} replaces each sharp step with its
	 * blurred version.
	 */
	static void rampSteps(float[] e, int[] owner, int nx, int nz, double sigma) {
		int n = nx * nz;
		double[] jx = new double[n];
		double[] jy = new double[n];
		for (int y = 0; y < nz; y++) {
			int row = y * nx;
			int rowUp = Grids.wrap(y - 1, nz) * nx;
			int rowDown = Grids.wrap(y + 1, nz) * nx;
			int rowDown2 = Grids.wrap(y + 2, nz) * nx;
			for (int x = 0; x < nx; x++) {
				int k = row + x;
				int left = row + Grids.wrap(x - 1, nx);
				int right = row + Grids.wrap(x + 1, nx);
				int right2 = row + Grids.wrap(x + 2, nx);
				if (owner[k] != owner[right]) {
					double slope = 0.5 * ((e[k] - e[left]) + (e[right2] - e[right]));
					jx[k] = (e[right] - e[k]) - slope;
				}
				int down = rowDown + x;
				if (owner[k] != owner[down]) {
					double slope = 0.5 * ((e[k] - e[rowUp + x]) + (e[rowDown2 + x] - e[down]));
					jy[k] = (e[down] - e[k]) - slope;
				}
			}
		}
		double[] re = new double[n];
		double[] im = new double[n];
		for (int y = 0; y < nz; y++) {
			for (int x = 0; x < nx; x++) {
				int k = y * nx + x;
				re[k] = (jx[k] - jx[y * nx + Grids.wrap(x - 1, nx)]) + (jy[k] - jy[Grids.wrap(y - 1, nz) * nx + x]);
			}
		}
		Fft.transform2d(re, im, nx, nz, false);
		for (int y = 0; y < nz; y++) {
			double fy = frequency(y, nz);
			for (int x = 0; x < nx; x++) {
				double fx = frequency(x, nx);
				int k = y * nx + x;
				if (k == 0) {
					re[k] = 0.0;
					im[k] = 0.0;
					continue;
				}
				double lap = (2.0 * Math.cos(2.0 * Math.PI * fx) - 2.0) + (2.0 * Math.cos(2.0 * Math.PI * fy) - 2.0);
				double gauss = Math.exp(-2.0 * Math.PI * Math.PI * sigma * sigma * (fx * fx + fy * fy));
				double f = (gauss - 1.0) / lap;
				re[k] *= f;
				im[k] *= f;
			}
		}
		Fft.transform2d(re, im, nx, nz, true);
		for (int k = 0; k < n; k++) {
			e[k] += (float) re[k];
		}
	}

	/** {@code numpy.fft.fftfreq}: the signed frequency of bin {@code k} of {@code n}. */
	private static double frequency(int k, int n) {
		return (k < (n + 1) / 2 ? k : k - n) / (double) n;
	}

	/** Feathers 3 cells either side of every join between pieces. */
	private static void blendSeams(float[] e, int[] owner, int nx, int nz) {
		float[] edge = new float[nx * nz];
		for (int y = 0; y < nz; y++) {
			for (int x = 0; x < nx; x++) {
				int k = y * nx + x;
				if (owner[k] != owner[y * nx + Grids.wrap(x - 1, nx)]
						|| owner[k] != owner[Grids.wrap(y - 1, nz) * nx + x]) {
					edge[k] = 1.0F;
				}
			}
		}
		float[] near = Grids.boxBlur(edge, nx, nz, 3, true);
		float[] soft = Grids.blur(e, nx, nz, 2, 2, true);
		for (int k = 0; k < e.length; k++) {
			if (near[k] > 0.0F) {
				float w = Math.clamp(near[k] * 4.0F, 0.0F, 1.0F);
				e[k] = e[k] * (1.0F - w) + soft[k] * w;
			}
		}
	}

	static double bilinear(float[] h, int nx, int nz, double x, double y) {
		int ix = (int) Math.floor(x);
		int iy = (int) Math.floor(y);
		double fx = x - ix;
		double fy = y - iy;
		int x0 = Grids.wrap(ix, nx);
		int x1 = Grids.wrap(ix + 1, nx);
		int y0 = Grids.wrap(iy, nz) * nx;
		int y1 = Grids.wrap(iy + 1, nz) * nx;
		return h[y0 + x0] * (1 - fx) * (1 - fy) + h[y0 + x1] * fx * (1 - fy) + h[y1 + x0] * (1 - fx) * fy
				+ h[y1 + x1] * fx * fy;
	}
}
