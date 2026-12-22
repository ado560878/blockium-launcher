<script setup lang="ts">
import { openUrl } from '@tauri-apps/plugin-opener'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

import { config } from '@/config'
import type { BlockiumAccountSummary } from '@/helpers/blockium-account'
import { get_available_skins } from '@/helpers/skins'
import { renderSkinHead } from '@/platform/app-lib/skins/commands'

const props = defineProps<{
	account: BlockiumAccountSummary
}>()

const emit = defineEmits<{
	close: []
	'sign-out': []
}>()

const avatarFailed = ref(false)

const initial = computed(() => (props.account.name || '?').trim().charAt(0).toLocaleUpperCase('tr-TR'))

// --- Avatar: Discord hesapları Discord logosunu, site (parola) hesapları takılı skinin kafasını gösterir ---
// Başlık çubuğundaki hesap menüsüyle aynı kural; burada da baş harf yalnızca son çaredir.
const isDiscordAccount = computed(() => {
	const account = props.account
	if (account.provider === 'discord') return true
	if (account.provider === 'password') return false
	// Eski önbellek kayıtlarında provider yok: Discord avatarı varsa Discord hesabıdır.
	return Boolean(account.avatarUrl)
})

const skinHeadUrl = ref<string | null>(null)
let skinHeadRequest = 0

async function loadSkinHead() {
	const request = ++skinHeadRequest
	if (isDiscordAccount.value) {
		skinHeadUrl.value = null
		return
	}
	try {
		const skins = await get_available_skins()
		const equipped = skins.find((skin) => skin.is_equipped)
		if (!equipped) {
			if (request === skinHeadRequest) skinHeadUrl.value = null
			return
		}
		const url = await renderSkinHead(equipped)
		if (request === skinHeadRequest) skinHeadUrl.value = url
	} catch {
		if (request === skinHeadRequest) skinHeadUrl.value = null
	}
}

watch(
	() => [props.account.username, props.account.name, props.account.provider, isDiscordAccount.value] as const,
	() => {
		void loadSkinHead()
	},
	{ immediate: true },
)

const vipLine = computed(() => {
	const account = props.account
	if (!account.vip) return 'VIP değil'
	const tier = account.vipTier || 'VIP'
	if (account.vipLifetime) return `${tier} · Ömür boyu`
	if (account.vipUntil) {
		const end = new Date(account.vipUntil * 1000)
		if (Number.isFinite(end.getTime())) {
			const date = end.toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric' })
			const days = Math.max(0, Math.ceil((end.getTime() - Date.now()) / 86_400_000))
			return `${tier} · ${date} tarihine kadar (${days} gün kaldı)`
		}
	}
	return tier
})

const createdLine = computed(() => {
	const raw = props.account.created
	if (!raw) return null
	const date = new Date(raw)
	if (!Number.isFinite(date.getTime())) return raw
	return date.toLocaleDateString('tr-TR', { day: 'numeric', month: 'long', year: 'numeric' })
})

function openSite() {
	void openUrl(config.siteUrl)
}

function onKeyDown(event: KeyboardEvent) {
	if (event.key === 'Escape') emit('close')
}

onMounted(() => document.addEventListener('keydown', onKeyDown))
onBeforeUnmount(() => {
	skinHeadRequest++
	document.removeEventListener('keydown', onKeyDown)
})
</script>

<template>
	<Teleport to="body">
		<div class="bk-info-backdrop" @click.self="emit('close')">
			<div class="bk-info-card" role="dialog" aria-modal="true" aria-label="Hesap Bilgileri">
				<header class="bk-info-head">
					<div class="bk-info-identity">
						<span class="bk-info-avatar" :class="{ 'bk-info-avatar--discord': isDiscordAccount }">
							<svg
								v-if="isDiscordAccount"
								class="bk-info-avatar__discord"
								viewBox="0 0 24 24"
								fill="#5865F2"
								aria-hidden="true"
							>
								<path
									d="M20.317 4.37a19.79 19.79 0 0 0-4.885-1.515.074.074 0 0 0-.079.037c-.21.375-.444.865-.608 1.25a18.27 18.27 0 0 0-5.487 0 12.64 12.64 0 0 0-.617-1.25.077.077 0 0 0-.079-.037A19.736 19.736 0 0 0 3.677 4.37a.07.07 0 0 0-.032.027C.533 9.046-.32 13.58.099 18.058a.082.082 0 0 0 .031.056 19.9 19.9 0 0 0 5.993 3.03.078.078 0 0 0 .084-.028 14.09 14.09 0 0 0 1.226-1.994.076.076 0 0 0-.041-.106 13.107 13.107 0 0 1-1.872-.892.077.077 0 0 1-.008-.128 10.2 10.2 0 0 0 .372-.291.074.074 0 0 1 .077-.01c3.928 1.793 8.18 1.793 12.062 0a.074.074 0 0 1 .078.01c.12.098.246.198.373.292a.077.077 0 0 1-.006.127 12.299 12.299 0 0 1-1.873.892.077.077 0 0 0-.041.107c.36.698.772 1.362 1.225 1.993a.076.076 0 0 0 .084.028 19.839 19.839 0 0 0 6.002-3.03.077.077 0 0 0 .032-.054c.5-5.177-.838-9.674-3.549-13.66a.061.061 0 0 0-.031-.03zM8.02 15.33c-1.183 0-2.157-1.085-2.157-2.419 0-1.333.956-2.419 2.157-2.419 1.21 0 2.176 1.096 2.157 2.42 0 1.333-.956 2.418-2.157 2.418zm7.975 0c-1.183 0-2.157-1.085-2.157-2.419 0-1.333.955-2.419 2.157-2.419 1.21 0 2.176 1.096 2.157 2.42 0 1.333-.946 2.418-2.157 2.418z"
								/>
							</svg>
							<img
								v-else-if="skinHeadUrl"
								class="bk-info-avatar__skin"
								:src="skinHeadUrl"
								alt=""
							/>
							<img
								v-else-if="props.account.avatarUrl && !avatarFailed"
								:src="props.account.avatarUrl"
								alt=""
								referrerpolicy="no-referrer"
								@error="avatarFailed = true"
							/>
							<span v-else>{{ initial }}</span>
						</span>
						<div class="bk-info-names">
							<span class="bk-info-name-row">
								<strong>{{ props.account.name }}</strong>
								<span v-if="props.account.vip" class="bk-info-vip">{{ props.account.vipTier || 'VIP' }}</span>
							</span>
							<small v-if="props.account.username">@{{ props.account.username }}</small>
						</div>
					</div>
					<button type="button" class="bk-info-close" aria-label="Kapat" @click="emit('close')">
						<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" aria-hidden="true">
							<path d="M6 6l12 12M18 6L6 18" />
						</svg>
					</button>
				</header>

				<dl class="bk-info-list">
					<div class="bk-info-row">
						<dt>Kullanıcı adı</dt>
						<dd>{{ props.account.username ? '@' + props.account.username : '—' }}</dd>
					</div>
					<div class="bk-info-row">
						<dt>VIP</dt>
						<dd :class="{ 'is-vip': props.account.vip }">{{ vipLine }}</dd>
					</div>
					<div v-if="createdLine" class="bk-info-row">
						<dt>Katılım</dt>
						<dd>{{ createdLine }}</dd>
					</div>
					<div v-if="props.account.bio" class="bk-info-row bk-info-row--bio">
						<dt>Biyografi</dt>
						<dd>{{ props.account.bio }}</dd>
					</div>
				</dl>

				<p class="bk-info-hint">
					Hesaptan çıkınca başlangıçtaki giriş ekranına dönersin; kurulumların, dünyaların ve
					ayarların silinmez.
				</p>

				<footer class="bk-info-actions">
					<button type="button" class="bk-info-btn bk-info-btn--signout" @click="emit('sign-out')">
						<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
							<path d="M10 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h4M15 16l4-4-4-4M19 12H9" />
						</svg>
						Hesaptan Çıkış Yap
					</button>
					<button type="button" class="bk-info-btn bk-info-btn--ghost" @click="emit('close')">Kapat</button>
					<button type="button" class="bk-info-btn bk-info-btn--primary" @click="openSite">
						<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
							<path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" />
						</svg>
						Siteye Git
					</button>
				</footer>
			</div>
		</div>
	</Teleport>
</template>

<style scoped>
/*
 * Hesap Bilgileri penceresi launcher'ın kendi yüzey dilini kullanır:
 * başlık çubuğuyla aynı grafit kart (color-raised-bg), surface-5 ayracı,
 * tek mavi vurgu. Renkler tema değişkenlerinden gelir.
 */
.bk-info-backdrop {
	position: fixed;
	inset: 0;
	z-index: 200;
	display: flex;
	align-items: center;
	justify-content: center;
	padding: 1.25rem;
	background: rgb(0 0 0 / 0.6);
}

.bk-info-card {
	display: flex;
	flex-direction: column;
	gap: 1rem;
	width: min(27rem, 100%);
	max-height: calc(100vh - 2.5rem);
	overflow-y: auto;
	padding: 1.25rem;
	border-radius: 1rem;
	border: 1px solid var(--surface-5);
	background: var(--color-raised-bg);
	box-shadow: 0 12px 28px -16px rgb(0 0 0 / 0.65);
	color: var(--color-base);
	font-family: inherit;
}

.bk-info-head {
	display: flex;
	align-items: flex-start;
	justify-content: space-between;
	gap: 0.75rem;
}

.bk-info-identity {
	display: flex;
	align-items: center;
	gap: 0.75rem;
	min-width: 0;
}

.bk-info-avatar {
	display: grid;
	place-items: center;
	width: 3rem;
	height: 3rem;
	flex: 0 0 auto;
	overflow: hidden;
	border-radius: 0.625rem;
	background: var(--surface-5);
	color: var(--color-contrast);
	font-size: 1.125rem;
	font-weight: 600;
	box-shadow: inset 0 0 0 1px var(--brand-gradient-border);
}

.bk-info-avatar img {
	width: 100%;
	height: 100%;
	object-fit: cover;
}

/* Discord hesabı: blurple logo, nötr zemin. */
.bk-info-avatar--discord {
	background: #1f2335;
}

.bk-info-avatar__discord {
	width: 1.9rem;
	height: 1.9rem;
}

/* Site hesabı: takılı skinin kafası piksel piksel net kalsın. */
.bk-info-avatar__skin {
	image-rendering: pixelated;
}

.bk-info-names {
	display: flex;
	flex-direction: column;
	gap: 0.125rem;
	min-width: 0;
}

.bk-info-name-row {
	display: flex;
	align-items: center;
	gap: 0.5rem;
	min-width: 0;
}

.bk-info-name-row strong {
	overflow: hidden;
	color: var(--color-contrast);
	font-size: 1rem;
	font-weight: 600;
	line-height: 1.25;
	text-overflow: ellipsis;
	white-space: nowrap;
}

/* VIP gerçek bir durumdur: launcher'ın sarı tonu, düz zemin, parlama yok. */
.bk-info-vip {
	display: inline-flex;
	align-items: center;
	flex: 0 0 auto;
	padding: 0.1875rem 0.4375rem;
	border-radius: 0.375rem;
	background: var(--color-yellow-bg);
	color: var(--color-yellow);
	font-size: 0.6875rem;
	font-weight: 600;
	line-height: 1;
	letter-spacing: 0.02em;
}

.bk-info-names small {
	overflow: hidden;
	color: var(--color-secondary);
	font-size: 0.8125rem;
	font-weight: 500;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.bk-info-close {
	display: grid;
	place-items: center;
	width: 2rem;
	height: 2rem;
	flex: 0 0 auto;
	border: 0;
	border-radius: 0.5rem;
	background: transparent;
	color: var(--color-secondary);
	cursor: pointer;
	transition:
		background-color 0.15s ease,
		color 0.15s ease;
}

.bk-info-close:hover {
	background: var(--surface-4);
	color: var(--color-contrast);
}

.bk-info-close:focus-visible {
	outline: 2px solid var(--color-brand);
	outline-offset: -2px;
}

.bk-info-close svg {
	width: 1rem;
	height: 1rem;
}

.bk-info-list {
	display: flex;
	flex-direction: column;
	margin: 0;
	padding: 0.25rem 0.875rem;
	border-radius: 0.625rem;
	background: var(--surface-1);
	border: 1px solid var(--surface-5);
}

.bk-info-row {
	display: flex;
	align-items: baseline;
	justify-content: space-between;
	gap: 1rem;
	min-height: 2.25rem;
	padding: 0.5625rem 0;
}

.bk-info-row + .bk-info-row {
	border-top: 1px solid var(--surface-5);
}

.bk-info-row dt {
	flex: 0 0 auto;
	color: var(--color-secondary);
	font-size: 0.8125rem;
	font-weight: 500;
}

.bk-info-row dd {
	margin: 0;
	min-width: 0;
	color: var(--color-base);
	font-size: 0.875rem;
	font-weight: 500;
	text-align: right;
	overflow-wrap: anywhere;
}

/* VIP durumu başlıktaki rozette gösterilir; satır sakin bir bilgi satırı kalır. */
.bk-info-row dd.is-vip {
	color: var(--color-base);
}

.bk-info-row--bio {
	flex-direction: column;
	align-items: flex-start;
	gap: 0.25rem;
}

.bk-info-row--bio dd {
	text-align: left;
	font-weight: 400;
	line-height: 1.5;
}

.bk-info-hint {
	margin: 0;
	color: var(--color-secondary);
	font-size: 0.75rem;
	line-height: 1.45;
}

.bk-info-actions {
	display: flex;
	align-items: center;
	justify-content: flex-end;
	flex-wrap: wrap;
	gap: 0.5rem;
}

.bk-info-btn {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	gap: 0.5rem;
	height: 2.25rem;
	padding: 0 0.875rem;
	border: 0;
	border-radius: 0.5rem;
	font: inherit;
	font-size: 0.875rem;
	font-weight: 500;
	line-height: 1;
	white-space: nowrap;
	cursor: pointer;
	transition:
		background-color 0.15s ease,
		color 0.15s ease,
		filter 0.15s ease;
}

.bk-info-btn:focus-visible {
	outline: 2px solid var(--color-brand);
	outline-offset: 2px;
}

.bk-info-btn svg {
	width: 1rem;
	height: 1rem;
	flex: 0 0 auto;
}

.bk-info-btn--signout {
	margin-right: auto;
	background: var(--color-red-bg);
	color: var(--color-red);
}

.bk-info-btn--signout:hover {
	background: var(--color-red-highlight);
}

.bk-info-btn--ghost {
	background: var(--brand-gradient-button);
	color: var(--color-base);
}

.bk-info-btn--ghost:hover {
	background: var(--surface-4);
	color: var(--color-contrast);
}

.bk-info-btn--primary {
	background: var(--color-brand);
	color: var(--color-accent-contrast);
	font-weight: 600;
}

.bk-info-btn--primary:hover {
	filter: brightness(1.08);
}
</style>