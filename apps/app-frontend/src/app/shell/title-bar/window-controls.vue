<template>
	<Teleport to="body">
		<section
			v-if="showControls"
			ref="controlsEl"
			class="window-controls pointer-events-auto fixed top-0 right-0 z-[10001] flex h-12 items-center gap-1.5 rounded-bl-2xl px-1.5"
			data-tauri-drag-region-exclude
		>
			<IconButton
				type="quiet"
				label="Minimize window"
				class="window-control-button relative before:absolute before:-inset-y-[9px] before:-inset-x-[6px] before:content-['']"
				@click="getCurrentWindow().minimize()"
			>
				<MinimizeIcon class="size-4" />
			</IconButton>
			<IconButton
				type="quiet"
				label="Toggle maximize window"
				class="window-control-button relative before:absolute before:-inset-y-[9px] before:-inset-x-[6px] before:content-['']"
				@click="getCurrentWindow().toggleMaximize()"
			>
				<RestoreIcon v-if="isMaximized" class="size-4" />
				<MaximizeIcon v-else class="size-4" />
			</IconButton>
			<IconButton
				type="quiet"
				label="Close window"
				class="window-control-button window-control-button--close relative before:absolute before:-inset-y-[9px] before:-left-[6px] before:-right-[9px] before:content-['']"
				@click="handleClose"
			>
				<XIcon class="size-4" />
			</IconButton>
		</section>
	</Teleport>
</template>

<script setup>
import { MaximizeIcon, MinimizeIcon, RestoreIcon, XIcon } from '@modrinth/assets'
import { IconButton } from '@modrinth/ui'
import { getCurrentWindow } from '@tauri-apps/api/window'
import { saveWindowState, StateFlags } from '@tauri-apps/plugin-window-state'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'

import { useAppSettings } from '@/composables/use-app-settings.ts'
import { get as getSettings } from '@/helpers/settings.ts'
import { getOS } from '@/helpers/utils.js'

const appSettings = useAppSettings()

const nativeDecorations = ref(true)
const isMaximized = ref(false)
const os = ref('')
const controlsEl = ref(null)

const alwaysShowAppControls = computed(() => appSettings.getFeatureFlag('always_show_app_controls'))

const showControls = computed(
	() =>
		alwaysShowAppControls.value ||
		(!nativeDecorations.value && (os.value === 'Windows' || os.value === 'Linux')),
)

function setWindowControlsWidth(width) {
	document.documentElement.style.setProperty('--window-controls-width', `${width}px`)
}

let resizeObserver
watch(controlsEl, (el) => {
	resizeObserver?.disconnect()
	resizeObserver = undefined
	if (!el) {
		setWindowControlsWidth(0)
		return
	}

	resizeObserver = new ResizeObserver(() => {
		setWindowControlsWidth(el.getBoundingClientRect().width)
	})
	resizeObserver.observe(el)
	setWindowControlsWidth(el.getBoundingClientRect().width)
})

onMounted(async () => {
	os.value = await getOS()

	const settings = await getSettings()
	nativeDecorations.value = settings.native_decorations

	if (os.value !== 'MacOS') {
		await getCurrentWindow().setDecorations(nativeDecorations.value)
	}

	isMaximized.value = await getCurrentWindow().isMaximized()

	const unlisten = await getCurrentWindow().onResized(async () => {
		isMaximized.value = await getCurrentWindow().isMaximized()
	})

	onUnmounted(() => {
		unlisten()
	})
})

onUnmounted(() => {
	resizeObserver?.disconnect()
	document.documentElement.style.removeProperty('--window-controls-width')
})

const handleClose = async () => {
	await saveWindowState(StateFlags.ALL)
	await getCurrentWindow().close()
}
</script>
<style scoped>
.window-controls {
	background: var(--surface-3);
	border-left: 1px solid var(--surface-5);
}

.window-control-button {
	height: 2rem;
	min-width: 2rem;
	width: 2rem;
	border-radius: 0.5rem;
	padding: 0;
	color: var(--color-text-secondary);
	transition:
		background-color 0.18s ease,
		color 0.18s ease;
}

.window-control-button:hover {
	background-color: var(--surface-4);
	color: var(--color-text-primary);
}

.window-control-button--close {
	color: #ff8b8b;
	background-color: rgba(229, 72, 77, 0.14);
}

.window-control-button--close:hover {
	background-color: #e5484d;
	color: #ffffff;
}

.close-button:hover {
	color: var(--color-accent-contrast) !important;
}
</style>
