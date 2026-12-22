import { isVipProfile, vipTierOf, type BlockiumProfile } from '@/helpers/mr_auth'

/** Display-ready snapshot of the signed-in Blockium account for the title bar. */
export type BlockiumAccountSummary = {
	name: string
	username: string
	avatarUrl: string | null
	/** `"discord"` or `"password"`; decides which avatar the account menu shows. */
	provider: string | null
	role: string | null
	bio: string | null
	created: string | null
	vip: boolean
	vipTier: string | null
	vipLifetime: boolean
	/** Unix seconds when a timed membership ends. */
	vipUntil: number | null
}

function toSeconds(value: unknown): number | null {
	if (typeof value !== 'number' || !Number.isFinite(value) || value <= 0) return null
	return value > 100_000_000_000 ? Math.floor(value / 1000) : value
}

export function blockiumAccountSummary(user: unknown): BlockiumAccountSummary | null {
	if (!user || typeof user !== 'object') return null
	const profile = user as Partial<BlockiumProfile> & { username?: string; name?: string | null }
	const username = String(profile.username || '').trim()
	const name = String(profile.name || username || '').trim()
	if (!name && !username) return null

	const vip = isVipProfile(profile)
	const lifetime = vip && profile.vip_lifetime === true
	const until = toSeconds(profile.vip_until)

	return {
		name: name || username,
		username,
		avatarUrl: typeof profile.avatar_url === 'string' && profile.avatar_url.trim() ? profile.avatar_url : null,
		provider: typeof profile.provider === 'string' && profile.provider.trim() ? profile.provider : null,
		role: typeof profile.role === 'string' && profile.role.trim() ? profile.role : null,
		bio: typeof profile.bio === 'string' && profile.bio.trim() ? profile.bio : null,
		created: typeof profile.created === 'string' && profile.created.trim() ? profile.created : null,
		vip,
		vipTier: vip ? vipTierOf(profile) || 'VIP' : null,
		vipLifetime: lifetime,
		vipUntil: vip && !lifetime ? until : null,
	}
}
