import { watch } from 'vue'

import { get_default_user } from '@/helpers/auth'
import { readLook } from '@/helpers/blockium-cosmetics'
import { publishSavedCosmetics } from '@/helpers/blockium-cosmetics-publish'
import { saveMinecraftLook } from '@/platform/app-lib/skins/looks'

/**
 * Publishes the saved look to the game at startup and on every account switch.
 *
 * The appearance page writes the look whenever a cosmetic changes, but a player
 * can launch without visiting it — right after a restart, for example. This
 * runs once per account so the file the cosmetics mod reads is always in place,
 * and it only ever publishes the account that is signed in, so textures never
 * carry over from the previous one.
 *
 * `accountId` returns `undefined` while the stored login is still being read, so
 * startup does not publish an empty look before the account is known.
 */
export function useCosmeticLookSync(accountId: () => string | null | undefined) {
	let published: string | null | undefined

	async function publish() {
		const current = accountId()
		if (current === undefined || published === current) return
		published = current

		const look = readLook(current)
		if (!look) return

		const user = await get_default_user().catch(() => null)
		const player = user?.profile?.name
		if (!player) return

		await saveMinecraftLook({ player, ...look }).catch(() => {})
		// Uygulamayı kullanan diğer oyuncular bu görünümü oyun içinde görsün.
		await publishSavedCosmetics(current, player).catch(() => {})
	}

	watch(accountId, publish, { immediate: true })
}
