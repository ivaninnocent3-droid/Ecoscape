package com.innspectre.ecoscape.worldgen.density;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Interval;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DfRewriteRule;

/**
 * {@code ecoscape:relief_choice}: {@code relief} in finite worlds with a relief map, {@code fallback} everywhere else.
 * Only the chosen branch is compiled, so the other costs nothing.
 *
 * <p>Used for the top slide: vanilla's fades terrain out from y 240 to 256, below the relief map's highest peaks
 * (about y 295), which it would cut flat (and vanilla would then give the cut tops cave biomes, from the depth the
 * relief height implies). Relief worlds use one near the build limit instead.
 */
public record ReliefChoiceFunction(DensityFunction relief, DensityFunction fallback, DensityFunction continents)
		implements DensityFunction {
	public static final MapCodec<ReliefChoiceFunction> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
			DensityFunction.CODEC.fieldOf("relief").forGetter(ReliefChoiceFunction::relief),
			DensityFunction.CODEC.fieldOf("fallback").forGetter(ReliefChoiceFunction::fallback),
			DensityFunction.CODEC.fieldOf("continents").forGetter(ReliefChoiceFunction::continents)
	).apply(i, ReliefChoiceFunction::new));

	@Override
	public DensitySampler compileSampler(DensityFunction.CompileContext context) {
		DensitySampler continentSampler = continents.compileSampler(context);
		boolean hasRelief = ContinentMapFunction.reliefOf(continentSampler) != null
				&& ContinentMapFunction.fieldOf(continentSampler) != null;
		return (hasRelief ? relief : fallback).compileSampler(context);
	}

	@Override
	public DensityFunction rewriteChildren(DfRewriteRule rule) {
		DensityFunction newRelief = rule.rewrite(relief);
		DensityFunction newFallback = rule.rewrite(fallback);
		DensityFunction newContinents = rule.rewrite(continents);
		boolean same = newRelief == relief && newFallback == fallback && newContinents == continents;
		return same ? this : new ReliefChoiceFunction(newRelief, newFallback, newContinents);
	}

	@Override
	public Interval range() {
		return Interval.encapsulating(relief.range(), fallback.range());
	}

	@Override
	public @DensityFunction.Axes int domainAxes() {
		return relief.domainAxes() | fallback.domainAxes();
	}

	@Override
	public MapCodec<ReliefChoiceFunction> codec() {
		return CODEC;
	}
}
