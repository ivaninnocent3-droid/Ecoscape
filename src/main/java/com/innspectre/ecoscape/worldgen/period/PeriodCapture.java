package com.innspectre.ecoscape.worldgen.period;

import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * Captures the world period while an Ecoscape density function compiles.
 *
 * <p>A density function compiles its probe child (a vanilla {@code minecraft:noise} over an {@code ecoscape:} noise)
 * inside {@link #capture}. In a finite world, Exotic Worlds compiles that noise onto the loop on the same thread and
 * calls Ecoscape's probe feature, which reports the world's spans through {@link #report}. Without Exotic Worlds, or
 * in a world that doesn't loop, nothing reports and the period is {@link WorldPeriod#NONE}.
 */
public final class PeriodCapture {
	private static final ThreadLocal<@Nullable Slot> CURRENT = new ThreadLocal<>();

	/** The result of compiling something inside a capture. */
	public record Result<T>(T value, WorldPeriod period) {
	}

	private static final class Slot {
		private WorldPeriod period = WorldPeriod.NONE;
	}

	/** Runs {@code compile} with a capture open and returns its result with the period reported meanwhile. */
	public static <T> Result<T> capture(Supplier<T> compile) {
		Slot outer = CURRENT.get();
		Slot slot = new Slot();
		CURRENT.set(slot);
		try {
			return new Result<>(compile.get(), slot.period);
		} finally {
			if (outer == null) {
				CURRENT.remove();
			} else {
				CURRENT.set(outer);
			}
		}
	}

	/** Called by the Exotic Worlds probe. Does nothing unless a capture is open on this thread. */
	public static void report(WorldPeriod period) {
		Slot slot = CURRENT.get();
		if (slot != null) {
			slot.period = period;
		}
	}

	private PeriodCapture() {
	}
}
