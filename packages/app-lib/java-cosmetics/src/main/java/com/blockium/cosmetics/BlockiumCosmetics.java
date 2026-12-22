package com.blockium.cosmetics;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import net.minecraft.client.MinecraftClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Shows the skin, cape and wings chosen in the Blockium launcher inside the game.
 *
 * The mod draws from a single look file. The launcher passes its location as the
 * {@code blockium.look} system property, because that file is the one the
 * wardrobe rewrites: editing a cape in the launcher then shows up mid-session
 * without restarting the game. When the property is absent — the game started
 * outside the launcher — the snapshot the launcher leaves in the instance's
 * config directory is used instead, so the mod still works on its own.
 *
 * File timestamps are compared on the client tick, but the textures themselves
 * are only touched when a look is asked for, which happens on the render thread.
 * Registering or freeing a texture anywhere else risks racing the renderer.
 *
 * Nothing is sent over the network and nothing is written back, so this works in
 * singleplayer, on servers and offline.
 */
public final class BlockiumCosmetics {
	public static final Logger LOGGER = LoggerFactory.getLogger("blockium-cosmetics");

	/** System property the launcher sets to the live look file. */
	private static final String LOOK_PROPERTY = "blockium.look";

	/**
	 * Set by the Java agent when it is attached. The agent covers the local
	 * player and other Blockium users alike on every version, so the mod stays
	 * inert instead of drawing a second pair of wings on top of the agent's.
	 */
	private static final boolean AGENT_ACTIVE = Boolean.getBoolean("blockium.agent");

	private static Look look;
	private static Map<Path, Long> stamps = Map.of();
	private static boolean stale = true;

	private BlockiumCosmetics() {
	}

	/** The look being drawn, or {@code null} when the launcher wrote none. */
	public static Look look() {
		if (AGENT_ACTIVE) {
			return null;
		}
		refreshIfStale();
		return look;
	}

	/** The look for a named player, or {@code null} when it belongs to someone else. */
	public static Look lookFor(String playerName) {
		if (AGENT_ACTIVE) {
			return null;
		}
		refreshIfStale();
		final Look current = look;
		return current != null && current.matches(playerName) ? current : null;
	}

	/** Called once per client tick, so an edited look is noticed without restarting. */
	public static void tick() {
		if (AGENT_ACTIVE) {
			return;
		}
		final Map<Path, Long> current = readStamps();
		if (current.equals(stamps)) {
			return;
		}

		stamps = current;
		stale = true;
	}

	/** Rebuilds the worn look, on the render thread, once a change was noticed. */
	public static void refreshIfStale() {
		if (!stale) {
			return;
		}

		stale = false;
		loadLook();
	}

	private static void loadLook() {
		Textures.clear();
		if (look != null) {
			look.release();
		}

		final Path path = activePath();
		look = path == null ? null : Look.read(path);

		if (look == null) {
			LOGGER.info("No Blockium look found; using the game's own appearance");
		} else {
			LOGGER.info("Blockium look loaded for {} from {}", look.player(), path);
		}
	}

	/**
	 * The file to draw from, preferring the live one.
	 *
	 * The launcher's live file wins whenever it exists, because it is the one the
	 * wardrobe writes. The instance snapshot is a copy the launcher made at launch
	 * and is only used for a game started without the property.
	 */
	private static Path activePath() {
		for (final Path candidate : sources()) {
			if (candidate != null && Files.isRegularFile(candidate)) {
				return candidate;
			}
		}

		return null;
	}

	/**
	 * Modification time of every candidate file.
	 *
	 * Both the timestamp and the presence of a file are tracked, so deleting the
	 * live file falls back to the snapshot instead of leaving the last look drawn.
	 */
	private static Map<Path, Long> readStamps() {
		final Path[] candidates = sources();
		final Map<Path, Long> read = new java.util.LinkedHashMap<>();

		for (final Path candidate : candidates) {
			if (candidate == null) {
				continue;
			}

			final var stamp = Look.modified(candidate);
			read.put(candidate, stamp == null ? 0L : stamp.toMillis());
		}

		if (read.isEmpty()) {
			return Map.of();
		}

		return read;
	}

	private static Path[] sources() {
		return new Path[] { livePath(), snapshotPath() };
	}

	/** The look the launcher rewrites, or {@code null} when it was not told about one. */
	private static Path livePath() {
		final String configured = System.getProperty(LOOK_PROPERTY);
		if (configured == null || configured.isBlank()) {
			return null;
		}

		try {
			return Paths.get(configured);
		} catch (RuntimeException e) {
			LOGGER.warn("Ignoring unreadable {}: {}", LOOK_PROPERTY, configured);
			return null;
		}
	}

	/**
	 * The copy the launcher writes into the instance before it starts the game.
	 *
	 * Resolved from Minecraft's own run directory rather than a loader API, so the
	 * cosmetic core does not depend on Fabric being present. Vanilla and other
	 * loaders put the instance at the same place.
	 */
	private static Path snapshotPath() {
		return MinecraftClient.getInstance()
			.runDirectory
			.toPath()
			.resolve("config/blockium/look.json");
	}
}
