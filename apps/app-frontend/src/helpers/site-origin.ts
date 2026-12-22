/**
 * Blockium site origin. The compiled default (`MODRINTH_URL` / production
 * domain) can be overridden at runtime by the launcher's Rust side
 * (`BLOCKIUM_SITE_URL`), so the same build can talk to the local preview site.
 */
import { invoke } from '@tauri-apps/api/core'

const trimTrailingSlash = (url: string) => url.replace(/\/$/, '')

const compiledOrigin = trimTrailingSlash(
	import.meta.env.MODRINTH_URL || 'https://blockium.com.tr',
)

type SiteOriginGlobal = typeof globalThis & { __BLOCKIUM_SITE_URL__?: unknown }

let resolvedOrigin = compiledOrigin

function globalOverride(): string | null {
	const value = (globalThis as SiteOriginGlobal).__BLOCKIUM_SITE_URL__
	return typeof value === 'string' && value.trim() ? trimTrailingSlash(value.trim()) : null
}

/** Current Blockium site origin (no trailing slash). */
export function siteOrigin(): string {
	return globalOverride() ?? resolvedOrigin
}

/**
 * Asks the Rust side which site origin it uses (`BLOCKIUM_SITE_URL` or the
 * compiled default). Called once before the Vue app mounts; failures keep the
 * compiled default so the browser-only preview keeps working.
 */
export async function initSiteOrigin(): Promise<void> {
	try {
		const value = await invoke<string>('plugin:mr-auth|blockium_site_origin')
		if (typeof value === 'string' && value.trim()) {
			resolvedOrigin = trimTrailingSlash(value.trim())
		}
	} catch {
		// Not running inside Tauri (or an older backend): keep the compiled origin.
	}
}
