<template>
	<button
		class="big-option group relative flex w-full items-center gap-3 overflow-hidden rounded-2xl border-none p-3 pr-9 text-left disabled:cursor-not-allowed disabled:opacity-50"
		:class="selected ? 'big-option--selected' : ''"
		:disabled="disabled"
		@click="$emit('click')"
	>
		<span class="big-option__tile" aria-hidden="true">
			<component :is="icon" class="size-5 text-brand" stroke-width="1.7" />
		</span>
		<span class="relative flex min-w-0 flex-1 flex-col gap-0.5">
			<span class="big-option__title">{{ title }}</span>
			<span class="big-option__description">{{ description }}</span>
		</span>
		<span class="big-option__chevron" aria-hidden="true">
			<ChevronRightIcon class="size-4" />
		</span>
	</button>
</template>

<script setup lang="ts">
import { ChevronRightIcon } from '@modrinth/assets'
import type { Component } from 'vue'

defineProps<{
	icon: Component
	title: string
	description: string
	selected?: boolean
	disabled?: boolean
}>()

defineEmits<{
	(e: 'click'): void
}>()
</script>

<style scoped>
.big-option {
	background: var(--surface-3, #1b2027);
	box-shadow:
		inset 0 0 0 1px rgba(255, 255, 255, 0.07),
		var(--shadow-glow-subtle);
	transition:
		transform 0.22s ease,
		box-shadow 0.22s ease,
		background-color 0.22s ease;
}

.big-option:enabled:hover {
	transform: translateY(-3px);
	background: var(--surface-4, #262c35);
	box-shadow:
		inset 0 0 0 1px rgba(255, 255, 255, 0.14),
		var(--shadow-glow-brand);
}

.big-option:enabled:active {
	transform: translateY(0) scale(0.99);
}

.big-option:focus-visible {
	outline: none;
	box-shadow:
		inset 0 0 0 1px rgba(43, 143, 255, 0.7),
		var(--shadow-glow-brand);
}

.big-option--selected {
	background: var(--surface-4, #262c35);
	box-shadow:
		inset 0 0 0 1px rgba(43, 143, 255, 0.6),
		var(--shadow-glow-brand);
}

.big-option__tile {
	position: relative;
	display: flex;
	align-items: center;
	justify-content: center;
	width: 1.5rem;
	height: 1.5rem;
	flex-shrink: 0;
	background: none;
	box-shadow: none;
	transition: transform 0.3s cubic-bezier(0.22, 1.2, 0.36, 1);
}

.big-option__title {
	color: var(--color-text-primary, #eaf2ff);
	font-size: 0.92rem;
	font-weight: 650;
	line-height: 1.25;
	letter-spacing: -0.005em;
	overflow-wrap: anywhere;
}

.big-option__description {
	color: var(--color-text-secondary, #94a3bd);
	font-size: 0.78rem;
	line-height: 1.4;
	overflow-wrap: anywhere;
}

.big-option:enabled:hover .big-option__tile {
	transform: rotate(-6deg) scale(1.03);
}

.big-option__chevron {
	position: absolute;
	right: 0.75rem;
	top: 50%;
	margin-top: -0.5rem;
	display: flex;
	align-items: center;
	justify-content: center;
	flex-shrink: 0;
	color: var(--color-text-tertiary, #8d96a3);
	opacity: 0;
	transform: translateX(-4px);
	transition:
		opacity 0.22s ease,
		transform 0.22s ease;
}

.big-option:enabled:hover .big-option__chevron {
	opacity: 1;
	transform: translateX(0);
}
</style>
