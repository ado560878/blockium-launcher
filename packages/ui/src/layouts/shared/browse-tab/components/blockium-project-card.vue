<script setup lang="ts">
import type { Labrinth } from '@modrinth/api-client'
import { DownloadIcon } from '@modrinth/assets'
import { computed } from 'vue'

import AutoLink from '#ui/components/base/AutoLink.vue'
import { Button, IconButton } from '#ui/components/base/buttons'
import SmartClickable from '#ui/components/base/SmartClickable.vue'
import ProjectCardEnvironment from '#ui/components/project/card/ProjectCardEnvironment.vue'
import ProjectCardTags from '#ui/components/project/card/ProjectCardTags.vue'

import type { CardAction } from '../types'

const props = withDefaults(
	defineProps<{
		result: Labrinth.Search.v3.ResultSearchProject
		// eslint-disable-next-line @typescript-eslint/no-explicit-any
		link: any
		tags?: string[]
		allTags?: string[]
		deprioritizedTags?: string[]
		excludeLoaders?: boolean
		environment?: string
		displayedDate?: 'published' | 'updated'
		actions?: CardAction[]
	}>(),
	{
		tags: () => [],
		allTags: () => [],
		deprioritizedTags: () => [],
		excludeLoaders: false,
		environment: undefined,
		displayedDate: 'updated',
		actions: () => [],
	},
)

const emit = defineEmits<{
	contextmenu: [event: MouseEvent]
}>()

const iconUrl = computed(() => props.result.icon_url ?? undefined)
const authorName = computed(() => props.result.organization ?? props.result.author)

const dateLabel = computed(() => {
	const raw =
		props.displayedDate === 'published' ? props.result.date_created : props.result.date_modified
	if (!raw) return ''
	const date = new Date(raw)
	if (Number.isNaN(date.getTime())) return ''
	return date.toLocaleDateString(undefined, { month: 'short', year: 'numeric' })
})

function formatCount(value?: number) {
	if (!value) return '0'
	if (value < 1000) return String(value)
	if (value < 1_000_000) return `${(value / 1000).toFixed(value < 10_000 ? 1 : 0)}K`
	return `${(value / 1_000_000).toFixed(1)}M`
}
</script>

<template>
	<SmartClickable class="w-full min-w-0">
		<template #clickable>
			<AutoLink
				:to="link"
				class="no-outline no-click-animation custom-focus-indicator"
				@contextmenu.prevent.stop="emit('contextmenu', $event)"
			/>
		</template>
		<article class="bk-card">
			<header class="bk-card__top">
				<span class="bk-card__avatar">
					<img v-if="iconUrl" :src="iconUrl" alt="" loading="lazy" />
					<span v-else class="bk-card__avatar-fallback">
						{{ result.name?.charAt(0)?.toUpperCase() ?? '?' }}
					</span>
				</span>
				<span class="bk-card__heading">
					<span class="bk-card__title">{{ result.name }}</span>
					<span class="bk-card__author">{{ authorName }}</span>
				</span>
				<span v-if="dateLabel" class="bk-card__date">{{ dateLabel }}</span>
			</header>

			<p class="bk-card__summary">{{ result.summary }}</p>

			<div class="bk-card__meta">
				<ProjectCardEnvironment v-if="environment" :environment="environment" />
				<ProjectCardTags
					v-if="tags.length"
					:tags="tags"
					:exclude-loaders="excludeLoaders"
					:deprioritized-tags="deprioritizedTags"
					:max-tags="4"
				/>
			</div>

			<footer class="bk-card__foot">
				<span class="bk-card__downloads">
					<DownloadIcon />
					{{ formatCount(result.downloads) }}
				</span>

				<div v-if="actions.length" class="bk-card__actions smart-clickable:allow-pointer-events">
					<template v-for="action in actions" :key="action.key">
						<IconButton
							v-if="action.circular"
							v-tooltip="action.tooltip"
							size="sm"
							class="bk-lift"
							:type="
								action.type === 'transparent'
									? 'quiet'
									: action.type === 'outlined'
										? 'outlined'
										: 'base'
							"
							:color="action.color && action.color !== 'standard' ? action.color : undefined"
							:label="action.label || action.tooltip || action.key"
							:disabled="action.disabled"
							@click.stop="action.onClick"
						>
							<component :is="action.icon" :class="action.iconClass" />
						</IconButton>
						<Button
							v-else
							v-tooltip="action.tooltip"
							size="sm"
							:type="action.type === 'transparent' ? 'quiet' : 'base'"
							:color="action.color && action.color !== 'standard' ? action.color : undefined"
							:disabled="action.disabled"
							@click.stop="action.onClick"
						>
							<component :is="action.icon" :class="action.iconClass" />
							{{ action.label }}
						</Button>
					</template>
				</div>
			</footer>
		</article>
	</SmartClickable>
</template>

<style scoped>
.bk-card {
	display: flex;
	flex-direction: column;
	gap: 0.6rem;
	height: 100%;
	min-width: 0;
	overflow: hidden;
	padding: 0.85rem 0.95rem 0.75rem;
	border-radius: 1.05rem;
	background: var(--surface-3);
	box-shadow:
		inset 0 0 0 1px rgba(255, 255, 255, 0.06),
		0 1px 2px rgba(0, 0, 0, 0.24);
	transition:
		box-shadow 0.22s ease,
		background-color 0.22s ease,
		transform 0.28s cubic-bezier(0.22, 1.3, 0.36, 1);
}

.smart-clickable:hover .bk-card,
.smart-clickable:focus-within .bk-card {
	background: var(--surface-4);
	box-shadow:
		inset 0 0 0 1px rgba(43, 143, 255, 0.3),
		var(--shadow-glow-subtle),
		0 6px 22px rgba(0, 0, 0, 0.32);
	transform: translateY(-3px);
}

.smart-clickable:active .bk-card {
	transform: translateY(-1px) scale(0.995);
}

.bk-card__top {
	display: flex;
	align-items: center;
	gap: 0.6rem;
	min-width: 0;
}

.bk-card__avatar {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 2.6rem;
	height: 2.6rem;
	flex-shrink: 0;
	overflow: hidden;
	border-radius: 0.7rem;
	background: var(--surface-4);
}

.bk-card__avatar img {
	width: 100%;
	height: 100%;
	object-fit: cover;
}

.bk-card__avatar-fallback {
	color: var(--color-brand);
	font-size: 1rem;
	font-weight: 700;
}

.bk-card__heading {
	display: flex;
	flex-direction: column;
	gap: 0.05rem;
	min-width: 0;
	flex: 1;
}

.bk-card__title {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	color: var(--color-contrast, #eaf2ff);
	font-size: 0.92rem;
	font-weight: 650;
	letter-spacing: -0.005em;
}

.bk-card__author {
	overflow: hidden;
	text-overflow: ellipsis;
	white-space: nowrap;
	color: var(--color-text-tertiary, #8d96a3);
	font-size: 0.74rem;
	font-weight: 500;
}

.bk-card__date {
	flex-shrink: 0;
	color: var(--color-text-tertiary, #8d96a3);
	font-size: 0.68rem;
	font-weight: 600;
	letter-spacing: 0.02em;
}

.bk-card__summary {
	margin: 0;
	color: var(--color-text-secondary, #94a3bd);
	font-size: 0.78rem;
	line-height: 1.45;
	display: -webkit-box;
	-webkit-line-clamp: 2;
	line-clamp: 2;
	-webkit-box-orient: vertical;
	overflow: hidden;
}

.bk-card__meta {
	display: flex;
	align-items: center;
	gap: 0.35rem;
	flex-wrap: wrap;
	min-width: 0;
	margin-top: auto;
}

.bk-card__foot {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 0.5rem;
	min-width: 0;
	padding-top: 0.45rem;
	border-top: 1px solid rgba(255, 255, 255, 0.06);
}

.bk-card__downloads {
	display: inline-flex;
	align-items: center;
	gap: 0.3rem;
	min-width: 0;
	overflow: hidden;
	color: var(--color-text-tertiary, #8d96a3);
	font-size: 0.74rem;
	font-weight: 650;
	font-variant-numeric: tabular-nums;
	white-space: nowrap;
	text-overflow: ellipsis;
}

.bk-card__downloads svg {
	flex-shrink: 0;
	width: 0.85rem;
	height: 0.85rem;
}

.bk-card__actions {
	display: flex;
	align-items: center;
	gap: 0.3rem;
	flex-shrink: 0;
}

.bk-card__actions > svg,
.bk-card__actions :deep(svg) {
	transition: transform 0.34s cubic-bezier(0.22, 1.2, 0.36, 1);
	transform-origin: 50% 70%;
}

.smart-clickable:hover .bk-card__actions > svg,
.smart-clickable:hover .bk-card__actions :deep(svg) {
	transform: rotate(-9deg) scale(1.06);
}
</style>
