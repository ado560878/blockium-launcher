package com.blockium.agent;

/**
 * The Minecraft classes the cosmetics need to reach, named the way Blockium
 * writes them.
 *
 * These are official names, not the names the game runs with. Which name the
 * running client answers to depends on its loader, and {@link Symbols} turns one
 * into the other. Keeping the official name here is what makes the same source
 * work for vanilla, Fabric, Forge and NeoForge.
 */
final class HookTargets {
	/**
	 * The player entity the game draws for the local account and for everyone
	 * else. Its skin accessor is where the chosen skin, cape and arm model enter
	 * the render pipeline.
	 */
	static final String PLAYER = "net.minecraft.client.player.AbstractClientPlayer";

	/**
	 * The same class under the package it lived in before 1.13.
	 *
	 * The rename is the reason an agent that only knows the modern name patches
	 * nothing at all on a 1.8 to 1.12 client, and does it silently.
	 */
	static final String PLAYER_LEGACY = "net.minecraft.client.entity.AbstractClientPlayer";

	/**
	 * The client itself, ticked once per frame, used to notice a wardrobe change
	 * while a world is already open.
	 */
	static final String CLIENT = "net.minecraft.client.Minecraft";

	/**
	 * The identifier type the game uses for textures.
	 *
	 * It moved package in 1.13, so a table that only carries the modern name
	 * leaves every legacy texture filter matching nothing.
	 */
	static final String LOCATION = "net.minecraft.resources.ResourceLocation";
	static final String LOCATION_LEGACY = "net.minecraft.util.ResourceLocation";

	/**
	 * The identifier type under the name the 26 versions gave it.
	 *
	 * `ResourceLocation` became `Identifier` there, and it is the only name those
	 * clients answer to.
	 */
	static final String IDENTIFIER = "net.minecraft.resources.Identifier";

	/**
	 * The identifier type the client actually resolves, whichever name and package
	 * it is under.
	 *
	 * A client that runs the readable names has no table, so `hasClass` says
	 * nothing; the versions that renamed the type are those from 1.21.11 on, and
	 * the caller's generation says which.
	 */
	static String location(Symbols symbols) {
		if (symbols.hasClass(LOCATION_LEGACY)) {
			return symbols.internalName(LOCATION_LEGACY);
		}
		if (symbols.hasClass(IDENTIFIER)) {
			return symbols.internalName(IDENTIFIER);
		}
		return symbols.internalName(LOCATION);
	}

	/**
	 * The renderer that draws a player. It is where the cosmetic wings are
	 * attached, once for each arm model.
	 */
	static final String PLAYER_RENDERER = "net.minecraft.client.renderer.entity.player.PlayerRenderer";

	/**
	 * The same renderer under the name 1.8 – 1.12 gave it.
	 */
	static final String PLAYER_RENDERER_LEGACY = "net.minecraft.client.renderer.entity.RenderPlayer";

	/**
	 * The name the 26 versions gave the player renderer.
	 */
	static final String PLAYER_RENDERER_26 = "net.minecraft.client.renderer.entity.player.AvatarRenderer";

	/**
	 * The living entity renderer, whose draw method every player renderer
	 * inherits. The cosmetic wings are drawn right after the player model.
	 */
	static final String LIVING_ENTITY_RENDERER = "net.minecraft.client.renderer.entity.LivingEntityRenderer";

	/**
	 * The same renderer before 1.13 renamed it.
	 */
	static final String LIVING_ENTITY_RENDERER_LEGACY =
		"net.minecraft.client.renderer.entity.RendererLivingEntity";

	static final String[] HOOK_CLASSES = {
		PLAYER,
		PLAYER_LEGACY,
		CLIENT,
		PLAYER_RENDERER,
		LIVING_ENTITY_RENDERER,
		LIVING_ENTITY_RENDERER_LEGACY,
	};

	private HookTargets() {
	}

	static boolean isPlayer(String official) {
		return PLAYER.equals(official) || PLAYER_LEGACY.equals(official);
	}

	static boolean isLivingRenderer(String official) {
		return LIVING_ENTITY_RENDERER.equals(official) || LIVING_ENTITY_RENDERER_LEGACY.equals(official);
	}

	static boolean isPlayerRenderer(String official) {
		return PLAYER_RENDERER.equals(official)
			|| PLAYER_RENDERER_LEGACY.equals(official)
			|| PLAYER_RENDERER_26.equals(official);
	}

	static String label(String official) {
		if (isPlayer(official)) {
			return "player skin";
		}
		if (CLIENT.equals(official)) {
			return "client tick";
		}
		if (isPlayerRenderer(official)) {
			return "player renderer";
		}
		if (isLivingRenderer(official)) {
			return "living entity renderer";
		}
		return official;
	}
}
