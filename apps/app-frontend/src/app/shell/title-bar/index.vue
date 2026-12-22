<script setup lang="ts">
import {
	ChevronLeftIcon,
	ChevronRightIcon,
	CompassIcon,
	HeartIcon,
	ImageIcon,
	LogInIcon,
	PlayIcon,
	PlusIcon,
	SettingsIcon,
	ShirtIcon,
	SpinnerIcon,
} from '@modrinth/assets'
import { commonMessages, defineMessages, IconButton, useVIntl } from '@modrinth/ui'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'

import blockiumLogo from '@/assets/branding/blockium-logo.png'
import type { BlockiumAccountSummary } from '@/helpers/blockium-account'
import { get_available_skins } from '@/helpers/skins'
import { renderSkinHead } from '@/platform/app-lib/skins/commands'

import AppActionBar from './action-bar.vue'
import WindowControls from './window-controls.vue'

const props = defineProps<{
	canNavigateBack: boolean
	canNavigateForward: boolean
	showSidebarToggle: boolean
	sidebarToggled: boolean
	showSkinSelector: boolean
	showScreenshots: boolean
	accountLabel: string
	accountState: 'checking' | 'signed-in' | 'signed-out'
	offline: boolean
	/** Signed-in Blockium account shown in the account dropdown. */
	account?: BlockiumAccountSummary | null
}>()

const emit = defineEmits<{
	'toggle-sidebar': []
	'open-settings': []
	'open-account': []
	'open-account-info': []
	'open-site': []
	'create-instance': []
}>()

const router = useRouter()
const route = useRoute()
const { formatMessage } = useVIntl()

const messages = defineMessages({
	goBack: { id: 'app.navigation.go-back', defaultMessage: 'Go back' },
	goForward: { id: 'app.navigation.go-forward', defaultMessage: 'Go forward' },
	toggleSidebar: { id: 'app.navigation.toggle-sidebar', defaultMessage: 'Toggle sidebar' },
	home: { id: 'app.nav.home', defaultMessage: 'Home' },
	createInstance: { id: 'app.nav.create-instance', defaultMessage: 'Create new instance' },
	skinSelector: { id: 'app.nav.skin-selector', defaultMessage: 'Skin selector' },
	screenshots: { id: 'app.nav.screenshots', defaultMessage: 'Screenshots' },
	servers: { id: 'app.nav.servers', defaultMessage: 'Servers' },
})

const isHomeActive = computed(() => route.path === '/')
const isExploreActive = computed(
	() =>
		(route.path.startsWith('/browse') && !route.query.i && !route.query.sid) ||
		(route.path.startsWith('/project') && !route.query.i && !route.query.sid),
)
const isSkinsActive = computed(() => route.path.startsWith('/skins'))
const isScreenshotsActive = computed(() => route.path.startsWith('/screenshots'))
const isServersActive = computed(() => route.path.startsWith('/servers'))

const navItemClass = 'nav-pill bk-lift'
const idleClass = 'nav-pill--idle'
const activeClass = 'nav-pill--active'

// --- Hesap menüsü: başlık çubuğundaki hesap düğmesine basınca açılan site tarzı açılır kutu ---
// Menü body'ye teleport edilip fixed konumlandırılır; böylece başlık çubuğunun
// taşma/kırpılma veya katman (z-index) sorunlarından etkilenmez.
const accountBtn = ref<HTMLElement | null>(null)
const accountMenu = ref<HTMLElement | null>(null)
const menuOpen = ref(false)
const menuPos = ref({ top: 0, right: 0 })
const avatarFailed = ref(false)

const accountInitial = computed(() => (props.account?.name || '?').trim().charAt(0).toLocaleUpperCase('tr-TR'))

// --- Avatar: Discord hesapları Discord logosunu, site (parola) hesapları takılı skinin kafasını gösterir ---
const isDiscordAccount = computed(() => {
	const account = props.account
	if (!account) return false
	if (account.provider === 'discord') return true
	if (account.provider === 'password') return false
	// Eski önbellek kayıtlarında provider yok: Discord avatarı varsa Discord hesabıdır.
	return Boolean(account.avatarUrl)
})

const skinHeadUrl = ref<string | null>(null)
let skinHeadRequest = 0

async function loadSkinHead() {
	const request = ++skinHeadRequest
	if (!props.account || isDiscordAccount.value) {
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
	() => [props.account?.id, props.account?.provider, isDiscordAccount.value] as const,
	() => {
		void loadSkinHead()
	},
	{ immediate: true },
)

function positionMenu() {
	const rect = accountBtn.value?.getBoundingClientRect()
	if (!rect) return
	const viewport = window.innerWidth
	const width = Math.min(292, viewport - 16)
	const right = Math.max(8, Math.min(viewport - rect.right, viewport - width - 8))
	menuPos.value = { top: Math.round(rect.bottom + 8), right: Math.round(right) }
}

function closeAccountMenu() {
	menuOpen.value = false
}

function toggleAccountMenu() {
	if (!props.account) {
		emit('open-account')
		return
	}
	menuOpen.value = !menuOpen.value
	if (menuOpen.value) {
		avatarFailed.value = false
		positionMenu()
		if (!isDiscordAccount.value) void loadSkinHead()
	}
}

function openAccountInfo() {
	closeAccountMenu()
	emit('open-account-info')
}

function openSite() {
	closeAccountMenu()
	emit('open-site')
}

function onAccountDocPointerDown(event: PointerEvent) {
	if (!menuOpen.value) return
	const target = event.target as Node | null
	if (target && (accountBtn.value?.contains(target) || accountMenu.value?.contains(target))) return
	closeAccountMenu()
}

function onAccountDocKeyDown(event: KeyboardEvent) {
	if (event.key !== 'Escape' || !menuOpen.value) return
	closeAccountMenu()
	accountBtn.value?.querySelector('button')?.focus()
}

function detachAccountMenuListeners() {
	document.removeEventListener('pointerdown', onAccountDocPointerDown, true)
	document.removeEventListener('keydown', onAccountDocKeyDown, true)
	window.removeEventListener('resize', positionMenu)
	window.removeEventListener('blur', closeAccountMenu)
}

watch(menuOpen, (open) => {
	detachAccountMenuListeners()
	if (open) {
		document.addEventListener('pointerdown', onAccountDocPointerDown, true)
		document.addEventListener('keydown', onAccountDocKeyDown, true)
		window.addEventListener('resize', positionMenu)
		window.addEventListener('blur', closeAccountMenu)
	}
})

watch(() => route.fullPath, closeAccountMenu)
watch(
	() => props.account,
	(next) => {
		if (!next) closeAccountMenu()
		else positionMenu()
	},
)

onBeforeUnmount(() => {
	skinHeadRequest++
	detachAccountMenuListeners()
})
</script>

<template>
	<div
		data-tauri-drag-region
		class="app-title-bar relative z-[2] flex items-center gap-1.5 bg-bg-raised px-2.5 [grid-area:status] [.mac-traffic-lights_&]:pl-20"
	>
		<div data-tauri-drag-region class="flex shrink-0 items-center gap-2 pr-1">
			<img data-tauri-drag-region :src="blockiumLogo" alt="" class="h-8 w-8" />
			<span
				data-tauri-drag-region
				class="text-[1.15rem] font-semibold tracking-tight text-contrast"
			>
				Blockium
			</span>
		</div>

		<div data-tauri-drag-region class="flex shrink-0 items-center gap-1">
			<IconButton
				type="quiet"
				:label="formatMessage(messages.goBack)"
				class="!h-9 !min-w-9 !w-9 !rounded-lg !p-0"
				:disabled="!props.canNavigateBack"
				@click="router.back()"
			>
				<ChevronLeftIcon
					class="!size-[1.15rem] !text-primary"
					:class="{ 'opacity-20': !props.canNavigateBack }"
				/>
			</IconButton>
			<IconButton
				type="quiet"
				:label="formatMessage(messages.goForward)"
				class="!h-9 !min-w-9 !w-9 !rounded-lg !p-0"
				:disabled="!props.canNavigateForward"
				@click="router.forward()"
			>
				<ChevronRightIcon
					class="!size-[1.15rem] !text-primary"
					:class="{ 'opacity-20': !props.canNavigateForward }"
				/>
			</IconButton>
		</div>

		<nav data-tauri-drag-region class="flex shrink-0 items-center gap-2 pl-1.5">
			<RouterLink
				v-tooltip.bottom="formatMessage(messages.home)"
				to="/"
				:class="[navItemClass, isHomeActive ? activeClass : idleClass]"
			>
				<PlayIcon class="size-[1.15rem]" />
			</RouterLink>
			<RouterLink
				v-tooltip.bottom="formatMessage(commonMessages.discoverContentLabel)"
				to="/browse/modpack"
				:class="[navItemClass, isExploreActive ? activeClass : idleClass]"
			>
				<CompassIcon class="size-[1.15rem]" />
			</RouterLink>
			<RouterLink
				v-if="props.showSkinSelector"
				v-tooltip.bottom="formatMessage(messages.skinSelector)"
				to="/skins"
				:class="[navItemClass, isSkinsActive ? activeClass : idleClass]"
			>
				<ShirtIcon class="size-[1.15rem]" />
			</RouterLink>
			<RouterLink
				v-if="props.showScreenshots"
				v-tooltip.bottom="formatMessage(messages.screenshots)"
				to="/screenshots"
				:class="[navItemClass, isScreenshotsActive ? activeClass : idleClass]"
			>
				<ImageIcon class="size-[1.15rem]" />
			</RouterLink>
			<RouterLink
				v-tooltip.bottom="formatMessage(messages.servers)"
				to="/servers"
				:class="[navItemClass, isServersActive ? activeClass : idleClass]"
			>
				<HeartIcon class="size-[1.15rem]" />
			</RouterLink>
			<button
				v-tooltip.bottom="formatMessage(messages.createInstance)"
				type="button"
				:class="[navItemClass, idleClass, { 'pointer-events-none opacity-40': props.offline }]"
				:disabled="props.offline"
				@click="emit('create-instance')"
			>
				<PlusIcon class="size-[1.15rem]" />
			</button>
		</nav>

		<div data-tauri-drag-region class="mx-2 ml-auto flex min-w-0 items-center justify-end">
			<Suspense>
				<AppActionBar />
			</Suspense>
		</div>

		<div data-tauri-drag-region class="flex shrink-0 items-center gap-1 pl-1">
			<IconButton
				v-if="props.showSidebarToggle"
				:type="props.sidebarToggled ? 'base' : 'quiet'"
				:label="formatMessage(messages.toggleSidebar)"
				class="bk-lift !h-9 !min-w-9 !w-9 !rounded-lg !p-0"
				@click="emit('toggle-sidebar')"
			>
				<svg
					viewBox="0 0 24 24"
					fill="none"
					stroke="currentColor"
					stroke-width="1.8"
					stroke-linecap="round"
					class="size-[1.15rem]"
					aria-hidden="true"
				>
					<rect x="3" y="4" width="18" height="16" rx="2.5" />
					<path d="M15 4v16" />
				</svg>
			</IconButton>
			<IconButton
				v-tooltip.bottom="formatMessage(commonMessages.settingsLabel)"
				type="quiet"
				class="bk-spin !h-9 !min-w-9 !w-9 !rounded-lg !p-0"
				:label="formatMessage(commonMessages.settingsLabel)"
				@click="emit('open-settings')"
			>
				<SettingsIcon class="size-[1.15rem]" />
			</IconButton>
			<span ref="accountBtn" class="account-anchor">
				<IconButton
					v-tooltip.bottom="props.accountLabel"
					type="quiet"
					class="bk-lift-only !h-9 !min-w-9 !w-9 !rounded-lg !p-0"
					:label="props.accountLabel"
					:aria-haspopup="props.account ? 'menu' : undefined"
					:aria-expanded="props.account ? menuOpen : undefined"
					@click="toggleAccountMenu"
				>
					<SpinnerIcon v-if="props.accountState === 'checking'" class="size-[1.15rem] animate-spin" />
					<LogInIcon
						v-else
						class="size-[1.15rem]"
						:class="props.accountState === 'signed-in' ? 'text-contrast' : 'text-brand'"
					/>
				</IconButton>
			</span>
			<WindowControls />
		</div>

		<Teleport to="body">
			<div
				v-if="menuOpen && props.account"
				ref="accountMenu"
				class="bk-account-menu"
				role="menu"
				aria-label="Hesap menüsü"
				:style="{ top: menuPos.top + 'px', right: menuPos.right + 'px' }"
			>
				<div class="bk-account-head">
					<span class="bk-account-avatar" :class="{ 'bk-account-avatar--discord': isDiscordAccount }">
						<svg
							v-if="isDiscordAccount"
							class="bk-account-avatar__discord"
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
							class="bk-account-avatar__skin"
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
						<span v-else>{{ accountInitial }}</span>
					</span>
					<div class="bk-account-names">
						<span class="bk-account-name-row">
							<b>{{ props.account.name }}</b>
							<span v-if="props.account.vip" class="bk-account-vip">
								{{ props.account.vipTier || 'VIP' }}
							</span>
						</span>
						<small v-if="props.account.username">@{{ props.account.username }}</small>
					</div>
				</div>
				<div class="bk-account-divider"></div>
				<button type="button" class="bk-account-item" role="menuitem" @click="openAccountInfo">
					<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
						<path d="M12 4a4 4 0 1 0 0 8 4 4 0 0 0 0-8zM4.5 20a7.5 7.5 0 0 1 15 0" />
					</svg>
					<span>Hesap Bilgileri</span>
				</button>
				<button type="button" class="bk-account-item" role="menuitem" @click="openSite">
					<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
						<path d="M14 4h6v6M20 4l-9 9M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5" />
					</svg>
					<span>Siteye Git</span>
				</button>
			</div>
		</Teleport>
	</div>
</template>

<style scoped lang="scss">
.app-title-bar {
	height: var(--top-bar-height);
	padding-right: var(--window-controls-width, 0px);
	background: var(--surface-3);
	border-bottom: 1px solid var(--surface-5);
}

.nav-pill {
	position: relative;
	display: inline-flex;
	align-items: center;
	justify-content: center;
	width: 2.25rem;
	height: 2.25rem;
	flex-shrink: 0;
	border-radius: 0.5rem;
	color: var(--color-text-default);

	&:hover {
		color: var(--color-text-primary);
		background-color: var(--surface-4);
	}
}

.nav-pill--idle {
	color: var(--color-text-secondary);
}

.nav-pill--active {
	color: var(--color-text-primary);
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);

	&::after {
		content: '';
		position: absolute;
		left: 50%;
		bottom: 0.2rem;
		width: 0.25rem;
		height: 0.25rem;
		margin-left: -0.125rem;
		border-radius: 0.0625rem;
		background: var(--color-brand);
	}
}

.account-anchor {
	display: inline-flex;
	align-items: center;
}

/*
 * Hesap menüsü launcher'ın kendi yüzey dilini kullanır: başlık çubuğuyla aynı grafit
 * yüzey (color-raised-bg), surface-5 ayracı, tek mavi vurgu. Renkler tema
 * değişkenlerinden geldiği için koyu, OLED, açık ve retro temada okunur kalır.
 */
.bk-account-menu {
	position: fixed;
	z-index: 185;
	display: flex;
	flex-direction: column;
	width: min(18rem, calc(100vw - 1rem));
	padding: 0.5rem;
	border-radius: 1rem;
	border: 1px solid var(--surface-5);
	background: var(--color-raised-bg);
	box-shadow: 0 12px 28px -16px rgb(0 0 0 / 0.65);
	color: var(--color-base);
	font-family: inherit;
	text-align: left;
	animation: bk-account-pop 0.16s cubic-bezier(0.22, 1, 0.36, 1);
}

@keyframes bk-account-pop {
	from {
		opacity: 0;
		transform: translateY(-4px);
	}
	to {
		opacity: 1;
		transform: translateY(0);
	}
}

.bk-account-head {
	display: flex;
	align-items: center;
	gap: 0.625rem;
	min-width: 0;
	padding: 0.5rem;
}

.bk-account-avatar {
	display: grid;
	place-items: center;
	width: 2.5rem;
	height: 2.5rem;
	flex: 0 0 auto;
	overflow: hidden;
	border-radius: 0.625rem;
	background: var(--surface-5);
	color: var(--color-contrast);
	font-size: 0.9375rem;
	font-weight: 600;
	box-shadow: inset 0 0 0 1px var(--brand-gradient-border);
}

.bk-account-avatar img {
	width: 100%;
	height: 100%;
	object-fit: cover;
}

/* Discord hesabı: blurple logo, nötr zemin. */
.bk-account-avatar--discord {
	background: #1f2335;
}

.bk-account-avatar__discord {
	width: 1.6rem;
	height: 1.6rem;
}

/* Site hesabı: takılı skinin kafası piksel piksel net kalsın. */
.bk-account-avatar__skin {
	image-rendering: pixelated;
}

.bk-account-names {
	display: flex;
	flex-direction: column;
	gap: 0.125rem;
	min-width: 0;
}

.bk-account-name-row {
	display: flex;
	align-items: center;
	gap: 0.5rem;
	min-width: 0;
}

.bk-account-name-row b {
	overflow: hidden;
	color: var(--color-contrast);
	font-size: 0.9375rem;
	font-weight: 600;
	line-height: 1.25;
	text-overflow: ellipsis;
	white-space: nowrap;
}

/* VIP gerçek bir durumdur: launcher'ın sarı tonu, düz zemin, parlama yok. */
.bk-account-vip {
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

.bk-account-names small {
	overflow: hidden;
	color: var(--color-secondary);
	font-size: 0.8125rem;
	font-weight: 500;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.bk-account-divider {
	height: 1px;
	margin: 0 0.25rem 0.25rem;
	background: var(--surface-5);
}

.bk-account-item {
	display: flex;
	align-items: center;
	gap: 0.625rem;
	width: 100%;
	min-height: 2.25rem;
	padding: 0 0.625rem;
	border: 0;
	border-radius: 0.5rem;
	background: transparent;
	color: var(--color-base);
	font: inherit;
	font-size: 0.875rem;
	font-weight: 500;
	line-height: 1.25;
	text-align: left;
	cursor: pointer;
	transition:
		background-color 0.15s ease,
		color 0.15s ease;
}

.bk-account-item + .bk-account-item {
	margin-top: 0.125rem;
}

.bk-account-item svg {
	width: 1.125rem;
	height: 1.125rem;
	flex: 0 0 auto;
	color: var(--color-secondary);
	transition: color 0.15s ease;
}

.bk-account-item span {
	min-width: 0;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.bk-account-item:hover,
.bk-account-item:focus-visible {
	background: var(--surface-4);
	color: var(--color-contrast);
}

.bk-account-item:hover svg,
.bk-account-item:focus-visible svg {
	color: var(--color-contrast);
}

.bk-account-item:focus-visible {
	outline: 2px solid var(--color-brand);
	outline-offset: -2px;
}
</style>
