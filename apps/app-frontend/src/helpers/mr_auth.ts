/**
 * All theseus API calls return serialized values (both return values and errors);
 * So, for example, addDefaultInstance creates a blank instance object, where the Rust struct is serialized,
 *  and deserialized into a usable JS object.
 */
import { invoke } from '@tauri-apps/api/core'

export type ModrinthCredentials = {
	session: string
	expires: string
	user_id: string
	active: boolean
}

export type ModrinthAuthFlow = 'sign-in' | 'sign-up'

export async function login(
	flow: ModrinthAuthFlow = 'sign-in',
	addAccount = false,
): Promise<ModrinthCredentials> {
	return await invoke('plugin:mr-auth|modrinth_login', { flow, addAccount })
}

/**
 * Opens the Blockium website sign-in inside the app and returns the account
 * once the site session has been validated. Returns `null` when the window was
 * closed before finishing.
 */
export async function signInWithBlockium(remember = true): Promise<ModrinthCredentials | null> {
	return await invoke('plugin:mr-auth|blockium_site_login', { remember })
}

/**
 * Signs in with a Blockium website username and password. The site session is
 * validated through `/api/me` and stored as the active launcher account.
 * `remember` false signs the account out on the next launcher start.
 */
export async function signInWithBlockiumPassword(
	username: string,
	password: string,
	remember = true,
): Promise<ModrinthCredentials | null> {
	return await invoke('plugin:mr-auth|blockium_password_login', { username, password, remember })
}

/**
 * Signs out of the Blockium account: revokes the site session and removes the
 * stored launcher credentials. Minecraft instances and settings are kept.
 */
export async function logoutBlockium(): Promise<void> {
	await invoke('plugin:mr-auth|blockium_logout')
}

export type BlockiumProfile = {
	id: string
	username: string
	name?: string | null
	avatar_url?: string | null
	bio?: string | null
	created: string
	role: string
	badges: number
	/** Active or lifetime VIP, as decided by the site. */
	vip?: boolean
	/** `"VIP"` or `"VIP+"`. */
	vip_tier?: string | null
	/** Unix seconds when a timed membership ends; `null` for lifetime VIP. */
	vip_until?: number | null
	vip_lifetime?: boolean
	/** `"discord"` or `"password"`, as recorded by the site. */
	provider?: string | null
}

/**
 * Refreshes the Blockium profile from the site (falling back to the cached
 * copy when offline) and returns `null` when the account was signed out.
 */
export async function getBlockiumProfile(): Promise<BlockiumProfile | null> {
	return await invoke('plugin:mr-auth|blockium_profile')
}

/** Blockium website accounts carry their site profile as the app's `user`. */
type VipCarrier = {
	vip?: unknown
	vip_tier?: unknown
	vipTier?: unknown
	vip_until?: unknown
	vipUntil?: unknown
	vip_lifetime?: unknown
	vipLifetime?: unknown
} | null

type VipDetail = {
	active?: unknown
	tier?: unknown
	lifetime?: unknown
	until?: unknown
	expires_at?: unknown
	expiresAt?: unknown
}

function vipDetailOf(user: VipCarrier): VipDetail | null {
	return user && typeof user.vip === 'object' ? (user.vip as VipDetail) : null
}

function vipUntilSeconds(user: VipCarrier): number | null {
	const detail = vipDetailOf(user)
	const raw = [
		user?.vip_until,
		user?.vipUntil,
		detail?.expires_at,
		detail?.expiresAt,
		detail?.until,
	].find((value) => typeof value === 'number' && value > 0)
	if (typeof raw !== 'number') return null
	// Some endpoints send milliseconds; normalise to seconds.
	return raw > 100_000_000_000 ? Math.floor(raw / 1000) : raw
}

/** Whether the signed-in account currently has VIP on the site. */
export function isVipProfile(user: unknown): boolean {
	const account = user as VipCarrier
	if (!account) return false
	const detail = vipDetailOf(account)
	if (account.vip === true || detail?.active === true) return true
	if (account.vip_lifetime === true || account.vipLifetime === true || detail?.lifetime === true) {
		return true
	}
	const until = vipUntilSeconds(account)
	return until !== null && until * 1000 > Date.now()
}

/** `"VIP"` or `"VIP+"` for a VIP account, otherwise `null`. */
export function vipTierOf(user: unknown): string | null {
	if (!isVipProfile(user)) return null
	const account = user as VipCarrier
	const detail = vipDetailOf(account)
	const tier = [account?.vip_tier, account?.vipTier, detail?.tier].find(
		(value) => typeof value === 'string' && value.length > 0,
	)
	return typeof tier === 'string' ? tier : 'VIP'
}

/** A cape owned by the Blockium website account. */
export type BlockiumCape = {
	id: number
	name: string
	url: string
	/** Site capes can be limited to VIP members; the site rejects others. */
	vipOnly?: boolean
	equipped: boolean
}

/** Reads the website account's capes so the launcher shows the site's list. */
export async function getBlockiumCapes(): Promise<BlockiumCape[]> {
	return await invoke('plugin:mr-auth|blockium_capes')
}

/**
 * Equips a website cape, or clears the equipped cape when `capeId` is `null`.
 * Returns the site's updated list.
 */
export async function setBlockiumCape(capeId: number | null): Promise<BlockiumCape[]> {
	return await invoke('plugin:mr-auth|set_blockium_cape', { capeId })
}

/** Cape worn in the published look: site gallery, bundled local or bundled VIP. */
export type BlockiumCosmeticsCape = {
	kind: 'site' | 'local' | 'vip'
	id: string
	name: string
	/** 64x32 cape texture as `data:image/png;base64,...`; other launchers download it. */
	texture?: string | null
}

export type BlockiumCosmeticsWings = {
	id: string
	name: string
	/** 128x128 wing atlas as `data:image/png;base64,...`; other launchers download it. */
	texture?: string | null
}

/** Worn look published to the site so other app players can see it in game. */
export type BlockiumCosmeticsPayload = {
	/** Minecraft username the other players' clients will draw this look on. */
	player: string | null
	/** `data:image/png;base64,...` (64x64 or 64x32) or `null`. */
	skin: string | null
	slim: boolean
	cape: BlockiumCosmeticsCape | null
	wings: BlockiumCosmeticsWings | null
	wingsOpen: boolean
	wingSpeed: number
}

/** A player who published a look through the Blockium app (`GET /api/cosmetics`). */
export type BlockiumPlayer = {
	id: string
	username: string
	name: string
	avatarUrl?: string | null
	provider?: string | null
	vip?: boolean
	vipTier?: string | null
	slim?: boolean
	hasSkin?: boolean
	skinUrl?: string | null
	cape?: BlockiumCosmeticsCape | null
	wings?: BlockiumCosmeticsWings | null
	updatedAt?: number
}

/** Publishes the active account's worn skin, cape and wings to the site. */
export async function publishBlockiumCosmetics(payload: BlockiumCosmeticsPayload): Promise<void> {
	await invoke('plugin:mr-auth|blockium_publish_cosmetics', { payload })
}

/** Lists the players who use the Blockium app and their published looks. */
export async function getBlockiumPlayers(): Promise<BlockiumPlayer[]> {
	return await invoke('plugin:mr-auth|blockium_players')
}

/** Returns a player's published skin texture as a `data:` URL. */
export async function getBlockiumPlayerSkin(playerId: string): Promise<string> {
	return await invoke('plugin:mr-auth|blockium_player_skin', { playerId })
}

export async function logout(): Promise<void> {
	return await invoke('plugin:mr-auth|logout')
}

export async function get(): Promise<ModrinthCredentials | null> {
	return await invoke('plugin:mr-auth|get')
}

export async function getAll(): Promise<ModrinthCredentials[]> {
	return await invoke('plugin:mr-auth|get_all')
}

export async function setActive(userId: string): Promise<void> {
	return await invoke('plugin:mr-auth|set_active', { userId })
}

export async function removeUser(
	userId: string,
	initialSessionValidationFailed = false,
): Promise<void> {
	return await invoke('plugin:mr-auth|remove_account', { userId, initialSessionValidationFailed })
}

export async function cancelLogin(): Promise<void> {
	return await invoke('plugin:mr-auth|cancel_modrinth_login')
}
