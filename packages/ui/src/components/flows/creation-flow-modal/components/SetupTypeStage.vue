<template>
	<div class="creation-setup" :aria-busy="ctx.navigating.value">
		<div class="creation-setup__hero">
			<div class="relative flex flex-col gap-1">
				<span class="creation-setup__eyebrow">
					<BoxesIcon class="size-4" />
					{{ formatMessage(messages.knownProjectPrompt) }}
				</span>
			</div>
			<Combobox
				ref="projectSearchCombobox"
				v-model="ctx.projectSearchProjectId.value"
				v-tooltip="ctx.finishDisabled.value ? ctx.finishDisabledTooltip.value : undefined"
				class="relative"
				:options="ctx.projectSearchOptions.value"
				searchable
				show-search-icon
				:show-chevron="false"
				:disabled="ctx.finishDisabled.value || ctx.navigating.value"
				:search-placeholder="formatMessage(messages.searchProjectPlaceholder)"
				:no-options-message="
					searchLoading
						? formatMessage(commonMessages.loadingLabel)
						: formatMessage(messages.noResultsFound)
				"
				:disable-search-filter="true"
				@search-input="handleSearch"
			>
				<template #option-suffix="{ item }">
					<div
						class="flex shrink-0 items-center gap-1.5 text-sm font-semibold text-secondary opacity-0 transition-opacity group-hover/option:opacity-100 group-data-[focused=true]/option:opacity-100"
					>
						<span>
							{{
								formatMessage(
									isModpackOption(item.value)
										? messages.installModpack
										: ctx.flowType === 'instance'
											? messages.createInstance
											: commonMessages.continueButton,
								)
							}}
						</span>
						<DownloadIcon v-if="isModpackOption(item.value)" class="size-5 shrink-0" />
						<RightArrowIcon v-else class="size-5 shrink-0" />
					</div>
				</template>
			</Combobox>
		</div>

		<div class="flex items-center gap-3">
			<div class="h-[1px] w-full flex-1 bg-surface-5" />
			<span class="text-sm text-secondary">{{ formatMessage(commonMessages.orLabel) }}</span>
			<div class="h-[1px] w-full flex-1 bg-surface-5" />
		</div>

		<div class="flex items-center gap-2">
			<span class="creation-setup__step">{{ setupTypeTitle }}</span>
			<span class="creation-setup__rule" aria-hidden="true" />
		</div>

		<template v-if="ctx.flowType === 'instance'">
			<div class="creation-setup__grid">
				<BigOptionButton
					class="creation-setup__recommended"
					:disabled="ctx.navigating.value"
					:icon="SparklesIcon"
					:title="formatMessage(messages.recommendedTitle)"
					:description="formatMessage(messages.recommendedDescription)"
					@click="createRecommended"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="BoxesIcon"
					:title="formatMessage(messages.customSetupTitle)"
					:description="formatMessage(messages.customSetupDescription)"
					@click="setSetupType('custom')"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="CompassIcon"
					:title="formatMessage(messages.modpackBaseTitle)"
					:description="formatMessage(messages.modpackBaseDescription)"
					@click="browseModpacks"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="UploadIcon"
					:title="formatMessage(messages.uploadModpackTitle)"
					:description="formatMessage(messages.uploadModpackDescription)"
					@click="triggerFileInput"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="BoxImportIcon"
					:title="formatMessage(messages.importInstanceTitle)"
					:description="formatMessage(messages.importInstanceDescription)"
					@click="ctx.setImportMode()"
				/>
			</div>
		</template>

		<template v-else>
			<div class="creation-setup__grid">
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="CompassIcon"
					:title="formatMessage(messages.modpackBaseTitle)"
					:description="formatMessage(messages.modpackBaseDescription)"
					@click="browseModpacks"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="UploadIcon"
					:title="formatMessage(messages.uploadModpackTitle)"
					:description="formatMessage(messages.uploadModpackDescription)"
					@click="triggerFileInput"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="BoxesIcon"
					:title="formatMessage(messages.customSetupTitle)"
					:description="formatMessage(messages.customSetupDescription)"
					@click="setSetupType('custom')"
				/>
				<BigOptionButton
					v-if="ctx.flowType === 'server-onboarding' || ctx.flowType === 'reset-server'"
					v-tooltip="ctx.finishDisabled.value ? ctx.finishDisabledTooltip.value : undefined"
					:disabled="ctx.navigating.value || ctx.finishDisabled.value"
					:icon="AnvilIcon"
					:title="formatMessage(curseforgeMessages.title)"
					:description="formatMessage(curseforgeMessages.description)"
					@click="ctx.setSetupType('curseforge')"
				/>
				<BigOptionButton
					:disabled="ctx.navigating.value"
					:icon="BoxIcon"
					:title="formatMessage(messages.vanillaMinecraftTitle)"
					:description="formatMessage(messages.vanillaMinecraftDescription)"
					@click="setSetupType('vanilla')"
				/>
			</div>
		</template>
	</div>
</template>

<script setup lang="ts">
import {
	AnvilIcon,
	BoxesIcon,
	BoxIcon,
	BoxImportIcon,
	CompassIcon,
	DownloadIcon,
	RightArrowIcon,
	SparklesIcon,
	UploadIcon,
} from '@modrinth/assets'
import { commonMessages, defineMessages, useVIntl } from '@modrinth/ui'
import { computed, h, markRaw, onMounted, ref, watch } from 'vue'

import { useDebugLogger } from '#ui/composables/debug-logger'

import { injectFilePicker } from '../../../../providers'
import BigOptionButton from '../../../base/BigOptionButton.vue'
import Combobox from '../../../base/Combobox.vue'
import { injectCreationFlowContext } from '../creation-flow-context'
import { curseforgeMessages } from '../curseforge'

const debug = useDebugLogger('SetupTypeStage')
const ctx = injectCreationFlowContext()
const filePicker = injectFilePicker()
const { setSetupType: _setSetupType } = ctx
const { formatMessage } = useVIntl()

const searchLoading = ref(false)
const projectSearchCombobox = ref<{ $el: HTMLElement }>()

const messages = defineMessages({
	recommendedTitle: {
		id: 'creation-flow.modal.setup-type.option.recommended.title',
		defaultMessage: 'Recommended',
	},
	recommendedDescription: {
		id: 'creation-flow.modal.setup-type.option.recommended.description',
		defaultMessage:
			'Fabric 1.21.8 with Sodium, Lithium and the Blockium interface, ready in one click.',
	},
	knownProjectPrompt: {
		id: 'creation-flow.modal.project.known-project.prompt',
		defaultMessage: 'Already know what you want to play?',
	},
	searchProjectPlaceholder: {
		id: 'creation-flow.modal.project.search.placeholder',
		defaultMessage: 'Search mods, modpacks, and more...',
	},
	noResultsFound: {
		id: 'creation-flow.modal.project.search.no-results',
		defaultMessage: 'No results found',
	},
	installModpack: {
		id: 'creation-flow.modal.project.search.install-modpack',
		defaultMessage: 'Install modpack',
	},
	createInstance: {
		id: 'creation-flow.modal.project.search.create-instance',
		defaultMessage: 'Create instance',
	},
	instanceTypeTitle: {
		id: 'creation-flow.modal.setup-type.title.instance',
		defaultMessage: 'Choose instance type',
	},
	installationTypeTitle: {
		id: 'creation-flow.modal.setup-type.title.installation',
		defaultMessage: 'Select installation type',
	},
	worldTypeTitle: {
		id: 'creation-flow.modal.setup-type.title.world',
		defaultMessage: 'Select world type',
	},
	customSetupTitle: {
		id: 'creation-flow.modal.setup-type.option.custom-setup.title',
		defaultMessage: 'Custom setup',
	},
	customSetupDescription: {
		id: 'creation-flow.modal.setup-type.option.custom-setup.description',
		defaultMessage: 'Start from scratch by picking a loader and game version.',
	},
	modpackBaseTitle: {
		id: 'creation-flow.modal.setup-type.option.modpack-base.title',
		defaultMessage: 'Start from a mod or modpack',
	},
	modpackBaseDescription: {
		id: 'creation-flow.modal.setup-type.option.modpack-base.description',
		defaultMessage: 'Choose a project and we’ll use its latest version.',
	},
	uploadModpackTitle: {
		id: 'creation-flow.modal.setup-type.option.upload-modpack.title',
		defaultMessage: 'Upload a modpack',
	},
	uploadModpackDescription: {
		id: 'creation-flow.modal.setup-type.option.upload-modpack.description',
		defaultMessage: 'Install a modpack from an .mrpack file on your device.',
	},
	importInstanceTitle: {
		id: 'creation-flow.modal.setup-type.option.import-instance.title',
		defaultMessage: 'Import instance',
	},
	importInstanceDescription: {
		id: 'creation-flow.modal.setup-type.option.import-instance.description',
		defaultMessage: 'Import an instance from Prism, CurseForge, or similar.',
	},
	vanillaMinecraftTitle: {
		id: 'creation-flow.modal.setup-type.option.vanilla-minecraft.title',
		defaultMessage: 'Vanilla Minecraft',
	},
	vanillaMinecraftDescription: {
		id: 'creation-flow.modal.setup-type.option.vanilla-minecraft.description',
		defaultMessage: 'Classic Minecraft with no mods or plugins.',
	},
})

const setupTypeTitle = computed(() => {
	if (ctx.flowType === 'instance') {
		return formatMessage(messages.instanceTypeTitle)
	}
	if (ctx.flowType === 'server-onboarding' || ctx.flowType === 'reset-server') {
		return formatMessage(messages.installationTypeTitle)
	}
	return formatMessage(messages.worldTypeTitle)
})

function isModpackOption(projectId: string) {
	return ctx.projectSearchHits.value[projectId]?.projectType === 'modpack'
}

function setSetupType(type: 'custom' | 'vanilla') {
	debug('selected:', type)
	_setSetupType(type)
}

function createRecommended() {
	if (ctx.navigating.value) return
	debug('selected: recommended')
	_setSetupType('recommended')
}

function selectModpack() {
	debug('selected: modpack')
	_setSetupType('modpack')
}

function proceedWithModpack() {
	if (ctx.finishDisabled.value) return

	if (ctx.flowType === 'instance') {
		ctx.finish()
	} else {
		ctx.modal.value?.setStage('final-config')
	}
}

function browseModpacks() {
	if (ctx.finishDisabled.value) return

	selectModpack()
	ctx.browseModpacks()
}

async function triggerFileInput() {
	if (ctx.finishDisabled.value) return

	const picked = await filePicker.pickModpackFile({
		readFile: ctx.flowType !== 'instance',
	})
	if (!picked) return

	selectModpack()
	ctx.modpackFile.value = picked.file ?? null
	ctx.modpackFilePath.value = picked.path ?? null
	proceedWithModpack()
}

async function search(query: string) {
	try {
		if (!query.trim()) {
			ctx.projectSearchOptions.value = []
			return
		}
		const results = await ctx.searchProjects(query.trim(), 10)

		ctx.projectSearchHits.value = {}
		for (const hit of results.hits) {
			ctx.projectSearchHits.value[hit.project_id] = {
				title: hit.title,
				iconUrl: hit.icon_url,
				latestVersion: hit.latest_version,
				projectType: hit.project_type ?? 'modpack',
			}
		}

		ctx.projectSearchOptions.value = results.hits.map((hit) => ({
			label: hit.title,
			value: hit.project_id,
			icon: markRaw({
				setup: () => () =>
					h('img', {
						src: hit.icon_url,
						alt: hit.title,
						class: 'h-5 w-5 rounded',
					}),
			}),
		}))
	} catch (error) {
		debug('project search failed:', error)
		ctx.projectSearchOptions.value = []
	} finally {
		searchLoading.value = false
	}
}

async function handleSearch(query: string) {
	searchLoading.value = true
	await search(query)
}

onMounted(() => {
	ctx.projectSearchProjectId.value = undefined
	search('')
	setTimeout(() => {
		projectSearchCombobox.value?.$el.querySelector('input')?.focus()
	}, 150)
})

watch(
	() => ctx.projectSearchProjectId.value,
	async (projectId, oldProjectId) => {
		if (projectId === oldProjectId) return

		if (!projectId) return
		const hit = ctx.projectSearchHits.value[projectId]

		if (ctx.flowType === 'instance' || hit?.projectType !== 'modpack') {
			void ctx.selectProject(projectId, hit?.projectType ?? 'mod')
			return
		}

		try {
			const versions = await ctx.getProjectVersions(projectId)
			if (ctx.projectSearchProjectId.value !== projectId || versions.length === 0) return

			selectModpack()
			ctx.modpackSelection.value = {
				projectId,
				versionId: versions[0].id,
				name: hit?.title ?? '',
				iconUrl: hit?.iconUrl,
			}
			proceedWithModpack()
		} catch (error) {
			debug('failed to load project versions:', error)
		}
	},
)
</script>

<style scoped>
.creation-setup {
	display: flex;
	flex-direction: column;
	gap: 0.8rem;
}

.creation-setup__hero {
	position: relative;
	display: flex;
	flex-direction: column;
	gap: 0.6rem;
	overflow: hidden;
	border-radius: 1.25rem;
	padding: 0.9rem 1rem 1rem;
	background: var(--surface-3, #14161a);
	border: 1px solid rgba(255, 255, 255, 0.07);
	box-shadow: var(--shadow-glow-subtle);
}

.creation-setup__eyebrow {
	display: inline-flex;
	align-items: center;
	gap: 0.4rem;
	color: var(--color-text-tertiary, #8d96a3);
	font-size: 0.72rem;
	font-weight: 700;
	letter-spacing: 0.09em;
	text-transform: uppercase;
}

.creation-setup__step {
	display: inline-flex;
	align-items: center;
	gap: 0.45rem;
	color: var(--color-text-primary, #eaf2ff);
	font-size: 0.95rem;
	font-weight: 600;
	white-space: nowrap;
}

.creation-setup__step::before {
	content: '';
	width: 0.4rem;
	height: 0.4rem;
	border-radius: 999px;
	background: var(--color-brand, #2b8fff);
}

.creation-setup__rule {
	height: 1px;
	flex: 1;
	background: rgba(255, 255, 255, 0.08);
}

.creation-setup__grid {
	display: grid;
	grid-template-columns: repeat(2, minmax(0, 1fr));
	gap: 0.55rem;
}

.creation-setup__grid .creation-setup__recommended {
	grid-column: 1 / -1;
	box-shadow:
		inset 0 0 0 1px rgba(43, 143, 255, 0.45),
		var(--shadow-glow-subtle);
}

.creation-setup__grid .creation-setup__recommended:hover {
	box-shadow:
		inset 0 0 0 1px rgba(43, 143, 255, 0.7),
		0 4px 22px rgba(43, 143, 255, 0.26);
}

@media (max-width: 720px) {
	.creation-setup__grid {
		grid-template-columns: minmax(0, 1fr);
	}
}
</style>
