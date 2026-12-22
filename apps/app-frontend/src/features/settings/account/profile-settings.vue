<template>
	<div v-if="isBlockiumAccount" class="flex flex-col gap-5">
		<div
			class="flex flex-col gap-4 rounded-xl border border-solid border-surface-5 bg-surface-4 p-5 sm:flex-row sm:items-center"
		>
			<Avatar :src="blockiumProfile?.avatar_url ?? undefined" size="72px" :alt="displayName" />
			<div class="min-w-0 flex-1">
				<p class="m-0 flex flex-wrap items-center gap-2 text-lg font-semibold text-contrast">
					<span class="truncate">{{ displayName }}</span>
					<span
						v-if="blockiumProfile?.username && blockiumProfile.username !== displayName"
						class="truncate text-sm font-normal text-secondary"
					>
						@{{ blockiumProfile.username }}
					</span>
				</p>
				<p class="m-0 mt-1 text-sm text-secondary">
					{{ formatMessage(messages.blockiumDescription) }}
				</p>
			</div>
		</div>
		<div class="flex flex-wrap gap-2">
			<Button type="colored" color="brand" @click="openAccountPage">
				<ExternalIcon />
				{{ formatMessage(messages.manageAccount) }}
			</Button>
		</div>
	</div>
	<AccountProfileSettings
		v-else
		:patch-user="patchUser"
		:change-avatar="changeAvatar"
		:delete-avatar="deleteAvatar"
		:get-authenticated-user="getAuthenticatedUser"
		:change-username="openUsernameSettings"
		@profile-link-click="handleProfileLinkClick"
	/>
</template>

<script setup lang="ts">
import type { Labrinth } from '@modrinth/api-client'
import { ExternalIcon } from '@modrinth/assets'
import {
	AccountProfileSettings,
	Avatar,
	Button,
	defineMessages,
	injectAuth,
	injectPageContext,
	useVIntl,
} from '@modrinth/ui'
import { computed, onMounted, ref } from 'vue'

import { config } from '@/config'
import { injectAppSettingsModal } from '@/features/settings/app-settings-modal/context'
import { type BlockiumProfile,getBlockiumProfile } from '@/helpers/mr_auth'
import {
	change_user_avatar,
	delete_user_avatar,
	get_user_profile,
	patch_user,
} from '@/helpers/users'

const settingsModal = injectAppSettingsModal()
const auth = injectAuth()
const { openExternalUrl } = injectPageContext()
const { formatMessage } = useVIntl()

const messages = defineMessages({
	manageAccount: {
		id: 'app.settings.account.manage-account',
		defaultMessage: 'Manage account',
	},
	blockiumDescription: {
		id: 'app.settings.account.blockium-description',
		defaultMessage:
			'Your Blockium account is managed on the website. Open it to change your name or linked services.',
	},
})

const blockiumProfile = ref<BlockiumProfile | null>(null)

const isBlockiumAccount = computed(() => auth.user.value?.id?.startsWith('blockium:') ?? false)
const displayName = computed(
	() => blockiumProfile.value?.name || blockiumProfile.value?.username || auth.user.value?.username || '',
)

onMounted(async () => {
	if (!isBlockiumAccount.value) return
	blockiumProfile.value = await getBlockiumProfile().catch(() => null)
})

function openAccountPage() {
	openExternalUrl(`${config.siteUrl}/hesap`)
}

function openUsernameSettings(): void {
	openExternalUrl(`${config.siteUrl}/hesap`)
}

function handleProfileLinkClick(event: MouseEvent): void {
	if (!settingsModal.close()) {
		event.preventDefault()
	}
}

function patchUser(
	userId: string,
	patch: Partial<Pick<Labrinth.Users.v2.User, 'bio' | 'username'>>,
): Promise<void> {
	return patch_user(userId, patch)
}

async function changeAvatar(userId: string, file: Blob, extension: string): Promise<void> {
	await change_user_avatar(userId, new Uint8Array(await file.arrayBuffer()), extension)
}

function deleteAvatar(userId: string): Promise<void> {
	return delete_user_avatar(userId)
}

function getAuthenticatedUser(): Promise<Labrinth.Users.v3.User> {
	const userId = auth.user.value?.id
	if (!userId) throw new Error('Cannot refresh a signed-out user.')
	return get_user_profile(userId)
}
</script>
