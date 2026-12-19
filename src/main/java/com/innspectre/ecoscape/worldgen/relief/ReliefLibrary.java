package com.innspectre.ecoscape.worldgen.relief;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

/**
 * The library of real terrain the relief map is built from: pieces of real elevation data (Copernicus GLO-90, see
 * {@code tools/relief}), grouped by style, at one cell per {@link #CELL_BLOCKS} blocks, heights already stretched to
 * blocks above sea level. Loaded once from {@code /ecoscape/relief/library.bin.gz}.
 *
 * <p>Data: © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH 2014-2018 provided under COPERNICUS by the
 * European Union and ESA; all rights reserved.
 */
public final class ReliefLibrary {
	public static final String RESOURCE = "/ecoscape/relief/library.bin.gz";
	/** The style used along mountain ranges; every other style can be a region's style. */
	public static final String ALPINE = "alpine";
	/** Styles that only line coasts (a band along a region's coast), never fill a region. */
	static final java.util.Set<String> COASTAL_STYLES = java.util.Set.of("cliffs", "dunes");
	/** Inland styles without coasts of their own: their regions always get a coastal style on the shore. */
	static final java.util.Set<String> INLAND_ONLY_STYLES = java.util.Set.of("hills");
	static final int CELL_BLOCKS = 8;
	/** Candidate windows start every this many cells. */
	private static final int WINDOW_STEP = 6;
	private static final int MAGIC = 0x4543524C;

	/** One real place. */
	static final class Source {
		final String style;
		final String name;
		final int w;
		final int h;
		/** Height in blocks above sea; at sea a placeholder floor (−3·√distance to land, down to −60). */
		final float[] e;
		/** Land (1) / sea (0), box-blurred: compared with the guide's outline. */
		final float[] mask;
		/** Candidate windows (top-left cell index) of the piece size, all with data, and their land share. */
		final int[] windows;
		final float[] windowLand;
		/** Mean slope (blocks of height per cell) over each window's land: how hilly it is. */
		final float[] windowSlope;

		Source(String style, String name, int w, int h, byte[] cells, int pieceSize, int maskBlur) {
			this.style = style;
			this.name = name;
			this.w = w;
			this.h = h;
			boolean[] land = new boolean[w * h];
			boolean[] noData = new boolean[w * h];
			float[] e = new float[w * h];
			for (int i = 0; i < cells.length; i++) {
				int v = cells[i] & 0xFF;
				noData[i] = v == 255;
				land[i] = v > 0 && v < 255;
				e[i] = land[i] ? v : 0.0F;
			}
			float[] toLand = Grids.distance(land, w, h, false);
			for (int i = 0; i < e.length; i++) {
				if (!land[i]) {
					e[i] = seaFloor(toLand[i]);
				}
			}
			this.e = e;
			float[] landF = new float[w * h];
			for (int i = 0; i < landF.length; i++) {
				landF[i] = land[i] ? 1.0F : 0.0F;
			}
			this.mask = Grids.blur(landF, w, h, maskBlur, 2, false);
			// Windows: integral images of land and of missing data.
			double[] landSum = integral(landF, w, h);
			float[] noDataF = new float[w * h];
			for (int i = 0; i < noData.length; i++) {
				noDataF[i] = noData[i] ? 1.0F : 0.0F;
			}
			double[] missing = integral(noDataF, w, h);
			float[] slope = new float[w * h];
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					int i = y * w + x;
					if (land[i]) {
						float gx = e[y * w + Math.min(x + 1, w - 1)] - e[y * w + Math.max(x - 1, 0)];
						float gy = e[Math.min(y + 1, h - 1) * w + x] - e[Math.max(y - 1, 0) * w + x];
						slope[i] = (float) Math.sqrt(gx * gx + gy * gy) * 0.5F;
					}
				}
			}
			double[] slopeSum = integral(slope, w, h);
			List<Integer> starts = new ArrayList<>();
			List<Float> shares = new ArrayList<>();
			List<Float> slopes = new ArrayList<>();
			double area = (double) pieceSize * pieceSize;
			for (int y = 0; y + pieceSize <= h; y += WINDOW_STEP) {
				for (int x = 0; x + pieceSize <= w; x += WINDOW_STEP) {
					if (window(missing, w, x, y, pieceSize) > 0.0) {
						continue;
					}
					starts.add(y * w + x);
					double landCells = window(landSum, w, x, y, pieceSize);
					shares.add((float) (landCells / area));
					slopes.add(landCells > 0.0 ? (float) (window(slopeSum, w, x, y, pieceSize) / landCells) : 0.0F);
				}
			}
			this.windows = starts.stream().mapToInt(Integer::intValue).toArray();
			this.windowLand = new float[shares.size()];
			this.windowSlope = new float[shares.size()];
			for (int i = 0; i < windowLand.length; i++) {
				windowLand[i] = shares.get(i);
				windowSlope[i] = slopes.get(i);
			}
		}

		private static double[] integral(float[] a, int w, int h) {
			double[] s = new double[(w + 1) * (h + 1)];
			for (int y = 0; y < h; y++) {
				double row = 0.0;
				for (int x = 0; x < w; x++) {
					row += a[y * w + x];
					s[(y + 1) * (w + 1) + x + 1] = s[y * (w + 1) + x + 1] + row;
				}
			}
			return s;
		}

		private static double window(double[] s, int w, int x, int y, int size) {
			int stride = w + 1;
			return s[(y + size) * stride + x + size] - s[y * stride + x + size] - s[(y + size) * stride + x]
					+ s[y * stride + x];
		}
	}

	/** The placeholder sea floor for a distance (cells) from land. */
	static float seaFloor(float cellsFromLand) {
		return (float) -Math.min(3.0 * Math.sqrt(cellsFromLand), 60.0);
	}

	private final Map<String, List<Source>> byStyle;
	private final int pieceSize;

	private ReliefLibrary(Map<String, List<Source>> byStyle, int pieceSize) {
		this.byStyle = byStyle;
		this.pieceSize = pieceSize;
	}

	private static volatile ReliefLibrary loaded;

	/** The library prepared for pieces of {@code pieceSize} cells (loaded on first use, then kept). */
	static ReliefLibrary get(int pieceSize, int maskBlur) {
		ReliefLibrary current = loaded;
		if (current == null || current.pieceSize != pieceSize) {
			synchronized (ReliefLibrary.class) {
				current = loaded;
				if (current == null || current.pieceSize != pieceSize) {
					current = load(pieceSize, maskBlur);
					loaded = current;
				}
			}
		}
		return current;
	}

	/** Whether the library resource is present (it is in a normal build). */
	public static boolean available() {
		return ReliefLibrary.class.getResource(RESOURCE) != null;
	}

	private static ReliefLibrary load(int pieceSize, int maskBlur) {
		try (InputStream raw = ReliefLibrary.class.getResourceAsStream(RESOURCE)) {
			if (raw == null) {
				throw new IllegalStateException("Missing " + RESOURCE);
			}
			DataInputStream in = new DataInputStream(new GZIPInputStream(raw, 1 << 16));
			if (in.readInt() != MAGIC || in.readInt() != 1) {
				throw new IllegalStateException(RESOURCE + " has an unknown format");
			}
			in.readFloat();
			if (in.readInt() != CELL_BLOCKS) {
				throw new IllegalStateException(RESOURCE + " has a different cell size");
			}
			int count = in.readInt();
			record Raw(String style, String name, int w, int h, byte[] cells) {
			}
			List<Raw> raws = new ArrayList<>();
			for (int i = 0; i < count; i++) {
				String style = in.readUTF();
				String name = in.readUTF();
				int w = in.readInt();
				int h = in.readInt();
				byte[] cells = new byte[w * h];
				in.readFully(cells);
				raws.add(new Raw(style, name, w, h, cells));
			}
			Source[] sources = new Source[raws.size()];
			java.util.stream.IntStream.range(0, sources.length).parallel().forEach(i -> {
				Raw r = raws.get(i);
				sources[i] = new Source(r.style(), r.name(), r.w(), r.h(), r.cells(), pieceSize, maskBlur);
			});
			Map<String, List<Source>> byStyle = new LinkedHashMap<>();
			for (Source source : sources) {
				byStyle.computeIfAbsent(source.style, k -> new ArrayList<>()).add(source);
			}
			byStyle.replaceAll((k, v) -> Collections.unmodifiableList(v));
			return new ReliefLibrary(Collections.unmodifiableMap(byStyle), pieceSize);
		} catch (IOException e) {
			throw new UncheckedIOException("Could not read " + RESOURCE, e);
		}
	}

	List<Source> style(String style) {
		return byStyle.getOrDefault(style, List.of());
	}

	/** Every style that can be a region's style (all but {@link #ALPINE}), in file order. */
	List<String> regionStyles() {
		List<String> styles = new ArrayList<>();
		for (String style : byStyle.keySet()) {
			if (!style.equals(ALPINE)) {
				styles.add(style);
			}
		}
		return styles;
	}
}
