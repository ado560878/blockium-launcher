/**
 * Cosmetic catalogue for the appearance page.
 *
 * Capes come from the Blockium website account, which already owns them and
 * decides which one is equipped; `blockium-capes.ts` also lists the standalone
 * cape textures that work without an account. Wings are launcher-side artwork:
 * they have no website record, so the equipped choice is kept per account in
 * local storage and only affects the preview and the in-app model.
 *
 * The wing artwork is ported from Blockium and shipped with the app.
 */
import wingsBuzkristal from '@/assets/cosmetics/wings_buzkristal.png?inline'
import wingsEjderha from '@/assets/cosmetics/wings_ejderha.png?inline'
import wingsGece from '@/assets/cosmetics/wings_gece.png?inline'
import wingsKuzgun from '@/assets/cosmetics/wings_kuzgun.png?inline'
import wingsMelek from '@/assets/cosmetics/wings_melek.png?inline'
import wingsSerafim from '@/assets/cosmetics/wings_serafim.png?inline'
import wingsPrevBuzkristal from '@/assets/cosmetics/wingsprev_buzkristal.png'
import wingsPrevEjderha from '@/assets/cosmetics/wingsprev_ejderha.png'
import wingsPrevGece from '@/assets/cosmetics/wingsprev_gece.png'
import wingsPrevKuzgun from '@/assets/cosmetics/wingsprev_kuzgun.png'
import wingsPrevMelek from '@/assets/cosmetics/wingsprev_melek.png'
import wingsPrevSerafim from '@/assets/cosmetics/wingsprev_serafim.png'
import type { Cape } from '@/helpers/skins.ts'

export type CosmeticRarity = 'common' | 'rare' | 'epic' | 'legendary'

export type BlockiumWing = {
	id: string
	name: string
	rarity: CosmeticRarity
	/** 128x128 atlas painted by Blockium's wing boxes. */
	texture: string
	/** Card artwork: the open pair, already framed for a thumbnail. */
	preview: string
}

/** Wing artwork, ordered from plainest to showiest. */
export const BLOCKIUM_WINGS: BlockiumWing[] = [
	{
		id: 'gece',
		name: 'Gece Kanadı',
		rarity: 'rare',
		texture: wingsGece,
		preview: wingsPrevGece,
	},
	{
		id: 'ejderha',
		name: 'Ejderha Kanadı',
		rarity: 'epic',
		texture: wingsEjderha,
		preview: wingsPrevEjderha,
	},
	{
		id: 'melek',
		name: 'Melek Kanadı',
		rarity: 'epic',
		texture: wingsMelek,
		preview: wingsPrevMelek,
	},
	{
		id: 'kuzgun',
		name: 'Gece Kuzgunu Kanadı',
		rarity: 'rare',
		texture: wingsKuzgun,
		preview: wingsPrevKuzgun,
	},
	{
		id: 'buzkristal',
		name: 'Buz Kristali Kanadı',
		rarity: 'epic',
		texture: wingsBuzkristal,
		preview: wingsPrevBuzkristal,
	},
	{
		id: 'serafim',
		name: 'Altın Serafim Kanadı',
		rarity: 'legendary',
		texture: wingsSerafim,
		preview: wingsPrevSerafim,
	},
]

export const RARITY_LABELS: Record<CosmeticRarity, string> = {
	common: 'Yaygın',
	rare: 'Nadir',
	epic: 'Destansı',
	legendary: 'Efsanevi',
}

/** Seen beside the rarity chip, so each tier is readable at a glance. */
export const RARITY_COLORS: Record<CosmeticRarity, string> = {
	common: '#9aa8bd',
	rare: '#3ea6ff',
	epic: '#b06bff',
	legendary: '#ffb545',
}

const STORAGE_KEY = 'blockium-cosmetics'

/** Characters the model animates. `sneak` and `lift` are built on the rig. */
export type CosmeticAnimation = 'idle' | 'sneak' | 'lift'

/**
 * Which player model the skin is drawn on.
 *
 * Minecraft has exactly two, and the wardrobe offers both for every skin — the
 * default one included — so the choice is an override rather than a property of
 * the skin itself.
 */
export type ArmModel = 'SLIM' | 'CLASSIC'

export const ARM_MODELS: ArmModel[] = ['SLIM', 'CLASSIC']

export type CosmeticAnimationOption = {
	id: CosmeticAnimation
}

/**
 * The poses a player can wear.
 *
 * Only the identifiers live here; the wardrobe supplies the wording, so the
 * page stays translatable and this store stays free of UI text.
 */
export const COSMETIC_ANIMATIONS: CosmeticAnimationOption[] = [
	{ id: 'idle' },
	{ id: 'sneak' },
	{ id: 'lift' },
]

/**
 * The pixels last handed to the game, kept per account.
 *
 * A texture can disappear from the wardrobe for reasons outside the launcher —
 * the site is unreachable, a skin list is still loading, the account changed —
 * and the player would then lose the cape or wings they had equipped. Storing
 * the payload here lets the wardrobe and the in-game look be rebuilt from the
 * same record instead of from whatever happens to load first.
 */
export type PersistedLook = {
	skin: string | null
	slim: boolean
	cape: string | null
	wings: string | null
	wingsOpen: boolean
	wingSpeed: number
}

type StoredCosmetics = Record<
	string,
	{
		wingId?: string | null
		wingsOpen?: boolean
		wingSpeed?: number
		capeWave?: number
		localCapeId?: string | null
		animation?: CosmeticAnimation
		armModel?: ArmModel | null
		look?: PersistedLook | null
	}
>

export type CosmeticSelection = {
	wingId: string | null
	wingsOpen: boolean
	wingSpeed: number
	capeWave: number
	/** Standalone cape shown when the account has none equipped. */
	localCapeId: string | null
	animation: CosmeticAnimation
	/** `null` follows the skin's own model until the player picks one. */
	armModel: ArmModel | null
	look: PersistedLook | null
}

const DEFAULT_SELECTION: CosmeticSelection = {
	wingId: null,
	wingsOpen: true,
	wingSpeed: 1,
	capeWave: 1,
	localCapeId: null,
	animation: 'idle',
	armModel: null,
	look: null,
}

/** Signed-out players still get a wardrobe, so their choice needs a home too. */
const OFFLINE_ACCOUNT_KEY = 'offline'

function storageKeyFor(accountId: string | null) {
	return accountId ?? OFFLINE_ACCOUNT_KEY
}

function readStore(): StoredCosmetics {
	try {
		const parsed = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '{}')
		if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {}
		return parsed as StoredCosmetics
	} catch {
		return {}
	}
}

function writeStore(store: StoredCosmetics) {
	try {
		window.localStorage.setItem(STORAGE_KEY, JSON.stringify(store))
	} catch {
		// Storage can be blocked or full; cosmetics simply fall back to defaults.
	}
}

function isAnimation(value: unknown): value is CosmeticAnimation {
	return COSMETIC_ANIMATIONS.some((option) => option.id === value)
}

function isArmModel(value: unknown): value is ArmModel {
	return value === 'SLIM' || value === 'CLASSIC'
}

function normalizeLook(value: PersistedLook | null | undefined): PersistedLook | null {
	if (!value || typeof value !== 'object') return null

	const texture = (candidate: unknown) =>
		typeof candidate === 'string' && candidate ? candidate : null

	return {
		skin: texture(value.skin),
		slim: value.slim === true,
		cape: texture(value.cape),
		wings: texture(value.wings),
		wingsOpen: value.wingsOpen !== false,
		wingSpeed: Number.isFinite(value.wingSpeed) ? Number(value.wingSpeed) : 1,
	}
}

export function readCosmetics(accountId: string | null): CosmeticSelection {
	const stored = readStore()[storageKeyFor(accountId)]
	if (!stored) return { ...DEFAULT_SELECTION, look: null }

	return {
		wingId: stored.wingId ?? null,
		wingsOpen: stored.wingsOpen !== false,
		wingSpeed: Number.isFinite(stored.wingSpeed) ? Number(stored.wingSpeed) : 1,
		capeWave: Number.isFinite(stored.capeWave) ? Number(stored.capeWave) : 1,
		localCapeId: stored.localCapeId ?? null,
		animation: isAnimation(stored.animation) ? stored.animation : 'idle',
		armModel: isArmModel(stored.armModel) ? stored.armModel : null,
		look: normalizeLook(stored.look),
	}
}

/**
 * Saves only the keys it is given.
 *
 * Every cosmetic is written on its own, so equipping wings never rewrites the
 * cape slot and clearing a cape never touches the stored skin.
 */
export function writeCosmetics(accountId: string | null, patch: Partial<CosmeticSelection>) {
	const store = readStore()
	const key = storageKeyFor(accountId)
	const previous = store[key] ?? {}

	store[key] = { ...previous, ...patch }
	writeStore(store)
}

/**
 * Merges texture payloads into the stored look.
 *
 * A key that is absent is left untouched, while an explicit `null` clears it.
 * That distinction is what lets a texture that is still loading keep the saved
 * pixels, and lets "hiçbiri" remove a cape without disturbing the wings.
 */
export function mergeLook(accountId: string | null, patch: Partial<PersistedLook>) {
	const store = readStore()
	const key = storageKeyFor(accountId)
	const previous = store[key] ?? {}
	const look = normalizeLook(previous.look) ?? {
		skin: null,
		slim: false,
		cape: null,
		wings: null,
		wingsOpen: true,
		wingSpeed: 1,
	}

	store[key] = { ...previous, look: { ...look, ...patch } }
	writeStore(store)
}

export function readLook(accountId: string | null): PersistedLook | null {
	return readCosmetics(accountId).look
}

export function wingTextureUrl(wingId: string | null): string | undefined {
	if (!wingId) return undefined
	return BLOCKIUM_WINGS.find((entry) => entry.id === wingId)?.texture
}

/** Capes the renderer can actually wear: a 64x32 cape texture, not a flat badge. */
export function isWearableCape(cape: Cape) {
	return Boolean(cape.texture)
}
