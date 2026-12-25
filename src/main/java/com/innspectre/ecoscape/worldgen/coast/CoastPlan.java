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
	/**
	 * Relief shores: under water the profile is at most this far above the relief map's own floor, so it smooths
	 * a gentle shore but never fills a deep channel (a narrow bay or river mouth is never far from a shore, so the
	 * shelf alone would fill it to just under sea level).
	 */
	private static final double SHELF_OVER_RELIEF = 1.5;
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

	/** Relief shores: how far behind the beach the land is filled (blocks below the back-shore surface). */
	private static final double BACK_FILL_DEPTH = 12.0;
	/** Cliff-foot beach: it rises this many blocks from the waterline to the cliff's foot. */
	private static final double FOOT_RISE = 2.5;
	/** Rock platform (wave-cut shore): it rises only this many blocks from the waterline to the land edge. */
	private static final double ROCK_RISE = 1.0;
	/** Relief beaches are at least this wide (the profile divides by the width). */
	private static final double MIN_FORESHORE = 2.0;
	/** Rocks continue this far out under the water in front of a rock platform. */
	private static final double ROCKY_OUT = 8.0;
	/** Bank: width (blocks) = {@link #BANK_BASE_WIDTH} + {@link #BANK_WIDTH_PER_HEIGHT} × height. */
	private static final double BANK_BASE_WIDTH = 1.5;
	private static final double BANK_WIDTH_PER_HEIGHT = 0.35;
	/** Raised bank tops (near cliffs) come back down to the land over this × the raise + 4 blocks. */
	private static final double BANK_TAPER_PER_RAISE = 3.0;

	/**
	 * What a relief map knows about a shore column ({@link ReliefCoast}). Every coast has a land edge (dunes, a bank
	 * or a cliff) and, in front of it, a foreshore: a beach, a rock platform ({@code rockShare} 1), or none (open
	 * water at a cliff's foot: width 0). Behind a low coast's foreshore the land is met by dunes, a steep bank, or a
	 * blend of the two ({@code bankWeight} 0 … 1).
	 *
	 * @param beachWidth  the foreshore: blocks from the waterline to the land edge (cliffs: to the face's foot)
	 * @param natural     the land's own surface here (absolute y, fractional)
	 * @param duneWidth   blocks from the back of the beach to where the dunes meet the land
	 * @param duneHeight  dune crest height above the beach-to-land line, blocks
	 * @param hummock     0 … 1: local dune height (crests and blowouts)
	 * @param bankWeight  0 dunes … 1 bank
	 * @param bankTop     the bank's top (absolute y): the land's height, or higher next to a cliff
	 * @param rockShare   0 sand beach … 1 rock platform
	 */
	public record Shore(double beachWidth, double natural, double duneWidth, double duneHeight, double hummock,
			double bankWeight, double bankTop, double rockShare) {
	}

	public static final CoastPlan NONE = new CoastPlan(Kind.NONE, 0.0, 0.0, null, null, 0.0, 0.0, 0.0, 0, 0, null);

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
	/** Relief shores only ({@code null} for the noise worlds' plans). */
	private final Shore shore;

	private CoastPlan(Kind kind, double d, double strength, CoastField.Column first, CoastField.Column second,
			double secondWeight, double top, double beachWidth, int seaLevel, int maxY, Shore shore) {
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
		this.shore = shore;
	}

	/** A cliff column with no known distance (the preview command, which shapes its own strip). */
	public static CoastPlan cliffOnly(CoastField.Column column) {
		return new CoastPlan(Kind.CLIFF, 0.0, 1.0, column, null, 0.0, 0.0, 0.0, 0, 0, null);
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
		return cliffness >= CoastField.CLIFF ? cliff(coast, x, z, seaLevel, d, cliffness, Double.NaN, null)
				: beach(coast, x, z, seaLevel, d);
	}

	/**
	 * The plan for a column whose distance from the coastline ({@code d}), cliffness and cliff height (blocks above
	 * sea level, before variation) are already known: relief maps ({@link ReliefCoast}).
	 */
	public static CoastPlan planned(CoastField coast, int x, int z, int seaLevel, double d, double cliffness,
			double cliffHeight, Shore shore) {
		return cliffness >= CoastField.CLIFF ? cliff(coast, x, z, seaLevel, d, cliffness, cliffHeight, shore)
				: reliefBeach(seaLevel, d, shore);
	}

	/** The top of the lowest cliff (where cliffness reaches {@link CoastField#CLIFF}) of the given height. */
	public static double thresholdCliffTop(int seaLevel, double cliffHeight) {
		return seaLevel + MIN_CLIFF + Math.max(0.0, cliffHeight - MIN_CLIFF) * CLIFF_START;
	}

	private static CoastPlan beach(CoastField coast, int x, int z, int seaLevel, double d) {
		double width = coast.beachWidth(x, z);
		if (d < -SHORE_OUT || d > width + BACK_REACH) {
			return NONE;
		}
		return new CoastPlan(Kind.BEACH, d, 0.0, null, null, 0.0, 0.0, width, seaLevel, 0, null);
	}

	private static CoastPlan reliefBeach(int seaLevel, double d, Shore shore) {
		CoastPlan plan = new CoastPlan(Kind.BEACH, d, 0.0, null, null, 0.0, 0.0,
				Math.max(MIN_FORESHORE, shore.beachWidth()), seaLevel, 0,
				shore);
		return d < -SHORE_OUT || d > plan.backReach() ? NONE : plan;
	}

	/** {@code fixedHeight}: the cliff's height, or NaN for the style's own. */
	private static CoastPlan cliff(CoastField coast, int x, int z, int seaLevel, double d, double cliffness,
			double fixedHeight, Shore shore) {
		if (d < -CLIFF_SEAWARD) {
			return NONE;
		}
		CoastField.StyleMix mix = coast.styles(x, z);
		if (mix == null) {
			// No styles at all (every one disabled): treat as beach.
			return shore != null ? reliefBeach(seaLevel, d, shore) : beach(coast, x, z, seaLevel, d);
		}
		// A foreshore (beach or rocks) in front of the face sets the cliff back: the face and top are measured from
		// its back.
		double foot = shore == null ? 0.0 : shore.beachWidth();
		double dFace = d - foot;
		CoastField.Column first = coast.column(mix.first(), x, z, seaLevel, fixedHeight);
		CoastField.Column second = mix.secondWeight() > 0.0
				? coast.column(mix.second(), x, z, seaLevel, fixedHeight) : null;
		double reach = second == null ? first.reach() : Math.max(first.reach(), second.reach());
		if (dFace > reach) {
			return NONE;
		}
		double strength = CLIFF_START + (1.0 - CLIFF_START)
				* CoastField.smoothstep((cliffness - CoastField.CLIFF) / (CLIFF_FULL - CoastField.CLIFF));
		double top = first.top(dFace);
		double height = first.height();
		if (second != null) {
			top += mix.secondWeight() * (second.top(dFace) - top);
			height = Math.max(height, second.height());
		}
		// Lower cliffs where cliffness is low, but never below MIN_CLIFF at the edge.
		double floor = seaLevel + MIN_CLIFF;
		top = top <= floor ? top : floor + (top - floor) * strength;
		return new CoastPlan(Kind.CLIFF, d, strength, first, second, mix.secondWeight(), top, foot, seaLevel,
				seaLevel + (int) Math.ceil(height) + 6, shore);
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

	/** Beach width: for beaches, and for cliffs the beach at their foot (0: none). */
	public double beachWidth() {
		return beachWidth;
	}

	/** Relief shores: the shore's shape (beach, dunes, bank), or null for noise coasts and open sea. */
	public Shore shore() {
		return shore;
	}

	/** Relief shores: the back-shore's blend (0 dunes … 1 bank), or 1 where there is none. */
	public double bankWeight() {
		return shore == null ? 1.0 : shore.bankWeight();
	}

	/** Relief beaches: whether this column is in the dunes (behind the beach, dune share above half). */
	public boolean inDunes() {
		return kind == Kind.BEACH && shore != null && shore.bankWeight() < 0.5 && d > beachWidth
				&& d <= beachWidth + shore.duneWidth();
	}

	/** Relief beaches: whether this column is on the bank behind the beach (bank share at least half). */
	public boolean onBank() {
		return kind == Kind.BEACH && shore != null && shore.bankWeight() >= 0.5 && d > beachWidth
				&& d <= beachWidth + bankWidth();
	}

	/**
	 * How far inland the block pass lays sand, blocks from the waterline: the beach plus {@code behindBeach} (noise
	 * worlds), the beach and its dunes, the beach only where a bank backs it, or a cliff's foot beach.
	 */
	public double sandReach(double behindBeach) {
		if (shore != null && shore.rockShare() >= 0.5) {
			return Double.NEGATIVE_INFINITY;
		}
		if (kind == Kind.CLIFF) {
			return beachWidth > 0.0 ? beachWidth + 1.0 : Double.NEGATIVE_INFINITY;
		}
		if (shore == null) {
			return beachWidth + behindBeach;
		}
		return beachWidth + (shore.bankWeight() < 0.5 ? shore.duneWidth() : 1.0);
	}

	/** The highest sand (absolute y): {@code defaultRise} above sea level, or the dune tops. */
	public int sandTop(int defaultRise) {
		if (kind == Kind.BEACH && shore != null && shore.bankWeight() < 0.5) {
			double back = Math.max(seaLevel + rise(), shore.natural());
			return (int) Math.ceil(back + shore.duneHeight()) + 1;
		}
		return seaLevel + defaultRise;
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
			return seaLevel + rise() * d / beachWidth;
		}
		double behind = d - beachWidth;
		double steepen = behind / BACK_STEEPEN;
		return seaLevel + rise() + BACK_SLOPE * behind + 40.0 * steepen * steepen * steepen;
	}

	/** The foreshore's rise from the waterline to its back, blocks: a sand beach, or a lower rock platform. */
	private double rise() {
		return shore == null ? BEACH_RISE : BEACH_RISE + (ROCK_RISE - BEACH_RISE) * shore.rockShare();
	}

	/**
	 * Relief shores: whether this column is on (or just off) a rock platform rather than sand: the foreshore of a low
	 * coast or a cliff, from {@link #ROCKY_OUT} blocks out to sea to its back.
	 */
	public boolean onRocks() {
		return shore != null && shore.rockShare() >= 0.5 && kind != Kind.NONE && d >= -ROCKY_OUT
				&& d <= beachWidth + 0.5;
	}

	/** Relief beaches: how far behind the waterline the back-shore (dunes or bank) ends. */
	private double backReach() {
		double bank = bankWidth();
		double raise = Math.max(0.0, shore.bankTop() - shore.natural());
		if (raise > 0.0) {
			bank += BANK_TAPER_PER_RAISE * raise + 4.0;
		}
		double back = 0.0;
		if (shore.bankWeight() < 1.0) {
			back = shore.duneWidth();
		}
		if (shore.bankWeight() > 0.0) {
			back = Math.max(back, bank);
		}
		return beachWidth + back;
	}

	private double bankWidth() {
		return BANK_BASE_WIDTH + BANK_WIDTH_PER_HEIGHT * Math.max(0.0, shore.bankTop() - (seaLevel + rise()));
	}

	/** Relief beaches: the surface behind the beach (dunes and bank blended), or NaN past both. */
	private double backSurface() {
		double behind = d - beachWidth;
		double beachBack = seaLevel + rise();
		double natural = shore.natural();
		// Dunes: the beach-to-land line, with crests on it (highest midway), hummocky.
		double dune = natural;
		boolean inDunes = behind <= shore.duneWidth();
		if (inDunes) {
			double t = behind / shore.duneWidth();
			double line = beachBack + (natural - beachBack) * CoastField.smoothstep(t);
			dune = line + shore.duneHeight() * shore.hummock() * Math.sin(Math.PI * t);
		}
		// Bank: a steep rise from the beach to the bank top, which tapers back to the land if raised.
		double bankWidth = bankWidth();
		double top = shore.bankTop();
		double raise = Math.max(0.0, top - natural);
		double bank = natural;
		boolean inBank;
		if (behind <= bankWidth) {
			bank = beachBack + (top - beachBack) * CoastField.smoothstep(behind / bankWidth);
			inBank = true;
		} else {
			double taper = BANK_TAPER_PER_RAISE * raise + 4.0;
			inBank = raise > 0.0 && behind <= bankWidth + taper;
			if (inBank) {
				bank = natural + raise * (1.0 - CoastField.smoothstep((behind - bankWidth) / taper));
			}
		}
		double w = shore.bankWeight();
		if ((!inDunes || w >= 1.0) && (!inBank || w <= 0.0)) {
			return Double.NaN;
		}
		return dune + w * (bank - dune);
	}

	private float applyReliefBeach(int y, float base) {
		double surface;
		if (d <= beachWidth) {
			surface = beachSurface();
			if (d < 0.0) {
				surface = Math.min(surface, shore.natural() + SHELF_OVER_RELIEF);
			}
		} else {
			surface = backSurface();
			if (Double.isNaN(surface)) {
				return base;
			}
		}
		if (y >= surface) {
			return Math.min(base, OPEN);
		}
		double fillTop = surface;
		double depth = d <= beachWidth ? FILL_DEPTH : BACK_FILL_DEPTH;
		if (d < -SHORE_OUT + SHORE_FADE) {
			double f = CoastField.smoothstep((d + SHORE_OUT) / SHORE_FADE);
			fillTop = surface - (1.0 - f) * 12.0;
		}
		return y < fillTop && y >= fillTop - depth ? Math.max(base, ROCK) : base;
	}

	private float applyBeach(int y, float base) {
		if (shore != null) {
			return applyReliefBeach(y, base);
		}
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
		double foot = beachWidth;
		if (d - foot < face) {
			if (foot <= 0.0) {
				// In front of the face: open from near the sea floor all the way up.
				return y >= seaLevel - 4 ? Math.min(base, OPEN) : base;
			}
			// A beach or rock platform at the foot: the shore profile out to sea, rising to the face.
			double footRise = FOOT_RISE + (ROCK_RISE - FOOT_RISE) * shore.rockShare();
			double surface = d < 0.0
					? Math.min(seaLevel + SHORE_SLOPE * d, shore.natural() + SHELF_OVER_RELIEF)
					: seaLevel + footRise * Math.min(1.0, d / Math.max(foot, 1.0));
			if (y >= surface) {
				return Math.min(base, OPEN);
			}
			return y >= surface - FILL_DEPTH ? Math.max(base, ROCK) : base;
		}
		return y < top && y >= seaLevel - CLIFF_FILL_BELOW ? Math.max(base, ROCK) : base;
	}
}
