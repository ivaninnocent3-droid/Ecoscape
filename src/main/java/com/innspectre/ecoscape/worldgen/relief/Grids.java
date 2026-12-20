package com.innspectre.ecoscape.worldgen.relief;

import java.util.stream.IntStream;

/**
 * Operations on row-major float grids ({@code w} × {@code h}, index {@code y * w + x}): box blurs, distance maps
 * and min/max filters. {@code wrap} makes a grid periodic (the world torus); otherwise edges are clamped (library
 * sources).
 */
final class Grids {
	private Grids() {
	}

	static int wrap(int v, int n) {
		int r = v % n;
		return r < 0 ? r + n : r;
	}

	/** Box blur of radius {@code r} along both axes (in place on a copy; returns the copy). */
	static float[] boxBlur(float[] a, int w, int h, int r, boolean wrap) {
		if (r <= 0) {
			return a.clone();
		}
		float[] tmp = new float[a.length];
		float[] out = new float[a.length];
		IntStream.range(0, h).parallel().forEach(y -> blurLine(a, tmp, y * w, 1, w, r, wrap));
		IntStream.range(0, w).parallel().forEach(x -> blurLine(tmp, out, x, w, h, r, wrap));
		return out;
	}

	/** Repeated box blur, roughly a Gaussian of sigma ≈ r·sqrt(passes/3). */
	static float[] blur(float[] a, int w, int h, int r, int passes, boolean wrap) {
		float[] out = a;
		for (int i = 0; i < passes; i++) {
			out = boxBlur(out, w, h, r, wrap);
		}
		return out == a ? a.clone() : out;
	}

	private static void blurLine(float[] in, float[] out, int start, int stride, int n, int r, boolean wrap) {
		double sum = 0.0;
		for (int k = -r; k <= r; k++) {
			sum += in[start + stride * index(k, n, wrap)];
		}
		double inv = 1.0 / (2 * r + 1);
		for (int i = 0; i < n; i++) {
			out[start + stride * i] = (float) (sum * inv);
			sum += in[start + stride * index(i + r + 1, n, wrap)] - in[start + stride * index(i - r, n, wrap)];
		}
	}

	private static int index(int i, int n, boolean wrap) {
		return wrap ? wrap(i, n) : Math.clamp(i, 0, n - 1);
	}

	/**
	 * Chamfer distance (cells, 1 / √2 steps) from every cell to the nearest cell where {@code target} is true; 0 on
	 * targets. Wrapped grids get two rounds of passes so distances carry across the seam.
	 */
	static float[] distance(boolean[] target, int w, int h, boolean wrap) {
		float big = 1.0e9F;
		float[] d = new float[w * h];
		for (int i = 0; i < d.length; i++) {
			d[i] = target[i] ? 0.0F : big;
		}
		float a = 1.0F;
		float b = 1.4142135F;
		int rounds = wrap ? 2 : 1;
		for (int round = 0; round < rounds; round++) {
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					int i = y * w + x;
					float v = d[i];
					if (wrap || y > 0) {
						int ym = wrap(y - 1, h) * w;
						v = Math.min(v, d[ym + x] + a);
						if (wrap || x > 0) {
							v = Math.min(v, d[ym + wrap(x - 1, w)] + b);
						}
						if (wrap || x < w - 1) {
							v = Math.min(v, d[ym + wrap(x + 1, w)] + b);
						}
					}
					if (wrap || x > 0) {
						v = Math.min(v, d[y * w + wrap(x - 1, w)] + a);
					}
					d[i] = v;
				}
			}
			for (int y = h - 1; y >= 0; y--) {
				for (int x = w - 1; x >= 0; x--) {
					int i = y * w + x;
					float v = d[i];
					if (wrap || y < h - 1) {
						int yp = wrap(y + 1, h) * w;
						v = Math.min(v, d[yp + x] + a);
						if (wrap || x > 0) {
							v = Math.min(v, d[yp + wrap(x - 1, w)] + b);
						}
						if (wrap || x < w - 1) {
							v = Math.min(v, d[yp + wrap(x + 1, w)] + b);
						}
					}
					if (wrap || x < w - 1) {
						v = Math.min(v, d[y * w + wrap(x + 1, w)] + a);
					}
					d[i] = v;
				}
			}
		}
		return d;
	}

	/**
	 * Max minus min over a (2r+1)² square around each cell (wrapped), counting only cells where {@code mask} is true
	 * (0 where the square holds none); cells outside the mask get the plain range.
	 */
	static float[] localRange(float[] a, int w, int h, int r, boolean[] mask) {
		float[] maxRow = new float[a.length];
		float[] minRow = new float[a.length];
		float[] maxAll = new float[a.length];
		float[] minAll = new float[a.length];
		IntStream.range(0, h).parallel().forEach(y -> {
			for (int x = 0; x < w; x++) {
				float mx = Float.NEGATIVE_INFINITY;
				float mn = Float.POSITIVE_INFINITY;
				float ax = Float.NEGATIVE_INFINITY;
				float an = Float.POSITIVE_INFINITY;
				for (int k = -r; k <= r; k++) {
					int j = y * w + wrap(x + k, w);
					float v = a[j];
					ax = Math.max(ax, v);
					an = Math.min(an, v);
					if (mask[j]) {
						mx = Math.max(mx, v);
						mn = Math.min(mn, v);
					}
				}
				maxRow[y * w + x] = mx;
				minRow[y * w + x] = mn;
				maxAll[y * w + x] = ax;
				minAll[y * w + x] = an;
			}
		});
		float[] out = new float[a.length];
		IntStream.range(0, h).parallel().forEach(y -> {
			for (int x = 0; x < w; x++) {
				float mx = Float.NEGATIVE_INFINITY;
				float mn = Float.POSITIVE_INFINITY;
				float ax = Float.NEGATIVE_INFINITY;
				float an = Float.POSITIVE_INFINITY;
				for (int k = -r; k <= r; k++) {
					int j = wrap(y + k, h) * w + x;
					mx = Math.max(mx, maxRow[j]);
					mn = Math.min(mn, minRow[j]);
					ax = Math.max(ax, maxAll[j]);
					an = Math.min(an, minAll[j]);
				}
				int i = y * w + x;
				out[i] = !mask[i] ? ax - an : mx >= mn ? mx - mn : 0.0F;
			}
		});
		return out;
	}

	/** Maximum over a (2r+1)² square around each cell (wrapped). */
	static float[] maxFilter(float[] a, int w, int h, int r) {
		float[] row = new float[a.length];
		IntStream.range(0, h).parallel().forEach(y -> {
			for (int x = 0; x < w; x++) {
				float mx = Float.NEGATIVE_INFINITY;
				for (int k = -r; k <= r; k++) {
					mx = Math.max(mx, a[y * w + wrap(x + k, w)]);
				}
				row[y * w + x] = mx;
			}
		});
		float[] out = new float[a.length];
		IntStream.range(0, h).parallel().forEach(y -> {
			for (int x = 0; x < w; x++) {
				float mx = Float.NEGATIVE_INFINITY;
				for (int k = -r; k <= r; k++) {
					mx = Math.max(mx, row[wrap(y + k, h) * w + x]);
				}
				out[y * w + x] = mx;
			}
		});
		return out;
	}
}
