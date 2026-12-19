package com.innspectre.ecoscape.worldgen.density;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The per-block rule that keeps 3D noise and caves from undoing the relief surface. */
class ReliefShapeFunctionTest {
	private static final float SURFACE = 100.0F;

	@Test
	void noSolidGroundHighAboveTheSurface() {
		assertTrue(ReliefShapeFunction.Rule.shape(0.5F, 0.5F, 110, SURFACE, 0.0F) < 0.0F, "floating blob removed");
		assertTrue(ReliefShapeFunction.Rule.shape(0.5F, 0.5F, 102, SURFACE, 0.0F) > 0.0F, "small roughness kept");
		assertTrue(ReliefShapeFunction.Rule.shape(0.5F, 0.5F, 110, SURFACE, 1.0F) < 0.0F, "also in entrance patches");
	}

	@Test
	void cavesStayBelowTheSealedTopLayer() {
		// A cave (negative) under solid terrain: sealed near the surface, open deep down.
		assertTrue(ReliefShapeFunction.Rule.shape(-1.0F, 0.5F, 97, SURFACE, 0.0F) > 0.0F, "3 below: sealed");
		assertTrue(ReliefShapeFunction.Rule.shape(-1.0F, -0.2F, 95, SURFACE, 0.0F) > 0.0F, "no hollow under the crust");
		assertEquals(-1.0F, ReliefShapeFunction.Rule.shape(-1.0F, 0.5F, 80, SURFACE, 0.0F), 0.0F, "20 below: cave");
		// Noodle caves (no terrain given) are kept solid near the surface too.
		assertTrue(ReliefShapeFunction.Rule.shape(-1.0F, Float.NaN, 97, SURFACE, 0.0F) > 0.0F);
	}

	@Test
	void entrancePatchesKeepVanillaCaves() {
		assertEquals(-1.0F, ReliefShapeFunction.Rule.shape(-1.0F, 0.5F, 99, SURFACE, 1.0F), 0.0F);
		assertEquals(-1.0F, ReliefShapeFunction.Rule.shape(-1.0F, Float.NaN, 99, SURFACE, 1.0F), 0.0F);
	}
}
