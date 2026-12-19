package com.innspectre.ecoscape.worldgen.coast;

import com.innspectre.ecoscape.worldgen.continent.PeriodicGradientNoise;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/**
 * Where the coast is cliffs rather than beach, which {@link CliffStyle} each stretch uses, and the cliff's shape.
 *
 * <p>The shape is worked out per column from {@code d}, the distance from the coastline in blocks (positive inland),
 * which the caller supplies: the terrain function estimates it from the continent map, the preview command knows
 * it exactly. For each height the face sits at {@link Column#face(int)} blocks from the coastline (rock where
 * {@code d} is beyond it), and the cliff top is at {@link Column#top(double)}.
 *
 * <p>Periodic over the world like everything else (gradient noise and integer-wrapped lattices). Immutable; styles
 * are read from {@link CliffStyles#current()} at each call, so {@code /reload} affects new chunks at once.
 */
public final class CoastField {
	/** Share of the coast that is cliffs is set by this threshold on the cliff noise (about 45% cliffs). */
	private static final double CLIFF_THRESHOLD = 0.03;
	private static final double CLIFF_TRANSITION = 0.18;
	private static final double STYLE_CELL = 1000.0;
	/** Two styles blend over this many blocks either side of the border between their cells. */
	private static final double STYLE_BLEND = 80.0;
	/** Layers are counted from this many blocks below sea level. */
	private static final int LAYER_BASE = 8;
	/** How far (in blocks per unit of dip tangent) folds move the layers up and down. */
	private static final double FOLD_AMPLITUDE = 40.0;
	private static final double SEDIMENTARY_WAVE = 1.5;
	private static final int ROUGH_STEP = 6;
	private static final int COLUMN_CELL = 4;
	private static final double CAVE_DEPTH = 10.0;
	/** Cliff tops stay level for this far inland (plus 1.5 × height), then come down to the land over 3 × height. */
	private static final double PLATEAU = 16.0;

	private final long seed;
	private final WorldPeriod period;
	private final PeriodicGradientNoise[] cliffNoise;
	private final PeriodicGradientNoise heightNoise;
	private final PeriodicGradientNoise roughNoise;
	private final PeriodicGradientNoise jointNoiseA;
	private final PeriodicGradientNoise jointNoiseB;
	private final PeriodicGradientNoise caveNoise;
	private final PeriodicGradientNoise foldNoise;
	private final PeriodicGradientNoise ledgeNoise;
	private final PeriodicGradientNoise styleJitter;
	private final int styleCellsX;
	private final int styleCellsZ;
	private final double styleCellX;
	private final double styleCellZ;
	private final int columnCellsX;
	private final int columnCellsZ;

	public CoastField(long seed, WorldPeriod period) {
		this.seed = seed;
		this.period = period;
		this.cliffNoise = new PeriodicGradientNoise[] {
				new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 1), 1200.0, period),
				new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 2), 500.0, period)};
		this.heightNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 3), 400.0, period);
		this.roughNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 4), 12.0, period);
		this.jointNoiseA = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 5), 10.0, period);
		this.jointNoiseB = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 6), 14.0, period);
		this.caveNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 7), 48.0, period);
		this.foldNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 8), 300.0, period);
		this.ledgeNoise = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 9), 60.0, period);
		this.styleJitter = new PeriodicGradientNoise(PeriodicGradientNoise.mix(seed + 10), 90.0, period);
		this.styleCellsX = period.cellsX(STYLE_CELL);
		this.styleCellsZ = period.cellsZ(STYLE_CELL);
		this.styleCellX = styleCellsX == 0 ? STYLE_CELL : (double) period.x() / styleCellsX;
		this.styleCellZ = styleCellsZ == 0 ? STYLE_CELL : (double) period.z() / styleCellsZ;
		this.columnCellsX = period.loopsX() ? period.x() / COLUMN_CELL : 0;
		this.columnCellsZ = period.loopsZ() ? period.z() / COLUMN_CELL : 0;
	}

	/** 0 … 1: how much the coast at {@code (x, z)} is cliff (1) rather than beach (0). */
	public double cliffness(int x, int z) {
		double n = (cliffNoise[0].sample(x, z) + 0.5 * cliffNoise[1].sample(x, z)) / 1.5;
		return smoothstep((n - CLIFF_THRESHOLD) / CLIFF_TRANSITION + 0.5);
	}

	/** The two nearest style cells' styles and the second one's weight (0 … 0.5). */
	public record StyleMix(CliffStyle first, CliffStyle second, double secondWeight) {
	}

	/** Which styles shape the coast at {@code (x, z)}, or {@code null} if there are no styles. */
	public StyleMix styles(int x, int z) {
		CliffStyles.Snapshot snapshot = CliffStyles.current();
		double px = period.loopsX() ? Math.floorMod(x, period.x()) : x;
		double pz = period.loopsZ() ? Math.floorMod(z, period.z()) : z;
		int ci = (int) Math.floor(px / styleCellX);
		int cj = (int) Math.floor(pz / styleCellZ);
		double d1 = Double.POSITIVE_INFINITY;
		double d2 = Double.POSITIVE_INFINITY;
		long cell1 = 0;
		long cell2 = 0;
		for (int j = cj - 1; j <= cj + 1; j++) {
			for (int i = ci - 1; i <= ci + 1; i++) {
				int wi = WorldPeriod.wrapCell(i, styleCellsX);
				int wj = WorldPeriod.wrapCell(j, styleCellsZ);
				double sx = (i + 0.2 + 0.6 * unit(hash(wi, wj, 1))) * styleCellX;
				double sz = (j + 0.2 + 0.6 * unit(hash(wi, wj, 2))) * styleCellZ;
				double d = Math.hypot(sx - px, sz - pz);
				long cell = hash(wi, wj, 3);
				if (d < d1) {
					d2 = d1;
					cell2 = cell1;
					d1 = d;
					cell1 = cell;
				} else if (d < d2) {
					d2 = d;
					cell2 = cell;
				}
			}
		}
		// Noise on the border so it isn't a straight Voronoi edge.
		double gap = (d2 - d1) + 40.0 * styleJitter.sample(x, z);
		CliffStyle first = snapshot.pick(unit(cell1));
		CliffStyle second = snapshot.pick(unit(cell2));
		if (first == null) {
			return null;
		}
		if (gap < 0.0) {
			CliffStyle swap = first;
			first = second;
			second = swap;
			gap = -gap;
		}
		double weight = first == second ? 0.0 : 0.5 * (1.0 - smoothstep(gap / STYLE_BLEND));
		return new StyleMix(first, second, weight);
	}

	/** One style's cliff at one column: everything that doesn't depend on height, worked out once. */
	public final class Column {
		private final CliffStyle style;
		private final int x;
		private final int z;
		private final int seaLevel;
		private final double height;
		private final double joint;
		private final double columnFace;
		private final double fold;
		private final double caveStrength;
		private final double caveTop;
		private final double[] ledgeHeights;

		Column(CliffStyle style, int x, int z, int seaLevel) {
			this.style = style;
			this.x = x;
			this.z = z;
			this.seaLevel = seaLevel;
			double heightRoll = 0.5 + 0.5 * Math.clamp(heightNoise.sample(x, z) * 1.6, -1.0, 1.0);
			double h = style.minHeight() + (style.maxHeight() - style.minHeight()) * heightRoll;
			double columnTop = 0.0;
			double face = 0.0;
			if (style.columns()) {
				long cell = columnHash(x, z);
				columnTop = 4.0 * unit(cell) - 1.5;
				face = 2.5 * unit(PeriodicGradientNoise.mix(cell));
			}
			this.height = h + columnTop;
			this.columnFace = face;
			double ja = Math.max(0.0, 1.0 - Math.abs(jointNoiseA.sample(x, z)) / 0.1);
			double jb = Math.max(0.0, 1.0 - Math.abs(jointNoiseB.sample(x, z)) / 0.08);
			this.joint = Math.max(ja, jb);
			this.fold = foldNoise.sample(x, z);
			double threshold = 0.55 - 0.45 * style.caves();
			this.caveStrength = style.caves() <= 0.0 ? 0.0
					: Math.clamp((caveNoise.sample(x, z) - threshold) / 0.15, 0.0, 1.0);
			this.caveTop = 2.0 + 3.0 * caveStrength;
			this.ledgeHeights = new double[style.ledges()];
			double jitter = 0.08 * h * ledgeNoise.sample(x, z);
			for (int k = 0; k < ledgeHeights.length; k++) {
				ledgeHeights[k] = h * (k + 1) / (ledgeHeights.length + 1) + jitter;
			}
		}

		public CliffStyle style() {
			return style;
		}

		/** Cliff height above sea level at this column, blocks. */
		public double height() {
			return height;
		}

		/** Where the face is at block height {@code y}: rock where the distance inland exceeds this. */
		public double face(int y) {
			double h = y - seaLevel;
			double w = style.roughness() * 3.0 * rough(y);
			w += (1.0 - style.steepness()) * Math.max(h, 0.0);
			if (style.undercut() > 0.0) {
				double u = (h - 0.5) / 2.5;
				w += style.undercut() * Math.max(0.0, 1.0 - u * u);
			}
			CliffStyle.Layer layer = style.layerAt(layerLevel(y));
			switch (style.rock()) {
				case SEDIMENTARY -> w += (1.0 - layer.hardness()) * 2.5 + ledges(h);
				case METAMORPHIC -> w += (1.0 - layer.hardness()) * 1.8 + ledges(h)
						+ style.roughness() * 2.0 * rough(y + 3);
				case IGNEOUS -> {
					w += (1.0 - layer.hardness()) + ledges(h) + style.jointing() * 4.0 * joint + columnFace;
					w = Math.floor(w / 2.0) * 2.0;
				}
			}
			if (caveStrength > 0.0 && h >= -2.0 && h <= caveTop) {
				double v = (h - (caveTop - 2.0) / 2.0) / ((caveTop + 2.0) / 2.0);
				w += CAVE_DEPTH * caveStrength * Math.max(0.0, 1.0 - v * v);
			}
			return w;
		}

		/** The cliff top's height (block Y, fractional) at distance {@code d} inland. */
		public double top(double d) {
			double topLevel = seaLevel + height;
			double behindEdge = d - face((int) Math.floor(topLevel) - 1);
			double drop = switch (style.top()) {
				case SHARP -> 0.0;
				case ROUNDED -> 3.0 * (1.0 - smoothstep(behindEdge / 5.0));
				case CRUMBLING -> 0.45 * height * (1.0 - smoothstep(behindEdge / (1.2 * height)));
			};
			double plateau = 1.5 * height + PLATEAU;
			double taper = (topLevel - seaLevel - 1.0) * smoothstep((d - plateau) / (3.0 * height));
			return topLevel - drop - taper;
		}

		/** How far inland the cliff reaches before it is back at the land's level. */
		public double reach() {
			return 4.5 * height + PLATEAU;
		}

		private double ledges(double h) {
			double w = 0.0;
			for (double ledge : ledgeHeights) {
				if (h >= ledge) {
					w += style.ledgeDepth();
				}
			}
			return w;
		}

		/** Pseudo-3D roughness: 2D noise layers every {@link #ROUGH_STEP} blocks, blended in y. */
		private double rough(int y) {
			int k = Math.floorDiv(y, ROUGH_STEP);
			double f = (double) Math.floorMod(y, ROUGH_STEP) / ROUGH_STEP;
			double a = roughNoise.sample(x + 1009 * k, z);
			double b = roughNoise.sample(x + 1009 * (k + 1), z);
			return a + (b - a) * smoothstep(f);
		}

		/** The layer counter at height {@code y}: flat for sedimentary rock, tilted and folded for metamorphic. */
		int layerLevel(int y) {
			double level = y - seaLevel + LAYER_BASE;
			if (style.rock() == CliffStyle.Rock.METAMORPHIC || style.dip() > 0.0F) {
				level += Math.tan(Math.toRadians(style.dip())) * FOLD_AMPLITUDE * fold;
			} else {
				level += SEDIMENTARY_WAVE * fold;
			}
			return (int) Math.floor(level);
		}

		/** The rock block at height {@code y} in this column. */
		public CliffStyle.Layer layer(int y) {
			return style.layerAt(layerLevel(y));
		}
	}

	/** One style's cliff at a column. */
	public Column column(CliffStyle style, int x, int z, int seaLevel) {
		return new Column(style, x, z, seaLevel);
	}

	private long columnHash(int x, int z) {
		int ci = WorldPeriod.wrapCell(Math.floorDiv(x, COLUMN_CELL), columnCellsX);
		int cj = WorldPeriod.wrapCell(Math.floorDiv(z, COLUMN_CELL), columnCellsZ);
		return hash(ci, cj, 4);
	}

	private long hash(int i, int j, int salt) {
		return PeriodicGradientNoise.mix(seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL
				+ salt * 0xD1B54A32D192ED03L);
	}

	private static double unit(long hash) {
		return (hash >>> 11) * 0x1.0p-53;
	}

	static double smoothstep(double t) {
		double f = Math.clamp(t, 0.0, 1.0);
		return f * f * (3.0 - 2.0 * f);
	}
}
