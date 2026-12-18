package com.innspectre.ecoscape.worldgen.period;

/**
 * The horizontal period of the world in blocks: every Ecoscape density function must give the same value at
 * {@code x} and {@code x + x()} (and likewise for z). An axis with period 0 does not loop.
 *
 * <p>Infinite worlds use {@link #NONE}. A finite (Exotic Worlds) world gets its period from the world shape, see
 * {@link PeriodCapture}.
 */
public record WorldPeriod(int x, int z) {
	public static final WorldPeriod NONE = new WorldPeriod(0, 0);

	public WorldPeriod {
		if (x < 0 || z < 0) {
			throw new IllegalArgumentException("Period must not be negative: " + x + ", " + z);
		}
	}

	public boolean loopsX() {
		return x > 0;
	}

	public boolean loopsZ() {
		return z > 0;
	}

	public boolean loops() {
		return loopsX() || loopsZ();
	}

	/**
	 * How many lattice cells of roughly {@code targetCellSize} blocks to use along X: a whole number per period, so
	 * the lattice wraps exactly. 0 means the axis doesn't loop (use an unbounded lattice).
	 */
	public int cellsX(double targetCellSize) {
		return cells(x, targetCellSize);
	}

	public int cellsZ(double targetCellSize) {
		return cells(z, targetCellSize);
	}

	private static int cells(int period, double targetCellSize) {
		if (period == 0) {
			return 0;
		}
		return Math.max(1, (int) Math.round(period / targetCellSize));
	}

	/** {@code value} wrapped into {@code [0, cells)}; unchanged when {@code cells == 0} (axis doesn't loop). */
	public static int wrapCell(int value, int cells) {
		return cells == 0 ? value : Math.floorMod(value, cells);
	}

	@Override
	public String toString() {
		return loops() ? "WorldPeriod[x=" + x + ", z=" + z + "]" : "WorldPeriod[none]";
	}
}
