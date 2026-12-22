<script setup lang="ts">
import { RightArrowIcon } from '@modrinth/assets'
import { defineMessages, useScrollIndicator, useVIntl } from '@modrinth/ui'
import { OverlayScrollbars } from 'overlayscrollbars'
import { computed, onMounted, onScopeDispose, ref } from 'vue'

import { useTheme } from '@/composables/use-theme'
import { config } from '@/config'
import AccountsCard from '@/features/minecraft-accounts/accounts-card.vue'
import type { MinecraftAccountsActions } from '@/features/minecraft-accounts/context'
import OnboardingChecklist from '@/features/onboarding/checklist.vue'

const announcementImage = `${import.meta.env.BASE_URL}blockiumduyuru.png`

defineProps<{
	visible: boolean
	requestSignIn: () => void
}>()

const emit = defineEmits<{
	'create-instance': []
}>()

const { formatMessage } = useVIntl()
const appTheme = useTheme()
const siteUrl = computed(() => config.siteUrl)
const accounts = ref<InstanceType<typeof AccountsCard> | null>(null)
const scrollContainer = ref<HTMLElement | null>(null)
const scrollViewport = ref<HTMLElement | null>(null)
const { showTopFade, showBottomFade, checkScrollState } = useScrollIndicator(scrollViewport)

let removeScrollbarListener: (() => void) | undefined

onMounted(() => {
	if (!scrollContainer.value) return
	const scrollbars = OverlayScrollbars(scrollContainer.value)
	if (!scrollbars) return
	scrollViewport.value = scrollbars.elements().viewport
	removeScrollbarListener = scrollbars.on('updated', checkScrollState)
})

onScopeDispose(() => removeScrollbarListener?.())

const minecraftAccounts = computed<MinecraftAccountsActions | null>(() => {
	const card = accounts.value
	if (!card) return null
	return {
		loginDisabled: card.loginDisabled,
		refreshValues: card.refreshValues,
		setEquippedSkin: card.setEquippedSkin,
		setLoginDisabled: card.setLoginDisabled,
		login: card.login,
	}
})

defineExpose({ minecraftAccounts })

const scrollbarOptions = Object.freeze({
	overflow: {
		x: 'hidden',
		y: 'scroll',
	},
})

const messages = defineMessages({
	playingAs: {
		id: 'app.sidebar.playing-as',
		defaultMessage: 'Playing as',
	},
	visitWebsite: {
		id: 'app.sidebar.visit-website',
		defaultMessage: 'Website',
	},
	announcements: {
		id: 'app.sidebar.announcements',
		defaultMessage: 'Announcements',
	},
	announcementTitle: {
		id: 'app.sidebar.announcement.title',
		defaultMessage: 'Blockium has been released with its new version.',
	},
	announcementCta: {
		id: 'app.sidebar.announcement.cta',
		defaultMessage: 'Read more',
	},
})
</script>

<template>
	<div
		class="app-sidebar mt-px relative flex h-[calc(100vh-var(--top-bar-height))] w-[300px] shrink-0 flex-col overflow-visible border-0 border-l-[1px] border-solid border-[--brand-gradient-border] before:pointer-events-none before:absolute before:inset-y-0 before:-left-8 before:w-8 before:content-['']"
		:class="{
			'before:shadow-[-15px_0_15px_-15px_rgba(0,0,0,0.1)_inset]': appTheme.advancedRendering,
		}"
	>
		<div class="relative flex min-h-0 grow shrink flex-col">
			<div
				ref="scrollContainer"
				v-overlay-scrollbars="scrollbarOptions"
				class="app-sidebar-scrollable relative min-h-0 grow shrink"
				data-overlayscrollbars-initialize
			>
				<OnboardingChecklist
					@create-instance="emit('create-instance')"
					@login-minecraft="accounts?.login()"
					@login-blockium="requestSignIn"
				/>
				<div id="sidebar-teleport-target" class="sidebar-teleport-content empty:hidden"></div>
				<div class="sidebar-default-content hidden" :class="{ 'sidebar-enabled': visible }">
					<div class="p-4 border-0 border-b-[1px] border-[--brand-gradient-border] border-solid">
						<h3 class="text-base text-primary font-medium m-0">
							{{ formatMessage(messages.playingAs) }}
						</h3>
						<Suspense>
							<AccountsCard ref="accounts" />
						</Suspense>
					</div>
					<a
						:href="siteUrl"
						target="_blank"
						rel="noopener noreferrer"
						class="announcement-card group mx-3 mb-4 mt-1 block overflow-hidden rounded-2xl no-underline"
					>
						<span class="announcement-card__media relative block">
							<img
								:src="announcementImage"
								:alt="formatMessage(messages.announcements)"
								class="h-full w-full object-cover"
							/>
							<span class="announcement-card__badge">
								{{ formatMessage(messages.announcements) }}
							</span>
						</span>
						<span class="announcement-card__body block">
							<span class="announcement-card__title block">
								{{ formatMessage(messages.announcementTitle) }}
							</span>
							<span class="announcement-card__cta block">
								{{ formatMessage(messages.announcementCta) }}
								<RightArrowIcon class="size-3.5" />
							</span>
						</span>
					</a>
				</div>
			</div>
			<div
				class="sidebar-scroll-fade pointer-events-none absolute inset-x-0 top-0 z-10 h-8 rotate-180 transition-opacity duration-200 motion-reduce:transition-none"
				:class="showTopFade ? 'opacity-100' : 'opacity-0'"
				aria-hidden="true"
			/>
			<div
				class="sidebar-scroll-fade pointer-events-none absolute inset-x-0 bottom-0 z-10 h-8 transition-opacity duration-200 motion-reduce:transition-none"
				:class="showBottomFade ? 'opacity-100' : 'opacity-0'"
				aria-hidden="true"
			/>
		</div>
	</div>
</template>

<style scoped>
.app-sidebar {
	background: var(--surface-3);
	--color-button-bg: var(--brand-gradient-button);
	--surface-4: var(--brand-gradient-button);
	--color-button-bg-hover: var(--brand-gradient-border);
	--surface-5: var(--brand-gradient-border);
	--color-divider: var(--brand-gradient-border);
	--color-divider-dark: var(--brand-gradient-border);
}

.sidebar-teleport-content:empty + .sidebar-default-content.sidebar-enabled {
	display: contents;
}

.sidebar-scroll-fade {
	background: var(--brand-gradient-fade-out-color);
}

.announcement-card {
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	transition:
		translate 0.26s cubic-bezier(0.22, 1, 0.36, 1),
		box-shadow 0.18s ease;
}

.announcement-card:hover {
	translate: 0 -3px;
	box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--color-text-primary) 18%, var(--surface-5));
}

.announcement-card:active {
	translate: 0 -1px;
}

.announcement-card__media {
	aspect-ratio: 16 / 9;
	overflow: hidden;
}

.announcement-card__media img {
	transition: transform 0.4s cubic-bezier(0.22, 1, 0.36, 1);
}

.announcement-card:hover .announcement-card__media img {
	transform: scale(1.04);
}

.announcement-card__badge {
	position: absolute;
	top: 0.5rem;
	left: 0.5rem;
	padding: 0.1rem 0.4rem;
	border-radius: 0.25rem;
	background: rgba(0, 0, 0, 0.62);
	color: #ffffff;
	font-size: 0.6875rem;
	font-weight: 500;
}

.announcement-card__body {
	padding: 0.75rem 0.875rem 0.8125rem;
}

.announcement-card__title {
	color: var(--color-text-primary);
	font-size: 0.875rem;
	font-weight: 500;
	line-height: 1.35;
}

.announcement-card__cta {
	display: flex;
	align-items: center;
	gap: 0.3rem;
	margin-top: 0.375rem;
	color: var(--color-text-secondary);
	font-size: 0.75rem;
	font-weight: 500;
}
</style>
