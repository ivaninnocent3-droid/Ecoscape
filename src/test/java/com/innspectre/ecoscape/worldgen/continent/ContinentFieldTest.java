package com.innspectre.ecoscape.worldgen.continent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

import org.junit.jupiter.api.Test;

import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

/** The periodicity contract (PLAN.md) and the continent layout. */
class ContinentFieldTest {
	private static final int LAP = 8192;
	private static final WorldPeriod TORUS = new WorldPeriod(LAP, LAP);
	private static final ContinentField.Settings SETTINGS = new ContinentField.Settings(0.25, 3, 8192.0, 0.8, 0.12,
			1200.0);
	/** A landmass covering at least this share of the sampled area is a continent; anything smaller is an island. */
	private static final double CONTINENT_SHARE = 0.01;

	@Test
	void gradientNoiseRepeatsExactlyOverThePeriod() {
		PeriodicGradientNoise noise = new PeriodicGradientNoise(42L, 700.0, TORUS);
		SplittableRandom random = new SplittableRandom(1L);
		for (int n = 0; n < 2000; n++) {
			int x = random.nextInt(-100_000, 100_000);
			int z = random.nextInt(-100_000, 100_000);
			double value = noise.sample(x, z);
			assertEquals(value, noise.sample(x + LAP, z), 0.0);
			assertEquals(value, noise.sample(x, z - LAP), 0.0);
			assertEquals(value, noise.sample(x - 3 * LAP, z + 5 * LAP), 0.0);
		}
	}

	@Test
	void landnessRepeatsExactlyOverThePeriod() {
		for (long seed = 0; seed < 5; seed++) {
			ContinentField field = new ContinentField(seed, SETTINGS, TORUS);
			SplittableRandom random = new SplittableRandom(seed);
			for (int n = 0; n < 1000; n++) {
				int x = random.nextInt(-50_000, 50_000);
				int z = random.nextInt(-50_000, 50_000);
				double value = field.landness(x, z);
				assertEquals(value, field.landness(x + LAP, z), 0.0);
				assertEquals(value, field.landness(x, z + LAP), 0.0);
				assertEquals(value, field.landness(x - LAP, z - 2 * LAP), 0.0);
			}
		}
	}

	@Test
	void landnessIsContinuousAcrossTheSeam() {
		for (long seed = 0; seed < 4; seed++) {
			ContinentField field = new ContinentField(seed, SETTINGS, TORUS);
			int east = LAP / 2 - 1;
			int west = -LAP / 2;
			for (int along = -LAP / 2; along < LAP / 2; along += 31) {
				assertTrue(Math.abs(field.landness(east, along) - field.landness(west, along)) < 0.1,
						"seed " + seed + ": jump across the x seam at z=" + along);
				assertTrue(Math.abs(field.landness(along, east) - field.landness(along, west)) < 0.1,
						"seed " + seed + ": jump across the z seam at x=" + along);
			}
		}
	}

	@Test
	void finiteWorldsHaveExactlyThreeContinentsWithOceanBetween() {
		for (int lap : new int[] {8192, 4096, 16384}) {
			WorldPeriod torus = new WorldPeriod(lap, lap);
			for (long seed = 0; seed < 12; seed++) {
				ContinentField field = new ContinentField(seed, SETTINGS, torus);
				assertEquals(3, field.finiteContinentCount());
				LandMap map = LandMap.sample(field, -lap / 2, -lap / 2, lap, 256, true);
				List<List<Integer>> continents = map.landmasses(CONTINENT_SHARE);
				assertEquals(3, continents.size(), "lap " + lap + ", seed " + seed + ": continents");
				double gap = map.smallestGap(continents);
				assertTrue(field.oceanGap() <= SETTINGS.oceanGap() && field.oceanGap() >= Math.min(SETTINGS.oceanGap(), 0.2 * lap / 2.0),
						"lap " + lap + ", seed " + seed + ": ocean gap " + field.oceanGap());
				assertTrue(gap >= 0.6 * field.oceanGap(),
						"lap " + lap + ", seed " + seed + ": continents only " + gap + " blocks apart");
			}
		}
	}

	@Test
	void finiteWorldsStillHaveSmallIslands() {
		int seedsWithIslands = 0;
		for (long seed = 0; seed < 12; seed++) {
			LandMap map = LandMap.sample(new ContinentField(seed, SETTINGS, TORUS), -LAP / 2, -LAP / 2, LAP, 512, true);
			if (map.landmassCount() > map.landmasses(CONTINENT_SHARE).size()) {
				seedsWithIslands++;
			}
		}
		assertTrue(seedsWithIslands >= 10, "only " + seedsWithIslands + " of 12 seeds have islands");
	}

	@Test
	void infiniteWorldsHaveSeparateContinents() {
		for (long seed = 0; seed < 4; seed++) {
			ContinentField field = new ContinentField(seed, SETTINGS, WorldPeriod.NONE);
			assertEquals(-1, field.finiteContinentCount());
			LandMap map = LandMap.sample(field, -32_768, -32_768, 65_536, 512, false);
			List<List<Integer>> continents = map.landmasses(0.002);
			assertTrue(continents.size() >= 8, "seed " + seed + ": only " + continents.size() + " continents");
			double gap = map.smallestGap(continents);
			assertTrue(gap >= 0.6 * SETTINGS.oceanGap() - map.spacing(),
					"seed " + seed + ": continents only " + gap + " blocks apart");
			double land = map.landShare();
			assertTrue(land > 0.08 && land < 0.35, "seed " + seed + ": land share " + land);
		}
	}

	@Test
	void mountainsAndIslandInfluenceRepeatExactly() {
		for (long seed = 0; seed < 4; seed++) {
			ContinentField field = new ContinentField(seed, SETTINGS, TORUS);
			SplittableRandom random = new SplittableRandom(seed + 100);
			for (int n = 0; n < 1000; n++) {
				int x = random.nextInt(-50_000, 50_000);
				int z = random.nextInt(-50_000, 50_000);
				double mountains = field.mountains(x, z);
				assertEquals(mountains, field.mountains(x + LAP, z), 0.0);
				assertEquals(mountains, field.mountains(x, z - 3 * LAP), 0.0);
				double mushroom = field.islandInfluence(IslandType.MUSHROOM, x, z);
				assertEquals(mushroom, field.islandInfluence(IslandType.MUSHROOM, x - LAP, z), 0.0);
				assertEquals(mushroom, field.islandInfluence(IslandType.MUSHROOM, x, z + 2 * LAP), 0.0);
			}
		}
	}

	@Test
	void everyFiniteContinentHasAMountainRangeOnLand() {
		for (int lap : new int[] {8192, 16384}) {
			WorldPeriod torus = new WorldPeriod(lap, lap);
			for (long seed = 0; seed < 8; seed++) {
				ContinentField field = new ContinentField(seed, SETTINGS, torus);
				for (int k = 0; k < field.finiteContinentCount(); k++) {
					double[] continent = field.continent(k);
					int reach = (int) (1.3 * continent[2]);
					int step = 48;
					double peak = 0.0;
					long strongArea = 0;
					int strong = 0;
					int strongOnLand = 0;
					for (int dz = -reach; dz <= reach; dz += step) {
						for (int dx = -reach; dx <= reach; dx += step) {
							int x = (int) continent[0] + dx;
							int z = (int) continent[1] + dz;
							double m = field.mountains(x, z);
							peak = Math.max(peak, m);
							if (m >= 0.7) {
								strongArea += (long) step * step;
							}
							if (m >= 0.5) {
								strong++;
								if (field.landness(x, z) > 0.0) {
									strongOnLand++;
								}
							}
						}
					}
					String where = "lap " + lap + ", seed " + seed + ", continent " + k;
					assertTrue(peak >= 0.95, where + ": range peaks at only " + peak);
					// 200 000: bays can cut into the end of a range where it reaches the coast (min seen 223 000).
					assertTrue(strongArea >= 200_000, where + ": strong range area only " + strongArea + " blocks²");
					assertTrue(strongOnLand >= 0.95 * strong, where + ": " + (strong - strongOnLand) + " of " + strong
							+ " range samples at sea");
				}
			}
		}
	}

	@Test
	void finiteWorldsHaveAGuaranteedMushroomIslandInDeepOcean() {
		for (int lap : new int[] {8192, 4096, 16384}) {
			WorldPeriod torus = new WorldPeriod(lap, lap);
			for (long seed = 0; seed < 12; seed++) {
				ContinentField field = new ContinentField(seed, SETTINGS, torus);
				List<ContinentField.SpecialIsland> mushrooms = field.guaranteedIslands().stream()
						.filter(island -> island.type() == IslandType.MUSHROOM).toList();
				String where = "lap " + lap + ", seed " + seed;
				assertEquals(1, mushrooms.size(), where + ": guaranteed mushroom islands");
				ContinentField.SpecialIsland island = mushrooms.getFirst();
				int x = (int) island.x();
				int z = (int) island.z();
				assertEquals(1.0, field.islandInfluence(IslandType.MUSHROOM, x, z), 1.0E-9, where);
				assertTrue(field.landness(x, z) <= IslandType.DEEP_OCEAN_LANDNESS,
						where + ": landness " + field.landness(x, z) + " under the mushroom island");
				int ring = (int) (island.radius() * 1.6);
				assertTrue(field.islandInfluence(IslandType.MUSHROOM, x + ring, z) < 1.0, where + ": no edge");
			}
		}
	}

	@Test
	void infiniteWorldsHaveAMushroomIslandInEveryRegion() {
		double region = ContinentField.GUARANTEE_REGION_CELLS * SETTINGS.continentSpacing();
		for (long seed = 0; seed < 3; seed++) {
			ContinentField field = new ContinentField(seed, SETTINGS, WorldPeriod.NONE);
			for (int[] r : new int[][] {{0, 0}, {1, 0}, {-1, 2}, {3, -2}}) {
				boolean found = false;
				for (int z = 0; z < region && !found; z += 64) {
					for (int x = 0; x < region && !found; x += 64) {
						found = field.islandInfluence(IslandType.MUSHROOM, (int) (r[0] * region) + x,
								(int) (r[1] * region) + z) >= 0.9;
					}
				}
				assertTrue(found, "seed " + seed + ": no mushroom island in region " + r[0] + ", " + r[1]);
			}
		}
	}

	@Test
	void spawnIsAlwaysOnLand() {
		for (long seed = 0; seed < 40; seed++) {
			assertTrue(new ContinentField(seed, SETTINGS, TORUS).landness(0, 0) >= 0.6 - 1.0E-9);
			assertTrue(new ContinentField(seed, SETTINGS, WorldPeriod.NONE).landness(0, 0) >= 0.6 - 1.0E-9);
		}
	}

	@Test
	void sameSeedSameMapOtherSeedOtherMap() {
		ContinentField a = new ContinentField(123L, SETTINGS, WorldPeriod.NONE);
		ContinentField b = new ContinentField(123L, SETTINGS, WorldPeriod.NONE);
		ContinentField c = new ContinentField(124L, SETTINGS, WorldPeriod.NONE);
		int differences = 0;
		for (int x = -20_000; x <= 20_000; x += 4000) {
			assertEquals(a.landness(x, -7000), b.landness(x, -7000), 0.0);
			if (a.landness(x, -7000) != c.landness(x, -7000)) {
				differences++;
			}
		}
		assertNotEquals(0, differences);
	}

	@Test
	void profileIsMonotoneWithTheCoastAtZero() {
		assertEquals(-0.11, ContinentalnessProfile.continentalness(0.0), 1.0E-12);
		double previous = Double.NEGATIVE_INFINITY;
		for (double t = -6.0; t <= 6.0; t += 0.01) {
			double c = ContinentalnessProfile.continentalness(t);
			assertTrue(c >= previous, "not monotone at " + t);
			assertTrue(c >= ContinentalnessProfile.MIN - 1.0E-6 && c <= ContinentalnessProfile.MAX + 1.0E-6);
			assertTrue(c >= -1.05, "mushroom-field continentalness at " + t);
			previous = c;
		}
	}

	/** A land/sea grid with flood-filled landmasses. */
	private record LandMap(boolean[] land, int grid, double spacing, boolean wraps) {
		static LandMap sample(ContinentField field, int min, int minZ, int size, int grid, boolean wraps) {
			boolean[] land = new boolean[grid * grid];
			double spacing = (double) size / grid;
			for (int a = 0; a < grid; a++) {
				for (int b = 0; b < grid; b++) {
					land[a * grid + b] = field.landness(min + (int) (b * spacing), minZ + (int) (a * spacing)) > 0.0;
				}
			}
			return new LandMap(land, grid, spacing, wraps);
		}

		double landShare() {
			int count = 0;
			for (boolean cell : land) {
				if (cell) {
					count++;
				}
			}
			return (double) count / land.length;
		}

		int landmassCount() {
			return landmasses(0.0).size();
		}

		/** Landmasses covering at least {@code minShare} of the grid, as lists of cell indices. */
		List<List<Integer>> landmasses(double minShare) {
			int[] label = new int[land.length];
			List<List<Integer>> result = new ArrayList<>();
			int next = 0;
			for (int start = 0; start < land.length; start++) {
				if (!land[start] || label[start] != 0) {
					continue;
				}
				next++;
				List<Integer> cells = new ArrayList<>();
				ArrayDeque<Integer> queue = new ArrayDeque<>();
				queue.add(start);
				label[start] = next;
				while (!queue.isEmpty()) {
					int cell = queue.poll();
					cells.add(cell);
					int a = cell / grid;
					int b = cell % grid;
					int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
					for (int[] step : steps) {
						int na = a + step[0];
						int nb = b + step[1];
						if (wraps) {
							na = Math.floorMod(na, grid);
							nb = Math.floorMod(nb, grid);
						} else if (na < 0 || nb < 0 || na >= grid || nb >= grid) {
							continue;
						}
						int neighbour = na * grid + nb;
						if (land[neighbour] && label[neighbour] == 0) {
							label[neighbour] = next;
							queue.add(neighbour);
						}
					}
				}
				if (cells.size() >= minShare * land.length) {
					result.add(cells);
				}
			}
			return result;
		}

		/** The smallest distance in blocks between cells of two different landmasses (nearest copy if wrapping). */
		double smallestGap(List<List<Integer>> masses) {
			double best = Double.POSITIVE_INFINITY;
			for (int m = 0; m < masses.size(); m++) {
				int[] coast = coast(masses.get(m));
				for (int n = m + 1; n < masses.size(); n++) {
					int[] other = coast(masses.get(n));
					for (int p : coast) {
						for (int q : other) {
							best = Math.min(best, distance(p, q));
						}
					}
				}
			}
			return best;
		}

		/** Cells of the landmass with a sea neighbour (only those can be nearest to another landmass). */
		private int[] coast(List<Integer> cells) {
			return cells.stream().filter(cell -> {
				int a = cell / grid;
				int b = cell % grid;
				return !landAt(a + 1, b) || !landAt(a - 1, b) || !landAt(a, b + 1) || !landAt(a, b - 1);
			}).mapToInt(Integer::intValue).toArray();
		}

		private boolean landAt(int a, int b) {
			if (wraps) {
				return land[Math.floorMod(a, grid) * grid + Math.floorMod(b, grid)];
			}
			return a < 0 || b < 0 || a >= grid || b >= grid || land[a * grid + b];
		}

		private double distance(int p, int q) {
			int da = Math.abs(p / grid - q / grid);
			int db = Math.abs(p % grid - q % grid);
			if (wraps) {
				da = Math.min(da, grid - da);
				db = Math.min(db, grid - db);
			}
			return Math.hypot(da, db) * spacing;
		}
	}
}
