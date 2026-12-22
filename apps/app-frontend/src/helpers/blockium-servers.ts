/**
 * Reads the server list published from the Blockium website admin panel.
 * The website stores the display name, address, tag, sort order and icon;
 * the launcher only reads `published` entries and keeps the site ordering.
 */
import { fetch as tauriFetch } from '@tauri-apps/plugin-http'

import { config } from '@/config'

export type BlockiumServer = {
	id: number
	name: string
	address: string
	tag: string
	sortOrder: number
	iconUrl: string | null
	description: string | null
}

type LauncherServerPayload = {
	servers?: {
		id?: number
		name?: string
		address?: string
		tag?: string
		sortOrder?: number
		sort_order?: number
		iconUrl?: string
		icon_url?: string
		description?: string | null
	}[]
}

function normalizeServer(entry: NonNullable<LauncherServerPayload['servers']>[number]) {
	const address = entry.address?.trim()
	if (!address) return null

	return {
		id: entry.id ?? 0,
		name: entry.name?.trim() || address,
		address,
		tag: entry.tag?.trim() ?? '',
		sortOrder: entry.sortOrder ?? entry.sort_order ?? 0,
		iconUrl: (entry.iconUrl ?? entry.icon_url ?? '').trim() || null,
		description: entry.description?.trim() || null,
	} satisfies BlockiumServer
}

/**
 * Fetches the published servers. `null` means the list could not be read, which
 * the page shows as an offline state instead of an empty list.
 */
export async function fetchBlockiumServers(): Promise<BlockiumServer[] | null> {
	try {
		const response = await tauriFetch(`${config.siteUrl}/api/launcher/servers`)
		if (!response.ok) return null

		const payload = (await response.json()) as LauncherServerPayload
		const servers = (payload.servers ?? [])
			.map(normalizeServer)
			.filter((server): server is BlockiumServer => server !== null)
			.sort((left, right) => left.sortOrder - right.sortOrder || left.name.localeCompare(right.name))

		return servers
	} catch {
		return null
	}
}
