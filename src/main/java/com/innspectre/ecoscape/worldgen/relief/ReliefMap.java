package com.innspectre.ecoscape.worldgen.relief;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.worldgen.continent.ContinentField;
import com.innspectre.ecoscape.worldgen.period.WorldPeriod;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * A finite world's relief (see {@link ReliefBuilder}): terrain height at every block column, its rivers and lakes,
 * biome erosion from local relief, and what the coast needs ({@link com.innspectre.ecoscape.worldgen.coast.ReliefCoast}
 * turns it into cliffs, beaches and continentalness): distance to the coast, how high the land near it is, headlands
 * and bays, river mouths. Periodic: every lookup wraps with the world.
 *
 * <p>Built once per world layout and kept in memory; also cached on disk under {@code <game dir>/ecoscape/relief/}
 * (see {@link #setCacheDirectory}) since a build takes a while.
 */
public final class ReliefMap {
	/** Bump when the builder's output changes, so old disk caches are ignored. */
	private static final int BUILD_VERSION = 7;
	private static final int CACHE_MAGIC = 0x45524D50;
	/** Erosion window radius in cells (±40 blocks). */
	private static final int RELIEF_RADIUS = 5;
	/** Coast height: the highest land within this many cells (±24 blocks), then blurred along the coast. */
	private static final int COAST_TOP_RADIUS = 3;
	/** Land share window radius in cells (±48 blocks): headlands have little land around them, bays a lot. */
	private static final int LAND_SHARE_RADIUS = 6;
	/** Sea share window radius in cells (±112 blocks): how open to the sea a shore is. */
	private static final int EXPOSURE_RADIUS = 14;
	/** River influence fades out this many cells from a river. */
	private static final float RIVER_NEAR_CELLS = 4.0F;

	private final int nx;
	private final int nz;
	private final double cellX;
	private final double cellZ;
	private final int periodX;
	private final int periodZ;
	/** Height in blocks above sea level (negative: sea floor). */
	private final float[] height;
	/** Signed distance to the coast in cells: positive on land, negative at sea. */
	private final float[] coast;
	/** Signed coast distance (cells), lightly blurred so the coastline it traces is smooth. */
	private final float[] coastSmooth;
	/** Vanilla-style erosion (-1 rugged … 1 flat), from the relief of the land only (a sea cliff isn't rugged land). */
	private final float[] erosion;
	/** How high the land near each cell is (blocks): the height a sea cliff there would have. */
	private final float[] coastTop;
	/** Share of land around each cell, 0 … 1. */
	private final float[] landShare;
	/** Share of sea within {@link #EXPOSURE_RADIUS} cells, 0 … 1. */
	private final float[] seaShare;
	/** 1 on river cells and in river mouths, 0 from {@link #RIVER_NEAR_CELLS} away. */
	private final float[] riverNear;

	/** Rivers and lakes (built from the heights). */
	private final RiverNetwork rivers;

	private ReliefMap(WorldPeriod period, int nx, int nz, float[] height, long seed) {
		this.nx = nx;
		this.nz = nz;
		this.periodX = period.x();
		this.periodZ = period.z();
		this.cellX = (double) periodX / nx;
		this.cellZ = (double) periodZ / nz;
		// River mouths first: the coast traces them (see EstuaryMouths). The caller's array stays as built (the cache
		// stores it), so a cached map is carved the same way.
		// Hills on flat land first (see Hills), from the local relief before them; biome erosion keeps that relief.
		boolean[] rawLand = new boolean[height.length];
		for (int k = 0; k < height.length; k++) {
			rawLand[k] = height[k] > 0.5F;
		}
		float[] rawRange = Grids.localRange(height, nx, nz, RELIEF_RADIUS, rawLand);
		float[] rawHeight = height;
		height = Hills.apply(height, rawRange, nx, nz, period, seed);
		EstuaryMouths.Result mouths = EstuaryMouths.carve(height, nx, nz);
		height = mouths.height();
		this.height = height;
		boolean[] land = new boolean[height.length];
		boolean[] sea = new boolean[height.length];
		for (int k = 0; k < height.length; k++) {
			land[k] = height[k] > 0.5F;
			sea[k] = !land[k];
		}
		float[] toSea = Grids.distance(sea, nx, nz, true);
		float[] toLand = Grids.distance(land, nx, nz, true);
		this.coast = new float[height.length];
		for (int k = 0; k < height.length; k++) {
			coast[k] = land[k] ? toSea[k] - 0.5F : 0.5F - toLand[k];
		}
		this.coastSmooth = Grids.boxBlur(coast, nx, nz, 1, true);
		this.erosion = new float[height.length];
		for (int k = 0; k < height.length; k++) {
			erosion[k] = (float) Hills.erosion(rawRange[k], rawHeight[k]);
		}
		float[] above = new float[height.length];
		float[] landFloat = new float[height.length];
		for (int k = 0; k < height.length; k++) {
			above[k] = Math.max(0.0F, height[k]);
			landFloat[k] = land[k] ? 1.0F : 0.0F;
		}
		this.coastTop = Grids.blur(Grids.maxFilter(above, nx, nz, COAST_TOP_RADIUS), nx, nz, 2, 2, true);
		this.landShare = Grids.boxBlur(landFloat, nx, nz, LAND_SHARE_RADIUS, true);
		float[] wideLand = Grids.boxBlur(landFloat, nx, nz, EXPOSURE_RADIUS, true);
		this.seaShare = new float[height.length];
		for (int k = 0; k < height.length; k++) {
			seaShare[k] = 1.0F - wideLand[k];
		}
		this.rivers = new RiverNetwork(this, height, mouths.pin(), nx, nz, period, seed);
		boolean[] riverOrMouth = rivers.riverCells.clone();
		for (int k = 0; k < height.length; k++) {
			riverOrMouth[k] |= mouths.mouth()[k];
		}
		float[] toRiver = Grids.distance(riverOrMouth, nx, nz, true);
		this.riverNear = new float[height.length];
		for (int k = 0; k < height.length; k++) {
			riverNear[k] = Math.clamp(1.0F - toRiver[k] / RIVER_NEAR_CELLS, 0.0F, 1.0F);
		}
	}

	/** The rivers and lakes of this map. */
	public RiverNetwork rivers() {
		return rivers;
	}

	// ------------------------------------------------------------------ sampling

	/** Terrain height at block column {@code (x, z)} in blocks above sea level (bicubic, smooth). */
	public double height(int x, int z) {
		double u = Math.floorMod(x, periodX) / cellX - 0.5;
		double v = Math.floorMod(z, periodZ) / cellZ - 0.5;
		int i = (int) Math.floor(u);
		int j = (int) Math.floor(v);
		double fu = u - i;
		double fv = v - j;
		double[] rows = new double[4];
		for (int b = -1; b <= 2; b++) {
			int row = Grids.wrap(j + b, nz) * nx;
			rows[b + 1] = cubic(height[row + Grids.wrap(i - 1, nx)], height[row + Grids.wrap(i, nx)],
					height[row + Grids.wrap(i + 1, nx)], height[row + Grids.wrap(i + 2, nx)], fu);
		}
		return cubic(rows[0], rows[1], rows[2], rows[3], fv);
	}

	/** Biome erosion at {@code (x, z)}. */
	public double erosion(int x, int z) {
		return bilinear(erosion, x, z);
	}

	/** Signed distance to the coastline in blocks (positive on land), smooth. */
	public double coastDistance(int x, int z) {
		return bilinear(coastSmooth, x, z) * Math.min(cellX, cellZ);
	}

	/** How high the land near {@code (x, z)} rises, blocks above sea level (the height for a sea cliff here). */
	public double coastTop(int x, int z) {
		return bilinear(coastTop, x, z);
	}

	/** Share of land around {@code (x, z)} (±48 blocks): low on headlands, high in bays. */
	public double landShare(int x, int z) {
		return bilinear(landShare, x, z);
	}

	/** Share of sea within ±112 blocks of {@code (x, z)}: about 0.5 on an open straight coast, low in inlets. */
	public double seaShare(int x, int z) {
		return bilinear(seaShare, x, z);
	}

	/** 1 on a river, falling to 0 a few cells away (river mouths get beaches, not cliffs). */
	public double riverNear(int x, int z) {
		return bilinear(riverNear, x, z);
	}

	private double bilinear(float[] grid, int x, int z) {
		double u = Math.floorMod(x, periodX) / cellX - 0.5;
		double v = Math.floorMod(z, periodZ) / cellZ - 0.5;
		return ReliefBuilder.bilinear(grid, nx, nz, u, v);
	}

	/** Catmull-Rom through four samples, at {@code t} between the middle two. */
	private static double cubic(double a, double b, double c, double d, double t) {
		return b + 0.5 * t * (c - a + t * (2.0 * a - 5.0 * b + 4.0 * c - d + t * (3.0 * (b - c) + d - a)));
	}

	int cellsX() {
		return nx;
	}

	int cellsZ() {
		return nz;
	}

	float[] grid() {
		return height;
	}

	// ------------------------------------------------------------------ building and caching

	private static final Map<String, ReliefMap> MEMORY = new HashMap<>();
	private static volatile Path cacheDirectory;

	/** Where built maps are cached on disk ({@code null}: memory only). Set by the mod at start-up. */
	public static void setCacheDirectory(Path directory) {
		cacheDirectory = directory;
	}

	/** Whether {@code field}'s world gets a relief map: finite, large enough, and the library is there. */
	public static boolean supports(ContinentField field) {
		WorldPeriod period = field.period();
		return !Boolean.getBoolean("ecoscape.noRelief") && field.finiteContinentCount() > 0
				&& period.loopsX() && period.loopsZ()
				&& period.x() / ReliefLibrary.CELL_BLOCKS >= ReliefBuilder.MIN_CELLS
				&& period.z() / ReliefLibrary.CELL_BLOCKS >= ReliefBuilder.MIN_CELLS
				&& ReliefLibrary.available();
	}

	/**
	 * The relief map for {@code field}'s world, built (or read from the disk cache) on first use, or {@code null}
	 * if the world doesn't get one ({@link #supports}) or building failed (logged; the world then uses the noise
	 * terrain).
	 */
	public static ReliefMap forField(ContinentField field) {
		if (!supports(field)) {
			return null;
		}
		String key = key(field);
		synchronized (MEMORY) {
			ReliefMap map = MEMORY.get(key);
			if (map != null) {
				return map;
			}
			try {
				map = readCache(key, field.period(), field.seed());
				if (map == null) {
					long start = System.nanoTime();
					Ecoscape.LOGGER.info("Building the relief map for {} (this takes a while, once per world)...",
							field.period());
					ReliefBuilder.Result result = ReliefBuilder.build(field);
					map = new ReliefMap(field.period(), result.nx(), result.nz(), result.e(), field.seed());
					Ecoscape.LOGGER.info("Relief map built in {} s ({} lakes, {} blocks of river).",
							(System.nanoTime() - start) / 1_000_000_000L, map.rivers.lakeCount(),
							map.rivers.sampleCount());
					writeCache(key, result.nx(), result.nz(), result.e());
				}
			} catch (RuntimeException e) {
				Ecoscape.LOGGER.error("Could not build the relief map; using the noise terrain.", e);
				return null;
			}
			MEMORY.clear();   // one world at a time: don't keep old maps (16 MB each at 16384²)
			MEMORY.put(key, map);
			return map;
		}
	}

	/** Builds a map without any caching (tests). */
	static ReliefMap buildUncached(ContinentField field) {
		ReliefBuilder.Result result = ReliefBuilder.build(field);
		return new ReliefMap(field.period(), result.nx(), result.nz(), result.e(), field.seed());
	}

	private static String key(ContinentField field) {
		String text = BUILD_VERSION + "|" + field.seed() + "|" + field.settings() + "|" + field.period();
		return Long.toHexString(field.seed()) + "-" + Integer.toHexString(text.hashCode());
	}

	private static ReliefMap readCache(String key, WorldPeriod period, long seed) {
		Path dir = cacheDirectory;
		if (dir == null) {
			return null;
		}
		Path file = dir.resolve(key + ".bin.gz");
		if (!Files.isRegularFile(file)) {
			return null;
		}
		try (InputStream raw = Files.newInputStream(file);
				DataInputStream in = new DataInputStream(new GZIPInputStream(raw, 1 << 16))) {
			if (in.readInt() != CACHE_MAGIC || in.readInt() != BUILD_VERSION) {
				return null;
			}
			int nx = in.readInt();
			int nz = in.readInt();
			if (nx * ReliefLibrary.CELL_BLOCKS != period.x() || nz * ReliefLibrary.CELL_BLOCKS != period.z()) {
				return null;
			}
			float[] e = new float[nx * nz];
			byte[] bytes = new byte[e.length * 4];
			in.readFully(bytes);
			java.nio.ByteBuffer.wrap(bytes).asFloatBuffer().get(e);
			Ecoscape.LOGGER.info("Relief map read from {}.", file);
			return new ReliefMap(period, nx, nz, e, seed);
		} catch (IOException | RuntimeException e) {
			Ecoscape.LOGGER.warn("Ignoring unreadable relief cache {}: {}", file, e.toString());
			return null;
		}
	}

	/** Writes the built heights ({@code e}, from before the mouths are carved). */
	private static void writeCache(String key, int nx, int nz, float[] e) {
		Path dir = cacheDirectory;
		if (dir == null) {
			return;
		}
		try {
			Files.createDirectories(dir);
			Path file = dir.resolve(key + ".bin.gz");
			Path tmp = dir.resolve(key + ".tmp");
			try (OutputStream raw = Files.newOutputStream(tmp);
					DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw, 1 << 16))) {
				out.writeInt(CACHE_MAGIC);
				out.writeInt(BUILD_VERSION);
				out.writeInt(nx);
				out.writeInt(nz);
				byte[] bytes = new byte[e.length * 4];
				java.nio.ByteBuffer.wrap(bytes).asFloatBuffer().put(e);
				out.write(bytes);
			}
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException failure) {
			Ecoscape.LOGGER.warn("Could not cache the relief map: {}", failure.toString());
		}
	}
}
