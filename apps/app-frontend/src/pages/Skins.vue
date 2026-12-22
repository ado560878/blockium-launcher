<script setup lang="ts">
import {
	CheckIcon,
	EditIcon,
	EyeIcon,
	InfoIcon,
	RefreshCwIcon,
	RotateCounterClockwiseIcon,
	SpinnerIcon,
	WindowsIcon,
} from '@modrinth/assets'
import {
	Button,
	commonMessages,
	ConfirmModal,
	defineMessages,
	injectAuth,
	injectModrinthClient,
	injectNotificationManager,
	SegmentedControl,
	SkinPreviewRenderer,
	Toggle,
	useVIntl,
} from '@modrinth/ui'
import { arrayBufferToBase64 } from '@modrinth/utils'
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computedAsync } from '@vueuse/core'
import { computed, onMounted, onUnmounted, ref, useTemplateRef, watch } from 'vue'

import EarsModIcon from '@/assets/skins/ears-mod.png'
import EditSkinModal from '@/components/ui/skin/EditSkinModal.vue'
import VirtualSkinSectionList from '@/components/ui/skin/VirtualSkinSectionList.vue'
import { useAppSettings } from '@/composables/use-app-settings.ts'
import { handleSevereError } from '@/composables/use-error.js'
import { injectMinecraftAccounts } from '@/features/minecraft-accounts/context'
import { deleteLegacySkinPreviewStorage } from '@/features/skins/legacy-preview-storage'
import { check_reachable, get_default_user, login as login_flow, users } from '@/helpers/auth'
import {
	BLOCKIUM_CAPES,
	equipSiteCape,
	fetchSiteCapes,
	isVipCapeId,
	siteCapeId,
	toLocalCape,
	VIP_CAPES,
} from '@/helpers/blockium-capes.ts'
import {
	ARM_MODELS,
	type ArmModel,
	BLOCKIUM_WINGS,
	type CosmeticAnimation,
	mergeLook,
	type PersistedLook,
	RARITY_LABELS,
	readCosmetics,
	writeCosmetics,
} from '@/helpers/blockium-cosmetics'
import { publishCosmetics, skinDataUrl } from '@/helpers/blockium-cosmetics-publish'
import { type BlockiumCosmeticsCape, isVipProfile } from '@/helpers/mr_auth'
import { listenNativeDragDrop, type NativeDragDropEvent } from '@/helpers/native-drag-drop'
import type { Cape, Skin, SkinTextureUrl } from '@/helpers/skins.ts'
import {
	equip_skin,
	filterDefaultSkins,
	filterSavedSkins,
	flush_pending_skin_change,
	flush_pending_skin_change_for_profile,
	get_available_capes,
	get_available_skins,
	get_dragged_skin_data,
	get_normalized_skin_texture,
	normalize_skin_texture,
	remove_custom_skin,
	save_custom_skin,
	set_custom_skin_order,
} from '@/helpers/skins.ts'
import { hasPride26Badge } from '@/helpers/user-campaigns.ts'
import { getSkinEars } from '@/platform/app-lib/skins/commands'
import { saveMinecraftLook, texturePayload } from '@/platform/app-lib/skins/looks'
import { appMessages } from '@/utils/app-messages'

type UnlistenFn = () => void
type VirtualSkinSectionListExpose = {
	getAddSkinButtonElement: () => HTMLElement | null | undefined
}

const PENDING_SKIN_REFRESH_DELAY_MS = 11_000
const DEFAULT_SKIN_SECTION_SORT_ORDER = ['Default skins', 'Modrinth Pride']
const EARS_NOTICE_PLACEHOLDER = '__EARS_MOD_NAME__'
const messages = defineMessages({
	wardrobeTab: { id: 'app.skins.tab.wardrobe', defaultMessage: 'Wardrobe' },
	skinTab: { id: 'app.skins.tab.skin', defaultMessage: 'Skin' },
	capesHeading: { id: 'app.skins.capes.heading', defaultMessage: 'Capes' },
	wingsHeading: { id: 'app.skins.wings.heading', defaultMessage: 'Wings' },
	wingsOpenAction: { id: 'app.skins.wings.open-action', defaultMessage: 'Open wings' },
	wingsCloseAction: { id: 'app.skins.wings.close-action', defaultMessage: 'Close wings' },
	noCosmetic: { id: 'app.skins.cosmetic.none', defaultMessage: 'None' },
	cosmeticEquipped: { id: 'app.skins.cosmetic.equipped', defaultMessage: 'Equipped' },
	armModelHeading: { id: 'app.skins.arm.heading', defaultMessage: 'Arm model' },
	armModelHint: {
		id: 'app.skins.arm.hint',
		defaultMessage:
			'Applies to every skin, the account default included, in the preview and in Minecraft.',
	},
	armModelSlim: { id: 'app.skins.arm.slim', defaultMessage: 'Slim arms' },
	armModelClassic: { id: 'app.skins.arm.classic', defaultMessage: 'Classic arms' },
	capesHint: {
		id: 'app.skins.capes.hint',
		defaultMessage: 'Capes belong to your Blockium account and their choice is saved on the site.',
	},
	noSiteAccount: {
		id: 'app.skins.capes.no-account',
		defaultMessage: 'Sign in with your Blockium account to manage your capes.',
	},
	capesVipHint: {
		id: 'app.skins.capes.vip-hint',
		defaultMessage: 'Capes marked VIP are available to Blockium VIP members only.',
	},
	wingsHint: {
		id: 'app.skins.wings.hint',
		defaultMessage: 'Wings are available to Blockium VIP members only.',
	},
	vipRequiredTitle: {
		id: 'app.skins.vip.required-title',
		defaultMessage: 'VIP required',
	},
	vipRequiredText: {
		id: 'app.skins.vip.required-text',
		defaultMessage: 'This cosmetic is available to Blockium VIP members only.',
	},
	vipPreviewText: {
		id: 'app.skins.vip.preview-text',
		defaultMessage:
			'You can preview this VIP cosmetic, but wearing it needs Blockium VIP. Get VIP at blockium.com.tr.',
	},
	capeUpdateFailed: {
		id: 'app.skins.capes.update-failed',
		defaultMessage: 'Could not change the cape.',
	},
	capeUpdated: {
		id: 'app.skins.capes.updated',
		defaultMessage: 'Cape updated.',
	},
	modrinthPrideSection: {
		id: 'app.skins.section.modrinth-pride',
		defaultMessage: 'Blockium Pride',
	},
	modrinthPrideTooltip: {
		id: 'app.skins.section.modrinth-pride.tooltip',
		defaultMessage: 'You received these skins for supporting a Pride Month fundraiser.',
	},
	modrinthSection: {
		id: 'app.skins.section.modrinth',
		defaultMessage: 'Blockium',
	},
	defaultSkinsSection: {
		id: 'app.skins.section.default-skins',
		defaultMessage: 'Default skins',
	},
	mineconEarth2017Section: {
		id: 'app.skins.section.minecon-earth-2017',
		defaultMessage: 'MINECON Earth 2017',
	},
	buildersAndBiomesSection: {
		id: 'app.skins.section.builders-and-biomes',
		defaultMessage: 'Builders & Biomes',
	},
	stridingHeroSection: {
		id: 'app.skins.section.striding-hero',
		defaultMessage: 'Striding Hero',
	},
	theGardenAwakensSection: {
		id: 'app.skins.section.the-garden-awakens',
		defaultMessage: 'The Garden Awakens',
	},
	chaseTheSkiesSection: {
		id: 'app.skins.section.chase-the-skies',
		defaultMessage: 'Chase the Skies',
	},
	theCopperAgeSection: {
		id: 'app.skins.section.the-copper-age',
		defaultMessage: 'The Copper Age',
	},
	mountsOfMayhemSection: {
		id: 'app.skins.section.mounts-of-mayhem',
		defaultMessage: 'Mounts of Mayhem',
	},
	tinyTakeoverSection: {
		id: 'app.skins.section.tiny-takeover',
		defaultMessage: 'Tiny Takeover',
	},
	chaosCubedSection: {
		id: 'app.skins.section.chaos-cubed',
		defaultMessage: 'Chaos Cubed',
	},
	dungeonsHeroSection: {
		id: 'app.skins.section.dungeons-hero',
		defaultMessage: 'Dungeons Hero',
	},
	dungeonsIIHeroSection: {
		id: 'app.skins.section.dungeons-ii-hero',
		defaultMessage: 'Dungeons II Hero',
	},
	wildernessBoundSection: {
		id: 'app.skins.section.wilderness-bound',
		defaultMessage: 'Wilderness Bound',
	},
	rateLimitTitle: {
		id: 'app.skins.rate-limit.title',
		defaultMessage: 'Slow down!',
	},
	rateLimitText: {
		id: 'app.skins.rate-limit.text',
		defaultMessage:
			"You're changing your skin too frequently. Mojang's servers have temporarily blocked further requests. Please wait a moment before trying again.",
	},
	droppedFileErrorTitle: {
		id: 'app.skins.dropped-file-error.title',
		defaultMessage: 'Error processing file',
	},
	droppedFileErrorText: {
		id: 'app.skins.dropped-file-error.text',
		defaultMessage: 'Failed to read the dropped file.',
	},
	reorderSkinErrorTitle: {
		id: 'app.skins.reorder-error.title',
		defaultMessage: 'Failed to reorder skins',
	},
	reorderSkinErrorText: {
		id: 'app.skins.reorder-error.text',
		defaultMessage: 'Your skin order could not be saved.',
	},
	deleteSkinTitle: {
		id: 'app.skins.delete-modal.title',
		defaultMessage: 'Are you sure you want to delete this skin?',
	},
	deleteSkinDescription: {
		id: 'app.skins.delete-modal.description',
		defaultMessage: 'This will permanently delete the selected skin. This action cannot be undone.',
	},
	previewingBadge: {
		id: 'app.skins.previewing-badge',
		defaultMessage: 'Previewing',
	},
	applyButton: {
		id: 'app.skins.apply-button',
		defaultMessage: 'Apply',
	},
	demoApplyTooltip: {
		id: 'app.skins.demo.apply-tooltip',
		defaultMessage: 'Sign in to apply skins.',
	},
	editSkinButton: {
		id: 'app.skins.preview.edit-button',
		defaultMessage: 'Edit skin',
	},
	earsFeatureNotice: {
		id: 'app.skins.ears-feature-notice',
		defaultMessage: 'This skin uses features from the {ears} mod',
	},
	toggleEarsFeaturesOff: {
		id: 'app.skins.toggle-ears-features-off',
		defaultMessage: 'Toggle off',
	},
	toggleEarsFeaturesOn: {
		id: 'app.skins.toggle-ears-features-on',
		defaultMessage: 'Toggle on',
	},
	demoTitle: {
		id: 'app.skins.demo.title',
		defaultMessage: 'Editing with a demo account',
	},
	demoDescription: {
		id: 'app.skins.demo.description',
		defaultMessage: 'Sign in to your Minecraft account to save and apply skins!',
	},
	signInButton: {
		id: 'app.skins.sign-in.button',
		defaultMessage: 'Sign in to Microsoft',
	},
})

const editSkinModal = useTemplateRef('editSkinModal')
const addSkinFileInput = useTemplateRef<HTMLInputElement>('addSkinFileInput')
const skinSectionList = useTemplateRef<VirtualSkinSectionListExpose>('skinSectionList')

const { formatMessage } = useVIntl()
const notifications = injectNotificationManager()
const { addNotification, handleError } = notifications
const auth = injectAuth()
const client = injectModrinthClient()
const queryClient = useQueryClient()

const appSettings = useAppSettings()
const skins = ref<Skin[]>([])
const capes = ref<Cape[]>([])
const offline = ref(!navigator.onLine)

const minecraftAccounts = injectMinecraftAccounts()
const currentUser = ref(undefined)
const currentUserId = ref<string | undefined>(undefined)

const username = computed(() => currentUser.value?.profile?.name ?? undefined)
const selectedSkin = ref<Skin | null>(null)
const isApplyingSkin = ref(false)
const earsFeaturesEnabled = ref(true)
const selectedSkinHasEarsFeatures = ref(false)

const activeTab = ref<'wardrobe' | 'skin'>('wardrobe')

const originalSelectedSkin = ref<Skin | null>(null)
const earsFeatureNoticeParts = computed(() => {
	const notice = formatMessage(messages.earsFeatureNotice, {
		ears: EARS_NOTICE_PLACEHOLDER,
	})
	const placeholderIndex = notice.indexOf(EARS_NOTICE_PLACEHOLDER)

	if (placeholderIndex === -1) {
		return {
			before: notice,
			after: '',
			hasEarsLink: false,
		}
	}

	return {
		before: notice.slice(0, placeholderIndex),
		after: notice.slice(placeholderIndex + EARS_NOTICE_PLACEHOLDER.length),
		hasEarsLink: true,
	}
})

const savedSkins = computed(() => {
	try {
		return filterSavedSkins(skins.value)
	} catch (error) {
		handleError(error as Error)
		return []
	}
})
const authServerQuery = useQuery({
	queryKey: ['authServerReachability'],
	queryFn: async () => {
		await check_reachable()
		return true
	},
	refetchInterval: 5 * 60 * 1000,
	retry: false,
	refetchOnWindowFocus: false,
})
const { data: modrinthUser } = useQuery({
	queryKey: computed(() => ['authenticated-user', 'campaigns', auth.user.value?.id]),
	queryFn: () => client.labrinth.users_v3.getAuthenticated(),
	enabled: () => !!auth.session_token.value,
	retry: false,
})
const hasModrinthPrideCampaign = computed(
	() => !!auth.session_token.value && hasPride26Badge(modrinthUser.value?.campaigns?.pride_26),
)
const defaultSkins = computed(() =>
	filterDefaultSkins(skins.value).filter(
		(skin) => skin.section !== 'Modrinth Pride' || hasModrinthPrideCampaign.value,
	),
)
const defaultSkinSections = computed(() => {
	const sections = new Map<string, Skin[]>()

	for (const skin of defaultSkins.value) {
		const section = skin.section ?? 'Default skins'
		const sectionSkins = sections.get(section)

		if (sectionSkins) {
			sectionSkins.push(skin)
		} else {
			sections.set(section, [skin])
		}
	}

	return Array.from(sections, ([section, skins]) => ({
		section,
		title: getDefaultSkinSectionTitle(section),
		infoTooltip: getDefaultSkinSectionInfoTooltip(section),
		skins,
	})).sort(
		(a, b) => getDefaultSkinSectionSortIndex(a.section) - getDefaultSkinSectionSortIndex(b.section),
	)
})

const currentCape = computed(() => {
	if (selectedSkin.value?.cape_id) {
		const overrideCape = capes.value.find((c) => c.id === selectedSkin.value?.cape_id)
		if (overrideCape) {
			return overrideCape
		}
	}
	return undefined
})

/** Website capes belong to the Blockium account, so they replace the Mojang cape. */
const isBlockiumAccount = computed(() => !!auth.user.value?.id?.startsWith('blockium:'))

/**
 * VIP status is owned by the Blockium site and reaches the launcher through
 * the account profile; the launcher never enables VIP cosmetics on its own.
 * Microsoft accounts are therefore never VIP.
 */
const isVip = computed(() => isVipProfile(auth.user.value))

/** Bundled VIP capes and site capes the admin marked VIP-only need VIP. */
function capeLocked(capeId: string | null | undefined, vipOnly = false) {
	return (isVipCapeId(capeId) || vipOnly) && !isVip.value
}

const siteCapesQuery = useQuery({
	queryKey: computed(() => ['blockium', 'site-capes', auth.user.value?.id]),
	queryFn: fetchSiteCapes,
	enabled: isBlockiumAccount,
	staleTime: 60_000,
	retry: false,
})
const siteCapes = computed(() => siteCapesQuery.data.value ?? [])
const equippedSiteCape = computed(() => siteCapes.value.find((cape) => cape.is_equipped))

const skinTexture = computedAsync(async () => {
	const skin = selectedSkin.value
	if (skin?.texture) {
		try {
			return await get_normalized_skin_texture(skin)
		} catch (error) {
			if (skin.texture.startsWith('data:image/')) {
				return skin.texture
			}

			handleError(error as Error)
			return ''
		}
	} else {
		return ''
	}
})

/** The cape the chosen skin or account would show before any Blockium picks. */
const sourceCapeTexture = computed(
	() =>
		equippedSiteCape.value?.texture ??
		localEquippedCape.value?.texture ??
		currentCape.value?.texture,
)

/** Set while the player picked "hiçbiri", so no cape is drawn from a fallback. */
const capeCleared = ref(false)

/** False until the site answered, so a slow request cannot erase a saved cape. */
const capeSourceSettled = computed(() => !isBlockiumAccount.value || siteCapesQuery.isSuccess.value)
const skinNametag = computed(() => (appSettings.hideNametagSkinsPage ? undefined : username.value))
const isSkinManagementReadOnly = computed(
	() =>
		!!currentUser.value &&
		(offline.value || (authServerQuery.isError.value && !authServerQuery.isLoading.value)),
)
const hasPendingSkinChange = computed(
	() => !skinsMatch(selectedSkin.value, originalSelectedSkin.value),
)

const cosmeticsAccountId = computed(() => auth.user.value?.id ?? null)
const cosmetics = ref(readCosmetics(cosmeticsAccountId.value))
const wingsOpen = ref(cosmetics.value.wingsOpen)
const wingSpeed = ref(cosmetics.value.wingSpeed)
const selectedWingId = ref<string | null>(cosmetics.value.wingId)
const selectedLocalCapeId = ref<string | null>(cosmetics.value.localCapeId)
/**
 * VIP cosmetics a non-VIP player is only looking at. They are never saved,
 * never handed to the game and cleared as soon as another item is worn.
 */
const previewCapeId = ref<string | null>(null)
const previewWingId = ref<string | null>(null)
const selectedAnimation = ref<CosmeticAnimation>(cosmetics.value.animation)

/**
 * The player model the preview and the game draw.
 *
 * Every skin carries its own variant, but the wardrobe offers the choice for all
 * of them — presets and the account's default included — so the player's pick
 * wins and only follows the skin until they make one.
 */
const armModel = ref<ArmModel>(
	cosmetics.value.armModel ?? (selectedSkin.value?.variant === 'SLIM' ? 'SLIM' : 'CLASSIC'),
)
const armModelChosen = ref(cosmetics.value.armModel !== null)

/**
 * The pixels of the last save, restored on mount.
 *
 * Leaving the appearance page and coming back — or restarting the app — must not
 * lose a cape or a pair of wings, even when the site or the skin list is still
 * loading. These values are the fallback the wardrobe falls back to.
 */
const storedLook = ref<PersistedLook | null>(cosmetics.value.look)

const EMPTY_LOOK: PersistedLook = {
	skin: null,
	slim: false,
	cape: null,
	wings: null,
	wingsOpen: true,
	wingSpeed: 1,
}

/**
 * Whether the saved wardrobe has been read for a known account.
 *
 * Until the auth check finishes, the account id is `null`, which is also the key
 * an offline player uses. Writing in that window is what made a restart lose a
 * cape and reset the arm model: the page re-saved its defaults over the real
 * selection, and pushed them to the look file the game reads.
 */
const cosmeticsReady = ref(false)

function loadCosmetics(id: string | null) {
	const stored = readCosmetics(id)
	wingsOpen.value = stored.wingsOpen
	wingSpeed.value = stored.wingSpeed
	selectedWingId.value = stored.wingId
	selectedLocalCapeId.value = stored.localCapeId
	selectedAnimation.value = stored.animation
	armModelChosen.value = stored.armModel !== null
	armModel.value = stored.armModel ?? (selectedSkin.value?.variant === 'SLIM' ? 'SLIM' : 'CLASSIC')
	storedLook.value = stored.look
	cosmeticsReady.value = true
	void syncLookToGame()
}

watch(
	[cosmeticsAccountId, () => auth.isReady?.value ?? true],
	([id, ready]) => {
		if (!ready) return
		loadCosmetics(id)
	},
	{ immediate: true },
)

/** Follows the chosen skin until the player restyles the arms themselves. */
watch(
	() => selectedSkin.value?.variant,
	(variant) => {
		if (armModelChosen.value) return
		armModel.value = variant === 'SLIM' ? 'SLIM' : 'CLASSIC'
	},
)

/**
 * Saves the wardrobe to the account.
 *
 * An arm model nobody picked is stored as `null` rather than as whatever the
 * current skin happens to use: that keeps the choice following the skin after a
 * restart, and only a deliberate pick turns it into a fixed override.
 */
function persistCosmetics() {
	if (!cosmeticsReady.value) return

	writeCosmetics(cosmeticsAccountId.value, {
		wingId: selectedWingId.value,
		wingsOpen: wingsOpen.value,
		wingSpeed: wingSpeed.value,
		localCapeId: selectedLocalCapeId.value,
		animation: selectedAnimation.value,
		armModel: armModelChosen.value ? armModel.value : null,
	})
}

watch(
	[armModel, wingsOpen, wingSpeed, selectedWingId, selectedLocalCapeId, selectedAnimation],
	persistCosmetics,
)

function chooseArmModel(model: ArmModel) {
	armModelChosen.value = true
	armModel.value = model
	persistCosmetics()
}

function armModelLabel(model: ArmModel) {
	return formatMessage(model === 'SLIM' ? messages.armModelSlim : messages.armModelClassic)
}

/**
 * A wing is only worn while the account is VIP. The stored choice is kept, so
 * a lapsed member gets their wing back when VIP is renewed, but until then no
 * wing is previewed, saved or handed to the game.
 */
const activeWingId = computed(() => (isVip.value ? selectedWingId.value : null))
const selectedWing = computed(() => BLOCKIUM_WINGS.find((wing) => wing.id === activeWingId.value))
const wingTexture = computed(() => selectedWing.value?.texture)
/** VIP-only wing shown in the preview without being worn. */
const previewWing = computed(() =>
	previewWingId.value ? BLOCKIUM_WINGS.find((wing) => wing.id === previewWingId.value) : undefined,
)
const viewWingTexture = computed(() => previewWing.value?.texture ?? wingTexture.value)

/**
 * What the preview draws.
 *
 * The saved cape is only a stand-in until the sources answer: once the account's
 * cape list is in, an empty answer means the back is bare, so unequipping on the
 * site clears the preview instead of leaving the last cape on screen.
 */
const capeTexture = computed(() => {
	if (capeCleared.value) return undefined
	if (sourceCapeTexture.value) return sourceCapeTexture.value
	return capeSourceSettled.value ? undefined : (storedLook.value?.cape ?? undefined)
})

const previewSkinTexture = computed(() => skinTexture.value || storedLook.value?.skin || '')

/**
 * The wardrobe always offers the standalone Blockium capes, so an account with no
 * cape (or a signed-out user) still has something to wear. A cape equipped on the
 * website wins over the local choice. The bundled VIP capes are listed for every
 * player, but one only counts as equipped when the account is VIP — a locked cape
 * can only be previewed, never remembered or sent to the game.
 */
const localCapes = computed<Cape[]>(() =>
	[...BLOCKIUM_CAPES, ...VIP_CAPES].map((cape) =>
		toLocalCape(
			cape,
			!capeLocked(cape.id) && !equippedSiteCape.value && selectedLocalCapeId.value === cape.id,
		),
	),
)
const localEquippedCape = computed(() => localCapes.value.find((cape) => cape.is_equipped))

/** VIP-only cape currently shown on the 3D stage without being worn. */
const previewCape = computed(() =>
	previewCapeId.value
		? localCapes.value.find((cape) => cape.id === previewCapeId.value)
		: undefined,
)

/**
 * What the 3D stage draws. Previewing a locked VIP cape shows it (in its
 * high-resolution artwork) while the worn look stays untouched; otherwise the
 * worn cape is drawn with its sharp artwork when one exists.
 */
const viewCapeTexture = computed(() => {
	if (previewCape.value) return previewCape.value.preview ?? previewCape.value.texture
	return localEquippedCape.value?.preview ?? capeTexture.value
})

/**
 * The cape pixels handed to the game: the sharp artwork for a bundled cape,
 * the 64x32 texture for a website cape. A locked VIP preview is never part of
 * the worn look, so it cannot leak into the game through this path.
 */
const gameCapeTexture = computed(
	() => localEquippedCape.value?.preview ?? capeTexture.value,
)

/**
 * Cape worn in the published look, with the pixels the game draws. A locked VIP
 * preview is never part of the worn look, so it cannot leak into the site either.
 */
function publishedCape(texture: string | null): BlockiumCosmeticsCape | null {
	const local = localEquippedCape.value
	if (local) {
		return {
			kind: isVipCapeId(local.id) ? 'vip' : 'local',
			id: local.id,
			name: local.name,
			texture: skinDataUrl(texture),
		}
	}
	const site = equippedSiteCape.value
	if (site) {
		const id = siteCapeId(site)
		if (id !== null) {
			return { kind: 'site', id: String(id), name: site.name, texture: skinDataUrl(texture) }
		}
	}
	return null
}

/**
 * Hands the worn look to the game.
 *
 * The launcher cannot reach inside Minecraft, so the wardrobe writes the chosen
 * skin, cape and wings to a file the Blockium cosmetics mod reads at launch. It
 * runs on every change so a launch right after picking a cape still shows it,
 * and it saves the pixels first so a later launch does not depend on the site
 * being reachable.
 */
async function syncLookToGame() {
	if (!cosmeticsReady.value) return

	const player = username.value
	if (!player) return

	const skin = texturePayload(previewSkinTexture.value)
	const cape = texturePayload(gameCapeTexture.value)
	const wings = texturePayload(wingTexture.value)

	if (skin) rememberLook({ skin, slim: armModel.value === 'SLIM' })
	else rememberLook({ slim: armModel.value === 'SLIM' })

	if (cape) rememberLook({ cape })
	else if (capeSourceSettled.value) rememberLook({ cape: null })

	if (wings) rememberLook({ wings })
	else if (!selectedWing.value) rememberLook({ wings: null })

	rememberLook({ wingsOpen: wingsOpen.value, wingSpeed: wingSpeed.value })

	// Görünümü siteye yayınla: uygulamayı kullanan diğer oyuncular aynı sunucuda
	// bu skin, pelerin ve kanatları oyun içinde görsün.
	if (isBlockiumAccount.value) {
		const wing = selectedWing.value
		publishCosmetics({
			player,
			skin: skinDataUrl(skin),
			slim: armModel.value === 'SLIM',
			cape: publishedCape(cape),
			wings: wing ? { id: wing.id, name: wing.name, texture: skinDataUrl(wings) } : null,
			wingsOpen: wingsOpen.value,
			wingSpeed: wingSpeed.value,
		})
	}

	try {
		await saveMinecraftLook({
			player,
			skin: storedLook.value?.skin ?? null,
			slim: storedLook.value?.slim ?? false,
			cape: storedLook.value?.cape ?? null,
			wings: storedLook.value?.wings ?? null,
			wingsOpen: wingsOpen.value,
			wingSpeed: wingSpeed.value,
		})
	} catch {
		// A missing look only means the game keeps its own appearance.
	}
}

watch(
	[previewSkinTexture, armModel, gameCapeTexture, wingTexture, wingsOpen, wingSpeed, username],
	syncLookToGame,
	{ immediate: true },
)

/**
 * Saves only the parts that changed.
 *
 * Comparing first keeps the write from re-entering the preview watchers, and
 * means a texture that is still loading leaves the saved pixels alone.
 */
function rememberLook(patch: Partial<PersistedLook>) {
	const current = storedLook.value ?? EMPTY_LOOK
	const changed = Object.entries(patch).some(
		([key, value]) => (current[key as keyof PersistedLook] ?? null) !== (value ?? null),
	)
	if (!changed) return

	storedLook.value = { ...current, ...patch }
	mergeLook(cosmeticsAccountId.value, patch)
}

function equipLocalCape(capeId: string | null) {
	capeCleared.value = false
	selectedLocalCapeId.value = capeId
}

/**
 * Tells the player why a VIP cosmetic was only previewed. VIP cosmetics stay
 * clickable for everyone; without VIP they change the preview and nothing else.
 */
function notifyVipRequired() {
	addNotification({
		type: 'info',
		title: formatMessage(messages.vipRequiredTitle),
		text: formatMessage(messages.vipPreviewText),
	})
}

/** Picks a local cape; a VIP cape previews for non-VIPs and is worn by VIPs. */
function chooseLocalCape(capeId: string) {
	previewWingId.value = null
	if (capeLocked(capeId)) {
		previewCapeId.value = capeId
		notifyVipRequired()
		return
	}
	previewCapeId.value = null
	equipLocalCape(capeId)
	equipCape(null)
}

/** Picks (or clears, with `null`) the wing; a VIP wing previews for non-VIPs. */
function chooseWing(wingId: string | null) {
	previewCapeId.value = null
	if (wingId !== null && !isVip.value) {
		previewWingId.value = wingId
		notifyVipRequired()
		return
	}
	previewWingId.value = null
	selectedWingId.value = wingId
}

/** Clears both the website cape and the local one, so the back is bare. */
function clearCape() {
	previewCapeId.value = null
	previewWingId.value = null
	capeCleared.value = true
	equipLocalCape(null)
	if (isBlockiumAccount.value) equipCape(null)
}

const previewAnimationConfig = computed(() => ({
	baseAnimation: selectedAnimation.value,
	randomAnimations: [],
	randomAnimationInterval: 60_000,
	transitionDuration: 0.25,
}))

const isChangingSiteCape = ref(false)

async function equipCape(capeId: number | null, vipOnly = false) {
	if (isChangingSiteCape.value || !isBlockiumAccount.value) return
	if (capeId !== null && capeLocked(undefined, vipOnly)) {
		notifyVipRequired()
		return
	}

	previewCapeId.value = null
	previewWingId.value = null
	if (capeId !== null) capeCleared.value = false

	isChangingSiteCape.value = true
	try {
		await equipSiteCape(capeId)
		await queryClient.invalidateQueries({ queryKey: ['blockium', 'site-capes'] })
		addNotification({ type: 'success', title: formatMessage(messages.capeUpdated) })
	} catch (error) {
		addNotification({
			type: 'error',
			title: formatMessage(messages.capeUpdateFailed),
			text: error instanceof Error ? error.message : undefined,
		})
	} finally {
		isChangingSiteCape.value = false
	}
}

let userCheckInterval: number | null = null
let pendingSkinRefreshTimeout: number | null = null
let unlistenAddSkinDragDrop: UnlistenFn | null = null
let isUnmounted = false

const isDraggingSkinFile = ref(false)
const isAddSkinButtonDragActive = ref(false)

const deleteSkinModal = ref()
const skinToDelete = ref<Skin | null>(null)

function confirmDeleteSkin(skin: Skin) {
	if (isSkinManagementReadOnly.value) return

	skinToDelete.value = skin
	deleteSkinModal.value?.show()
}

async function deleteSkin() {
	if (isSkinManagementReadOnly.value) return

	const deletedSkin = skinToDelete.value
	if (!deletedSkin) return

	try {
		await remove_custom_skin(deletedSkin)
		removeLocalSkin(deletedSkin)
	} catch (error) {
		handleError(error as Error)
	} finally {
		skinToDelete.value = null
	}
}

async function loadCapes() {
	try {
		capes.value = (await get_available_capes()) ?? []
	} catch (error) {
		if (currentUser.value && error instanceof Error) {
			handleError(error)
		}
	}
}

async function loadSkins() {
	try {
		const loadedSkins = (await get_available_skins()) ?? []
		const loadedEquippedSkin = loadedSkins.find((s) => s.is_equipped)
		const locallyKnownEquippedSkin =
			originalSelectedSkin.value &&
			(loadedSkins.find((skin) => skinsMatch(skin, originalSelectedSkin.value)) ??
				(originalSelectedSkin.value.texture.startsWith('data:image/')
					? originalSelectedSkin.value
					: undefined))
		const shouldPreserveKnownEquippedSkin =
			isSkinManagementReadOnly.value &&
			locallyKnownEquippedSkin &&
			!skinsMatch(loadedEquippedSkin, locallyKnownEquippedSkin)

		skins.value =
			shouldPreserveKnownEquippedSkin && locallyKnownEquippedSkin
				? mergeEquippedSkin(loadedSkins, locallyKnownEquippedSkin)
				: loadedSkins
		selectedSkin.value = skins.value.find((s) => s.is_equipped) ?? null
		originalSelectedSkin.value = selectedSkin.value
	} catch (error) {
		if (currentUser.value && error instanceof Error) {
			handleError(error)
		}
	}
}

function mergeEquippedSkin(list: Skin[], equippedSkin: Skin) {
	let foundEquippedSkin = false
	const mergedSkins = list.map((skin) => {
		const isEquipped = skinsMatch(skin, equippedSkin)
		foundEquippedSkin ||= isEquipped

		return {
			...skin,
			is_equipped: isEquipped,
		}
	})

	if (!foundEquippedSkin) {
		mergedSkins.unshift({
			...equippedSkin,
			is_equipped: true,
		})
	}

	return mergedSkins
}

function skinsMatch(a?: Skin | null, b?: Skin | null) {
	return (
		a?.source === b?.source &&
		a?.texture_key === b?.texture_key &&
		a?.variant === b?.variant &&
		(a?.cape_id ?? null) === (b?.cape_id ?? null)
	)
}

function skinsMatchIgnoringSource(a?: Skin | null, b?: Skin | null) {
	return (
		a?.texture_key === b?.texture_key &&
		a?.variant === b?.variant &&
		(a?.cape_id ?? null) === (b?.cape_id ?? null)
	)
}

function isSkinSelected(skin: Skin) {
	return skinsMatch(selectedSkin.value, skin)
}

function isSkinActive(skin: Skin) {
	return hasPendingSkinChange.value && skinsMatch(originalSelectedSkin.value, skin)
}

function getErrorMessage(error: unknown) {
	if (error instanceof Error) return error.message
	if (
		typeof error === 'object' &&
		error !== null &&
		'message' in error &&
		typeof error.message === 'string'
	) {
		return error.message
	}
	return String(error)
}

function isMinecraftSkinRateLimitError(error: unknown) {
	const message = getErrorMessage(error)
	return message.includes('429 Too Many Requests') || message.includes('client error (429')
}

function getDefaultSkinSectionTitle(section?: string) {
	switch (section) {
		case 'Modrinth Pride':
			return formatMessage(messages.modrinthPrideSection)
		case 'Modrinth':
			return formatMessage(messages.modrinthSection)
		case 'MINECON Earth 2017':
			return formatMessage(messages.mineconEarth2017Section)
		case 'Builders & Biomes':
			return formatMessage(messages.buildersAndBiomesSection)
		case 'Striding Hero':
			return formatMessage(messages.stridingHeroSection)
		case 'The Garden Awakens':
			return formatMessage(messages.theGardenAwakensSection)
		case 'Chase the Skies':
			return formatMessage(messages.chaseTheSkiesSection)
		case 'The Copper Age':
			return formatMessage(messages.theCopperAgeSection)
		case 'Mounts of Mayhem':
			return formatMessage(messages.mountsOfMayhemSection)
		case 'Tiny Takeover':
			return formatMessage(messages.tinyTakeoverSection)
		case 'Chaos Cubed':
			return formatMessage(messages.chaosCubedSection)
		case 'Dungeons Hero':
			return formatMessage(messages.dungeonsHeroSection)
		case 'Dungeons II Hero':
			return formatMessage(messages.dungeonsIIHeroSection)
		case 'Wilderness Bound':
			return formatMessage(messages.wildernessBoundSection)
		case 'Default skins':
			return formatMessage(messages.defaultSkinsSection)
		default:
			return section ?? formatMessage(messages.defaultSkinsSection)
	}
}

function getDefaultSkinSectionInfoTooltip(section: string) {
	switch (section) {
		case 'Modrinth Pride':
			return formatMessage(messages.modrinthPrideTooltip)
		default:
			return undefined
	}
}

function getDefaultSkinSectionSortIndex(section: string) {
	const index = DEFAULT_SKIN_SECTION_SORT_ORDER.indexOf(section)
	return index === -1 ? DEFAULT_SKIN_SECTION_SORT_ORDER.length : index
}

function changeSkin(newSkin: Skin) {
	if (isSkinManagementReadOnly.value) return

	selectedSkin.value = newSkin
}

function resetSelectedSkin() {
	selectedSkin.value =
		skins.value.find((skin) => skinsMatch(skin, originalSelectedSkin.value)) ??
		originalSelectedSkin.value
}

function removeLocalSkin(deletedSkin: Skin) {
	const nextSkins = skins.value.filter((skin) => !skinsMatch(skin, deletedSkin))
	skins.value = nextSkins

	if (selectedSkin.value && skinsMatch(selectedSkin.value, deletedSkin)) {
		selectedSkin.value =
			nextSkins.find((skin) => skinsMatch(skin, originalSelectedSkin.value)) ??
			nextSkins.find((skin) => skin.is_equipped) ??
			null
	}

	if (originalSelectedSkin.value && skinsMatch(originalSelectedSkin.value, deletedSkin)) {
		originalSelectedSkin.value = nextSkins.find((skin) => skin.is_equipped) ?? null
	}
}

function setLocallyEquippedSkin(skinToApply: Skin) {
	skins.value = skins.value.map((skin) => ({
		...skin,
		is_equipped: skinsMatch(skin, skinToApply),
	}))
	originalSelectedSkin.value =
		skins.value.find((skin) => skinsMatch(skin, skinToApply)) ?? skinToApply
	selectedSkin.value = originalSelectedSkin.value
	void minecraftAccounts.value?.setEquippedSkin(originalSelectedSkin.value)
}

function insertLocalSkin(savedSkin: Skin) {
	const firstNonCustomSkinIndex = skins.value.findIndex((skin) => skin.source !== 'custom')

	if (firstNonCustomSkinIndex === -1) {
		skins.value = [...skins.value, savedSkin]
		return
	}

	const nextSkins = [...skins.value]
	nextSkins.splice(firstNonCustomSkinIndex, 0, savedSkin)
	skins.value = nextSkins
}

function updateLocalSkin(savedSkin: Skin, applied: boolean, previousSkin?: Skin) {
	let foundSkin = false
	const replacesSelectedSkin =
		selectedSkin.value?.texture_key === savedSkin.texture_key ||
		(previousSkin ? skinsMatch(selectedSkin.value, previousSkin) : false)
	const replacesOriginalSkin =
		originalSelectedSkin.value?.texture_key === savedSkin.texture_key ||
		(previousSkin ? skinsMatch(originalSelectedSkin.value, previousSkin) : false)

	skins.value = skins.value.map((skin) => {
		const isUpdatedSkin = skin.texture_key === savedSkin.texture_key
		const isPreviousSkin = previousSkin && skinsMatch(skin, previousSkin)

		if (isUpdatedSkin || isPreviousSkin) {
			foundSkin = true
			return {
				...savedSkin,
				is_equipped: applied || savedSkin.is_equipped,
			}
		}

		return {
			...skin,
			is_equipped: applied ? false : skin.is_equipped,
		}
	})

	if (!foundSkin) {
		insertLocalSkin({
			...savedSkin,
			is_equipped: applied || savedSkin.is_equipped,
		})
	}

	if (applied) {
		const locallyEquippedSkin =
			skins.value.find((skin) => skin.texture_key === savedSkin.texture_key) ?? savedSkin

		originalSelectedSkin.value = locallyEquippedSkin
		selectedSkin.value = locallyEquippedSkin
		void minecraftAccounts.value?.setEquippedSkin(locallyEquippedSkin)
	} else {
		const locallySavedSkin =
			skins.value.find((skin) => skin.texture_key === savedSkin.texture_key) ?? savedSkin

		if (replacesSelectedSkin) {
			selectedSkin.value = locallySavedSkin
		}

		if (replacesOriginalSkin) {
			originalSelectedSkin.value = locallySavedSkin
		}
	}
}

async function reorderSavedSkins(orderedSkins: Skin[]) {
	const previousSkins = skins.value
	const previousSelectedSkin = selectedSkin.value
	const previousOriginalSelectedSkin = originalSelectedSkin.value
	const orderedTextureKeys = orderedSkins.map((skin) => skin.texture_key)
	const orderedTextureKeySet = new Set(orderedTextureKeys)
	const remainingSavedSkins = previousSkins.filter(
		(skin) => skin.source !== 'default' && !orderedTextureKeySet.has(skin.texture_key),
	)
	const defaultSkins = previousSkins.filter((skin) => skin.source === 'default')
	const nextSavedSkins = [...orderedSkins, ...remainingSavedSkins]

	skins.value = [...nextSavedSkins, ...defaultSkins]

	try {
		const persistedSavedSkins = await preserveExternalSkins(nextSavedSkins)

		if (persistedSavedSkins.some((skin, index) => skin !== nextSavedSkins[index])) {
			skins.value = [...persistedSavedSkins, ...defaultSkins]
		}

		await set_custom_skin_order(
			persistedSavedSkins
				.filter((skin) => skin.source === 'custom')
				.map((skin) => skin.texture_key),
		)
	} catch (error) {
		skins.value = previousSkins
		selectedSkin.value = previousSelectedSkin
		originalSelectedSkin.value = previousOriginalSelectedSkin
		addNotification({
			type: 'error',
			title: formatMessage(messages.reorderSkinErrorTitle),
			text: error instanceof Error ? error.message : formatMessage(messages.reorderSkinErrorText),
		})
		await loadSkins()
	}
}

async function preserveExternalSkins(skinsToPersist: Skin[]) {
	const preservedSkins: Skin[] = []

	for (const skin of skinsToPersist) {
		if (skin.source !== 'custom_external') {
			preservedSkins.push(skin)
			continue
		}

		const textureBlob = await normalize_skin_texture(skin.texture)
		const capeId = skin.cape_id ? capes.value.find((cape) => cape.id === skin.cape_id) : undefined
		const savedSkin = await save_custom_skin(skin, textureBlob, skin.variant, capeId, false)
		const preservedSkin: Skin = {
			...savedSkin,
			source: 'custom',
			is_equipped: skin.is_equipped,
		}

		if (skinsMatchIgnoringSource(selectedSkin.value, skin)) {
			selectedSkin.value = preservedSkin
		}

		if (skinsMatchIgnoringSource(originalSelectedSkin.value, skin)) {
			originalSelectedSkin.value = preservedSkin
			void minecraftAccounts.value?.setEquippedSkin(preservedSkin)
		}

		preservedSkins.push(preservedSkin)
	}

	return preservedSkins
}

function schedulePendingSkinRefresh() {
	if (pendingSkinRefreshTimeout !== null) {
		window.clearTimeout(pendingSkinRefreshTimeout)
	}

	const pendingProfileId = currentUserId.value

	pendingSkinRefreshTimeout = window.setTimeout(async () => {
		pendingSkinRefreshTimeout = null

		if (isUnmounted) {
			return
		}

		try {
			if (pendingProfileId) {
				await flush_pending_skin_change_for_profile(pendingProfileId)
			} else {
				await flush_pending_skin_change()
			}
		} catch (error) {
			handleError(error as Error)
			schedulePendingSkinRefresh()
			return
		}

		if (minecraftAccounts.value) {
			await minecraftAccounts.value.refreshValues()
		}

		await loadCapes()
		await loadSkins()
	}, PENDING_SKIN_REFRESH_DELAY_MS)
}

async function applySelectedSkin() {
	const skinToApply = selectedSkin.value
	if (
		!currentUser.value ||
		!skinToApply ||
		!hasPendingSkinChange.value ||
		isApplyingSkin.value ||
		isSkinManagementReadOnly.value
	)
		return

	isApplyingSkin.value = true
	try {
		await equip_skin(skinToApply)
		setLocallyEquippedSkin(skinToApply)
		schedulePendingSkinRefresh()
	} catch (error) {
		if (isMinecraftSkinRateLimitError(error)) {
			notifications.addNotification({
				type: 'error',
				title: formatMessage(messages.rateLimitTitle),
				text: formatMessage(messages.rateLimitText),
			})
		} else {
			handleError(error as Error)
		}
	} finally {
		isApplyingSkin.value = false
	}
}

async function onSkinSaved(options: { applied: boolean; skin?: Skin; previousSkin?: Skin }) {
	if (options.skin) {
		updateLocalSkin(options.skin, options.applied, options.previousSkin)
	}

	if (!options.skin) {
		await loadCapes()
		await loadSkins()
	}

	if (options.applied) {
		schedulePendingSkinRefresh()
	}
}

async function loadCurrentUser() {
	try {
		const defaultId = await get_default_user()
		currentUserId.value = defaultId

		const allAccounts = await users()
		currentUser.value = allAccounts.find((acc) => acc.profile.id === defaultId)
	} catch (e) {
		handleError(e as Error)
		currentUser.value = undefined
		currentUserId.value = undefined
	}
}

async function login() {
	minecraftAccounts.value?.setLoginDisabled(true)
	const loggedIn = await login_flow().catch(handleSevereError)

	if (loggedIn && minecraftAccounts.value) {
		await minecraftAccounts.value.refreshValues()
	}

	minecraftAccounts.value?.setLoginDisabled(false)
}

function openAddSkinFileBrowser() {
	if (isSkinManagementReadOnly.value) return

	addSkinFileInput.value?.click()
}

async function onAddSkinFileInputChange(e: Event) {
	if (isSkinManagementReadOnly.value) return

	const files = (e.target as HTMLInputElement).files
	const file = files?.[0]

	if (!file) {
		return
	}

	await processSkinFileBuffer(await file.arrayBuffer())

	if (addSkinFileInput.value) {
		addSkinFileInput.value.value = ''
	}
}

function isSkinImagePath(path: string) {
	return path.toLowerCase().endsWith('.png')
}

function isSkinFileDrag(event: DragEvent) {
	const items = Array.from(event.dataTransfer?.items ?? [])
	const files = Array.from(event.dataTransfer?.files ?? [])

	return (
		items.some((item) => item.kind === 'file' && item.type === 'image/png') ||
		files.some((file) => file.type === 'image/png' || isSkinImagePath(file.name))
	)
}

function isPositionOverAddSkinButton(position: { x: number; y: number }) {
	const element = skinSectionList.value?.getAddSkinButtonElement()

	if (!element) {
		return false
	}

	const { x, y } = position
	const rect = element.getBoundingClientRect()

	return x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom
}

async function handleAddSkinNativeDragDrop(event: NativeDragDropEvent) {
	if (isSkinManagementReadOnly.value) return

	if (event.type === 'leave') {
		isDraggingSkinFile.value = false
		isAddSkinButtonDragActive.value = false
		return
	}

	if (event.type === 'enter') {
		isDraggingSkinFile.value = event.paths.some(isSkinImagePath)
	}

	if (event.type === 'enter' || event.type === 'over') {
		isAddSkinButtonDragActive.value =
			isDraggingSkinFile.value && isPositionOverAddSkinButton(event.position)
		return
	}

	const hasSkinPath = event.paths.some(isSkinImagePath)
	const shouldUpload =
		(isDraggingSkinFile.value || hasSkinPath) && isPositionOverAddSkinButton(event.position)

	isDraggingSkinFile.value = false
	isAddSkinButtonDragActive.value = false

	if (!shouldUpload) {
		return
	}

	const skinPath = event.paths.find(isSkinImagePath)

	if (!skinPath) {
		return
	}

	try {
		const data = await get_dragged_skin_data(skinPath)
		await processSkinFileBuffer(data)
	} catch (error) {
		addNotification({
			title: formatMessage(messages.droppedFileErrorTitle),
			text: getErrorMessage(error) || formatMessage(messages.droppedFileErrorText),
			type: 'error',
		})
	}
}

function onAddSkinDragOver(event: DragEvent) {
	if (isSkinManagementReadOnly.value) return

	if (!isSkinFileDrag(event)) {
		return
	}

	isAddSkinButtonDragActive.value = true
}

function onAddSkinDragLeave() {
	if (isSkinManagementReadOnly.value) return

	isAddSkinButtonDragActive.value = false
}

async function onAddSkinDrop(event: DragEvent) {
	if (isSkinManagementReadOnly.value) return

	isAddSkinButtonDragActive.value = false

	const file = Array.from(event.dataTransfer?.files ?? []).find(
		(file) => file.type === 'image/png' || isSkinImagePath(file.name),
	)

	if (!file) {
		return
	}

	await processSkinFileBuffer(await file.arrayBuffer())
}

async function setupAddSkinDragDropListener() {
	try {
		const unlisten = await listenNativeDragDrop(handleAddSkinNativeDragDrop)

		if (isUnmounted) {
			unlisten()
			return
		}

		unlistenAddSkinDragDrop = unlisten
	} catch (error) {
		handleError(error as Error)
	}
}

async function processSkinFileBuffer(buffer: Uint8Array | ArrayBuffer) {
	if (isSkinManagementReadOnly.value) return

	const fakeEvent = new MouseEvent('click')
	const originalSkinTexUrl = `data:image/png;base64,` + arrayBufferToBase64(buffer)
	try {
		const skinTextureNormalized = await normalize_skin_texture(originalSkinTexUrl)
		const skinTexUrl: SkinTextureUrl = {
			original: originalSkinTexUrl,
			normalized: `data:image/png;base64,` + arrayBufferToBase64(skinTextureNormalized),
		}
		editSkinModal.value?.showNew(fakeEvent, skinTexUrl)
	} catch (error) {
		handleError(error as Error)
	}
}

watch(selectedSkin, () => {
	earsFeaturesEnabled.value = true
})

watch(isSkinManagementReadOnly, (readOnly) => {
	if (readOnly) {
		isDraggingSkinFile.value = false
		isAddSkinButtonDragActive.value = false
	}
})

onMounted(() => {
	window.addEventListener('offline', onOffline)
	window.addEventListener('online', onOnline)
	userCheckInterval = window.setInterval(checkUserChanges, 250)
	void setupAddSkinDragDropListener()
	deleteLegacySkinPreviewStorage()
})

onUnmounted(() => {
	isUnmounted = true
	window.removeEventListener('offline', onOffline)
	window.removeEventListener('online', onOnline)

	if (userCheckInterval !== null) {
		window.clearInterval(userCheckInterval)
	}

	if (pendingSkinRefreshTimeout !== null) {
		window.clearTimeout(pendingSkinRefreshTimeout)
		pendingSkinRefreshTimeout = null
	}

	if (unlistenAddSkinDragDrop) {
		unlistenAddSkinDragDrop()
		unlistenAddSkinDragDrop = null
	}
})

function onOffline() {
	offline.value = true
}

function onOnline() {
	offline.value = false
	void authServerQuery.refetch()
}

async function checkUserChanges() {
	try {
		const defaultId = await get_default_user()
		if (defaultId !== currentUserId.value) {
			await minecraftAccounts.value?.refreshValues()
			await loadCurrentUser()
			await loadCapes()
			await loadSkins()
		}
	} catch (error) {
		if (currentUser.value && error instanceof Error) {
			handleError(error)
		}
	}
}
</script>

<template>
	<EditSkinModal
		ref="editSkinModal"
		:capes="capes"
		:demo="!currentUser"
		:site-capes-enabled="isBlockiumAccount"
		@saved="onSkinSaved"
		@deleted="() => loadSkins()"
		@site-capes-updated="() => siteCapesQuery.refetch()"
	/>
	<input
		ref="addSkinFileInput"
		type="file"
		accept="image/png"
		class="hidden"
		@change="onAddSkinFileInputChange"
	/>
	<ConfirmModal
		ref="deleteSkinModal"
		:title="formatMessage(messages.deleteSkinTitle)"
		:description="formatMessage(messages.deleteSkinDescription)"
		:proceed-label="formatMessage(commonMessages.deleteLabel)"
		@proceed="deleteSkin"
	/>

	<div class="cosmetics-layout box-border grow p-4" :class="{ 'pb-40': !currentUser }">
		<div class="cosmetics-head">
			<h1 class="cosmetics-head__title">
				{{ formatMessage(appMessages.skinSelectorLabel) }}
			</h1>

			<div class="cosmetics-tabs" role="tablist">
				<button
					type="button"
					role="tab"
					:aria-selected="activeTab === 'wardrobe'"
					:class="{ active: activeTab === 'wardrobe' }"
					@click="activeTab = 'wardrobe'"
				>
					{{ formatMessage(messages.wardrobeTab) }}
				</button>
				<button
					type="button"
					role="tab"
					:aria-selected="activeTab === 'skin'"
					:class="{ active: activeTab === 'skin' }"
					@click="activeTab = 'skin'"
				>
					{{ formatMessage(messages.skinTab) }}
				</button>
			</div>
		</div>

		<div class="cosmetics-body">
			<div class="cosmetics-stage">
				<div class="cosmetics-stage__viewer">
					<SkinPreviewRenderer
						:cape-src="viewCapeTexture"
						:wings-src="viewWingTexture"
						:wings-open="wingsOpen"
						:wings-speed="wingSpeed"
						:texture-src="previewSkinTexture"
						:ears-texture-src="selectedSkin?.texture"
						:ears-loader="getSkinEars"
						:variant="armModel"
						:nametag="skinNametag"
						:initial-rotation="Math.PI / 8"
						:animation-config="previewAnimationConfig"
						:ears-enabled="earsFeaturesEnabled"
						@ears-features-detected="selectedSkinHasEarsFeatures = $event"
					>
						<template v-if="hasPendingSkinChange" #nametag-badge>
							<div
								class="flex items-center justify-center gap-1.5 rounded-full border border-solid border-brand-blue bg-bg-blue px-3 py-1 text-base font-semibold leading-6 text-brand-blue"
							>
								<EyeIcon class="size-5 shrink-0" />
								{{ formatMessage(messages.previewingBadge) }}
							</div>
						</template>
						<template #subtitle>
							<div
								class="skin-preview-subtitle flex w-full flex-col items-center gap-4"
								:class="{ 'has-ears-features': selectedSkinHasEarsFeatures }"
							>
								<div
									v-if="activeTab === 'skin'"
									class="skin-preview-actions flex w-full items-center justify-center gap-1.5"
									:class="selectedSkinHasEarsFeatures ? 'flex-nowrap' : 'flex-wrap'"
								>
									<template v-if="hasPendingSkinChange">
										<Button
											v-tooltip="
												selectedSkinHasEarsFeatures
													? formatMessage(commonMessages.resetButton)
													: undefined
											"
											type="base"
											size="lg"
											class="skin-preview-action-button"
											:disabled="isApplyingSkin || isSkinManagementReadOnly"
											:aria-label="formatMessage(commonMessages.resetButton)"
											@click="resetSelectedSkin"
										>
											<RotateCounterClockwiseIcon />
											<span class="skin-preview-action-label">
												{{ formatMessage(commonMessages.resetButton) }}
											</span>
										</Button>
										<Button
											v-tooltip="
												!currentUser
													? formatMessage(messages.demoApplyTooltip)
													: selectedSkinHasEarsFeatures
														? formatMessage(messages.applyButton)
														: undefined
											"
											type="colored"
											color="brand"
											size="lg"
											class="skin-preview-action-button"
											:disabled="!currentUser || isApplyingSkin || isSkinManagementReadOnly"
											:aria-label="formatMessage(messages.applyButton)"
											@click="applySelectedSkin"
										>
											<SpinnerIcon v-if="isApplyingSkin" class="animate-spin" />
											<CheckIcon v-else />
											<span class="skin-preview-action-label">
												{{ formatMessage(messages.applyButton) }}
											</span>
										</Button>
									</template>
									<Button
										v-else
										type="base"
										size="lg"
										:disabled="!selectedSkin || isSkinManagementReadOnly"
										@click="(e: MouseEvent) => selectedSkin && editSkinModal?.show(e, selectedSkin)"
									>
										<EditIcon />
										{{ formatMessage(messages.editSkinButton) }}
									</Button>
								</div>

								<div v-else class="flex flex-col items-center gap-2">
									<Button
										v-if="selectedWing"
										type="outlined"
										size="lg"
										@click="wingsOpen = !wingsOpen"
									>
										{{
											formatMessage(
												wingsOpen ? messages.wingsCloseAction : messages.wingsOpenAction,
											)
										}}
									</Button>
								</div>

								<div
									v-if="selectedSkinHasEarsFeatures"
									class="ears-feature-notice box-border flex w-full max-w-[340px] items-center justify-center gap-1.5 px-2"
								>
									<div class="ears-feature-copy flex min-w-0 flex-1 items-center gap-1.5">
										<img
											:src="EarsModIcon"
											alt=""
											class="size-10 shrink-0 rounded-[7px] border border-solid border-surface-5 object-cover"
										/>
										<p
											class="ears-feature-description m-0 min-w-0 flex-1 text-sm font-medium leading-5 text-primary"
										>
											{{ earsFeatureNoticeParts.before
											}}<router-link
												v-if="earsFeatureNoticeParts.hasEarsLink"
												to="/project/mfzaZK3Z"
												class="text-inherit underline"
												>Ears</router-link
											>{{ earsFeatureNoticeParts.after }}
										</p>
										<router-link
											to="/project/mfzaZK3Z"
											class="ears-feature-compact-label hidden min-w-0 flex-1 text-sm font-medium leading-5 text-primary underline"
											>Ears</router-link
										>
									</div>
									<Button
										type="outlined"
										size="lg"
										class="ears-feature-toggle-button shadow-md"
										:aria-pressed="earsFeaturesEnabled"
										@click="earsFeaturesEnabled = !earsFeaturesEnabled"
									>
										{{
											formatMessage(
												earsFeaturesEnabled
													? messages.toggleEarsFeaturesOff
													: messages.toggleEarsFeaturesOn,
											)
										}}
									</Button>
									<Toggle v-model="earsFeaturesEnabled" small />
								</div>
							</div>
						</template>
					</SkinPreviewRenderer>
				</div>
			</div>

			<div class="cosmetics-side">
				<template v-if="activeTab === 'wardrobe'">
					<section class="cosmetics-section">
						<header class="cosmetics-section__head">
							<h2 class="cosmetics-section__title">
								{{ formatMessage(messages.armModelHeading) }}
							</h2>
						</header>
						<p class="cosmetics-section__hint">
							{{ formatMessage(messages.armModelHint) }}
						</p>
						<SegmentedControl
							:model-value="armModel"
							:items="ARM_MODELS"
							:format-label="armModelLabel"
							:aria-label="formatMessage(messages.armModelHeading)"
							full-width
							@update:model-value="chooseArmModel"
						/>
					</section>

					<section class="cosmetics-section">
						<header class="cosmetics-section__head">
							<h2 class="cosmetics-section__title">
								{{ formatMessage(messages.capesHeading) }}
							</h2>
							<Button
								type="outlined"
								size="sm"
								:disabled="siteCapesQuery.isFetching.value || !isBlockiumAccount"
								@click="siteCapesQuery.refetch()"
							>
								<RefreshCwIcon :class="{ 'animate-spin': siteCapesQuery.isFetching.value }" />
							</Button>
						</header>
						<p class="cosmetics-section__hint">
							{{ formatMessage(messages.capesHint) }}
						</p>
						<p class="cosmetics-section__hint">
							{{ formatMessage(messages.capesVipHint) }}
						</p>

						<div
							v-if="siteCapesQuery.isPending.value && isBlockiumAccount && !siteCapes.length"
							class="cosmetics-empty"
						>
							<SpinnerIcon class="size-5 animate-spin text-brand" />
						</div>

						<p v-else-if="!isBlockiumAccount && !siteCapes.length" class="cosmetics-section__hint">
							{{ formatMessage(messages.noSiteAccount) }}
						</p>

						<div class="cosmetics-grid">
							<button
								type="button"
								class="cosmetic-card cosmetic-card--none"
								:class="{
									selected:
										!previewCapeId && !previewWingId && !equippedSiteCape && !localEquippedCape,
								}"
								@click="clearCape"
							>
								<span class="cosmetic-card__thumb cosmetic-card__thumb--empty">
									<span class="cosmetic-card__dash" />
								</span>
								<span class="cosmetic-card__name">
									{{ formatMessage(messages.noCosmetic) }}
								</span>
								<span class="cosmetic-card__check"><CheckIcon /></span>
							</button>

							<button
								v-for="siteCape in siteCapes"
								:key="siteCape.id"
								type="button"
								class="cosmetic-card"
								:class="{
									selected: siteCape.is_equipped && !previewCapeId && !previewWingId,
									'cosmetic-card--vip': siteCape.vipOnly,
									'cosmetic-card--locked': capeLocked(siteCape.id, siteCape.vipOnly),
								}"
								@click="equipCape(siteCapeId(siteCape), siteCape.vipOnly)"
							>
								<span class="cosmetic-card__thumb">
									<span class="cosmetic-card__cape">
										<img :src="siteCape.texture" alt="" loading="lazy" />
									</span>
								</span>
								<span class="cosmetic-card__name">{{ siteCape.name }}</span>
								<span v-if="siteCape.vipOnly" class="cosmetic-card__vip"> VIP </span>
								<span
									v-if="capeLocked(siteCape.id, siteCape.vipOnly)"
									class="cosmetic-card__lock"
									aria-hidden="true"
								>
									<svg
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2.4"
										stroke-linecap="round"
										stroke-linejoin="round"
									>
										<rect x="4.5" y="10.5" width="15" height="10" rx="2.4" />
										<path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
									</svg>
								</span>
								<span class="cosmetic-card__check"><CheckIcon /></span>
							</button>

							<button
								v-for="localCape in localCapes"
								:key="localCape.id"
								type="button"
								class="cosmetic-card"
								:class="{
									selected: localCape.is_equipped && !previewCapeId,
									'cosmetic-card--vip': isVipCapeId(localCape.id),
									'cosmetic-card--locked': capeLocked(localCape.id),
									'cosmetic-card--preview': previewCapeId === localCape.id,
								}"
								@click="chooseLocalCape(localCape.id)"
							>
								<span class="cosmetic-card__thumb">
									<span class="cosmetic-card__cape">
										<img :src="localCape.preview ?? localCape.texture" alt="" loading="lazy" />
									</span>
								</span>
								<span class="cosmetic-card__name">{{ localCape.name }}</span>
								<span v-if="isVipCapeId(localCape.id)" class="cosmetic-card__vip"> VIP </span>
								<span
									v-if="capeLocked(localCape.id)"
									class="cosmetic-card__lock"
									aria-hidden="true"
								>
									<svg
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2.4"
										stroke-linecap="round"
										stroke-linejoin="round"
									>
										<rect x="4.5" y="10.5" width="15" height="10" rx="2.4" />
										<path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
									</svg>
								</span>
								<span class="cosmetic-card__check"><CheckIcon /></span>
							</button>
						</div>
					</section>

					<section class="cosmetics-section">
						<header class="cosmetics-section__head">
							<h2 class="cosmetics-section__title">
								{{ formatMessage(messages.wingsHeading) }}
							</h2>
						</header>
						<p class="cosmetics-section__hint">
							{{ formatMessage(messages.wingsHint) }}
						</p>

						<div class="cosmetics-grid">
							<button
								type="button"
								class="cosmetic-card cosmetic-card--none"
								:class="{ selected: !previewWingId && !previewCapeId && !selectedWing }"
								@click="chooseWing(null)"
							>
								<span class="cosmetic-card__thumb cosmetic-card__thumb--empty">
									<span class="cosmetic-card__dash" />
								</span>
								<span class="cosmetic-card__name">
									{{ formatMessage(messages.noCosmetic) }}
								</span>
								<span class="cosmetic-card__check"><CheckIcon /></span>
							</button>

							<button
								v-for="wing in BLOCKIUM_WINGS"
								:key="wing.id"
								type="button"
								class="cosmetic-card cosmetic-card--vip"
								:class="{
									selected: selectedWing?.id === wing.id && !previewWingId && !previewCapeId,
									'cosmetic-card--locked': !isVip,
									'cosmetic-card--preview': previewWingId === wing.id,
								}"
								@click="chooseWing(wing.id)"
							>
								<span class="cosmetic-card__thumb cosmetic-card__thumb--wing">
									<img :src="wing.preview" alt="" loading="lazy" />
								</span>
								<span class="cosmetic-card__name">{{ wing.name }}</span>
								<span class="cosmetic-card__rarity">
									{{ RARITY_LABELS[wing.rarity] }}
								</span>
								<span class="cosmetic-card__vip">VIP</span>
								<span v-if="!isVip" class="cosmetic-card__lock" aria-hidden="true">
									<svg
										viewBox="0 0 24 24"
										fill="none"
										stroke="currentColor"
										stroke-width="2.4"
										stroke-linecap="round"
										stroke-linejoin="round"
									>
										<rect x="4.5" y="10.5" width="15" height="10" rx="2.4" />
										<path d="M8 10.5V7.5a4 4 0 0 1 8 0v3" />
									</svg>
								</span>
								<span class="cosmetic-card__check"><CheckIcon /></span>
							</button>
						</div>
					</section>
				</template>

				<template v-else>
					<section class="cosmetics-section cosmetics-section--flat">
						<div class="pt-2">
							<VirtualSkinSectionList
								ref="skinSectionList"
								:saved-skins="savedSkins"
								:default-skin-sections="defaultSkinSections"
								:capes="capes"
								:is-skin-selected="isSkinSelected"
								:is-skin-active="isSkinActive"
								:is-add-skin-button-drag-active="isAddSkinButtonDragActive"
								:read-only="isSkinManagementReadOnly"
								@select="changeSkin"
								@edit="(skin, event) => editSkinModal?.show(event, skin)"
								@delete="confirmDeleteSkin"
								@reorder-saved-skins="reorderSavedSkins"
								@add-skin="openAddSkinFileBrowser"
								@add-skin-dragenter="onAddSkinDragOver"
								@add-skin-dragover="onAddSkinDragOver"
								@add-skin-dragleave="onAddSkinDragLeave"
								@add-skin-drop="onAddSkinDrop"
							/>
						</div>
					</section>
				</template>
			</div>
		</div>
	</div>

	<div v-if="!currentUser" class="sticky w-full bottom-0 z-20 p-4 pt-0">
		<div
			class="mx-auto flex w-full max-w-5xl items-center justify-between gap-3 rounded-2xl border border-solid border-surface-5 bg-surface-3 p-4"
		>
			<div class="flex min-w-0 grow items-start gap-3">
				<InfoIcon class="size-6 shrink-0 text-secondary" />
				<div class="flex min-w-0 flex-col gap-1">
					<p class="m-0 text-lg font-semibold leading-6 text-contrast">
						{{ formatMessage(messages.demoTitle) }}
					</p>
					<p class="m-0 text-base leading-6 text-primary">
						{{ formatMessage(messages.demoDescription) }}
					</p>
				</div>
			</div>
			<Button
				v-show="minecraftAccounts"
				type="colored"
				color="brand"
				:disabled="minecraftAccounts?.loginDisabled"
				@click="login"
			>
				<SpinnerIcon v-if="minecraftAccounts?.loginDisabled" class="animate-spin" />
				<WindowsIcon v-else />
				{{ formatMessage(messages.signInButton) }}
			</Button>
		</div>
	</div>
</template>

<style lang="scss" scoped>
.skin-preview-subtitle {
	container-type: inline-size;
}

.ears-feature-toggle-switch {
	display: none;
}

@container (max-width: 300px) {
	.skin-preview-subtitle {
		gap: 0.75rem;
	}

	.has-ears-features .skin-preview-action-button {
		padding-left: 0 !important;
		padding-right: 0 !important;
		width: 2.5rem;
	}

	.has-ears-features .skin-preview-action-label {
		display: none;
	}

	.ears-feature-toggle-button {
		display: none !important;
	}

	.ears-feature-notice {
		padding-left: 0;
		padding-right: 0;
	}

	.ears-feature-description {
		display: none;
	}

	.ears-feature-compact-label {
		display: block;
	}

	.ears-feature-toggle-switch {
		display: inline-flex;
	}
}

.cosmetics-layout {
	display: flex;
	flex-direction: column;
	gap: 1rem;
	height: 100%;
	min-height: 0;
	min-width: 0;
	font-family: var(--font-standard);
}

.cosmetics-head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 0.75rem;
	flex-wrap: wrap;
}

.cosmetics-head__title {
	display: flex;
	align-items: center;
	gap: 0.5rem;
	margin: 0;
	font-size: 1.375rem;
	font-weight: 600;
	line-height: 1.2;
	letter-spacing: -0.01em;
	color: var(--color-text-primary);
}

.cosmetics-tabs {
	display: inline-flex;
	padding: 0.2rem;
	gap: 0.15rem;
	border-radius: 0.625rem;
	background: var(--surface-2);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.cosmetics-tabs button {
	display: inline-flex;
	align-items: center;
	padding: 0.375rem 0.75rem;
	border: none;
	border-radius: 0.45rem;
	background: transparent;
	color: var(--color-text-tertiary);
	font-size: 0.8125rem;
	font-weight: 500;
	cursor: pointer;
	transition:
		background-color 0.16s ease,
		color 0.16s ease;
}

.cosmetics-tabs button:hover {
	color: var(--color-text-primary);
}

.cosmetics-tabs button.active {
	background: var(--surface-4);
	color: var(--color-text-primary);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.cosmetics-body {
	display: grid;
	grid-template-columns: minmax(0, 1fr) minmax(0, 1.15fr);
	gap: 1rem;
	min-height: 0;
	flex: 1;
}

.cosmetics-stage {
	position: relative;
	display: flex;
	flex-direction: column;
	min-width: 0;
	min-height: 0;
	border-radius: 1rem;
	background: var(--surface-2);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	overflow: hidden;
}

.cosmetics-stage__viewer {
	flex: 1;
	min-height: 20rem;
}

.cosmetics-side {
	display: flex;
	flex-direction: column;
	gap: 0.75rem;
	min-width: 0;
	min-height: 0;
	overflow-y: auto;
	padding-right: 0.25rem;
}

.cosmetics-section {
	display: flex;
	flex-direction: column;
	gap: 0.625rem;
	padding: 0.875rem;
	border-radius: 0.875rem;
	background: var(--surface-3);
	box-shadow: inset 0 0 0 1px var(--surface-5);
}

.cosmetics-section--flat {
	background: transparent;
	box-shadow: none;
	padding: 0;
}

.cosmetics-section__head {
	display: flex;
	align-items: center;
	justify-content: space-between;
	gap: 0.5rem;
}

.cosmetics-section__title {
	display: flex;
	align-items: center;
	margin: 0;
	font-family: var(--font-standard);
	font-size: 0.875rem;
	font-weight: 600;
	color: var(--color-text-primary);
	text-decoration: none;
	border-bottom: none;
}

.cosmetics-section__hint {
	margin: 0;
	font-size: 0.8125rem;
	line-height: 1.4;
	color: var(--color-text-tertiary);
}

.cosmetics-grid {
	display: grid;
	grid-template-columns: repeat(auto-fill, minmax(min(104px, 100%), 1fr));
	gap: 0.5rem;
}

.cosmetic-card {
	position: relative;
	display: flex;
	flex-direction: column;
	align-items: center;
	gap: 0.25rem;
	min-width: 0;
	padding: 0.5rem 0.4rem 0.45rem;
	border: none;
	border-radius: 0.625rem;
	background: var(--surface-4);
	box-shadow: inset 0 0 0 1px var(--surface-5);
	cursor: pointer;
	transition:
		box-shadow 0.18s ease,
		background-color 0.18s ease;
}

.cosmetic-card:hover {
	box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--color-text-primary) 20%, var(--surface-5));
}

.cosmetic-card.selected {
	box-shadow: inset 0 0 0 1px var(--color-brand);
}

/* VIP-only items: clickable so they can be previewed, dimmed until VIP is active. */
.cosmetic-card--locked .cosmetic-card__thumb {
	opacity: 0.82;
}

.cosmetic-card--locked .cosmetic-card__name,
.cosmetic-card--locked .cosmetic-card__rarity {
	opacity: 0.78;
}

/* The VIP item currently only being previewed (not worn). */
.cosmetic-card--preview {
	box-shadow: inset 0 0 0 2px #f5b301;
}

.cosmetic-card--preview .cosmetic-card__thumb {
	opacity: 1;
}

.cosmetic-card__vip {
	position: absolute;
	top: 0.3rem;
	left: 0.3rem;
	padding: 0.08rem 0.26rem;
	border-radius: 0.25rem;
	background: linear-gradient(180deg, #ffe066 0%, #f5b301 100%);
	color: #2a1d00;
	font-size: 0.56rem;
	font-weight: 800;
	line-height: 1.3;
	letter-spacing: 0.04em;
	pointer-events: none;
}

.cosmetic-card__lock {
	position: absolute;
	top: 0.3rem;
	right: 0.3rem;
	display: flex;
	align-items: center;
	justify-content: center;
	width: 1.15rem;
	height: 1.15rem;
	border-radius: 0.3rem;
	background: rgba(12, 14, 22, 0.85);
	color: #ffd24a;
	box-shadow: 0 1px 4px rgba(0, 0, 0, 0.4);
	pointer-events: none;
}

.cosmetic-card__lock svg {
	width: 0.7rem;
	height: 0.7rem;
}

.cosmetic-card__thumb {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 100%;
	aspect-ratio: 3 / 2;
	overflow: hidden;
	border-radius: 0.4rem;
	background: var(--surface-2);
}

.cosmetic-card__thumb img {
	width: 100%;
	height: 100%;
	object-fit: contain;
	image-rendering: auto;
}

/*
 * Cape cards show the 10x16 front panel of the 64x32 cape sheet, not the whole
 * atlas: the artwork only paints that panel, so fitting the sheet leaves the cape
 * as a small stamp in one corner. Cropping to the panel is what Blockium's card
 * does. The wrapper takes the panel's aspect ratio so the art is never distorted.
 */
.cosmetic-card__cape {
	position: relative;
	display: block;
	height: 86%;
	aspect-ratio: 10 / 16;
	overflow: hidden;
	border-radius: 0.2rem;
	box-shadow: 0 2px 6px rgba(0, 0, 0, 0.28);
}

/*
 * The front panel of a Minecraft cape sheet starts one pixel in from the top
 * left and is 10x16 px of a 64x32 sheet. The wrapper takes the panel's aspect
 * ratio, so scaling the sheet by `100 / 10` on x and `100 / 16` on y fills it
 * exactly; both factors differ but the resulting box still matches 64x32.
 */
.cosmetic-card__cape img {
	position: absolute;
	left: -10%;
	top: -6.25%;
	width: 640%;
	height: 200%;
	object-fit: fill;
	image-rendering: auto;
}

.cosmetic-card__thumb--empty {
	border: 1px dashed var(--surface-5);
	background: transparent;
}

.cosmetic-card__thumb--wing {
	background: transparent;
}

.cosmetic-card__thumb--wing img {
	width: 100%;
	height: 100%;
	object-fit: contain;
	image-rendering: auto;
}

.cosmetic-card__dash {
	width: 1rem;
	height: 2px;
	border-radius: 1px;
	background: var(--color-text-tertiary);
	opacity: 0.5;
}

.cosmetic-card__name {
	min-width: 0;
	max-width: 100%;
	overflow: hidden;
	font-size: 0.75rem;
	font-weight: 500;
	line-height: 1.3;
	text-overflow: ellipsis;
	white-space: nowrap;
	color: var(--color-text-primary);
}

.cosmetic-card__rarity {
	font-size: 0.6875rem;
	font-weight: 400;
	color: var(--color-text-tertiary);
}

.cosmetic-card__check {
	position: absolute;
	top: 0.375rem;
	right: 0.375rem;
	display: none;
	align-items: center;
	justify-content: center;
	width: 0.9rem;
	height: 0.9rem;
	border-radius: 0.2rem;
	background: var(--color-brand);
	color: var(--color-accent-contrast);
}

.cosmetic-card__check svg {
	width: 0.6rem;
	height: 0.6rem;
}

.cosmetic-card.selected .cosmetic-card__check {
	display: flex;
}

.cosmetics-empty {
	display: flex;
	align-items: center;
	justify-content: center;
	gap: 0.5rem;
	padding: 1.75rem 0.75rem;
	font-size: 0.8125rem;
	line-height: 1.4;
	text-align: center;
	color: var(--color-text-tertiary);
}

@media (max-width: 1080px) {
	.cosmetics-body {
		grid-template-columns: minmax(0, 1fr);
		overflow-y: auto;
	}

	.cosmetics-stage__viewer {
		min-height: 15rem;
	}

	.cosmetics-side {
		overflow-y: visible;
	}
}
</style>
