/**
 * Publishes the player's worn look (skin, cape, wings) to the Blockium site so
 * everyone using the app sees each other's cosmetics in game.
 *
 * Every texture travels as PNG pixels: the agent inside the other players'
 * Minecraft clients downloads them straight from the site, so it does not need
 * to know the launcher's bundled artwork.
 */
import { BLOCKIUM_CAPES, type LocalCape, VIP_CAPES } from '@/helpers/blockium-capes'
import { BLOCKIUM_WINGS, readCosmetics } from '@/helpers/blockium-cosmetics'
import {
	type BlockiumCosmeticsCape,
	type BlockiumCosmeticsPayload,
	getBlockiumCapes,
	getBlockiumProfile,
	isVipProfile,
	publishBlockiumCosmetics,
} from '@/helpers/mr_auth'

/** Saved look textures are bare base64 payloads; the site expects a data URL. */
export function skinDataUrl(texture: string | null | undefined): string | null {
	if (!texture) return null
	if (texture.startsWith('data:')) return texture
	const comma = texture.indexOf('base64,')
	const payload = (comma === -1 ? texture : texture.slice(comma + 7)).trim()
	return payload ? `data:image/png;base64,${payload}` : null
}

function bundledCape(capeId: string | null | undefined): { cape: LocalCape; kind: 'local' | 'vip' } | null {
	if (!capeId) return null
	const vip = VIP_CAPES.find((cape) => cape.id === capeId)
	if (vip) return { cape: vip, kind: 'vip' }
	const local = BLOCKIUM_CAPES.find((cape) => cape.id === capeId)
	if (local) return { cape: local, kind: 'local' }
	return null
}

/** Fire-and-forget: a failed publish must never disturb the wardrobe. */
export function publishCosmetics(payload: BlockiumCosmeticsPayload) {
	void publishBlockiumCosmetics(payload).catch(() => {})
}

/**
 * Rebuilds the published look from what the launcher has saved for the account.
 * Used at startup and on account switch, when the appearance page is not open.
 */
export async function publishSavedCosmetics(accountId: string | null, playerName: string) {
	const selection = readCosmetics(accountId)
	const look = selection.look
	if (!playerName) return

	// The VIP flag decides the wings and the VIP capes. When the profile cannot
	// be read, publishing anyway would send `vip: false` with no wings and no
	// cape, overwriting a correct VIP look on the site with a stripped one, so
	// nothing is published in that case and the saved look stays as it is.
	let vip = false
	try {
		const profile = await getBlockiumProfile()
		if (!profile) return
		vip = isVipProfile(profile)
	} catch {
		return
	}

	// A cape equipped on the site wins over the local pick, same as the wardrobe.
	// Its pixels are whatever the game was last handed for it.
	let cape: BlockiumCosmeticsCape | null = null
	try {
		const siteCapes = await getBlockiumCapes()
		const equipped = siteCapes.find((entry) => entry.equipped)
		if (equipped) {
			cape = {
				kind: 'site',
				id: String(equipped.id),
				name: equipped.name,
				texture: skinDataUrl(look?.cape),
			}
		}
	} catch {
		// Site unreachable or not a site account: fall back to the local cape.
	}
	if (!cape) {
		const local = bundledCape(selection.localCapeId)
		if (local && (local.kind === 'local' || vip)) {
			cape = {
				kind: local.kind,
				id: local.cape.id,
				name: local.cape.name,
				texture: skinDataUrl(look?.cape ?? local.cape.texture),
			}
		}
	}

	const wing = vip ? BLOCKIUM_WINGS.find((entry) => entry.id === selection.wingId) : undefined
	const slim = selection.armModel ? selection.armModel === 'SLIM' : look?.slim === true

	publishCosmetics({
		player: playerName,
		skin: look?.skin ? skinDataUrl(look.skin) : null,
		slim,
		cape,
		wings: wing ? { id: wing.id, name: wing.name, texture: skinDataUrl(look?.wings) } : null,
		wingsOpen: look?.wingsOpen !== false,
		wingSpeed: Number.isFinite(look?.wingSpeed) ? Number(look?.wingSpeed) : 1,
	})
}
