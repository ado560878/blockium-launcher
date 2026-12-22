<script setup lang="ts">
import { CircleAlertIcon, DownloadIcon, RefreshCwIcon } from '@modrinth/assets'
import { injectPopupNotificationManager } from '@modrinth/ui'
import { Channel, invoke } from '@tauri-apps/api/core'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

interface BlockiumUpdateInfo {
	version: string
	notes?: string
	filename?: string
	sizeBytes: number
	sha256: string
	parts?: number
	uploadedAt?: number
	downloadUrl: string
}

interface BlockiumUpdateCheck {
	available: boolean
	current: string
	update: BlockiumUpdateInfo | null
}

type UpdateButtonState = 'idle' | 'available' | 'downloading' | 'applying' | 'error'

const CHECK_INTERVAL_MS = 15 * 60 * 1000
const RING_RADIUS = 14.5
const RING_LENGTH = 2 * Math.PI * RING_RADIUS

const popupNotificationManager = injectPopupNotificationManager()

const state = ref<UpdateButtonState>('idle')
const update = ref<BlockiumUpdateInfo | null>(null)
const progress = ref(0)
const errorText = ref('')

const busy = computed(() => state.value === 'downloading' || state.value === 'applying')
const percent = computed(() => Math.round(Math.max(0, Math.min(1, progress.value)) * 100))
const ringOffset = computed(() => RING_LENGTH * (1 - Math.max(0, Math.min(1, progress.value))))

const tooltipText = computed(() => {
	switch (state.value) {
		case 'downloading':
			return `Launcher güncelleniyor: %${percent.value}`
		case 'applying':
			return 'Yeni sürüm başlatılıyor...'
		case 'error':
			return `Güncelleme başarısız: ${errorText.value || 'Bilinmeyen hata'} (tekrar denemek için tıkla)`
		default:
			return update.value?.version
				? `Yeni sürüm hazır: v${update.value.version} - indir ve yeniden başlat`
				: 'Yeni launcher sürümünü indir'
	}
})

function errorMessage(error: unknown): string {
	if (typeof error === 'string') return error
	if (error && typeof error === 'object' && 'message' in error) {
		const message = (error as { message?: unknown }).message
		if (typeof message === 'string' && message) return message
	}
	return 'Bilinmeyen hata'
}

let disposed = false
let checkTimer: ReturnType<typeof setInterval> | undefined

async function checkForUpdate() {
	if (busy.value) return
	try {
		const result = await invoke<BlockiumUpdateCheck>('blockium_update_check')
		if (disposed) return
		if (result.available && result.update) {
			update.value = result.update
			if (state.value !== 'error') state.value = 'available'
		} else if (state.value === 'available' || state.value === 'error') {
			// Yayındaki güncelleme kaldırıldı ya da bu sürüm artık güncel.
			update.value = null
			state.value = 'idle'
		}
	} catch {
		// Sunucuya ulaşılamazsa düğme gizli kalır; bir sonraki denetimde tekrar denenir.
	}
}

function showError(message: string) {
	errorText.value = message
	state.value = 'error'
	try {
		popupNotificationManager.addPopupNotification({
			contentType: 'standard',
			title: 'Launcher güncellemesi yüklenemedi',
			text: message,
			type: 'error',
			autoCloseMs: 9000,
		})
	} catch {
		// Bildirim gösterilemezse düğmedeki hata durumu yeterli.
	}
}

async function startUpdate() {
	const target = update.value
	if (!target) {
		state.value = 'idle'
		await checkForUpdate()
		return
	}
	errorText.value = ''
	progress.value = 0
	state.value = 'downloading'
	try {
		const channel = new Channel<number>()
		channel.onmessage = (received) => {
			if (disposed || target.sizeBytes <= 0) return
			progress.value = Math.max(0, Math.min(1, received / target.sizeBytes))
		}
		await invoke<string>('blockium_update_download', { update: target, onProgress: channel })
		if (disposed) return
		progress.value = 1
		state.value = 'applying'
		await invoke<void>('blockium_update_apply', { update: target })
		// Uygulama yeniden başlarken bağlantı kapanır; normalde bu satıra gelinmez.
	} catch (error) {
		if (disposed) return
		showError(errorMessage(error))
	}
}

function handleClick() {
	if (busy.value) return
	if (state.value === 'error' && !update.value) {
		state.value = 'idle'
		void checkForUpdate()
		return
	}
	void startUpdate()
}

onMounted(() => {
	void checkForUpdate()
	checkTimer = setInterval(() => void checkForUpdate(), CHECK_INTERVAL_MS)
})

onBeforeUnmount(() => {
	disposed = true
	if (checkTimer) clearInterval(checkTimer)
})
</script>

<template>
	<button
		v-if="state !== 'idle'"
		v-tooltip="tooltipText"
		type="button"
		class="blockium-update-btn bk-lift relative grid size-[34px] shrink-0 place-items-center rounded-full border border-solid p-0 focus-visible:outline-none"
		:class="{
			'blockium-update-btn-error': state === 'error',
			'cursor-default': busy,
		}"
		:aria-label="tooltipText"
		:aria-disabled="busy"
		:aria-busy="busy"
		@click="handleClick"
	>
		<svg
			v-if="state === 'downloading'"
			class="pointer-events-none absolute inset-0 size-full -rotate-90"
			viewBox="0 0 34 34"
			aria-hidden="true"
		>
			<circle cx="17" cy="17" :r="RING_RADIUS" fill="none" stroke="rgba(255,255,255,0.16)" stroke-width="2" />
			<circle
				cx="17"
				cy="17"
				:r="RING_RADIUS"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				:stroke-dasharray="RING_LENGTH"
				:stroke-dashoffset="ringOffset"
			/>
		</svg>
		<RefreshCwIcon v-if="state === 'applying'" class="size-4 animate-spin" aria-hidden="true" />
		<CircleAlertIcon v-else-if="state === 'error'" class="size-4" aria-hidden="true" />
		<DownloadIcon v-else class="size-4" aria-hidden="true" />
	</button>
</template>

<style scoped>
.blockium-update-btn {
	border-color: #22c55e;
	background-color: rgba(34, 197, 94, 0.14);
	color: #22c55e;
	cursor: pointer;
}

.blockium-update-btn:hover,
.blockium-update-btn:focus-visible {
	border-color: #4ade80;
	background-color: rgba(34, 197, 94, 0.28);
	color: #4ade80;
}

.blockium-update-btn-error {
	border-color: #f87171;
	background-color: rgba(248, 113, 113, 0.14);
	color: #fca5a5;
}

.blockium-update-btn-error:hover,
.blockium-update-btn-error:focus-visible {
	border-color: #fca5a5;
	background-color: rgba(248, 113, 113, 0.28);
	color: #fecaca;
}
</style>
