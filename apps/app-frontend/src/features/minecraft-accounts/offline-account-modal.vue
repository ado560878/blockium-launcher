<template>
	<NewModal
		ref="modal"
		:header="formatMessage(messages.header)"
		max-width="480px"
		@show="onShow"
		@hide="onHide"
	>
		<div class="flex flex-col gap-4">
			<Admonition type="info" :header="formatMessage(messages.noticeHeader)">
				{{ formatMessage(messages.notice) }}
			</Admonition>

			<div class="flex flex-col gap-2">
				<label for="offline-username" class="font-medium text-contrast">
					{{ formatMessage(messages.usernameLabel) }}
				</label>
				<Input
					id="offline-username"
					v-model="username"
					:placeholder="formatMessage(messages.usernamePlaceholder)"
					:maxlength="16"
					autocomplete="off"
					autocapitalize="off"
					autocorrect="off"
					:spellcheck="false"
					:error="!!error"
					@keydown.enter="submit"
				/>
				<p v-if="error" class="m-0 text-sm text-red">{{ error }}</p>
				<p v-else class="m-0 text-sm text-secondary">
					{{ formatMessage(messages.usernameHint) }}
				</p>
			</div>
		</div>

		<template #actions>
			<div class="flex justify-end gap-2">
				<Button :disabled="creating" @click="modal?.hide()">
					{{ formatMessage(messages.cancel) }}
				</Button>
				<Button type="colored" color="brand" :disabled="creating || !canSubmit" @click="submit">
					<SpinnerIcon v-if="creating" class="animate-spin" />
					<LogInIcon v-else />
					{{ formatMessage(messages.create) }}
				</Button>
			</div>
		</template>
	</NewModal>
</template>

<script setup lang="ts">
import { LogInIcon, SpinnerIcon } from '@modrinth/assets'
import {
	Admonition,
	Button,
	defineMessages,
	injectNotificationManager,
	Input,
	NewModal,
	useVIntl,
} from '@modrinth/ui'
import { computed, ref } from 'vue'

import { create_offline_account } from '@/helpers/auth'

const emit = defineEmits<{
	created: [id: string]
}>()

const { formatMessage } = useVIntl()
const { handleError } = injectNotificationManager()

const messages = defineMessages({
	header: {
		id: 'minecraft-account.offline.header',
		defaultMessage: 'Add offline account',
	},
	noticeHeader: {
		id: 'minecraft-account.offline.notice-header',
		defaultMessage: 'Local account only',
	},
	notice: {
		id: 'minecraft-account.offline.notice',
		defaultMessage:
			'Offline accounts are stored on this computer and never contact Microsoft or Mojang. They work in singleplayer and on servers with online-mode disabled, and can’t join the official Minecraft servers.',
	},
	usernameLabel: {
		id: 'minecraft-account.offline.username-label',
		defaultMessage: 'Username',
	},
	usernamePlaceholder: {
		id: 'minecraft-account.offline.username-placeholder',
		defaultMessage: 'Steve',
	},
	usernameHint: {
		id: 'minecraft-account.offline.username-hint',
		defaultMessage: '3 to 16 characters. Letters, numbers and underscores only.',
	},
	usernameInvalidLength: {
		id: 'minecraft-account.offline.username-invalid-length',
		defaultMessage: 'Username must be between 3 and 16 characters.',
	},
	usernameInvalidCharacters: {
		id: 'minecraft-account.offline.username-invalid-characters',
		defaultMessage: 'Username may only contain letters, numbers and underscores.',
	},
	usernameTaken: {
		id: 'minecraft-account.offline.username-taken',
		defaultMessage: 'An account with this username already exists.',
	},
	createFailed: {
		id: 'minecraft-account.offline.create-failed',
		defaultMessage: 'Could not create the offline account.',
	},
	cancel: {
		id: 'minecraft-account.offline.cancel',
		defaultMessage: 'Cancel',
	},
	create: {
		id: 'minecraft-account.offline.create',
		defaultMessage: 'Create account',
	},
})

const modal = ref<InstanceType<typeof NewModal>>()
const username = ref('')
const error = ref('')
const creating = ref(false)

const canSubmit = computed(() => username.value.trim().length > 0)

function onShow() {
	username.value = ''
	error.value = ''
	creating.value = false
}

function onHide() {
	creating.value = false
}

function validate(value: string): string | null {
	if (value.length < 3 || value.length > 16) {
		return formatMessage(messages.usernameInvalidLength)
	}

	if (!/^[A-Za-z0-9_]+$/.test(value)) {
		return formatMessage(messages.usernameInvalidCharacters)
	}

	return null
}

async function submit() {
	if (creating.value) return

	const value = username.value.trim()
	const validationError = validate(value)

	if (validationError) {
		error.value = validationError
		return
	}

	creating.value = true

	try {
		const account = await create_offline_account(value)
		error.value = ''
		modal.value?.hide()
		emit('created', account.profile.id)
	} catch (err) {
		const message =
			typeof err === 'string' ? err : ((err as { message?: string })?.message ?? '')

		if (message.toLowerCase().includes('already exists')) {
			error.value = formatMessage(messages.usernameTaken)
		} else {
			error.value = formatMessage(messages.createFailed)
			handleError(err)
		}
	} finally {
		creating.value = false
	}
}

function show() {
	modal.value?.show()
}

defineExpose({
	show,
})
</script>
