package com.innspectre.ecoscape.worldgen.continent;

import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/**
 * 2D gradient (Perlin-style) noise on a lattice that wraps with the world.
 *
 * <p>On a looping axis the lattice has a whole number of cells per period, so {@code sample(x + period, z)} equals
 * {@code sample(x, z)} exactly for block coordinates: the coordinate is wrapped into {@code [0, period)} as an integer
 * before any floating point maths. On a non-looping axis the lattice is unbounded.
 *
 * <p>Output is roughly in {@code [-1, 1]}. Immutable and thread-safe.
 */
public final class PeriodicGradientNoise {
	private static final int GRADIENT_COUNT = 64;
	private static final double[] GRADIENT_X = new double[GRADIENT_COUNT];
	private static final double[] GRADIENT_Z = new double[GRADIENT_COUNT];
	/** Scales the raw 2D gradient noise (max ≈ 0.707) to about ±1. */
	private static final double OUTPUT_SCALE = 1.0 / 0.7071067811865476;

	static {
		for (int i = 0; i < GRADIENT_COUNT; i++) {
			double angle = 2.0 * Math.PI * i / GRADIENT_COUNT;
			GRADIENT_X[i] = Math.cos(angle);
			GRADIENT_Z[i] = Math.sin(angle);
		}
	}

	private final long seed;
	private final int periodX;
	private final int periodZ;
	private final int cellsX;
	private final int cellsZ;
	private final double cellSizeX;
	private final double cellSizeZ;

	/**
	 * @param cellSize the nominal lattice spacing in blocks; on a looping axis it is adjusted so a whole number of
	 *                 cells fits one period
	 */
	public PeriodicGradientNoise(long seed, double cellSize, WorldPeriod period) {
		if (!(cellSize >= 1.0)) {
			throw new IllegalArgumentException("Cell size must be at least 1 block: " + cellSize);
		}
		this.seed = seed;
		this.periodX = period.x();
		this.periodZ = period.z();
		this.cellsX = period.cellsX(cellSize);
		this.cellsZ = period.cellsZ(cellSize);
		this.cellSizeX = cellsX == 0 ? cellSize : (double) periodX / cellsX;
		this.cellSizeZ = cellsZ == 0 ? cellSize : (double) periodZ / cellsZ;
	}

	/** Noise at block column {@code (x, z)}. */
	public double sample(int x, int z) {
		double u = (periodX == 0 ? x : Math.floorMod(x, periodX)) / cellSizeX;
		double v = (periodZ == 0 ? z : Math.floorMod(z, periodZ)) / cellSizeZ;
		int i0 = (int) Math.floor(u);
		int j0 = (int) Math.floor(v);
		double fu = u - i0;
		double fv = v - j0;

		double n00 = corner(i0, j0, fu, fv);
		double n10 = corner(i0 + 1, j0, fu - 1.0, fv);
		double n01 = corner(i0, j0 + 1, fu, fv - 1.0);
		double n11 = corner(i0 + 1, j0 + 1, fu - 1.0, fv - 1.0);

		double su = fade(fu);
		double sv = fade(fv);
		double nx0 = n00 + su * (n10 - n00);
		double nx1 = n01 + su * (n11 - n01);
		return (nx0 + sv * (nx1 - nx0)) * OUTPUT_SCALE;
	}

	private double corner(int i, int j, double dx, double dz) {
		int g = (int) (hash(WorldPeriod.wrapCell(i, cellsX), WorldPeriod.wrapCell(j, cellsZ)) & (GRADIENT_COUNT - 1));
		return GRADIENT_X[g] * dx + GRADIENT_Z[g] * dz;
	}

	private long hash(int i, int j) {
		return mix(seed + i * 0x9E3779B97F4A7C15L + j * 0xC2B2AE3D27D4EB4FL);
	}

	public static long mix(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
	}
}
