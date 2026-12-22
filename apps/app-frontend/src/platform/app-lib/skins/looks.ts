import { invoke } from '@tauri-apps/api/core'

/** One texture the game should draw, as a bare base64 PNG payload. */
export type MinecraftLook = {
	player: string
	skin: string | null
	slim: boolean
	cape: string | null
	wings: string | null
	wingsOpen: boolean
	wingSpeed: number
}

/**
 * Strips a `data:` URL down to the base64 payload the cosmetics mod decodes.
 *
 * Returns `null` for anything that is not base64 PNG data, so a texture the
 * preview could not load is left out instead of being handed to the game.
 */
export function texturePayload(texture: string | null | undefined): string | null {
	if (!texture) return null

	const comma = texture.indexOf('base64,')
	const payload = (comma === -1 ? texture : texture.slice(comma + 7)).trim()
	if (!payload) return null

	try {
		atob(payload)
	} catch {
		return null
	}

	return payload
}

/**
 * Stores the worn look so the next launch can show it inside Minecraft.
 *
 * The launcher and the game are separate processes, so this is the hand-off:
 * the mod reads the file this writes and draws the skin, cape and wings from it.
 */
export function saveMinecraftLook(look: MinecraftLook): Promise<string> {
	return invoke('save_minecraft_look', { look })
}
