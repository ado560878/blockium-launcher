<template>
	<div
		v-if="isBlockiumAccount"
		class="rounded-xl border border-solid border-surface-5 bg-surface-4 p-5 text-sm text-secondary"
	>
		{{ formatMessage(messages.blockiumSocial) }}
	</div>
	<AccountSocialSettings v-else :get-blocked-users="get_blocked_users" :get-users="getUsers" :unblock-user="unblock_user" />
</template>

<script setup lang="ts">
import type { Labrinth } from '@modrinth/api-client'
import {
	AccountSocialSettings,
	defineMessages,
	injectAuth,
	injectModrinthClient,
	useVIntl,
} from '@modrinth/ui'
import { computed } from 'vue'

import { get_blocked_users, unblock_user } from '@/helpers/users'

const client = injectModrinthClient()
const auth = injectAuth()
const { formatMessage } = useVIntl()

const messages = defineMessages({
	blockiumSocial: {
		id: 'app.settings.account.blockium-social',
		defaultMessage:
			'Social features are not available for Blockium accounts yet.',
	},
})

const isBlockiumAccount = computed(() => auth.user.value?.id?.startsWith('blockium:') ?? false)

function getUsers(userIds: string[]): Promise<Labrinth.Users.v2.User[]> {
	return client.labrinth.users_v2.getMultiple(userIds)
}
</script>
