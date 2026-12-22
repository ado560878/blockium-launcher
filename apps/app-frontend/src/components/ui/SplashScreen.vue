<template>
	<Transition name="splash-fade" @after-leave="onAfterLeave">
		<div v-if="!doneLoading" class="splash-screen" :class="`${theme.active}-mode`">
			<div class="splash-backdrop" data-tauri-drag-region></div>
			<div class="splash-mesh" data-tauri-drag-region></div>

			<div class="splash-content" data-tauri-drag-region>
				<div class="emblem" data-tauri-drag-region>
					<img :src="blockiumLogo" alt="" class="emblem-mark" data-tauri-drag-region />
				</div>

				<div class="brand" data-tauri-drag-region>
					<span class="brand-name">Blockium</span>
				</div>

				<p class="brand-tagline" data-tauri-drag-region>
					{{ formatMessage(messages.tagline) }}
				</p>

				<div class="loader" data-tauri-drag-region>
					<div class="loader-track">
						<div class="loader-fill" :style="{ width: `${progress}%` }"></div>
					</div>
					<div class="loader-meta">
						<span class="loader-status">
							{{ message ?? formatMessage(messages.preparing) }}
						</span>
						<span class="loader-percent">{{ Math.round(progress) }}%</span>
					</div>
				</div>
			</div>
		</div>
	</Transition>
</template>

<script setup>
import { defineMessages, injectLoadingState, useVIntl } from '@modrinth/ui'
import { computed, onMounted, ref, watch } from 'vue'

import blockiumLogo from '@/assets/branding/blockium-logo.png'
import { useAppEvent } from '@/composables/use-app-event'
import { useTheme } from '@/composables/use-theme.ts'
import { debugStartup } from '@/helpers/startup-debug'

const theme = useTheme()
const { formatMessage } = useVIntl()

const messages = defineMessages({
	movingAppDirectory: {
		id: 'app.splash.moving-app-directory',
		defaultMessage: 'Moving your app directory...',
	},
	tagline: {
		id: 'app.splash.tagline',
		defaultMessage: 'Minecraft, reimagined',
	},
	preparing: {
		id: 'app.splash.preparing',
		defaultMessage: 'Preparing',
	},
})

const doneLoading = ref(false)
const loadingProgress = ref(0)
const directoryMoveFraction = ref(null)

const progress = computed(() =>
	directoryMoveFraction.value === null
		? Math.min(loadingProgress.value, 100)
		: directoryMoveFraction.value * 100,
)
const message = computed(() =>
	directoryMoveFraction.value === null ? null : formatMessage(messages.movingAppDirectory),
)

const MIN_DISPLAY_MS = 2000
const mountedAt = Date.now()

const loading = injectLoadingState()
onMounted(() => debugStartup('Splash mounted'))

function onAfterLeave() {
	debugStartup('Splash fade completed', { displayedMs: Date.now() - mountedAt })
	loading.setEnabled(true)
}

watch(
	[loading.barEnabled, loading.pending],
	([barEnabled, pending]) => {
		debugStartup('Splash loading state changed', { barEnabled, pending })
		if (barEnabled) {
			return
		}

		if (pending) {
			loadingProgress.value = 0
			fakeLoadingIncrease()
			return
		}

		const elapsed = Date.now() - mountedAt
		const delay = Math.max(0, MIN_DISPLAY_MS - elapsed)
		debugStartup('Splash dismissal scheduled', { delayMs: delay, displayedMs: elapsed })

		setTimeout(() => {
			if (loading.pending.value) {
				debugStartup('Splash dismissal deferred: new loading work')
				return
			}
			loadingProgress.value = 100
			setTimeout(() => {
				doneLoading.value = true
				debugStartup('Splash fade started', { displayedMs: Date.now() - mountedAt })
			}, 260)
		}, delay)
	},
	{ immediate: true },
)

function fakeLoadingIncrease() {
	if (loadingProgress.value < 92) {
		setTimeout(() => {
			loadingProgress.value += 1.6
			fakeLoadingIncrease()
		}, 24)
	}
}

useAppEvent('loading', (e) => {
	if (e.event.type === 'directory_move') {
		directoryMoveFraction.value = e.fraction ?? null
	}
})
</script>

<style scoped lang="scss">
.splash-screen {
	position: fixed;
	inset: 0;
	z-index: 10000;
	overflow: hidden;
	display: flex;
	align-items: center;
	justify-content: center;

	--splash-bg: #0a0c10;
	--splash-blue: #2b8fff;
	--splash-text: #ffffff;
	--splash-muted: rgba(201, 207, 216, 0.65);
	--splash-track: rgba(255, 255, 255, 0.08);
	--splash-grid: rgba(255, 255, 255, 0.035);

	&.light-mode {
		--splash-bg: #f1f2f4;
		--splash-text: #0b1220;
		--splash-muted: rgba(29, 44, 72, 0.6);
		--splash-track: rgba(0, 0, 0, 0.08);
		--splash-grid: rgba(0, 0, 0, 0.035);
	}

	background: var(--splash-bg);
}

.splash-fade-leave-active {
	transition: opacity 0.4s ease;
}

.splash-fade-leave-to {
	opacity: 0;
}

.splash-backdrop {
	position: absolute;
	inset: 0;
	background: var(--splash-bg);
	pointer-events: none;
}

.splash-mesh {
	position: absolute;
	inset: -20%;
	background-image:
		linear-gradient(var(--splash-grid) 1px, transparent 1px),
		linear-gradient(90deg, var(--splash-grid) 1px, transparent 1px);
	background-size: 64px 64px;
	mask-image: radial-gradient(ellipse at 50% 45%, rgba(0, 0, 0, 0.9), transparent 70%);
	pointer-events: none;
}

.splash-content {
	position: relative;
	z-index: 2;
	display: flex;
	flex-direction: column;
	align-items: center;
	gap: 1.1rem;
	animation: content-in 0.55s ease-out both;
}

.emblem {
	position: relative;
	display: flex;
	align-items: center;
	justify-content: center;
	margin-bottom: 0.25rem;
}

.emblem-mark {
	position: relative;
	width: 6.5rem;
	height: 6.5rem;
	animation: mark-in 0.6s ease-out both;
}

.brand {
	position: relative;
	font-size: 2.1rem;
	font-weight: 700;
	line-height: 1;
	letter-spacing: 0.02em;
	color: var(--splash-text);
	animation: brand-in 0.6s ease-out 0.08s both;
}

.brand-tagline {
	margin: 0;
	font-size: 0.78rem;
	letter-spacing: 0.16em;
	text-transform: uppercase;
	color: var(--splash-muted);
	animation: brand-in 0.6s ease-out 0.16s both;
}

.loader {
	display: flex;
	flex-direction: column;
	gap: 0.55rem;
	width: 17rem;
	margin-top: 1.1rem;
	animation: brand-in 0.6s ease-out 0.24s both;
}

.loader-track {
	position: relative;
	height: 3px;
	border-radius: 9999px;
	background: var(--splash-track);
	overflow: hidden;
}

.loader-fill {
	height: 100%;
	border-radius: inherit;
	background: var(--splash-blue);
	transition: width 0.4s ease;
}

.loader-meta {
	display: flex;
	align-items: center;
	justify-content: space-between;
	font-size: 0.7rem;
	letter-spacing: 0.08em;
	text-transform: uppercase;
	color: var(--splash-muted);
}

.loader-percent {
	font-variant-numeric: tabular-nums;
	color: var(--splash-muted);
}

@keyframes content-in {
	from {
		opacity: 0;
		transform: translateY(10px);
	}
	to {
		opacity: 1;
		transform: translateY(0);
	}
}

@keyframes mark-in {
	from {
		opacity: 0;
		transform: scale(0.92);
	}
	to {
		opacity: 1;
		transform: scale(1);
	}
}

@keyframes brand-in {
	from {
		opacity: 0;
		transform: translateY(6px);
	}
	to {
		opacity: 1;
		transform: translateY(0);
	}
}

</style>
