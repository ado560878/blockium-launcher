package com.blockium.cosmetics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Locale;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.util.Identifier;

/**
 * The look the launcher chose for one player, read from {@code config/blockium/look.json}.
 *
 * The launcher writes this file right before it starts the game, so the mod never
 * talks to the network. Every field is optional: a player who only picked a cape
 * keeps their normal skin, and a player who only picked a skin keeps their normal cape.
 */
public final class Look {
	private final String player;
	private final String skin;
	private final boolean slim;
	private final String cape;
	private final String wings;
	private final boolean wingsOpen;
	private final float wingSpeed;

	private Identifier skinId;
	private Identifier capeId;
	private Identifier wingsId;
	private boolean resolved;

	private Look(
		String player,
		String skin,
		boolean slim,
		String cape,
		String wings,
		boolean wingsOpen,
		float wingSpeed
	) {
		this.player = player;
		this.skin = skin;
		this.slim = slim;
		this.cape = cape;
		this.wings = wings;
		this.wingsOpen = wingsOpen;
		this.wingSpeed = wingSpeed;
	}

	/** The player this look belongs to; empty when the launcher wrote no name. */
	public String player() {
		return this.player;
	}

	/** Whether this look belongs to the player the game is drawing. */
	public boolean matches(String name) {
		if (name == null) {
			return false;
		}

		if (this.player.isEmpty()) {
			return true;
		}

		return this.player.toLowerCase(Locale.ROOT).equals(name.toLowerCase(Locale.ROOT));
	}

	public boolean slim() {
		return this.slim;
	}

	public boolean wingsOpen() {
		return this.wingsOpen;
	}

	public float wingSpeed() {
		return this.wingSpeed;
	}

	/** Registered skin texture, or {@code null} when the look keeps the normal one. */
	public Identifier skinId() {
		this.resolve();
		return this.skinId;
	}

	public Identifier capeId() {
		this.resolve();
		return this.capeId;
	}

	public Identifier wingsId() {
		this.resolve();
		return this.wingsId;
	}

	/**
	 * Turns the base64 payloads into textures the first time anything asks for them.
	 *
	 * Texture registration touches the GPU, and both callers run on the render
	 * thread, so deferring the work until the first frame is safe.
	 */
	private void resolve() {
		if (this.resolved) {
			return;
		}

		this.resolved = true;
		this.skinId = Textures.register("skin", this.skin);
		this.capeId = Textures.register("cape", this.cape);
		this.wingsId = Textures.register("wings", this.wings);
	}

	/** Drops the textures of a look that is no longer worn. */
	public void release() {
		if (this.skinId != null) {
			Textures.destroy(this.skinId);
			this.skinId = null;
		}

		if (this.capeId != null) {
			Textures.destroy(this.capeId);
			this.capeId = null;
		}

		if (this.wingsId != null) {
			Textures.destroy(this.wingsId);
			this.wingsId = null;
		}

		this.resolved = true;
	}

	/** Reads the look file, or returns {@code null} when there is nothing to wear. */
	static Look read(Path path) {
		if (!Files.isRegularFile(path)) {
			return null;
		}

		final JsonObject json;
		try {
			json = JsonParser
				.parseString(Files.readString(path, StandardCharsets.UTF_8))
				.getAsJsonObject();
		} catch (IOException | RuntimeException e) {
			BlockiumCosmetics.LOGGER.warn("Blockium look file could not be read", e);
			return null;
		}

		return new Look(
			string(json, "player"),
			string(json, "skin"),
			json.has("slim") && json.get("slim").getAsBoolean(),
			string(json, "cape"),
			string(json, "wings"),
			!json.has("wingsOpen") || json.get("wingsOpen").getAsBoolean(),
			json.has("wingSpeed") ? json.get("wingSpeed").getAsFloat() : 1.0F
		);
	}

	private static String string(JsonObject json, String key) {
		if (!json.has(key) || json.get(key).isJsonNull()) {
			return "";
		}

		return json.get(key).getAsString();
	}

	/** Modification time of the look file, so an edited look is picked up without restarting. */
	static FileTime modified(Path path) {
		try {
			return Files.getLastModifiedTime(path);
		} catch (IOException e) {
			return null;
		}
	}
}
