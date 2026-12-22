<template>
	<NewModal
		ref="modal"
		:header="formatMessage(messages.header)"
		:on-hide="handleHide"
		no-padding
		max-width="548px"
		width="100%"
	>
		<div class="flex w-full flex-col gap-6 p-6">
			<div class="flex flex-col gap-2 px-3">
				<h2 class="m-0 text-xl font-semibold leading-7 text-contrast">
					{{ formatMessage(messages.signInHeading) }}
				</h2>
				<p class="m-0 text-base leading-6 text-primary">
					{{ formatMessage(messages.description) }}
				</p>
			</div>

			<div class="flex flex-col gap-6">
				<div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
					<Button type="outlined" class="w-full" native-type="button" @click="modal?.hide()">
						<XIcon aria-hidden="true" />
						{{ formatMessage(commonMessages.cancelButton) }}
					</Button>
					<Button
						type="colored"
						color="brand"
						class="w-full"
						native-type="button"
						:disabled="signingIn"
						@click="openSite"
					>
						<SpinnerIcon v-if="signingIn" class="animate-spin" aria-hidden="true" />
						<LogInIcon v-else aria-hidden="true" />
						{{ formatMessage(messages.signInButton) }}
					</Button>
				</div>
			</div>
		</div>
	</NewModal>
</template>

<script setup lang="ts">
import { LogInIcon, SpinnerIcon, XIcon } from '@modrinth/assets'
import { Button, commonMessages, defineMessages, NewModal, useVIntl } from '@modrinth/ui'
import { ref } from 'vue'

import { openExternalUrl } from '@/platform/external-links'

const props = defineProps<{
	requestAuth?: () => Promise<boolean>
}>()

const { formatMessage } = useVIntl()
const modal = ref<InstanceType<typeof NewModal>>()
const signingIn = ref(false)

function show(event?: MouseEvent) {
	modal.value?.show(event)
	return Promise.resolve(false)
}

function showSigningIn(_flow?: unknown, _addAccount?: boolean, event?: MouseEvent) {
	return show(event)
}

function handleHide() {
	modal.value?.hide()
}

async function openSite() {
	// The host app owns the real in-app sign-in. Only fall back to opening the
	// website when no handler was provided.
	if (!props.requestAuth) {
		void openExternalUrl('https://blockium.com.tr/')
		modal.value?.hide()
		return
	}

	signingIn.value = true
	try {
		await props.requestAuth()
		modal.value?.hide()
	} finally {
		signingIn.value = false
	}
}

const messages = defineMessages({
	header: {
		id: 'modal.modrinth-account-required.header',
		defaultMessage: 'Account required',
	},
	signInHeading: {
		id: 'modal.modrinth-account-required.sign-in-heading',
		defaultMessage: 'Sign in to a Blockium account',
	},
	description: {
		id: 'modal.modrinth-account-required.description',
		defaultMessage:
			"You'll need to sign into your Blockium account before you can use this feature.",
	},
	signInButton: {
		id: 'modal.modrinth-account-required.sign-in-button',
		defaultMessage: 'Sign in with Blockium',
	},
})

defineExpose({ show, showSigningIn })
</script>
