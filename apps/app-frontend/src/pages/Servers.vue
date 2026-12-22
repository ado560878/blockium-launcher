<script setup lang="ts">
import {
	CheckIcon,
	ChevronDownIcon,
	CircleAlertIcon,
	CopyIcon,
	HeartIcon,
	LayersIcon,
	LoaderSpinnerIcon,
	PlayIcon,
	RefreshCwIcon,
	ServerIcon,
} from '@modrinth/assets'
import { Button, defineMessages, injectNotificationManager, useVIntl } from '@modrinth/ui'
import { useQuery } from '@tanstack/vue-query'
import { onClickOutside } from '@vueuse/core'
import { computed, inject, onActivated, onDeactivated, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import { handleSevereError } from '@/composables/use-error.js'
import { type BlockiumServer, fetchBlockiumServers } from '@/helpers/blockium-servers'
import type { GameInstance } from '@/helpers/types'
import { start_join_server } from '@/helpers/worlds'
import { instanceListQueryOptions } from '@/pages/instance/query-options'
import { useRootBreadcrumb } from '@/shared/breadcrumbs'

defineOptions({ name: 'ServersPage' })

const { formatMessage } = useVIntl()
const { addNotification } = injectNotificationManager()
const router = useRouter()
const showCreationModal = inject<(() => void) | null>('showCreationModal', null)

const messages = defineMessages({
	title: { id: 'app.servers.title', defaultMessage: 'Servers' },
	subtitle: {
		id: 'app.servers.subtitle',
		defaultMessage: 'Servers picked by the Blockium team. Choose an instance and join.',
	},
	refresh: { id: 'app.servers.refresh', defaultMessage: 'Refresh list' },
	join: { id: 'app.servers.join', defaultMessage: 'Join' },
	joining: { id: 'app.servers.joining', defaultMessage: 'Joining' },
	copyAddress: { id: 'app.servers.copy-address', defaultMessage: 'Copy address' },
	copied: { id: 'app.servers.copied', defaultMessage: 'Server address copied' },
	instanceLabel: {
		id: 'app.servers.instance-label',
		defaultMessage: 'Instance to join with',
	},
	noInstance: {
		id: 'app.servers.no-instance',
		defaultMessage: 'Create an instance first to join.',
	},
	createInstance: { id: 'app.servers.create-instance', defaultMessage: 'Create instance' },
	emptyTitle: { id: 'app.servers.empty.title', defaultMessage: 'No servers yet' },
	emptyBody: {
		id: 'app.servers.empty.body',
		defaultMessage: 'New servers will show up here when they are added.',
	},
	offlineTitle: {
		id: 'app.servers.offline.title',
		defaultMessage: 'Could not load the server list',
	},
	offlineBody: {
		id: 'app.servers.offline.body',
		defaultMessage: 'Check your connection and try again.',
	},
	launchBlocked: {
		id: 'app.servers.launch-blocked',
		defaultMessage: 'This instance cannot be started right now.',
	},
})

const serversQuery = useQuery({
	queryKey: ['blockium', 'servers'],
	networkMode: 'always',
	queryFn: fetchBlockiumServers,
	staleTime: 60_000,
})

const instancesQuery = useQuery(instanceListQueryOptions())

const servers = computed<BlockiumServer[]>(() => serversQuery.data.value ?? [])
const instances = computed<GameInstance[]>(() => instancesQuery.data.value ?? [])

const selectedInstanceId = ref<string | null>(null)
const joiningServerId = ref<number | null>(null)
const instancePickerOpen = ref(false)
const instancePickerRoot = ref<HTMLElement | null>(null)

const playableInstances = computed(() =>
	instances.value.filter((instance) => instance.install_stage === 'installed'),
)

const selectedInstance = computed(
	() =>
		playableInstances.value.find((instance) => instance.id === selectedInstanceId.value) ?? null,
)

watch(
	playableInstances,
	(available) => {
		if (selectedInstanceId.value && available.some((i) => i.id === selectedInstanceId.value)) {
			return
		}

		const sorted = [...available].sort((left, right) => {
			const leftPlayed = left.last_played ? new Date(left.last_played).getTime() : 0
			const rightPlayed = right.last_played ? new Date(right.last_played).getTime() : 0
			if (leftPlayed !== rightPlayed) return rightPlayed - leftPlayed
			return new Date(right.created).getTime() - new Date(left.created).getTime()
		})

		selectedInstanceId.value = sorted[0]?.id ?? null
		if (!sorted.length) {
			instancePickerOpen.value = false
		}
	},
	{ immediate: true },
)

onClickOutside(instancePickerRoot, () => {
	instancePickerOpen.value = false
})

function toggleInstancePicker() {
	instancePickerOpen.value = !instancePickerOpen.value
}

function chooseInstance(instanceId: string) {
	selectedInstanceId.value = instanceId
	instancePickerOpen.value = false
}

const breadcrumb = useRootBreadcrumb({
	slot: 'root',
	id: 'servers',
	label: formatMessage(messages.title),
	to: '/servers',
	visual: { type: 'icon', component: HeartIcon },
})
onActivated(breadcrumb.reset)
onDeactivated(() => {
	instancePickerOpen.value = false
})

const iconErrors = ref<Set<number>>(new Set())
function markIconError(serverId: number) {
	iconErrors.value = new Set(iconErrors.value).add(serverId)
}

function initialLetter(name: string) {
	return name.trim().charAt(0).toLocaleUpperCase('tr-TR')
}

async function joinServer(server: BlockiumServer) {
	const instance = selectedInstance.value
	if (!instance || joiningServerId.value !== null) return

	if (instance.launch_blocked) {
		addNotification({
			type: 'error',
			title: formatMessage(messages.title),
			text: formatMessage(messages.launchBlocked),
		})
		return
	}

	joiningServerId.value = server.id
	try {
		await start_join_server(instance.id, server.address)
	} catch (error) {
		handleSevereError(error as Error, { instanceId: instance.id })
	} finally {
		joiningServerId.value = null
	}
}

async function copyAddress(server: BlockiumServer) {
	try {
		await navigator.clipboard.writeText(server.address)
		addNotification({ type: 'success', title: formatMessage(messages.copied) })
	} catch {
		// Clipboard access can be denied; the button is a convenience only.
	}
}

function refresh() {
	void serversQuery.refetch()
	void instancesQuery.refetch()
}

function createInstance() {
	if (showCreationModal) {
		showCreationModal()
		return
	}
	void router.push('/')
}
</script>

<template>
	<div class="servers-page">
		<header class="servers-page__head">
			<div class="servers-page__heading">
				<span class="servers-page__mark" aria-hidden="true">
					<HeartIcon />
				</span>
				<div class="min-w-0">
					<h1 class="servers-page__title">{{ formatMessage(messages.title) }}</h1>
					<p class="servers-page__subtitle">{{ formatMessage(messages.subtitle) }}</p>
				</div>
			</div>

			<div class="servers-page__actions">
				<div
					v-if="playableInstances.length"
					ref="instancePickerRoot"
					class="servers-instance"
					:class="{ 'servers-instance--open': instancePickerOpen }"
					@keydown.esc.stop="instancePickerOpen = false"
				>
					<span class="servers-instance__label">{{ formatMessage(messages.instanceLabel) }}</span>
					<Button
						type="outlined"
						class="servers-instance__trigger"
						aria-haspopup="listbox"
						:aria-expanded="instancePickerOpen"
						:title="
							selectedInstance
								? `${selectedInstance.name} · ${selectedInstance.loader} ${selectedInstance.game_version}`
								: undefined
						"
						@click="toggleInstancePicker"
					>
						<LayersIcon aria-hidden="true" />
						<span class="servers-instance__name">{{ selectedInstance?.name }}</span>
						<ChevronDownIcon class="servers-instance__chevron" aria-hidden="true" />
					</Button>

					<Transition name="servers-picker">
						<div
							v-if="instancePickerOpen"
							class="servers-instance__panel"
							role="listbox"
							:aria-label="formatMessage(messages.instanceLabel)"
						>
							<div class="servers-instance__panel-head">
								<span>{{ formatMessage(messages.instanceLabel) }}</span>
								<span class="servers-instance__count">{{ playableInstances.length }}</span>
							</div>
							<div class="servers-instance__list">
								<button
									v-for="instance in playableInstances"
									:key="instance.id"
									type="button"
									role="option"
									class="instance-option"
									:class="{ 'instance-option--selected': instance.id === selectedInstanceId }"
									:aria-selected="instance.id === selectedInstanceId"
									@click="chooseInstance(instance.id)"
								>
									<span class="instance-option__mark" aria-hidden="true">
										{{ initialLetter(instance.name) }}
									</span>
									<span class="instance-option__text">
										<span class="instance-option__name">{{ instance.name }}</span>
										<span class="instance-option__meta">
											<span class="instance-option__loader">{{ instance.loader }}</span>
											<span>{{ instance.game_version }}</span>
										</span>
									</span>
									<span class="instance-option__check" aria-hidden="true">
										<CheckIcon />
									</span>
								</button>
							</div>
						</div>
					</Transition>
				</div>
				<Button type="outlined" :disabled="serversQuery.isFetching.value" @click="refresh">
					<RefreshCwIcon :class="{ 'animate-spin': serversQuery.isFetching.value }" />
					{{ formatMessage(messages.refresh) }}
				</Button>
			</div>
		</header>

		<div v-if="serversQuery.isPending.value" class="servers-page__state">
			<LoaderSpinnerIcon class="size-6 animate-spin text-brand" />
			<span>{{ formatMessage(messages.refresh) }}</span>
		</div>

		<div v-else-if="serversQuery.data.value === null" class="servers-page__state">
			<CircleAlertIcon class="size-7 text-secondary" />
			<strong>{{ formatMessage(messages.offlineTitle) }}</strong>
			<p>{{ formatMessage(messages.offlineBody) }}</p>
		</div>

		<div v-else-if="!servers.length" class="servers-page__state">
			<ServerIcon class="size-7 text-secondary" />
			<strong>{{ formatMessage(messages.emptyTitle) }}</strong>
			<p>{{ formatMessage(messages.emptyBody) }}</p>
		</div>

		<template v-else>
			<div v-if="!selectedInstance" class="servers-page__notice">
				<ServerIcon class="size-5 shrink-0 text-brand" />
				<span class="min-w-0 flex-1">{{ formatMessage(messages.noInstance) }}</span>
				<Button type="colored" color="brand" size="sm" @click="createInstance">
					{{ formatMessage(messages.createInstance) }}
				</Button>
			</div>

			<div class="servers-grid">
				<article v-for="server in servers" :key="server.id" class="server-card">
					<span class="server-card__icon">
						<img
							v-if="server.iconUrl && !iconErrors.has(server.id)"
							:src="server.iconUrl"
							alt=""
							loading="lazy"
							@error="markIconError(server.id)"
						/>
						<span v-else class="server-card__icon-fallback">
							{{ initialLetter(server.name) }}
						</span>
					</span>
					<div class="server-card__body">
						<div class="server-card__heading">
							<h2 class="server-card__name">{{ server.name }}</h2>
							<span v-if="server.tag" class="server-card__tag">{{ server.tag }}</span>
						</div>
						<button
							v-tooltip="formatMessage(messages.copyAddress)"
							type="button"
							class="server-card__address"
							@click="copyAddress(server)"
						>
							<span class="truncate">{{ server.address }}</span>
							<CopyIcon class="size-3.5 shrink-0" />
						</button>
						<p v-if="server.description" class="server-card__description">
							{{ server.description }}
						</p>
						<div class="server-card__foot">
							<button
								type="button"
								class="server-card__join"
								:disabled="!selectedInstance || joiningServerId === server.id"
								@click="joinServer(server)"
							>
								<LoaderSpinnerIcon
									v-if="joiningServerId === server.id"
									class="animate-spin"
								/>
								<PlayIcon v-else />
								<span>{{
									joiningServerId === server.id
										? formatMessage(messages.joining)
										: formatMessage(messages.join)
								}}</span>
							</button>
						</div>
					</div>
				</article>
			</div>
		</template>
	</div>
</template>

<style lang="scss" scoped>
.servers-page {
	display: flex;
	flex-direction: column;
	gap: 1rem;
	height: 100%;
	min-width: 0;
	padding: 1.5rem;
	box-sizing: border-box;
}

.servers-page__head {
	display: flex;
	align-items: flex-end;
	justify-content: space-between;
	gap: 1rem;
	flex-wrap: wrap;
}

.servers-page__heading {
	display: flex;
	align-items: center;
	gap: 0.75rem;
	min-width: 0;
}

.servers-page__mark {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 2.75rem;
	height: 2.75rem;
	flex-shrink: 0;
	border-radius: 0.75rem;
	color: var(--color-text-secondary);
	background: var(--surface-2);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.servers-page__mark svg {
	width: 1.35rem;
	height: 1.35rem;
}

.servers-page__title {
	margin: 0;
	font-size: 1.375rem;
	font-weight: 600;
	line-height: 1.2;
	letter-spacing: -0.01em;
	color: var(--color-text-primary);
}

.servers-page__subtitle {
	margin: 0.25rem 0 0;
	font-size: 0.8125rem;
	line-height: 1.4;
	color: var(--color-text-tertiary);
}

.servers-page__actions {
	display: flex;
	align-items: center;
	gap: 0.5rem;
	flex-wrap: wrap;
}

.servers-instance {
	position: relative;
	display: flex;
	flex-direction: row;
	align-items: center;
	gap: 0.5rem;
	z-index: 20;
}

.servers-instance__label {
	font-size: 0.8125rem;
	font-weight: 500;
	white-space: nowrap;
	color: var(--color-text-tertiary);
}

.servers-instance__trigger {
	max-width: 19rem;
}

.servers-instance__name {
	min-width: 0;
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.servers-instance__chevron {
	transition: rotate 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.servers-instance--open .servers-instance__chevron {
	rotate: 180deg;
}

.servers-instance__panel {
	position: absolute;
	top: calc(100% + 0.5rem);
	right: 0;
	z-index: 30;
	width: min(20rem, 78vw);
	padding: 0.4rem;
	border-radius: 1rem;
	background: var(--surface-3);
	box-shadow:
		inset 0 0 0 1px var(--surface-5),
		0 12px 32px rgba(0, 0, 0, 0.24);
	transform-origin: top right;
}

.servers-instance__panel-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 0.5rem;
	padding: 0.35rem 0.55rem 0.45rem;
	font-size: 0.75rem;
	font-weight: 500;
	color: var(--color-text-tertiary);
}

.servers-instance__count {
	min-width: 1.35rem;
	padding: 0.1rem 0.4rem;
	border-radius: 0.375rem;
	background: var(--surface-4);
	font-size: 0.6875rem;
	font-weight: 500;
	text-align: center;
}

.servers-instance__list {
	display: flex;
	flex-direction: column;
	gap: 0.2rem;
	max-height: 16rem;
	padding-right: 0.1rem;
	overflow-y: auto;
}

.instance-option {
	display: flex;
	align-items: center;
	gap: 0.55rem;
	width: 100%;
	padding: 0.45rem 0.5rem;
	border: none;
	border-radius: 0.75rem;
	background: transparent;
	box-shadow: inset 0 0 0 1px transparent;
	color: var(--color-text-primary);
	font: inherit;
	text-align: left;
	cursor: pointer;
	transition:
		background-color 0.18s ease,
		box-shadow 0.18s ease;
}

.instance-option:hover {
	background: var(--surface-4);
}

.instance-option--selected {
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.instance-option:focus-visible {
	outline: 2px solid var(--color-brand);
	outline-offset: 1px;
}

.instance-option__mark {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 2rem;
	height: 2rem;
	flex-shrink: 0;
	border-radius: 0.5rem;
	background: var(--surface-3);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	font-size: 0.8125rem;
	font-weight: 600;
	color: var(--color-text-secondary);
}

.instance-option--selected .instance-option__mark {
	color: var(--color-text-primary);
}

.instance-option__text {
	display: flex;
	flex-direction: column;
	gap: 0.15rem;
	min-width: 0;
	flex: 1;
}

.instance-option__name {
	overflow: hidden;
	font-size: 0.8125rem;
	font-weight: 500;
	line-height: 1.3;
	text-overflow: ellipsis;
	white-space: nowrap;
}

.instance-option__meta {
	display: flex;
	align-items: center;
	gap: 0.35rem;
	font-size: 0.75rem;
	font-weight: 400;
	white-space: nowrap;
	color: var(--color-text-tertiary);
}

.instance-option__loader {
	padding: 0.1rem 0.4rem;
	border-radius: 0.375rem;
	background: var(--surface-3);
	font-size: 0.6875rem;
	font-weight: 500;
	color: var(--color-text-secondary);
}

.instance-option--selected .instance-option__loader {
	color: var(--color-text-primary);
}

.instance-option__check {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 1.2rem;
	height: 1.2rem;
	flex-shrink: 0;
	color: var(--color-brand);
	opacity: 0;
	scale: 0.85;
	transition:
		opacity 0.16s ease,
		scale 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.instance-option__check svg {
	width: 1rem;
	height: 1rem;
}

.instance-option--selected .instance-option__check {
	opacity: 1;
	scale: 1;
}

.servers-picker-enter-active,
.servers-picker-leave-active {
	transition:
		opacity 0.16s ease,
		transform 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.servers-picker-enter-from,
.servers-picker-leave-to {
	opacity: 0;
	transform: translateY(-4px);
}

.servers-page__state {
	display: flex;
	flex-direction: column;
	align-items: center;
	justify-content: center;
	gap: 0.4rem;
	margin: auto;
	padding: 3rem 1rem;
	text-align: center;
	color: var(--color-text-tertiary);
}

.servers-page__state strong {
	color: var(--color-text-primary);
	font-size: 0.9375rem;
	font-weight: 600;
}

.servers-page__state p {
	margin: 0;
	font-size: 0.8125rem;
}

.servers-page__notice {
	display: flex;
	align-items: center;
	gap: 0.6rem;
	padding: 0.6rem 0.75rem;
	border-radius: 0.75rem;
	background: var(--surface-2);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	font-size: 0.8125rem;
	color: var(--color-text-secondary);
}

.servers-grid {
	display: grid;
	grid-template-columns: repeat(auto-fill, minmax(min(320px, 100%), 1fr));
	gap: 0.75rem;
	align-content: start;
	min-width: 0;
	overflow-y: auto;
	padding-bottom: 0.5rem;
}

/* Sponsor sunucu kartı: solda yuvarlatılmış sunucu görseli; sağında ad + etiket,
   adres, isteğe bağlı açıklama ve turkuaz "Katıl" butonu. */
.server-card {
	display: flex;
	align-items: flex-start;
	gap: 0.8rem;
	min-width: 0;
	padding: 0.875rem;
	border-radius: 0.9375rem;
	background: var(--surface-3);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	transition:
		box-shadow 0.18s ease,
		background-color 0.18s ease;
}

.server-card:hover {
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--color-text-primary) 14%, var(--surface-5));
}

.server-card__icon {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 3.5rem;
	height: 3.5rem;
	flex-shrink: 0;
	overflow: hidden;
	border-radius: 0.75rem;
	background: var(--surface-2);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.server-card__icon img {
	display: block;
	width: 100%;
	height: 100%;
	object-fit: cover;
}

.server-card__icon-fallback {
	font-size: 1.25rem;
	font-weight: 700;
	color: var(--color-text-secondary);
}

.server-card__body {
	display: flex;
	flex-direction: column;
	align-items: flex-start;
	gap: 0.2rem;
	min-width: 0;
	flex: 1;
}

.server-card__heading {
	display: flex;
	align-items: center;
	flex-wrap: wrap;
	gap: 0.45rem;
	min-width: 0;
	max-width: 100%;
}

.server-card__name {
	margin: 0;
	overflow: hidden;
	font-size: 1.125rem;
	font-weight: 700;
	line-height: 1.25;
	letter-spacing: -0.01em;
	text-overflow: ellipsis;
	white-space: nowrap;
	color: var(--color-text-primary);
}

.server-card__tag {
	flex-shrink: 0;
	padding: 0.18rem 0.55rem;
	border-radius: 999px;
	background: var(--surface-5);
	color: var(--color-text-secondary);
	font-size: 0.72rem;
	font-weight: 600;
	line-height: 1.35;
	white-space: nowrap;
}

.server-card__address {
	display: inline-flex;
	align-items: center;
	gap: 0.35rem;
	min-width: 0;
	max-width: 100%;
	padding: 0;
	border: none;
	background: transparent;
	font-family: ui-monospace, 'Cascadia Mono', 'Segoe UI Mono', Consolas, monospace;
	font-size: 0.8125rem;
	font-weight: 400;
	line-height: 1.35;
	letter-spacing: 0.01em;
	text-align: left;
	color: var(--color-text-tertiary);
	cursor: pointer;
	transition: color 0.18s ease;
}

.server-card__address:hover {
	color: var(--color-text-primary);
}

.server-card__address span {
	min-width: 0;
}

.server-card__description {
	margin: 0.15rem 0 0;
	display: -webkit-box;
	overflow: hidden;
	font-size: 0.8125rem;
	line-height: 1.4;
	color: var(--color-text-secondary);
	-webkit-line-clamp: 2;
	line-clamp: 2;
	-webkit-box-orient: vertical;
}

.server-card__foot {
	display: flex;
	align-items: center;
	margin-top: 0.45rem;
}

.server-card__join {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	gap: 0.45rem;
	height: 2.25rem;
	padding: 0 1rem;
	border: none;
	border-radius: 0.625rem;
	background: #22d3ee;
	color: #06222b;
	font: inherit;
	font-size: 0.875rem;
	font-weight: 600;
	line-height: 1;
	white-space: nowrap;
	cursor: pointer;
	transition:
		background-color 0.18s ease,
		filter 0.18s ease;
}

.server-card__join:hover:not(:disabled) {
	background: #3bdcf3;
}

.server-card__join:focus-visible {
	outline: 2px solid var(--color-brand);
	outline-offset: 2px;
}

.server-card__join:disabled {
	opacity: 0.5;
	cursor: not-allowed;
}

.server-card__join svg {
	width: 1rem;
	height: 1rem;
	flex-shrink: 0;
}
</style>
