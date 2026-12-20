package com.innspectre.ecoscape.worldgen.density;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The per-block rule that keeps 3D noise and caves from undoing the relief surface. */
class ReliefShapeFunctionTest {
	private static final float SURFACE = 100.0F;
	private static final float NONE = Float.NaN;

	private static float shape(float value, float terrain, float entrance, int y, float open) {
		return ReliefShapeFunction.Rule.shape(value, terrain, entrance, y, SURFACE, open);
	}

	@Test
	void noSolidGroundHighAboveTheSurface() {
		assertTrue(shape(0.5F, 0.5F, NONE, 110, 0.0F) < 0.0F, "floating blob removed");
		assertTrue(shape(0.5F, 0.5F, NONE, 102, 0.0F) > 0.0F, "small roughness kept");
		assertTrue(shape(0.5F, 0.5F, 1.0F, 110, 1.0F) < 0.0F, "also in entrance patches");
	}

	@Test
	void cavesStayBelowTheSealedTopLayer() {
		// A cave (negative) under solid terrain: sealed near the surface, open deep down.
		assertTrue(shape(-1.0F, 0.5F, NONE, 97, 0.0F) > 0.0F, "3 below: sealed");
		assertTrue(shape(-1.0F, -0.2F, NONE, 95, 0.0F) > 0.0F, "no hollow under the crust");
		assertEquals(-1.0F, shape(-1.0F, 0.5F, NONE, 80, 0.0F), 0.0F, "20 below: cave");
		// Noodle caves (no terrain given) are kept solid near the surface too.
		assertTrue(shape(-1.0F, NONE, NONE, 97, 0.0F) > 0.0F);
	}

	@Test
	void entrancePatchesOnlyOpenEntranceTunnels() {
		// A cavern or 3D-noise hollow (not an entrance tunnel) stays sealed even in a patch: no sky-lit pits.
		assertTrue(shape(-1.0F, -0.2F, 1.0F, 95, 1.0F) > 0.0F, "cavern sealed in a patch");
		assertTrue(shape(-1.0F, 0.5F, 1.0F, 99, 1.0F) > 0.0F, "no entrance here: sealed");
		// An entrance tunnel cuts through.
		assertTrue(shape(-1.0F, 0.5F, -0.5F, 99, 1.0F) < 0.0F, "entrance tunnel open");
		assertTrue(shape(-1.0F, 0.5F, -0.5F, 95, 1.0F) < 0.0F, "entrance tunnel open lower down");
		// Outside patches the tunnels stay closed.
		assertTrue(shape(-1.0F, 0.5F, -0.5F, 99, 0.0F) > 0.0F, "closed outside patches");
		// Noodles still open in patches.
		assertEquals(-1.0F, shape(-1.0F, NONE, NONE, 99, 1.0F), 0.0F);
	}
}
