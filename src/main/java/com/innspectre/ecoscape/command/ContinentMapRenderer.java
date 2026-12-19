package com.innspectre.ecoscape.command;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;

/**
 * Renders a level's continentalness to a PNG, coloured by vanilla's continentalness bands, with mountainous land
 * (erosion below {@link #MOUNTAIN_EROSION}) shaded towards grey and white. Thread-safe as long as
 * the level's density samplers are (they are: chunk generation samples them from many threads).
 */
final class ContinentMapRenderer {
	/** The area to draw: {@code size} blocks square from {@code (minX, minZ)}, one pixel per {@code blocksPerPixel}. */
	record Region(int minX, int minZ, int sizeX, int sizeZ, int blocksPerPixel) {
		Region {
			if (sizeX <= 0 || sizeZ <= 0 || blocksPerPixel <= 0) {
				throw new IllegalArgumentException("Empty map region");
			}
		}

		int width() {
			return Math.ceilDiv(sizeX, blocksPerPixel);
		}

		int height() {
			return Math.ceilDiv(sizeZ, blocksPerPixel);
		}
	}

	/** What was drawn: the share of land (continentalness at or above the coastline). */
	record Result(Path file, int width, int height, double landShare) {
	}

	/** Continentalness of the coastline (sea level), see {@code ContinentalnessProfile}. */
	private static final float COASTLINE = -0.11F;

	/** Land with erosion below this is drawn as mountains, fully at {@link #FULL_MOUNTAIN_EROSION}. */
	private static final float MOUNTAIN_EROSION = -0.375F;
	private static final float FULL_MOUNTAIN_EROSION = -0.8F;
	private static final int MOUNTAIN_COLOUR = 0xE8E8E8;

	private static final int MARKER_RADIUS = 3;
	private static final int ORIGIN_COLOUR = 0xFFE040;
	private static final int PLAYER_COLOUR = 0xFF3030;

	static Result render(RandomState randomState, DensityFunction continents, DensityFunction erosion, Region region,
			int playerX, int playerZ, Path file) throws IOException {
		int width = region.width();
		int height = region.height();
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		long land = 0;
		for (int py = 0; py < height; py++) {
			int z = region.minZ() + py * region.blocksPerPixel();
			for (int px = 0; px < width; px++) {
				int x = region.minX() + px * region.blocksPerPixel();
				float c = randomState.sampleBlockValueUncached(continents, x, 0, z);
				int colour = colour(c);
				if (c >= COASTLINE) {
					land++;
					float e = randomState.sampleBlockValueUncached(erosion, x, 0, z);
					if (e < MOUNTAIN_EROSION) {
						colour = shade(0x8C8C8C, MOUNTAIN_COLOUR,
								(MOUNTAIN_EROSION - e) / (MOUNTAIN_EROSION - FULL_MOUNTAIN_EROSION));
					}
				}
				image.setRGB(px, py, colour);
			}
		}
		marker(image, region, 0, 0, ORIGIN_COLOUR);
		marker(image, region, playerX, playerZ, PLAYER_COLOUR);

		Files.createDirectories(file.getParent());
		ImageIO.write(image, "png", file.toFile());
		return new Result(file, width, height, (double) land / ((long) width * height));
	}

	/** Colours by vanilla band: mushroom, deep ocean, ocean, coast, near/mid/far inland. */
	static int colour(float c) {
		if (c < -1.05F) {
			return 0x8A4FA8;
		}
		if (c < -0.455F) {
			return shade(0x0B1F4D, 0x16357A, (c + 1.05F) / 0.595F);
		}
		if (c < -0.19F) {
			return shade(0x1D4E9E, 0x3F7FCC, (c + 0.455F) / 0.265F);
		}
		if (c < COASTLINE) {
			return 0x7FC4E0;
		}
		if (c < 0.03F) {
			return 0xD9CB8C;
		}
		if (c < 0.3F) {
			return shade(0x6FAE4C, 0x3E8235, (c - 0.03F) / 0.27F);
		}
		return shade(0x3E6B2E, 0x7A5E3A, Math.min(1.0F, (c - 0.3F) / 0.7F));
	}

	private static int shade(int from, int to, float t) {
		float f = Math.clamp(t, 0.0F, 1.0F);
		int r = Math.round(((from >> 16) & 0xFF) + f * (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)));
		int g = Math.round(((from >> 8) & 0xFF) + f * (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)));
		int b = Math.round((from & 0xFF) + f * ((to & 0xFF) - (from & 0xFF)));
		return (r << 16) | (g << 8) | b;
	}

	private static void marker(BufferedImage image, Region region, int x, int z, int colour) {
		int cx = Math.floorDiv(x - region.minX(), region.blocksPerPixel());
		int cy = Math.floorDiv(z - region.minZ(), region.blocksPerPixel());
		for (int d = -MARKER_RADIUS; d <= MARKER_RADIUS; d++) {
			set(image, cx + d, cy, colour);
			set(image, cx, cy + d, colour);
		}
	}

	private static void set(BufferedImage image, int x, int y, int colour) {
		if (x >= 0 && y >= 0 && x < image.getWidth() && y < image.getHeight()) {
			image.setRGB(x, y, colour);
		}
	}

	private ContinentMapRenderer() {
	}
}
