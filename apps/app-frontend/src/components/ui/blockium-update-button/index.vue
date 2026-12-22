<script setup lang="ts">
import { ArrowUpFromLineIcon, CircleAlertIcon, RefreshCwIcon } from '@modrinth/assets'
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

// Yönetim panelinden yeni sürüm yayınlandığında düğme en geç 1 dakikada görünür.
const CHECK_INTERVAL_MS = 60 * 1000
const CHECK_THROTTLE_MS = 5000
// İndirme halkası: 28x28 görünüm kutusu, merkez 14, yarıçap 12.
const RING_RADIUS = 12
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
				? `Yeni sürüm hazır: v${update.value.version} - yükseltmek için tıkla`
				: 'Yeni launcher sürümünü yükle'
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
let lastCheckAt = 0

async function checkForUpdate() {
	if (busy.value) return
	lastCheckAt = Date.now()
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

// Pencere öne gelince (ya da sekme görünür olunca) en son denetimden 5 sn geçtiyse hemen denetle:
// panelden yeni sürüm yayınlandıktan sonra kullanıcı launcher'a dönünce düğme beklemeden görünür.
function checkOnFocus() {
	if (document.visibilityState === 'hidden') return
	if (Date.now() - lastCheckAt < CHECK_THROTTLE_MS) return
	void checkForUpdate()
}

onMounted(() => {
	void checkForUpdate()
	checkTimer = setInterval(() => void checkForUpdate(), CHECK_INTERVAL_MS)
	window.addEventListener('focus', checkOnFocus)
	document.addEventListener('visibilitychange', checkOnFocus)
})

onBeforeUnmount(() => {
	disposed = true
	if (checkTimer) clearInterval(checkTimer)
	window.removeEventListener('focus', checkOnFocus)
	document.removeEventListener('visibilitychange', checkOnFocus)
})
</script>

<template>
	<button
		v-if="state !== 'idle'"
		v-tooltip="tooltipText"
		type="button"
		class="blockium-update-btn relative grid size-7 shrink-0 place-items-center rounded-full border border-solid p-0 focus-visible:outline-none"
		:class="{
			'blockium-update-btn-downloading': state === 'downloading',
			'blockium-update-btn-error': state === 'error',
			'cursor-default': busy,
		}"
		:aria-label="tooltipText"
		:aria-disabled="busy"
		:aria-busy="busy"
		:data-state="state"
		@click="handleClick"
	>
		<svg
			v-if="state === 'downloading'"
			class="pointer-events-none absolute inset-0 size-full -rotate-90"
			viewBox="0 0 28 28"
			aria-hidden="true"
		>
			<circle cx="14" cy="14" :r="RING_RADIUS" fill="none" stroke="rgba(34,197,94,0.22)" stroke-width="2" />
			<circle
				cx="14"
				cy="14"
				:r="RING_RADIUS"
				fill="none"
				stroke="currentColor"
				stroke-width="2"
				stroke-linecap="round"
				:stroke-dasharray="RING_LENGTH"
				:stroke-dashoffset="ringOffset"
			/>
		</svg>
		<RefreshCwIcon v-else-if="state === 'applying'" class="size-3.5 animate-spin" aria-hidden="true" />
		<CircleAlertIcon v-else-if="state === 'error'" class="size-3.5" aria-hidden="true" />
		<ArrowUpFromLineIcon v-else class="size-3.5" aria-hidden="true" />
	</button>
</template>

<style scoped>
.blockium-update-btn {
	border-color: #22c55e;
	background-color: rgba(34, 197, 94, 0.12);
	color: #22c55e;
	cursor: pointer;
}

.blockium-update-btn:hover,
.blockium-update-btn:focus-visible {
	border-color: #4ade80;
	background-color: rgba(34, 197, 94, 0.24);
	color: #4ade80;
}

.blockium-update-btn-downloading {
	border-color: transparent;
	background-color: rgba(34, 197, 94, 0.08);
	color: #4ade80;
	cursor: default;
}

.blockium-update-btn-error {
	border-color: #f87171;
	background-color: rgba(248, 113, 113, 0.12);
	color: #fca5a5;
}

.blockium-update-btn-error:hover,
.blockium-update-btn-error:focus-visible {
	border-color: #fca5a5;
	background-color: rgba(248, 113, 113, 0.26);
	color: #fecaca;
}
</style>
