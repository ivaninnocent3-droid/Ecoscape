package com.innspectre.ecoscape.worldgen.relief;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

import com.innspectre.ecoscape.worldgen.coast.CoastField;
import com.innspectre.ecoscape.worldgen.coast.ReliefCoast;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/** The relief builder's parts, and a whole build on a small torus. */
class ReliefTest {
	private static final int LAP = 8192;
	private static final ContinentField.Settings SETTINGS = new ContinentField.Settings(0.25, 3, 8192.0, 0.8, 0.12,
			1200.0);

	@Test
	void fftMatchesTheDirectTransform() {
		for (int n : new int[] {16, 12, 7}) {
			SplittableRandom random = new SplittableRandom(n);
			double[] re = new double[n];
			double[] im = new double[n];
			for (int k = 0; k < n; k++) {
				re[k] = random.nextDouble(-1, 1);
				im[k] = random.nextDouble(-1, 1);
			}
			double[] fr = re.clone();
			double[] fi = im.clone();
			Fft.transform(fr, fi, false);
			for (int f = 0; f < n; f++) {
				double sr = 0.0;
				double si = 0.0;
				for (int k = 0; k < n; k++) {
					double a = -2.0 * Math.PI * f * k / n;
					sr += re[k] * Math.cos(a) - im[k] * Math.sin(a);
					si += re[k] * Math.sin(a) + im[k] * Math.cos(a);
				}
				assertEquals(sr, fr[f], 1e-9, "n=" + n);
				assertEquals(si, fi[f], 1e-9, "n=" + n);
			}
			Fft.transform(fr, fi, true);
			assertArrayEquals(re, fr, 1e-9);
			assertArrayEquals(im, fi, 1e-9);
		}
	}

	@Test
	void rampStepsTurnsAStepIntoASlope() {
		int n = 256;
		float[] e = new float[n * n];
		int[] owner = new int[n * n];
		for (int y = 0; y < n; y++) {
			for (int x = 0; x < n; x++) {
				boolean high = x >= 64 && x < 192;
				e[y * n + x] = high ? 100.0F : 0.0F;
				owner[y * n + x] = high ? 1 : 0;
			}
		}
		ReliefBuilder.rampSteps(e, owner, n, n, 10.0);
		float maxStep = 0.0F;
		for (int x = 0; x < n; x++) {
			maxStep = Math.max(maxStep, Math.abs(e[(x + 1) % n] - e[x]));
		}
		assertTrue(maxStep < 6.0F, "largest step left: " + maxStep);
		// The levels on either side are kept (the step is spread, not removed).
		assertTrue(e[128] > 90.0F && e[0] < 10.0F, "levels: " + e[128] + " / " + e[0]);
	}

	@Test
	void buildsADeterministicWrappingMapThatFollowsTheContinents() {
		WorldPeriod torus = new WorldPeriod(LAP, LAP);
		ContinentField field = new ContinentField(5L, SETTINGS, torus);
		ReliefMap a = ReliefMap.buildUncached(field);
		ReliefMap b = ReliefMap.buildUncached(new ContinentField(5L, SETTINGS, torus));
		assertArrayEquals(a.grid(), b.grid(), 0.0F, "same layout, same relief");

		int n = a.cellsX();
		float[] grid = a.grid();
		int land = 0;
		int agree = 0;
		double[] out = new double[2];
		for (int j = 0; j < n; j++) {
			for (int i = 0; i < n; i++) {
				boolean reliefLand = grid[j * n + i] > 0.5F;
				field.sample(i * 8 + 4, j * 8 + 4, out);
				land += reliefLand ? 1 : 0;
				agree += reliefLand == (out[0] > 0.0) ? 1 : 0;
			}
		}
		double share = land / (double) (n * n);
		double agreement = agree / (double) (n * n);
		assertTrue(share > 0.12 && share < 0.4, "land share " + share);
		assertTrue(agreement > 0.85, "outline agreement " + agreement);

		// Flow erosion: every stream runs downhill to the sea (some neighbour drains more and is no higher).
		ReliefBuilder.Result built = ReliefBuilder.build(field);
		float[] area = built.drainage();
		float[] h = built.e();
		int streams = 0;
		int descending = 0;
		for (int j = 0; j < n; j++) {
			for (int i = 0; i < n; i++) {
				int k = j * n + i;
				if (h[k] <= 0.5F || area[k] < FlowErosion.STREAM_AREA) {
					continue;
				}
				streams++;
				boolean ok = false;
				for (int dj = -1; dj <= 1 && !ok; dj++) {
					for (int di = -1; di <= 1 && !ok; di++) {
						int m = Grids.wrap(j + dj, n) * n + Grids.wrap(i + di, n);
						ok = h[m] <= 0.5F || (area[m] > area[k] && h[m] <= h[k]);
					}
				}
				descending += ok ? 1 : 0;
			}
		}
		assertTrue(streams > 1000, "streams " + streams);
		assertTrue(descending >= 0.99 * streams, "descending " + descending + " of " + streams);

		// Rivers and lakes: present, water never rising downstream, channels with a bed below the water.
		RiverNetwork rivers = a.rivers();
		assertTrue(rivers.sampleCount() > 2000, "river samples " + rivers.sampleCount());
		assertTrue(rivers.lakeCount() > 0, "lakes " + rivers.lakeCount());
		assertEquals(0, rivers.risingSteps, "river steps rising downstream");
		int channels = 0;
		for (int z = 0; z < LAP; z += 5) {
			for (int x = 0; x < LAP; x += 5) {
				RiverNetwork.Column column = rivers.column(x, z, 63);
				if (column.water && !column.lake) {
					channels++;
					assertTrue(column.waterTop >= 63, "river water below sea level");
					assertTrue(column.floorTop <= column.waterTop, "bed above the water");
				}
			}
		}
		assertTrue(channels > 200, "channel columns sampled " + channels);

		// Coasts: a fair share of cliffs; just behind the shore, cliff tops are out of the coast band and foreshores
		// (beach or rock platform) of low coasts in it, with the shore biome's parameters.
		ReliefCoast coast = new ReliefCoast(a, field.coast(), field.seed(), torus);
		int cliffs = 0;
		int shore = 0;
		int profiles = 0;
		int switched = 0;
		for (int z = 0; z < LAP; z += 4) {
			for (int x = 0; x < LAP; x += 4) {
				double d = coast.distance(x, z);
				if (d < 2.0 || d > 8.0) {
					continue;
				}
				shore++;
				double landness = coast.landness(x, z);
				if (coast.cliffness(x, z) >= CoastField.CLIFF) {
					cliffs++;
					assertTrue(landness >= 0.0, "cliff top in the coast band: " + landness);
					assertEquals(0.0, coast.beachness(x, z), 0.0, "beach parameters on a cliff top");
					assertTrue(coast.cliffHeight(x, z) >= 10.0, "cliff lower than 10 blocks");
				} else if (d <= coast.foreshoreWidth(x, z)) {
					assertTrue(landness >= -0.12 && landness < 0.0, "beach out of the coast band: " + landness);
					assertEquals(1.0, coast.beachness(x, z), 1.0E-9, "beach without beach parameters");
					// One back-shore (dunes or bank) for the whole profile: the same choice 8 blocks further inland.
					double gx = coast.distance(x + 2, z) - coast.distance(x - 2, z);
					double gz = coast.distance(x, z + 2) - coast.distance(x, z - 2);
					double length = Math.sqrt(gx * gx + gz * gz);
					int ix = (int) Math.round(x + 8.0 * gx / length);
					int iz = (int) Math.round(z + 8.0 * gz / length);
					if (length > 1.0E-6 && coast.distance(ix, iz) > d) {
						profiles++;
						if ((coast.bankWeight(x, z) < 0.5) != (coast.bankWeight(ix, iz) < 0.5)) {
							switched++;
						}
					}
				}
			}
		}
		double cliffShare = cliffs / (double) shore;
		assertTrue(shore > 1000, "shore columns sampled " + shore);
		assertTrue(cliffShare > 0.2 && cliffShare < 0.6, "cliff share of the coast " + cliffShare);
		assertTrue(profiles > 200, "beach profiles sampled " + profiles);
		assertTrue(switched < 0.05 * profiles, "beaches switching between dunes and bank: " + switched + " of " + profiles);

		// Continuous across the world's edge, and periodic.
		double worst = 0.0;
		for (int z = 0; z < LAP; z += 37) {
			worst = Math.max(worst, Math.abs(a.height(LAP - 1, z) - a.height(LAP, z)));
			worst = Math.max(worst, Math.abs(a.height(z, -1) - a.height(z, 0)));
			assertEquals(a.height(123, z), a.height(123 - 3 * LAP, z + LAP), 0.0);
		}
		assertTrue(worst < 6.0, "largest one-block step at the world's edge: " + worst);
	}
}
