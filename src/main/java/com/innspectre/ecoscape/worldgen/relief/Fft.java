package com.innspectre.ecoscape.worldgen.relief;

import java.util.stream.IntStream;

/**
 * Complex FFT of any length: radix-2 for powers of two, Bluestein's chirp-z (through a power-of-two FFT) otherwise,
 * so any world size works. Plus a 2D transform over a row-major grid. Unnormalised forward; the inverse divides by
 * {@code n}.
 */
final class Fft {
	private Fft() {
	}

	/** In-place 1D transform of {@code re}/{@code im} (length n). */
	static void transform(double[] re, double[] im, boolean inverse) {
		int n = re.length;
		if (n <= 1) {
			return;
		}
		if ((n & (n - 1)) == 0) {
			radix2(re, im, inverse);
		} else {
			bluestein(re, im, inverse);
		}
		if (inverse) {
			for (int i = 0; i < n; i++) {
				re[i] /= n;
				im[i] /= n;
			}
		}
	}

	/** In-place 2D transform of a {@code w} × {@code h} grid (rows, then columns, each in parallel). */
	static void transform2d(double[] re, double[] im, int w, int h, boolean inverse) {
		IntStream.range(0, h).parallel().forEach(y -> {
			double[] r = new double[w];
			double[] i = new double[w];
			System.arraycopy(re, y * w, r, 0, w);
			System.arraycopy(im, y * w, i, 0, w);
			transform(r, i, inverse);
			System.arraycopy(r, 0, re, y * w, w);
			System.arraycopy(i, 0, im, y * w, w);
		});
		IntStream.range(0, w).parallel().forEach(x -> {
			double[] r = new double[h];
			double[] i = new double[h];
			for (int y = 0; y < h; y++) {
				r[y] = re[y * w + x];
				i[y] = im[y * w + x];
			}
			transform(r, i, inverse);
			for (int y = 0; y < h; y++) {
				re[y * w + x] = r[y];
				im[y * w + x] = i[y];
			}
		});
	}

	private static void radix2(double[] re, double[] im, boolean inverse) {
		int n = re.length;
		for (int i = 1, j = 0; i < n; i++) {
			int bit = n >> 1;
			for (; (j & bit) != 0; bit >>= 1) {
				j ^= bit;
			}
			j ^= bit;
			if (i < j) {
				double t = re[i];
				re[i] = re[j];
				re[j] = t;
				t = im[i];
				im[i] = im[j];
				im[j] = t;
			}
		}
		for (int len = 2; len <= n; len <<= 1) {
			double angle = 2.0 * Math.PI / len * (inverse ? 1 : -1);
			double wr = Math.cos(angle);
			double wi = Math.sin(angle);
			for (int i = 0; i < n; i += len) {
				double cr = 1.0;
				double ci = 0.0;
				for (int k = 0; k < len / 2; k++) {
					int a = i + k;
					int b = a + len / 2;
					double tr = re[b] * cr - im[b] * ci;
					double ti = re[b] * ci + im[b] * cr;
					re[b] = re[a] - tr;
					im[b] = im[a] - ti;
					re[a] += tr;
					im[a] += ti;
					double ncr = cr * wr - ci * wi;
					ci = cr * wi + ci * wr;
					cr = ncr;
				}
			}
		}
	}

	private static void bluestein(double[] re, double[] im, boolean inverse) {
		int n = re.length;
		int m = Integer.highestOneBit(2 * n - 1) << 1;
		double sign = inverse ? 1.0 : -1.0;
		double[] cr = new double[n];
		double[] ci = new double[n];
		for (int k = 0; k < n; k++) {
			long kk = (long) k * k % (2L * n);
			double angle = sign * Math.PI * kk / n;
			cr[k] = Math.cos(angle);
			ci[k] = Math.sin(angle);
		}
		double[] ar = new double[m];
		double[] ai = new double[m];
		for (int k = 0; k < n; k++) {
			ar[k] = re[k] * cr[k] - im[k] * ci[k];
			ai[k] = re[k] * ci[k] + im[k] * cr[k];
		}
		double[] br = new double[m];
		double[] bi = new double[m];
		br[0] = cr[0];
		bi[0] = -ci[0];
		for (int k = 1; k < n; k++) {
			br[k] = br[m - k] = cr[k];
			bi[k] = bi[m - k] = -ci[k];
		}
		radix2(ar, ai, false);
		radix2(br, bi, false);
		for (int k = 0; k < m; k++) {
			double r = ar[k] * br[k] - ai[k] * bi[k];
			ai[k] = ar[k] * bi[k] + ai[k] * br[k];
			ar[k] = r;
		}
		radix2(ar, ai, true);
		for (int k = 0; k < n; k++) {
			double r = ar[k] / m;
			double i = ai[k] / m;
			re[k] = r * cr[k] - i * ci[k];
			im[k] = r * ci[k] + i * cr[k];
		}
	}
}
