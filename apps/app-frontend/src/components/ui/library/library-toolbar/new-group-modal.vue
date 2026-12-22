<template>
	<NewModal
		ref="modal"
		no-padding
		scrollable
		actions-divider
		max-width="620px"
		width="620px"
		:on-hide="closeNewGroupModal"
	>
		<template #title>
			<div class="flex min-w-0 items-center gap-3">
				<span class="group-mark" aria-hidden="true">
					<LayersIcon class="size-5 text-white" stroke-width="1.8" />
				</span>
				<div class="flex min-w-0 flex-col">
					<span class="truncate text-xl font-semibold text-contrast">
						{{ formatMessage(messages.createGroup) }}
					</span>
					<span class="truncate text-xs text-secondary">
						{{ formatMessage(messages.groupSubtitle) }}
					</span>
				</div>
			</div>
		</template>

		<div class="group-sheet">
			<div class="group-sheet__field">
				<label for="new-group-name" class="group-sheet__label">
					{{ formatMessage(messages.groupName) }}
				</label>
				<Input
					id="new-group-name"
					ref="groupNameInput"
					v-model="newGroupName"
					:placeholder="formatMessage(messages.groupNamePlaceholder)"
					:maxlength="MAX_INSTANCE_GROUP_NAME_LENGTH"
					@click="groupNameInput?.select()"
				/>
			</div>

			<div class="group-sheet__list">
				<div class="group-sheet__list-head">
					<div class="flex min-w-0 flex-col">
						<span class="text-sm font-semibold text-contrast">
							{{ formatMessage(messages.instanceSelection) }}
						</span>
						<span class="text-xs text-secondary">
							{{ formatMessage(messages.instanceSelectionHint) }}
						</span>
					</div>
					<span class="group-sheet__counter">
						{{ selectedNewGroupInstanceIds.size }}
					</span>
				</div>

				<div class="px-1">
					<Input
						v-model="newGroupSearch"
						:icon="SearchIcon"
						:placeholder="formatMessage(messages.searchInstance)"
						class="w-full"
					/>
				</div>

				<div
					v-if="newGroupInstances.length === 0"
					class="flex flex-col items-center justify-center gap-2 py-10 text-secondary"
				>
					<SearchIcon class="size-6 opacity-50" />
					<span class="text-sm">{{ formatMessage(messages.noInstancesFound) }}</span>
				</div>
				<div v-else class="flex flex-col gap-1.5">
					<div
						v-for="instance in newGroupInstances"
						:key="instance.id"
						class="group-row"
						:class="{ 'group-row--selected': selectedNewGroupInstanceIds.has(instance.id) }"
					>
						<div class="flex min-w-0 items-center gap-2.5">
							<Avatar
								:src="getInstanceIconUrl(instance.icon_path)"
								:tint-by="instance.id"
								:alt="instance.name"
								size="2rem"
								rounded="md"
								pad-transparent-corners
							/>
							<div class="flex min-w-0 items-center gap-2">
								<span class="truncate font-semibold text-contrast">{{ instance.name }}</span>
								<TagItem v-if="instance.group_ids[0]" class="shrink-0">
									{{
										groupNamesById.get(instance.group_ids[0]) ??
										formatMessage(messages.unknownGroup)
									}}
								</TagItem>
							</div>
						</div>
						<Button
							:type="selectedNewGroupInstanceIds.has(instance.id) ? 'outlined' : 'base'"
							@click="toggleNewGroupInstance(instance.id)"
						>
							<CheckIcon v-if="selectedNewGroupInstanceIds.has(instance.id)" />
							{{
								formatMessage(
									selectedNewGroupInstanceIds.has(instance.id) ? messages.added : messages.add,
								)
							}}
						</Button>
					</div>
				</div>
			</div>
		</div>

		<template #actions>
			<div class="flex items-center justify-end gap-2">
				<Button type="outlined" @click="modal?.hide()">
					<XIcon />
					{{ formatMessage(messages.cancel) }}
				</Button>
				<Button
					type="colored"
					color="brand"
					:disabled="!canCreateGroup"
					@click="handleCreateGroup"
				>
					<SpinnerIcon v-if="creatingGroup" class="animate-spin" />
					<PlusIcon v-else />
					{{ formatMessage(messages.createGroup) }}
				</Button>
			</div>
		</template>
	</NewModal>
</template>

<script setup lang="ts">
import {
	CheckIcon,
	LayersIcon,
	PlusIcon,
	SearchIcon,
	SpinnerIcon,
	XIcon,
} from '@modrinth/assets'
import { Avatar, Button, defineMessages, Input, NewModal, TagItem, useVIntl } from '@modrinth/ui'
import { computed, ref, watch } from 'vue'

import { useLibrary } from '@/components/ui/library/use-library'
import { getInstanceIconUrl } from '@/helpers/instance'
import { MAX_INSTANCE_GROUP_NAME_LENGTH } from '@/helpers/instance-groups'

const { formatMessage } = useVIntl()

const messages = defineMessages({
	createGroup: { id: 'app.library.group.create', defaultMessage: 'Create group' },
	groupSubtitle: {
		id: 'app.library.group.create.subtitle',
		defaultMessage: 'Bundle your instances into one collection',
	},
	groupName: { id: 'app.library.group.name', defaultMessage: 'Group name' },
	groupNamePlaceholder: {
		id: 'app.library.group.name-placeholder',
		defaultMessage: 'Enter group name',
	},
	instanceSelection: {
		id: 'app.library.group.create.instance-selection',
		defaultMessage: 'Instances in this group',
	},
	instanceSelectionHint: {
		id: 'app.library.group.create.instance-selection-hint',
		defaultMessage: 'Pick the instances you want to keep together',
	},
	searchInstance: {
		id: 'app.library.group.search-instance',
		defaultMessage: 'Search instance',
	},
	noInstancesFound: {
		id: 'app.library.group.no-instances-found',
		defaultMessage: 'No instances found',
	},
	unknownGroup: { id: 'app.library.group.unknown', defaultMessage: 'Unknown group' },
	add: { id: 'app.library.group.instance.add', defaultMessage: 'Add' },
	added: { id: 'app.library.group.instance.added', defaultMessage: 'Added' },
	cancel: { id: 'app.library.group.create.cancel', defaultMessage: 'Cancel' },
})

const {
	isNewGroupModalOpen,
	libraryGroups,
	newGroupName,
	newGroupSearch,
	selectedNewGroupInstanceIds,
	creatingGroup,
	newGroupInstances,
	canCreateGroup,
	closeNewGroupModal,
	toggleNewGroupInstance,
	createGroup,
	clearLibraryInstanceSelection,
} = useLibrary()

const modal = ref<InstanceType<typeof NewModal>>()
const groupNameInput = ref<InstanceType<typeof Input>>()
const groupNamesById = computed(
	() => new Map(libraryGroups.value.map((group) => [group.id, group.name])),
)

watch(isNewGroupModalOpen, (open) => {
	if (open) {
		modal.value?.show()
	}
})

async function handleCreateGroup() {
	if (await createGroup()) {
		clearLibraryInstanceSelection()
		modal.value?.hide()
	}
}
</script>

<style scoped>
.group-mark {
	display: flex;
	align-items: center;
	justify-content: center;
	flex-shrink: 0;
	width: 2.6rem;
	height: 2.6rem;
	border-radius: 0.85rem;
	background: var(--color-brand, #2b8fff);
}

.group-sheet {
	display: flex;
	flex-direction: column;
	gap: 1rem;
	padding: 1.25rem 1.5rem 1.4rem;
}

.group-sheet__field {
	display: flex;
	flex-direction: column;
	gap: 0.5rem;
	border-radius: 1rem;
	padding: 0.95rem 1rem 1.05rem;
	background: var(--surface-3, #1b2027);
	border: 1px solid rgba(255, 255, 255, 0.07);
}

.group-sheet__label {
	color: var(--color-text-tertiary, #8d96a3);
	font-size: 0.72rem;
	font-weight: 700;
	letter-spacing: 0.09em;
	text-transform: uppercase;
}

.group-sheet__list {
	display: flex;
	flex-direction: column;
	gap: 0.6rem;
}

.group-sheet__list-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 0.75rem;
}

.group-sheet__counter {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	min-width: 1.6rem;
	height: 1.6rem;
	padding: 0 0.5rem;
	border-radius: 999px;
	background: var(--surface-4, #262c35);
	color: var(--color-text-primary, #ffffff);
	font-size: 0.78rem;
	font-weight: 700;
}

.group-row {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 1rem;
	border-radius: 0.85rem;
	padding: 0.5rem 0.65rem;
	background: var(--surface-2, #111419);
	box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.06);
	transition:
		background-color 0.18s ease,
		box-shadow 0.18s ease;
}

.group-row:hover {
	background: var(--surface-3, #1b2027);
	box-shadow: inset 0 0 0 1px rgba(255, 255, 255, 0.14);
}

.group-row--selected {
	background: var(--surface-4, #262c35);
	box-shadow: inset 0 0 0 1px rgba(43, 143, 255, 0.55);
}

</style>
