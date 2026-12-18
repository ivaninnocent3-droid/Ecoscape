package com.innspectre.ecoscape.command;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

import com.innspectre.ecoscape.Ecoscape;
import com.innspectre.ecoscape.compat.exoticworlds.ExoticWorldsCompat;
import com.mojang.brigadier.arguments.IntegerArgumentType;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;

/**
 * {@code /ecoscape map [radius]} (op): draws the level's continentalness to
 * {@code <game dir>/ecoscape/maps/<dimension>-<time>.png}. In a finite (Exotic Worlds) world it draws one whole lap
 * and ignores the radius; otherwise a square of ±radius blocks around the player. At most 1024 pixels a side.
 */
public final class EcoscapeCommands {
	private static final int DEFAULT_RADIUS = 8192;
	private static final int MAX_PIXELS = 1024;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);

	public static void register() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
				dispatcher.register(Commands.literal(Ecoscape.MOD_ID)
						.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.literal("map")
								.executes(context -> map(context.getSource(), DEFAULT_RADIUS))
								.then(Commands.argument("radius", IntegerArgumentType.integer(256, 65536))
										.executes(context -> map(context.getSource(),
												IntegerArgumentType.getInteger(context, "radius")))))));
	}

	private static int map(CommandSourceStack source, int radius) {
		ServerLevel level = source.getLevel();
		if (!(level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)) {
			source.sendFailure(Component.literal("This dimension has no noise-based terrain to map."));
			return 0;
		}
		DensityFunction continents = generator.generatorSettings().value().noiseRouter().continents();
		RandomState randomState = level.getChunkSource().randomState();
		BlockPos player = BlockPos.containing(source.getPosition());
		boolean exoticWorlds = FabricLoader.getInstance().isModLoaded(Ecoscape.EXOTIC_WORLDS_ID);
		ContinentMapRenderer.Region region = region(level, exoticWorlds, player, radius);
		Path file = FabricLoader.getInstance().getGameDir().resolve(Ecoscape.MOD_ID).resolve("maps")
				.resolve(level.dimension().identifier().getPath() + "-" + LocalDateTime.now().format(TIME) + ".png");
		MinecraftServer server = level.getServer();

		source.sendSuccess(() -> Component.literal("Drawing the continent map (" + region.width() + "×"
				+ region.height() + " px, " + region.blocksPerPixel() + " blocks per pixel)…"), false);
		Thread thread = new Thread(() -> {
			try {
				ContinentMapRenderer.Result[] result = new ContinentMapRenderer.Result[1];
				Exception[] failure = new Exception[1];
				Runnable draw = () -> {
					try {
						result[0] = ContinentMapRenderer.render(randomState, continents, region, player.getX(),
								player.getZ(), file);
					} catch (Exception e) {
						failure[0] = e;
					}
				};
				if (exoticWorlds) {
					ExoticWorldsCompat.sampleLikeChunkMap(level, draw);
				} else {
					draw.run();
				}
				if (failure[0] != null) {
					throw failure[0];
				}
				ContinentMapRenderer.Result done = result[0];
				server.execute(() -> source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
						"Continent map saved: %s (land %.1f%%)", done.file().toAbsolutePath(),
						done.landShare() * 100.0)), false));
			} catch (Exception e) {
				Ecoscape.LOGGER.error("Drawing the continent map failed", e);
				server.execute(() -> source.sendFailure(Component.literal("Drawing the continent map failed: "
						+ e.getMessage())));
			}
		}, "Ecoscape continent map");
		thread.setDaemon(true);
		thread.start();
		return 1;
	}

	private static ContinentMapRenderer.Region region(ServerLevel level, boolean exoticWorlds, BlockPos player,
			int radius) {
		Optional<ExoticWorldsCompat.Lap> lap = exoticWorlds ? ExoticWorldsCompat.lapOf(level) : Optional.empty();
		if (lap.isPresent()) {
			ExoticWorldsCompat.Lap l = lap.get();
			return new ContinentMapRenderer.Region(l.minX(), l.minZ(), l.sizeX(), l.sizeZ(),
					blocksPerPixel(Math.max(l.sizeX(), l.sizeZ())));
		}
		int size = 2 * radius;
		return new ContinentMapRenderer.Region(player.getX() - radius, player.getZ() - radius, size, size,
				blocksPerPixel(size));
	}

	private static int blocksPerPixel(int size) {
		return Math.max(1, Math.ceilDiv(size, MAX_PIXELS));
	}

	private EcoscapeCommands() {
	}
}
