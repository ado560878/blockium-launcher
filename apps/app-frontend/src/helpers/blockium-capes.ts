/**
 * Bridges the capes owned by a Blockium website account into the cape shapes
 * the skin editor already renders (`Cape`). The website is the source of truth:
 * equipping here writes to the site, then re-reads the site list.
 *
 * The site also lists artwork that is not a Minecraft cape texture (for example
 * a 16x16 "Türkiye" image). Those entries are left out instead of being
 * stretched into the cape preview and the 3D renderer, which only accept 64x32.
 */
import blockiumBuz from '@/assets/cosmetics/cape_buz.png'
import blockiumGalaksi from '@/assets/cosmetics/cape_galaksi.png'
import blockiumGunbatimi from '@/assets/cosmetics/cape_gunbatimi.png'
import blockiumLav from '@/assets/cosmetics/cape_lav.png'
import blockiumZumrut from '@/assets/cosmetics/cape_zumrut.png'
import vipAnime1 from '@/assets/cosmetics/vip_cape_anime1.png'
import vipAnime1Hd from '@/assets/cosmetics/vip_cape_anime1_hd.png?inline'
import vipAnime2 from '@/assets/cosmetics/vip_cape_anime2.png'
import vipAnime2Hd from '@/assets/cosmetics/vip_cape_anime2_hd.png?inline'
import vipAnime3 from '@/assets/cosmetics/vip_cape_anime3.png'
import vipAnime3Hd from '@/assets/cosmetics/vip_cape_anime3_hd.png?inline'
import vipAnime4 from '@/assets/cosmetics/vip_cape_anime4.png'
import vipAnime4Hd from '@/assets/cosmetics/vip_cape_anime4_hd.png?inline'
import vipAnime5 from '@/assets/cosmetics/vip_cape_anime5.png'
import vipAnime5Hd from '@/assets/cosmetics/vip_cape_anime5_hd.png?inline'
import vipFuckin from '@/assets/cosmetics/vip_cape_fuckin.png'
import vipFuckinHd from '@/assets/cosmetics/vip_cape_fuckin_hd.png?inline'
import vipMask from '@/assets/cosmetics/vip_cape_mask.png'
import vipMaskHd from '@/assets/cosmetics/vip_cape_mask_hd.png?inline'
import vipSinkidx from '@/assets/cosmetics/vip_cape_sinkidx.png'
import vipSinkidxHd from '@/assets/cosmetics/vip_cape_sinkidx_hd.png?inline'
import vipSkeleton from '@/assets/cosmetics/vip_cape_skeleton.png'
import vipSkeletonHd from '@/assets/cosmetics/vip_cape_skeleton_hd.png?inline'
import vipVenom from '@/assets/cosmetics/vip_cape_venom.png'
import vipVenomHd from '@/assets/cosmetics/vip_cape_venom_hd.png?inline'
import { type BlockiumCape, getBlockiumCapes, setBlockiumCape } from '@/helpers/mr_auth'
import type { Cape } from '@/helpers/skins.ts'
import { fetchImageAsDataUrl } from '@/platform/http'

/**
 * Website capes are identified by small integers, while saved skins store cape
 * identifiers as UUIDs. This namespace keeps the mapping stable across restarts
 * without colliding with Mojang cape UUIDs, which are random v4 values.
 */
const SITE_CAPE_UUID_PREFIX = '00000000-0000-4000-8000-'

export function siteCapeIdToUuid(capeId: number): string {
	return SITE_CAPE_UUID_PREFIX + String(capeId).padStart(12, '0')
}

/** Returns the website cape id behind a launcher cape, or `null` for Mojang capes. */
export function siteCapeId(cape: Cape | undefined | null): number | null {
	if (!cape || !cape.id.startsWith(SITE_CAPE_UUID_PREFIX)) return null

	const parsed = Number.parseInt(cape.id.slice(SITE_CAPE_UUID_PREFIX.length), 10)
	return Number.isSafeInteger(parsed) ? parsed : null
}

export function isSiteCape(cape: Cape | undefined | null): boolean {
	return siteCapeId(cape) !== null
}

/** A cape texture is only usable by the renderer when it is a 64x32 PNG. */
async function isCapeTexture(texture: string): Promise<boolean> {
	return new Promise((resolve) => {
		const image = new Image()

		image.onload = () => resolve(image.naturalWidth === 64 && image.naturalHeight === 32)
		image.onerror = () => resolve(false)
		image.src = texture
	})
}

/** Standalone capes that need no account. They are ported from Blockium and are
 * plain 64x32 textures like the ones the site serves, so the same renderer draws
 * them; only the identifier namespace differs.
 */
export type LocalCape = {
	id: string
	name: string
	/** 64x32 texture written into the look the game reads. */
	texture: string
	/** Higher-resolution artwork shown on cards and in the 3D preview. */
	preview?: string
}

export const BLOCKIUM_CAPES: LocalCape[] = [
	{ id: 'local:cape:buz', name: 'Buz', texture: blockiumBuz },
	{ id: 'local:cape:galaksi', name: 'Galaksi', texture: blockiumGalaksi },
	{ id: 'local:cape:gunbatimi', name: 'Gün Batımı', texture: blockiumGunbatimi },
	{ id: 'local:cape:lav', name: 'Lav', texture: blockiumLav },
	{ id: 'local:cape:zumrut', name: 'Zümrüt', texture: blockiumZumrut },
]

/**
 * VIP-only capes bundled with the launcher. Their identifiers live in their own
 * `vip:cape:` namespace so they can never be mistaken for a free cape, and the
 * appearance page refuses to wear one unless the site says the account is VIP.
 */
export const VIP_CAPE_PREFIX = 'vip:cape:'

export const VIP_CAPES: LocalCape[] = [
	{ id: 'vip:cape:sinkidx', name: 'Sinkidx', texture: vipSinkidx, preview: vipSinkidxHd },
	{ id: 'vip:cape:venom', name: 'Venom', texture: vipVenom, preview: vipVenomHd },
	{ id: 'vip:cape:anime1', name: 'Anime 1', texture: vipAnime1, preview: vipAnime1Hd },
	{ id: 'vip:cape:anime2', name: 'Anime 2', texture: vipAnime2, preview: vipAnime2Hd },
	{ id: 'vip:cape:anime3', name: 'Anime 3', texture: vipAnime3, preview: vipAnime3Hd },
	{ id: 'vip:cape:anime4', name: 'Anime 4', texture: vipAnime4, preview: vipAnime4Hd },
	{ id: 'vip:cape:anime5', name: 'Anime 5', texture: vipAnime5, preview: vipAnime5Hd },
	{ id: 'vip:cape:skeleton', name: 'Skeleton', texture: vipSkeleton, preview: vipSkeletonHd },
	{ id: 'vip:cape:fuckin', name: 'Fuckin', texture: vipFuckin, preview: vipFuckinHd },
	{ id: 'vip:cape:mask', name: 'Mask', texture: vipMask, preview: vipMaskHd },
]

/** Whether a launcher cape id belongs to the VIP-only collection. */
export function isVipCapeId(capeId: string | null | undefined): boolean {
	return !!capeId && capeId.startsWith(VIP_CAPE_PREFIX)
}

/**
 * Names for the capes the website ships with. The site stores a cape's name as
 * free text, and the first cape it seeded was uploaded while the gallery was
 * still being built and kept the placeholder name "Test". Renaming it in the
 * database is the fix; until every installation of the site has that name, the
 * launcher shows the intended name for the capes it knows. Ids that are not
 * listed keep whatever the site sends, so admin-uploaded capes are untouched.
 */
const SITE_CAPE_NAMES: Record<number, string> = {
	1: 'Turkuaz',
	2: 'Gece Yarısı',
	3: 'Kor Alev',
	4: 'Yaprak',
	6: 'Kar Tanesi',
	8: 'Neon Koşucu',
}

export function toLocalCape(cape: LocalCape, equipped: boolean): Cape {
	return {
		id: cape.id,
		name: cape.name,
		texture: cape.texture,
		preview: cape.preview,
		is_equipped: equipped,
	}
}

async function toCape(blockiumCape: BlockiumCape): Promise<Cape | null> {
	const texture = await fetchImageAsDataUrl(blockiumCape.url)
	if (!texture || !(await isCapeTexture(texture))) return null

	return {
		id: siteCapeIdToUuid(blockiumCape.id),
		name: SITE_CAPE_NAMES[blockiumCape.id] ?? blockiumCape.name,
		texture,
		vipOnly: Boolean(blockiumCape.vipOnly),
		is_equipped: blockiumCape.equipped,
	}
}

async function toCapes(capes: BlockiumCape[]): Promise<Cape[]> {
	const converted = await Promise.all(capes.map(toCape))

	return converted.filter((cape): cape is Cape => cape !== null)
}

/** Reads the website account's capes, already shaped for the skin editor. */
export async function fetchSiteCapes(): Promise<Cape[]> {
	return toCapes(await getBlockiumCapes())
}

/**
 * Equips (or clears, with `null`) a website cape. Returns the site's updated
 * list so callers never have to guess what the website accepted.
 */
export async function equipSiteCape(capeId: number | null): Promise<Cape[]> {
	return toCapes(await setBlockiumCape(capeId))
}
