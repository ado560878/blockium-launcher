<script setup lang="ts">
import { openUrl } from '@tauri-apps/plugin-opener'
import { ref } from 'vue'

import blockiumLogo from '@/assets/branding/blockium-logo.png'
import { config } from '@/config'
import { signInWithBlockium, signInWithBlockiumPassword } from '@/helpers/mr_auth'

/**
 * Account screen shown while the launcher has no signed-in account. Accounts
 * are created on the Blockium website; here the player only signs in with a
 * username + password or with Discord. Both paths end in the same launcher
 * account that VIP status and capes are read from.
 */
const emit = defineEmits<{
	authenticated: []
}>()

const username = ref('')
const password = ref('')
const showPassword = ref(false)
/** İşaretliyken hesap launcher kapatılıp açıldığında korunur. */
const beniHatirla = ref(true)
const busy = ref(false)
const error = ref('')
const notice = ref('')

function errorText(value: unknown): string {
	let raw = ''
	if (typeof value === 'string') raw = value
	else if (value && typeof value === 'object' && 'message' in value) {
		raw = String((value as { message?: unknown }).message ?? '')
	} else if (value instanceof Error) raw = value.message
	if (!raw) raw = 'İşlem tamamlanamadı. Lütfen tekrar dene.'
	// Tauri komut hataları "Blockium ..." zinciri olarak gelebilir; en okunur son parçayı göster.
	const parts = raw.split(': ').map((part) => part.trim()).filter(Boolean)
	const turkish = parts.find((part) => /[çğıöşüÇĞİÖŞÜ]/.test(part) || /hatalı|alınmış|gerekli|ulaşılamadı/.test(part))
	return turkish ?? parts[parts.length - 1] ?? raw
}

async function submit() {
	if (busy.value) return
	error.value = ''
	notice.value = ''
	const name = username.value.trim()
	if (!/^[A-Za-z0-9_]{3,20}$/.test(name)) {
		error.value = 'Kullanıcı adı 3–20 karakter olmalı; yalnızca İngilizce harf, rakam ve alt çizgi kullanabilirsin.'
		return
	}
	if (!password.value) {
		error.value = 'Parolanı gir.'
		return
	}
	busy.value = true
	try {
		const creds = await signInWithBlockiumPassword(name, password.value, beniHatirla.value)
		if (!creds) {
			error.value = 'Giriş tamamlanamadı. Lütfen tekrar dene.'
			return
		}
		password.value = ''
		emit('authenticated')
	} catch (e) {
		error.value = errorText(e)
	} finally {
		busy.value = false
	}
}

async function discord() {
	if (busy.value) return
	error.value = ''
	notice.value = ''
	busy.value = true
	try {
		const creds = await signInWithBlockium(beniHatirla.value)
		if (creds) emit('authenticated')
		else notice.value = 'Discord penceresi kapatıldı. Tekrar denemek istersen Discord ile Giriş Yap’a basabilirsin.'
	} catch (e) {
		error.value = errorText(e)
	} finally {
		busy.value = false
	}
}

function openSite() {
	void openUrl(`${config.siteUrl}/#/hesabim`)
}
</script>

<template>
	<div class="account-gate" data-tauri-drag-region>
		<div class="account-gate-card">
			<div class="account-gate-head">
				<img :src="blockiumLogo" alt="Blockium" class="account-gate-logo" draggable="false" />
				<div>
					<p class="account-gate-kicker">BLOCKIUM’A HOŞ GELDİN</p>
					<h1 class="account-gate-title">Blockium hesabına giriş yap</h1>
				</div>
			</div>
			<p class="account-gate-lead">
				Oyuna ve VIP ayrıcalıklarına erişmek için Blockium hesabınla giriş yap. Kullanıcı adın ve
				parolanla giriş yapabilir ya da Discord hesabınla devam edebilirsin.
			</p>

			<form class="account-gate-form" novalidate @submit.prevent="submit">
				<label class="account-gate-field">
					<span>Kullanıcı adı</span>
					<input
						v-model="username"
						type="text"
						name="username"
						autocomplete="username"
						spellcheck="false"
						maxlength="20"
						placeholder="kullanıcı_adı"
						:disabled="busy"
					/>
				</label>
				<label class="account-gate-field">
					<span>Parola</span>
					<span class="account-gate-pw">
						<input
							v-model="password"
							:type="showPassword ? 'text' : 'password'"
							name="password"
							autocomplete="current-password"
							maxlength="128"
							placeholder="Parolan"
							:disabled="busy"
						/>
						<button
							type="button"
							class="account-gate-eye"
							:class="{ acik: showPassword }"
							:aria-label="showPassword ? 'Parolayı gizle' : 'Parolayı göster'"
							:aria-pressed="showPassword"
							:disabled="busy"
							@click="showPassword = !showPassword"
						>
							<svg v-if="showPassword" viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
								<path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19M14.12 14.12a3 3 0 1 1-4.24-4.24" />
								<path d="M1 1l22 22" />
							</svg>
							<svg v-else viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
								<path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z" />
								<circle cx="12" cy="12" r="3" />
							</svg>
						</button>
					</span>
				</label>

				<label class="account-gate-remember" :class="{ acik: beniHatirla }">
					<input
						v-model="beniHatirla"
						type="checkbox"
						name="remember"
						:disabled="busy"
					/>
					<span class="account-gate-remember-box" aria-hidden="true">
						<svg viewBox="0 0 24 24" width="13" height="13" fill="none" stroke="currentColor" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round">
							<path d="M5 12.5l4.2 4.2L19 7" />
						</svg>
					</span>
					<span class="account-gate-remember-text">
						<strong>Beni hatırla</strong>
						<small>{{ beniHatirla ? 'Launcher’ı kapatıp açtığında oturumun açık kalır.' : 'Launcher kapanınca hesabından çıkılır.' }}</small>
					</span>
				</label>

				<p v-if="error" class="account-gate-error" role="alert">{{ error }}</p>
				<p v-if="notice" class="account-gate-notice">{{ notice }}</p>

				<button type="submit" class="account-gate-submit" :disabled="busy">
					{{ busy ? 'Lütfen bekle…' : 'Giriş Yap' }}
				</button>
			</form>

			<div class="account-gate-sep"><span>veya</span></div>

			<button type="button" class="account-gate-discord" :disabled="busy" @click="discord">
				<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
					<path
						fill="currentColor"
						d="M20.32 4.37a19.8 19.8 0 0 0-4.89-1.52.07.07 0 0 0-.08.04c-.21.38-.44.87-.6 1.25a18.3 18.3 0 0 0-5.5 0 12.6 12.6 0 0 0-.61-1.25.08.08 0 0 0-.08-.04 19.74 19.74 0 0 0-4.88 1.52.07.07 0 0 0-.04.03C.53 9.05-.32 13.58.1 18.06a.08.08 0 0 0 .03.06 19.9 19.9 0 0 0 6 3.03.08.08 0 0 0 .08-.03c.46-.63.87-1.3 1.22-2a.08.08 0 0 0-.04-.11 13.1 13.1 0 0 1-1.87-.9.08.08 0 0 1 0-.13l.37-.29a.07.07 0 0 1 .08-.01 14.2 14.2 0 0 0 12.06 0 .07.07 0 0 1 .08 0l.37.3a.08.08 0 0 1 0 .13c-.6.35-1.22.64-1.87.89a.08.08 0 0 0-.04.11c.36.7.77 1.37 1.22 2a.08.08 0 0 0 .08.03 19.84 19.84 0 0 0 6.02-3.03.08.08 0 0 0 .03-.06c.5-5.18-.84-9.67-3.55-13.66a.06.06 0 0 0-.03-.03ZM8.02 15.33c-1.18 0-2.16-1.08-2.16-2.42 0-1.33.96-2.42 2.16-2.42 1.21 0 2.18 1.1 2.16 2.42 0 1.34-.96 2.42-2.16 2.42Zm7.97 0c-1.18 0-2.15-1.08-2.15-2.42 0-1.33.95-2.42 2.15-2.42 1.21 0 2.18 1.1 2.16 2.42 0 1.34-.95 2.42-2.16 2.42Z"
					/>
				</svg>
				Discord ile Giriş Yap
			</button>

			<p class="account-gate-site">
				Hesabın yok mu?
				<button type="button" class="account-gate-site-link" :disabled="busy" @click="openSite">
					Siteye git ve kayıt ol
				</button>
			</p>
		</div>
	</div>
</template>

<style scoped>
.account-gate {
	position: fixed;
	inset: 0;
	z-index: 190;
	display: flex;
	align-items: center;
	justify-content: center;
	padding: 1.5rem;
	padding-top: 3.25rem;
	overflow-y: auto;
	background:
		radial-gradient(900px 520px at 50% -10%, color-mix(in srgb, var(--color-brand, #2563eb) 34%, transparent), transparent 70%),
		color-mix(in srgb, var(--color-bg, #0a1326) 88%, #020814);
	backdrop-filter: blur(10px);
}

.account-gate-card {
	width: min(29rem, 100%);
	padding: 1.75rem 1.6rem 1.4rem;
	border-radius: 1.4rem;
	border: 1px solid color-mix(in srgb, var(--color-contrast, #fff) 12%, transparent);
	background: color-mix(in srgb, var(--color-raised-bg, #0f1c36) 94%, var(--color-brand, #2563eb));
	box-shadow:
		0 34px 70px -34px rgb(0 0 0 / 0.75),
		inset 0 1px 0 color-mix(in srgb, var(--color-contrast, #fff) 8%, transparent);
	color: var(--color-contrast, #f2f6ff);
}

.account-gate-head {
	display: flex;
	align-items: center;
	gap: 0.85rem;
}

.account-gate-logo {
	width: 4.2rem;
	height: 4.2rem;
	flex: 0 0 auto;
	object-fit: contain;
	filter: drop-shadow(0 8px 20px rgb(37 99 235 / 0.45));
}

.account-gate-kicker {
	margin: 0 0 0.2rem;
	font-size: 0.7rem;
	font-weight: 800;
	letter-spacing: 0.1em;
	color: var(--color-brand, #4c8dff);
}

.account-gate-title {
	margin: 0;
	font-size: 1.4rem;
	font-weight: 800;
	line-height: 1.2;
	letter-spacing: -0.02em;
	text-wrap: balance;
}

.account-gate-lead {
	margin: 0.85rem 0 1.1rem;
	font-size: 0.86rem;
	line-height: 1.55;
	color: var(--color-secondary, #93a9cd);
}

.account-gate-form {
	display: flex;
	flex-direction: column;
	gap: 0.7rem;
}

.account-gate-field {
	display: flex;
	flex-direction: column;
	gap: 0.3rem;
	font-size: 0.78rem;
	font-weight: 650;
	color: var(--color-secondary, #93a9cd);
}

.account-gate-field input {
	height: 2.8rem;
	padding: 0 0.85rem;
	border-radius: 0.72rem;
	border: 1px solid color-mix(in srgb, var(--color-contrast, #fff) 11%, transparent);
	background: color-mix(in srgb, var(--color-bg, #081226) 72%, transparent);
	color: var(--color-contrast, #f2f6ff);
	font: inherit;
	font-size: 0.92rem;
	font-weight: 500;
	transition:
		border-color 0.16s ease,
		box-shadow 0.16s ease;
}

.account-gate-pw {
	position: relative;
	display: block;
}

.account-gate-pw input {
	width: 100%;
	padding-right: 2.7rem;
}

.account-gate-remember {
	display: flex;
	align-items: flex-start;
	gap: 0.55rem;
	margin-top: 0.1rem;
	cursor: pointer;
	user-select: none;
	text-align: left;
}

.account-gate-remember input {
	position: absolute;
	width: 1px;
	height: 1px;
	margin: 0;
	opacity: 0;
	pointer-events: none;
}

.account-gate-remember-box {
	display: inline-flex;
	align-items: center;
	justify-content: center;
	flex: 0 0 auto;
	width: 1.15rem;
	height: 1.15rem;
	margin-top: 0.1rem;
	border: 1.5px solid color-mix(in srgb, var(--color-contrast, #fff) 26%, transparent);
	border-radius: 0.36rem;
	background: color-mix(in srgb, var(--color-bg, #081226) 72%, transparent);
	color: #fff;
	transition:
		background 0.16s ease,
		border-color 0.16s ease;
}

.account-gate-remember-box svg {
	opacity: 0;
	transform: scale(0.7);
	transition:
		opacity 0.14s ease,
		transform 0.14s ease;
}

.account-gate-remember.acik .account-gate-remember-box {
	border-color: var(--color-brand, #4c8dff);
	background: var(--color-brand, #4c8dff);
}

.account-gate-remember.acik .account-gate-remember-box svg {
	opacity: 1;
	transform: scale(1);
}

.account-gate-remember input:focus-visible + .account-gate-remember-box {
	outline: 2px solid color-mix(in srgb, var(--color-brand, #6ea2ff) 75%, transparent);
	outline-offset: 2px;
}

.account-gate-remember-text {
	display: flex;
	flex-direction: column;
	gap: 0.1rem;
	line-height: 1.35;
}

.account-gate-remember-text strong {
	font-size: 0.82rem;
	font-weight: 700;
	color: var(--color-contrast, #f2f6ff);
}

.account-gate-remember-text small {
	font-size: 0.72rem;
	font-weight: 500;
	color: var(--color-secondary, #93a9cd);
}

.account-gate-remember:has(input:disabled) {
	opacity: 0.6;
	cursor: default;
}

.account-gate-eye {
	position: absolute;
	top: 50%;
	right: 0.35rem;
	transform: translateY(-50%);
	display: inline-flex;
	align-items: center;
	justify-content: center;
	width: 2.1rem;
	height: 2.1rem;
	padding: 0;
	border: 0;
	border-radius: 0.5rem;
	background: transparent;
	color: var(--color-secondary, #93a9cd);
	cursor: pointer;
	transition:
		color 0.16s ease,
		background 0.16s ease;
}

.account-gate-eye:hover,
.account-gate-eye.acik {
	color: var(--color-contrast, #f2f6ff);
	background: color-mix(in srgb, var(--color-contrast, #fff) 8%, transparent);
}

.account-gate-eye:focus-visible {
	outline: 2px solid var(--color-brand, #4c8dff);
	outline-offset: 1px;
}

.account-gate-eye:disabled {
	opacity: 0.5;
	cursor: default;
}

.account-gate-field input::placeholder {
	color: color-mix(in srgb, var(--color-secondary, #93a9cd) 72%, transparent);
}

.account-gate-field input:focus {
	outline: none;
	border-color: var(--color-brand, #4c8dff);
	box-shadow: 0 0 0 3px color-mix(in srgb, var(--color-brand, #4c8dff) 30%, transparent);
}

.account-gate-field input:disabled {
	opacity: 0.6;
}

.account-gate-error,
.account-gate-notice {
	margin: 0.1rem 0 0;
	padding: 0.6rem 0.75rem;
	border-radius: 0.65rem;
	font-size: 0.8rem;
	line-height: 1.45;
	text-align: left;
}

.account-gate-error {
	background: color-mix(in srgb, var(--color-red, #ed4661) 16%, transparent);
	color: var(--color-red, #ff8a9a);
}

.account-gate-notice {
	background: color-mix(in srgb, var(--color-contrast, #fff) 7%, transparent);
	color: var(--color-secondary, #93a9cd);
}

.account-gate-submit {
	display: flex;
	align-items: center;
	justify-content: center;
	width: 100%;
	height: 2.85rem;
	margin-top: 0.15rem;
	padding: 0 1rem;
	border: 0;
	border-radius: 0.8rem;
	background: linear-gradient(135deg, #2563eb, #3b82f6);
	color: #fff;
	font: inherit;
	font-size: 0.95rem;
	font-weight: 800;
	line-height: 1;
	cursor: pointer;
	box-shadow: 0 12px 26px -14px rgb(37 99 235 / 0.9);
	transition:
		filter 0.16s ease,
		transform 0.16s ease;
}

.account-gate-submit:hover:not(:disabled) {
	filter: brightness(1.08);
	transform: translateY(-1px);
}

.account-gate-submit:disabled,
.account-gate-discord:disabled {
	opacity: 0.6;
	cursor: default;
}

.account-gate-sep {
	display: flex;
	align-items: center;
	gap: 0.7rem;
	margin: 0.95rem 0 0.75rem;
	font-size: 0.7rem;
	font-weight: 700;
	letter-spacing: 0.09em;
	text-transform: uppercase;
	color: color-mix(in srgb, var(--color-secondary, #93a9cd) 85%, transparent);
}

.account-gate-sep::before,
.account-gate-sep::after {
	content: '';
	flex: 1;
	height: 1px;
	background: color-mix(in srgb, var(--color-contrast, #fff) 9%, transparent);
}

.account-gate-discord {
	display: flex;
	align-items: center;
	justify-content: center;
	gap: 0.6rem;
	width: 100%;
	height: 2.8rem;
	padding: 0 1rem;
	border: 0;
	border-radius: 0.8rem;
	background: #5865f2;
	color: #fff;
	font: inherit;
	font-size: 0.92rem;
	font-weight: 800;
	line-height: 1;
	cursor: pointer;
	transition:
		background 0.16s ease,
		transform 0.16s ease;
}

.account-gate-discord:hover:not(:disabled) {
	background: #6b76f5;
	transform: translateY(-1px);
}

.account-gate-site {
	margin: 0.9rem 0 0;
	text-align: center;
	font-size: 0.8rem;
	font-weight: 500;
	color: var(--color-secondary, #93a9cd);
}

.account-gate-site-link {
	padding: 0;
	border: 0;
	background: transparent;
	color: var(--color-brand, #6ea2ff);
	font: inherit;
	font-weight: 700;
	text-decoration: underline;
	text-underline-offset: 3px;
	cursor: pointer;
	transition: color 0.16s ease;
}

.account-gate-site-link:hover:not(:disabled) {
	color: var(--color-contrast, #fff);
}

@media (max-height: 680px) {
	.account-gate {
		align-items: flex-start;
	}
}

@media (max-height: 560px) {
	.account-gate-logo {
		width: 3.2rem;
		height: 3.2rem;
	}
	.account-gate-card {
		padding: 1.2rem 1.15rem 1rem;
	}
	.account-gate-lead {
		margin: 0.55rem 0 0.75rem;
	}
}
</style>
