import { siteOrigin } from '@/helpers/site-origin'

const trimTrailingSlash = (url: string) => url.replace(/\/$/, '')

const labrinthBaseUrl = trimTrailingSlash(
	import.meta.env.MODRINTH_API_BASE_URL || 'https://api.modrinth.com',
)
const archonBaseUrl = trimTrailingSlash(
	import.meta.env.MODRINTH_ARCHON_BASE_URL || 'https://archon.modrinth.com',
)
const sharedInstancesBaseUrl = trimTrailingSlash(
	import.meta.env.SHARED_INSTANCES_API_BASE_URL || 'https://shared-instances.modrinth.com',
)

export const config = {
	/** Resolved at access time so the runtime site override applies everywhere. */
	get siteUrl(): string {
		return siteOrigin()
	},
	stripePublishableKey:
		import.meta.env.VITE_STRIPE_PUBLISHABLE_KEY || '',
	labrinthBaseUrl,
	archonBaseUrl,
	sharedInstancesBaseUrl,
}
