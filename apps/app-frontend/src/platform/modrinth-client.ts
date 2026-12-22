import {
	AuthFeature,
	NodeAuthFeature,
	nodeAuthState,
	PanelVersionFeature,
	TauriModrinthClient,
	VerboseLoggingFeature,
} from '@modrinth/api-client'
import { getVersion } from '@tauri-apps/api/app'

import { config } from '@/config'
import { get as getCreds } from '@/helpers/mr_auth'
import { createLocalFileUploader } from '@/platform/adapters/local-file-upload'

export function createAppClient(): TauriModrinthClient {
	const appVersion = getVersion()

	return new TauriModrinthClient({
		userAgent: async () => `blockium/theseus/${await appVersion} (support@blockium.app)`,
		labrinthBaseUrl: config.labrinthBaseUrl,
		archonBaseUrl: config.archonBaseUrl,
		sharedInstancesBaseUrl: config.sharedInstancesBaseUrl,
		localFileUploader: createLocalFileUploader(),
		features: [
			new NodeAuthFeature({
				getAuth: () => nodeAuthState.getAuth?.() ?? null,
				refreshAuth: async () => {
					if (nodeAuthState.refreshAuth) {
						await nodeAuthState.refreshAuth()
					}
				},
			}),
			new AuthFeature({
				token: async () => {
					const creds = await getCreds()
					// Blockium website sessions belong to the Blockium API only,
					// never to the Modrinth API.
					if (!creds?.session || creds.user_id?.startsWith('blockium:')) return null
					return creds.session
				},
			}),
			new PanelVersionFeature(),
			new VerboseLoggingFeature(),
		],
	})
}
