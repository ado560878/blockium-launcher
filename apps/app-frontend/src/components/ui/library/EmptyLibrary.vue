<script setup lang="ts">
import { PlusIcon } from '@modrinth/assets'
import { Button, defineMessages, useVIntl } from '@modrinth/ui'
import { inject } from 'vue'

import blockiumLogo from '@/assets/branding/blockium-logo.png'

const showCreationModal = inject<() => void>('showCreationModal')
const { formatMessage } = useVIntl()

const messages = defineMessages({
	title: {
		id: 'app.library.empty.title',
		defaultMessage: 'No instances yet',
	},
	description: {
		id: 'app.library.empty.description',
		defaultMessage:
			"Still haven't set up an instance? Create one now and continue your Minecraft adventure.",
	},
	create: {
		id: 'app.library.empty.create',
		defaultMessage: 'Create an instance',
	},
})
</script>

<template>
	<div class="empty-library" data-library-page-background>
		<div class="empty-library-inner">
			<img :src="blockiumLogo" alt="" class="empty-library-logo" />
			<h2 class="empty-library-title">{{ formatMessage(messages.title) }}</h2>
			<p class="empty-library-text">{{ formatMessage(messages.description) }}</p>
			<Button
				type="colored"
				color="brand"
				size="lg"
				class="!mt-2 !rounded-xl"
				@click="showCreationModal?.()"
			>
				<PlusIcon />
				{{ formatMessage(messages.create) }}
			</Button>
		</div>
	</div>
</template>

<style scoped>
.empty-library {
	display: flex;
	align-items: center;
	justify-content: center;
	min-height: 100%;
	padding: 2rem 1.5rem 5rem;
}

.empty-library-inner {
	display: flex;
	max-width: 28rem;
	flex-direction: column;
	align-items: center;
	gap: 0.65rem;
	text-align: center;
	animation: empty-rise 0.55s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.empty-library-logo {
	width: 5.5rem;
	height: 5.5rem;
	margin-bottom: 0.35rem;
}

.empty-library-title {
	margin: 0;
	font-size: 1.35rem;
	font-weight: 600;
	line-height: 1.4;
	color: var(--color-text-primary);
}

.empty-library-text {
	margin: 0;
	font-size: 0.95rem;
	line-height: 1.6;
	color: var(--color-text-secondary);
}

@keyframes empty-rise {
	from {
		opacity: 0;
		transform: translateY(14px);
	}
	to {
		opacity: 1;
		transform: translateY(0);
	}
}

</style>
