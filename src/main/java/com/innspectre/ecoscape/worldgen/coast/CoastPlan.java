package com.innspectre.ecoscape.worldgen.coast;

/**
 * What the coast does at one block column: nothing (inland or open sea), a beach, or a cliff. Shared by the terrain
 * ({@code ecoscape:coast_cliffs}, which shapes it) and the block pass ({@link RockDetail}, which puts sand on beaches
 * and detail on cliffs), so both always agree.
 *
 * <p>{@code d} is the distance from the coastline in blocks, positive inland, estimated from the continent map:
 * landness over its gradient (the map at the column and {@link #PROBE} blocks east and south).
 *
 * <p>Every coast is one or the other, so grass never meets the sea:
 * <ul>
 *   <li><b>Beach</b> ({@link CoastField#cliffness} below {@link CoastField#CLIFF}): the shore is laid to a fixed
 *   profile, from {@link #SHORE_OUT} blocks out at sea (a gentle sea floor sloping down) up to the back of the beach
 *   ({@link CoastField#beachWidth}, {@link #BEACH_RISE} blocks above sea). Behind it, higher ground is cut back to a
 *   slope ({@link #BACK_SLOPE}, steepening further in), so hills meet the beach rather than the sea.</li>
 *   <li><b>Cliff</b>: the cliff face and top of the stretch's {@link CliffStyle} (one or two, blended). At least
 *   {@link #MIN_CLIFF} blocks high, growing to the style's full height as cliffness rises.</li>
 * </ul>
 * Rivers and estuaries come later, with rivers.
 */
public final class CoastPlan {
	/** Landness at a column. */
	@FunctionalInterface
	public interface Landness {
		double at(int x, int z);
	}

	public enum Kind {
		NONE, BEACH, CLIFF
	}

	/** Density set where the coast forces rock, and where it forces open air or water. */
	public static final float ROCK = 0.4F;
	public static final float OPEN = -0.4F;

	/** Only columns this close to the coast (in landness) are measured. */
	private static final double LANDNESS_MIN = -0.6;
	private static final double LANDNESS_MAX = 1.0;
	private static final int PROBE = 4;

	/** How far out to sea the beach profile is laid. */
	public static final double SHORE_OUT = 40.0;
	/** Over the outermost blocks of that, the profile hands back to the natural sea floor. */
	private static final double SHORE_FADE = 15.0;
	/** Sea floor drop per block out from the waterline. */
	private static final double SHORE_SLOPE = 0.14;
	/** The back of the beach is this many blocks above sea level. */
	private static final double BEACH_RISE = 3.5;
	/** Ground behind the beach is cut back to this slope (blocks up per block in), steepening further in. */
	private static final double BACK_SLOPE = 0.6;
	private static final double BACK_STEEPEN = 50.0;
	/** Low ground just behind the beach is raised to it over this many blocks. */
	private static final double BACK_FILL = 10.0;
	/** Beyond this far behind the beach the terrain is left alone. */
	private static final double BACK_REACH = 90.0;
	/** The profile fills rock only this far below itself (caves further down are kept). */
	private static final double FILL_DEPTH = 8.0;

	/** How far out to sea a cliff column is considered. */
	private static final double CLIFF_SEAWARD = 30.0;
	/** The lowest cliff, blocks above sea: no grass at the water's edge where cliff turns to beach. */
	private static final double MIN_CLIFF = 3.0;
	/** A cliff is at {@link #CLIFF_START} of its height where cliffness reaches {@link CoastField#CLIFF}. */
	private static final double CLIFF_START = 0.35;
	private static final double CLIFF_FULL = 0.85;
	/** Rock is filled behind the face only down to this far below sea level. */
	private static final int CLIFF_FILL_BELOW = 12;

	public static final CoastPlan NONE = new CoastPlan(Kind.NONE, 0.0, 0.0, null, null, 0.0, 0.0, 0.0, 0, 0);

	private final Kind kind;
	private final double d;
	private final double strength;
	private final CoastField.Column first;
	private final CoastField.Column second;
	private final double secondWeight;
	private final double top;
	private final double beachWidth;
	private final int seaLevel;
	private final int maxY;

	private CoastPlan(Kind kind, double d, double strength, CoastField.Column first, CoastField.Column second,
			double secondWeight, double top, double beachWidth, int seaLevel, int maxY) {
		this.kind = kind;
		this.d = d;
		this.strength = strength;
		this.first = first;
		this.second = second;
		this.secondWeight = secondWeight;
		this.top = top;
		this.beachWidth = beachWidth;
		this.seaLevel = seaLevel;
		this.maxY = maxY;
	}

	/** A cliff column with no known distance (the preview command, which shapes its own strip). */
	public static CoastPlan cliffOnly(CoastField.Column column) {
		return new CoastPlan(Kind.CLIFF, 0.0, 1.0, column, null, 0.0, 0.0, 0.0, 0, 0);
	}

	public static CoastPlan compute(CoastField coast, Landness landness, int x, int z, int seaLevel) {
		double t0 = landness.at(x, z);
		if (t0 < LANDNESS_MIN || t0 > LANDNESS_MAX) {
			return NONE;
		}
		double tx = landness.at(x + PROBE, z);
		double tz = landness.at(x, z + PROBE);
		double gradient = Math.hypot(tx - t0, tz - t0) / PROBE;
		if (gradient < 1.0E-6) {
			return NONE;
		}
		double d = t0 / gradient;
		double cliffness = coast.cliffness(x, z);
		return cliffness >= CoastField.CLIFF ? cliff(coast, x, z, seaLevel, d, cliffness)
				: beach(coast, x, z, seaLevel, d);
	}

	private static CoastPlan beach(CoastField coast, int x, int z, int seaLevel, double d) {
		if (d < -SHORE_OUT) {
			return NONE;
		}
		double width = coast.beachWidth(x, z);
		if (d > width + BACK_REACH) {
			return NONE;
		}
		return new CoastPlan(Kind.BEACH, d, 0.0, null, null, 0.0, 0.0, width, seaLevel, 0);
	}

	private static CoastPlan cliff(CoastField coast, int x, int z, int seaLevel, double d, double cliffness) {
		if (d < -CLIFF_SEAWARD) {
			return NONE;
		}
		CoastField.StyleMix mix = coast.styles(x, z);
		if (mix == null) {
			// No styles at all (every one disabled): treat as beach.
			return beach(coast, x, z, seaLevel, d);
		}
		CoastField.Column first = coast.column(mix.first(), x, z, seaLevel);
		CoastField.Column second = mix.secondWeight() > 0.0 ? coast.column(mix.second(), x, z, seaLevel) : null;
		double reach = second == null ? first.reach() : Math.max(first.reach(), second.reach());
		if (d > reach) {
			return NONE;
		}
		double strength = CLIFF_START + (1.0 - CLIFF_START)
				* CoastField.smoothstep((cliffness - CoastField.CLIFF) / (CLIFF_FULL - CoastField.CLIFF));
		double top = first.top(d);
		double height = first.height();
		if (second != null) {
			top += mix.secondWeight() * (second.top(d) - top);
			height = Math.max(height, second.height());
		}
		// Lower cliffs where cliffness is low, but never below MIN_CLIFF at the edge.
		double floor = seaLevel + MIN_CLIFF;
		top = top <= floor ? top : floor + (top - floor) * strength;
		return new CoastPlan(Kind.CLIFF, d, strength, first, second, mix.secondWeight(), top, 0.0, seaLevel,
				seaLevel + (int) Math.ceil(height) + 6);
	}

	public Kind kind() {
		return kind;
	}

	/** Distance from the coastline, blocks, positive inland. */
	public double d() {
		return d;
	}

	/** The (first) cliff column, for cliffs. */
	public CoastField.Column column() {
		return first;
	}

	/** Beach width, for beaches. */
	public double beachWidth() {
		return beachWidth;
	}

	/** The density at block height {@code y}, given the terrain's density {@code base} there. */
	public float apply(int y, float base) {
		return switch (kind) {
			case NONE -> base;
			case BEACH -> applyBeach(y, base);
			case CLIFF -> applyCliff(y, base);
		};
	}

	/** The beach profile's top (solid below it) at this column's distance. */
	public double beachSurface() {
		if (d < 0.0) {
			return seaLevel + SHORE_SLOPE * d;
		}
		if (d <= beachWidth) {
			return seaLevel + BEACH_RISE * d / beachWidth;
		}
		double behind = d - beachWidth;
		double steepen = behind / BACK_STEEPEN;
		return seaLevel + BEACH_RISE + BACK_SLOPE * behind + 40.0 * steepen * steepen * steepen;
	}

	private float applyBeach(int y, float base) {
		double surface = beachSurface();
		if (y >= surface) {
			return Math.min(base, OPEN);
		}
		double fillTop;
		if (d < -SHORE_OUT + SHORE_FADE) {
			double f = CoastField.smoothstep((d + SHORE_OUT) / SHORE_FADE);
			fillTop = surface - (1.0 - f) * 12.0;
		} else if (d <= beachWidth) {
			fillTop = surface;
		} else if (d <= beachWidth + BACK_FILL) {
			fillTop = seaLevel + BEACH_RISE - 6.0 * (d - beachWidth) / BACK_FILL;
		} else {
			return base;
		}
		return y < fillTop && y >= fillTop - FILL_DEPTH ? Math.max(base, ROCK) : base;
	}

	private float applyCliff(int y, float base) {
		double face = first.face(Math.min(y, maxY));
		if (second != null) {
			face += secondWeight * (second.face(Math.min(y, maxY)) - face);
		}
		if (d < face) {
			// In front of the face: open from near the sea floor all the way up.
			return y >= seaLevel - 4 ? Math.min(base, OPEN) : base;
		}
		return y < top && y >= seaLevel - CLIFF_FILL_BELOW ? Math.max(base, ROCK) : base;
	}
}
