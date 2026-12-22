package com.blockium.cosmetics;

import java.io.ByteArrayInputStream;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.texture.NativeImage;
import net.minecraft.client.texture.NativeImageBackedTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;

/**
 * Turns the base64 PNG payloads of a look into textures the game can draw.
 *
 * Minecraft owns every texture it draws, so each one is registered with the
 * texture manager and destroyed as soon as the look that used it is replaced.
 */
public final class Textures {
	private static final Set<Identifier> REGISTERED = new HashSet<>();
	private static int sequence;

	private Textures() {
	}

	/**
	 * Registers one payload as a texture the game can draw.
	 *
	 * Pixel-art textures (skins, the 128x128 wing atlas and the classic 64x32
	 * capes) are sampled at their authored resolution, so they use nearest
	 * sampling and no mipmaps — the same treatment the game gives a skin.
	 * Registering a 64x32 cape with linear filtering is what made it look soft
	 * and out of focus in game: a 10x16 plate blown up to a block was being
	 * smoothed across the player's back.
	 *
	 * High-resolution capes (the 512x256 VIP artwork, drawn on the same 64x32
	 * UV layout) are painted detail meant to be shown large, so they use linear
	 * filtering with mipmaps instead to stay sharp and steady while the player
	 * moves.
	 */
	static Identifier register(String key, String base64) {
		if (base64 == null || base64.isEmpty()) {
			return null;
		}

		final byte[] bytes;
		try {
			bytes = java.util.Base64.getDecoder().decode(base64);
		} catch (IllegalArgumentException e) {
			BlockiumCosmetics.LOGGER.warn("Blockium {} is not valid base64", key);
			return null;
		}

		final NativeImage image;
		try {
			image = NativeImage.read(new ByteArrayInputStream(bytes));
		} catch (java.io.IOException e) {
			BlockiumCosmetics.LOGGER.warn("Blockium {} is not a readable PNG", key, e);
			return null;
		}

		final MinecraftClient client = MinecraftClient.getInstance();
		if (client == null) {
			image.close();
			return null;
		}

		final boolean highResolutionCape = "cape".equals(key) && image.getWidth() >= 128;
		final NativeImageBackedTexture texture = new NativeImageBackedTexture(
			() -> "blockium/" + key,
			image
		);
		final Identifier id = Identifier.of(
			"blockium",
			"cosmetics/" + key + "/" + sequence++
		);
		final TextureManager manager = client.getTextureManager();
		manager.registerTexture(id, texture);
		texture.setFilter(highResolutionCape, highResolutionCape);

		REGISTERED.add(id);
		return id;
	}

	static void destroy(Identifier id) {
		if (!REGISTERED.remove(id)) {
			return;
		}

		final MinecraftClient client = MinecraftClient.getInstance();
		if (client != null) {
			client.getTextureManager().destroyTexture(id);
		}
	}

	/** Releases everything, so switching looks never leaks GPU memory. */
	public static void clear() {
		for (final Identifier id : Set.copyOf(REGISTERED)) {
			destroy(id);
		}
	}
}
