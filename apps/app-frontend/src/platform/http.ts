import { arrayBufferToBase64 } from '@modrinth/utils'
import { fetch as tauriFetch } from '@tauri-apps/plugin-http'

/**
 * Downloads an image through the app's own HTTP stack and returns it as a
 * `data:` URL. Some remote images are served without CORS headers, which keeps
 * the webview from reading their bytes into a canvas or a WebGL texture.
 */
export async function fetchImageAsDataUrl(url: string): Promise<string | null> {
	try {
		const response = await tauriFetch(url)
		if (!response.ok) return null

		const contentType = response.headers.get('content-type') ?? 'image/png'
		const bytes = new Uint8Array(await response.arrayBuffer())

		return `data:${contentType};base64,${arrayBufferToBase64(bytes)}`
	} catch {
		return null
	}
}
