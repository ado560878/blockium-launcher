<script setup lang="ts">
import { CircleSlashIcon, ImportIcon, PlusIcon } from '@modrinth/assets'
import { Button, defineMessages, IntlFormatted, SplitButton, useVIntl } from '@modrinth/ui'
import { computed, inject, onMounted, onUnmounted, ref } from 'vue'

import blockiumLogo from '@/assets/branding/blockium-logo.png'

const showCreationModal = inject<() => void>('showCreationModal')
const showImportModal = inject<() => void>('showImportModal')

const emit = defineEmits<{
	skip: []
}>()

const { formatMessage } = useVIntl()

const messages = defineMessages({
	description: {
		id: 'app.welcome-screen.description',
		defaultMessage:
			"Still haven't set up an instance? Create one now and continue your Minecraft adventure.",
	},
	createInstance: {
		id: 'app.welcome-screen.create-instance',
		defaultMessage: 'Create an instance',
	},
	moreOptions: {
		id: 'app.welcome-screen.more-options',
		defaultMessage: 'More options',
	},
	skip: {
		id: 'app.welcome-screen.skip',
		defaultMessage: 'Skip',
	},
	quickCreateHint: {
		id: 'app.welcome-screen.quick-create-hint',
		defaultMessage: 'Press <shortcut>N</shortcut> to quick create an instance',
	},
	importPrompt: {
		id: 'app.welcome-screen.import-prompt',
		defaultMessage: 'Escaping another launcher?',
	},
	importFromLauncher: {
		id: 'app.welcome-screen.import-from-launcher',
		defaultMessage: 'Import from launcher',
	},
})

const offline = ref(!navigator.onLine)

const createOptions = computed(() => [
	{
		id: 'skip',
		label: formatMessage(messages.skip),
		icon: CircleSlashIcon,
		action: () => emit('skip'),
	},
])

function handleOffline() {
	offline.value = true
}

function handleOnline() {
	offline.value = false
}

function handleQuickCreate(event: KeyboardEvent) {
	const target = event.target as HTMLElement | null
	if (
		event.key.toLowerCase() !== 'n' ||
		event.repeat ||
		event.metaKey ||
		event.ctrlKey ||
		event.altKey ||
		target?.isContentEditable ||
		['INPUT', 'TEXTAREA', 'SELECT'].includes(target?.tagName ?? '')
	) {
		return
	}

	if (!offline.value) {
		event.preventDefault()
		showCreationModal?.()
	}
}

onMounted(() => {
	window.addEventListener('offline', handleOffline)
	window.addEventListener('online', handleOnline)
	window.addEventListener('keydown', handleQuickCreate)
})

onUnmounted(() => {
	window.removeEventListener('offline', handleOffline)
	window.removeEventListener('online', handleOnline)
	window.removeEventListener('keydown', handleQuickCreate)
})
</script>

<template>
	<div class="welcome-screen flex flex-col min-h-full px-6 pb-6 pt-10">
		<div class="relative flex grow items-center justify-center">
			<div class="relative isolate flex flex-col items-center gap-6">
				<img
					:src="blockiumLogo"
					alt=""
					class="welcome-logo pointer-events-none select-none"
					draggable="false"
				/>
				<p class="welcome-text">
					{{ formatMessage(messages.description) }}
				</p>
				<div class="flex w-72 flex-col items-center gap-4">
					<SplitButton
						type="colored"
						color="brand"
						size="lg"
						class="!shadow-none"
						:options="createOptions"
						:menu-label="formatMessage(messages.moreOptions)"
						:primary-disabled="offline"
						@click="showCreationModal?.()"
					>
						<PlusIcon />
						{{ formatMessage(messages.createInstance) }}
					</SplitButton>
					<span class="flex items-center gap-1 text-sm leading-5 text-secondary">
						<IntlFormatted :message-id="messages.quickCreateHint">
							<template #shortcut="{ children }">
								<kbd
									class="inline-flex h-5 min-w-5 items-center justify-center rounded-md border border-solid border-surface-5 bg-button-bg px-1 text-xs font-normal leading-4 text-primary"
								>
									<component :is="() => children" />
								</kbd>
							</template>
						</IntlFormatted>
					</span>
				</div>
			</div>
		</div>
		<div
			class="flex flex-col h-max items-center justify-end gap-4 text-sm leading-5 text-secondary"
		>
			<span class="whitespace-nowrap">{{ formatMessage(messages.importPrompt) }}</span>
			<Button size="lg" class="!font-medium" :disabled="offline" @click="showImportModal?.()">
				<ImportIcon />
				{{ formatMessage(messages.importFromLauncher) }}
			</Button>
		</div>
	</div>
</template>

<style scoped>
.welcome-logo {
	width: 8.75rem;
	height: 8.75rem;
}

.welcome-text {
	margin: 0;
	max-width: 30rem;
	text-align: center;
	font-size: 1rem;
	line-height: 1.6;
	color: var(--color-text-secondary);
	text-wrap: balance;
}

@keyframes welcome-float {
	0%,
	100% {
		transform: translateY(0);
	}
	50% {
		transform: translateY(-8px);
	}
}

@media (max-height: 700px) {
	.welcome-logo {
		width: 6.5rem;
		height: 6.5rem;
	}
}

@media (prefers-reduced-motion: reduce) {
	.welcome-logo {
		animation: none;
	}
}
</style>
