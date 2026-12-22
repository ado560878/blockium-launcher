<script setup lang="ts">
import { DropdownIcon, GaugeIcon, LayersIcon } from '@modrinth/assets'
import {
	Button,
	Collapsible,
	defineMessages,
	injectPageContext,
	useFormatNumber,
	useScrollIndicator,
	useVIntl,
} from '@modrinth/ui'
import { useResizeObserver } from '@vueuse/core'
import { computed, ref, useId, useTemplateRef } from 'vue'

import DownloadManagerJobRow from './download-manager-job.vue'
import type { DownloadManagerJob } from './use-download-manager'

const props = defineProps<{
	activeJobs: DownloadManagerJob[]
	attentionJobs: DownloadManagerJob[]
	completedJobs: DownloadManagerJob[]
	rate: string
}>()
defineEmits<{
	retry: [id: string]
	cancel: [id: string]
	togglePause: [id: string]
	dismiss: [id: string]
	copyDetails: [id: string]
	clearCompleted: []
	open: []
}>()

const { formatMessage } = useVIntl()
const { showAds } = injectPageContext()
const formatNumber = useFormatNumber()
const messages = defineMessages({
	tasks: { id: 'app.download-manager.tasks', defaultMessage: 'Tasks' },
	summary: {
		id: 'app.download-manager.summary',
		defaultMessage: '{count, plural, one {# task} other {# tasks}}',
	},
	active: { id: 'app.download-manager.active', defaultMessage: 'Active' },
	attention: { id: 'app.download-manager.attention', defaultMessage: 'Needs attention' },
	clearAll: { id: 'app.download-manager.clear-all', defaultMessage: 'Clear all' },
	clearCompleted: {
		id: 'app.download-manager.clear-completed',
		defaultMessage: 'Clear all completed tasks',
	},
	complete: { id: 'app.download-manager.complete', defaultMessage: 'Complete' },
	empty: { id: 'app.download-manager.no-tasks', defaultMessage: 'No tasks' },
	rate: { id: 'app.download-manager.estimated-rate', defaultMessage: 'Estimated download speed' },
})
const panel = useTemplateRef('panel')
const scrollContainer = useTemplateRef<HTMLElement>('scroll-container')
const scrollContent = useTemplateRef<HTMLElement>('scroll-content')
const { showTopFade, showBottomFade, checkScrollState } = useScrollIndicator(scrollContainer)
useResizeObserver(scrollContent, checkScrollState)
const sectionId = useId()
const collapsed = ref(new Set<string>())
const sections = computed(() =>
	[
		{ id: 'active', label: formatMessage(messages.active), jobs: props.activeJobs },
		{ id: 'attention', label: formatMessage(messages.attention), jobs: props.attentionJobs },
		{ id: 'complete', label: formatMessage(messages.complete), jobs: props.completedJobs },
	].filter((section) => section.jobs.length),
)
const totalCount = computed(
	() => props.activeJobs.length + props.attentionJobs.length + props.completedJobs.length,
)

function toggleSection(id: string) {
	if (collapsed.value.has(id)) collapsed.value.delete(id)
	else collapsed.value.add(id)
}

defineExpose({ focus: () => panel.value?.focus() })
</script>

<template>
	<div
		ref="panel"
		role="dialog"
		:aria-label="formatMessage(messages.tasks)"
		tabindex="-1"
		class="task-panel flex w-[382px] max-w-[calc(100vw-2rem)] flex-col overflow-hidden rounded-[22px] outline-none"
	>
		<div class="task-panel__header">
			<span class="task-panel__mark" aria-hidden="true">
				<LayersIcon class="size-[1.05rem]" />
			</span>
			<div class="flex min-w-0 flex-1 flex-col">
				<span class="task-panel__title">{{ formatMessage(messages.tasks) }}</span>
				<span class="task-panel__subtitle">
					<template v-if="totalCount">
						{{ formatMessage(messages.summary, { count: totalCount }) }}
					</template>
					<template v-else>
						{{ formatMessage(messages.empty) }}
					</template>
				</span>
			</div>
			<span
				v-if="rate"
				v-tooltip="formatMessage(messages.rate)"
				class="task-panel__rate tabular-nums"
			>
				<GaugeIcon class="size-3.5 shrink-0" aria-hidden="true" />
				{{ rate }}
			</span>
		</div>

		<div class="relative min-h-0">
			<div
				class="pointer-events-none absolute inset-x-0 top-0 z-10 h-6 bg-gradient-to-b from-surface-3 to-transparent transition-opacity duration-200 motion-reduce:transition-none"
				:class="showTopFade ? 'opacity-100' : 'opacity-0'"
				aria-hidden="true"
			/>
			<div
				ref="scroll-container"
				class="task-panel__scroll min-h-0 overflow-y-auto overscroll-contain"
				:style="{
					maxHeight: `min(32rem, max(0px, calc(100dvh - 8rem - ${showAds ? 250 : 0}px)))`,
				}"
			>
				<div ref="scroll-content" class="flex flex-col gap-3 px-2.5 pb-3 pt-1">
					<div v-if="!sections.length" class="task-panel__empty">
						<span class="task-panel__empty-mark" aria-hidden="true">
							<LayersIcon class="size-5" />
						</span>
						<span>{{ formatMessage(messages.empty) }}</span>
					</div>
					<section
						v-for="section in sections"
						:key="section.id"
						class="task-panel__section"
						:data-section="section.id"
					>
						<div class="task-panel__section-head">
							<button
								type="button"
								class="task-panel__section-toggle"
								:aria-expanded="!collapsed.has(section.id)"
								:aria-controls="`${sectionId}-${section.id}`"
								@click="toggleSection(section.id)"
							>
								<DropdownIcon
									class="size-3.5 shrink-0 transition-transform"
									:class="{ '-rotate-90': collapsed.has(section.id) }"
									aria-hidden="true"
								/>
								<span>{{ section.label }}</span>
								<span class="task-panel__section-count">
									{{ formatNumber(section.jobs.length) }}
								</span>
							</button>
							<Button
								v-if="section.id === 'complete'"
								v-tooltip="formatMessage(messages.clearCompleted)"
								:aria-label="formatMessage(messages.clearCompleted)"
								type="quiet"
								size="xs"
								class="shrink-0"
								:disabled="completedJobs.some((job) => job.busy)"
								@click="$emit('clearCompleted')"
							>
								{{ formatMessage(messages.clearAll) }}
							</Button>
						</div>
						<Collapsible :id="`${sectionId}-${section.id}`" :collapsed="collapsed.has(section.id)">
							<div class="flex flex-col gap-1.5">
								<DownloadManagerJobRow
									v-for="job in section.jobs"
									:key="job.id"
									:job="job"
									@retry="$emit('retry', $event)"
									@cancel="$emit('cancel', $event)"
									@toggle-pause="$emit('togglePause', $event)"
									@dismiss="$emit('dismiss', $event)"
									@copy-details="$emit('copyDetails', $event)"
									@open="$emit('open')"
								/>
							</div>
						</Collapsible>
					</section>
				</div>
			</div>
			<div
				class="pointer-events-none absolute inset-x-0 bottom-0 z-10 h-6 bg-gradient-to-t from-surface-3 to-transparent transition-opacity duration-200 motion-reduce:transition-none"
				:class="showBottomFade ? 'opacity-100' : 'opacity-0'"
				aria-hidden="true"
			/>
		</div>
	</div>
</template>

<style scoped lang="scss">
.task-panel {
	position: relative;
	background: var(--surface-3);
	box-shadow:
		inset 0 0 0 1px var(--surface-5),
		0 16px 40px -18px rgba(0, 0, 0, 0.5);
}

.task-panel__header {
	display: flex;
	align-items: center;
	gap: 0.625rem;
	padding: 0.875rem 0.875rem 0.75rem;
	border-bottom: 1px solid var(--surface-5);
}

.task-panel__mark {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 2rem;
	height: 2rem;
	flex-shrink: 0;
	border-radius: 0.5rem;
	color: var(--color-text-secondary);
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.task-panel__title {
	color: var(--color-text-primary);
	font-size: 0.9375rem;
	font-weight: 600;
	line-height: 1.25;
}

.task-panel__subtitle {
	color: var(--color-text-tertiary);
	font-size: 0.75rem;
	font-weight: 400;
	line-height: 1.35;
}

.task-panel__rate {
	display: inline-flex;
	align-items: center;
	gap: 0.25rem;
	flex-shrink: 0;
	padding: 0.15rem 0.4rem;
	border-radius: 0.375rem;
	color: var(--color-text-secondary);
	background: var(--surface-4);
	font-size: 0.6875rem;
	font-weight: 500;
}

.task-panel__scroll {
	scrollbar-width: thin;
}

.task-panel__empty {
	display: flex;
	flex-direction: column;
	align-items: center;
	justify-content: center;
	gap: 0.5rem;
	padding: 1.5rem 1rem;
	color: var(--color-text-tertiary);
	font-size: 0.8125rem;
	font-weight: 400;
}

.task-panel__empty-mark {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 2.25rem;
	height: 2.25rem;
	border-radius: 0.5rem;
	color: var(--color-text-secondary);
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.task-panel__section {
	display: flex;
	flex-direction: column;
	border-radius: 0.625rem;
	background: var(--surface-2);
	padding: 0.375rem;
}

.task-panel__section-head {
	display: flex;
	align-items: center;
	gap: 0.5rem;
	padding: 0 0.15rem 0.25rem;
}

.task-panel__section-toggle {
	display: flex;
	min-width: 0;
	flex: 1;
	align-items: center;
	gap: 0.35rem;
	border: 0;
	background: transparent;
	padding: 0.15rem 0.25rem;
	color: var(--color-text-secondary);
	font-size: 0.75rem;
	font-weight: 500;
	cursor: pointer;
	border-radius: 0.375rem;

	&:hover {
		color: var(--color-text-primary);
	}

	&:focus-visible {
		outline: 2px solid var(--color-brand);
		outline-offset: 1px;
	}
}

.task-panel__section-count {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	min-width: 1.1rem;
	height: 1.1rem;
	padding: 0 0.25rem;
	border-radius: 0.375rem;
	color: var(--color-text-tertiary);
	background: var(--surface-4);
	font-size: 0.6875rem;
	font-weight: 500;
}

.task-panel__section[data-section='active'] .task-panel__section-toggle {
	color: var(--color-brand, #2b8fff);
}

.task-panel__section[data-section='attention'] .task-panel__section-toggle {
	color: var(--color-orange, #f59e0b);
}
</style>
