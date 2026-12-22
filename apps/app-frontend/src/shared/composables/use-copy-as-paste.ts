/**
 * Copies support details to the clipboard.
 *
 * It intentionally does not upload anything to a third-party service: the
 * returned URL is only produced when a paste host is configured, and Blockium
 * has none, so callers fall back to the raw text that is already on the
 * clipboard.
 */
export function useCopyAsPaste() {
	return async function copyAsPaste(content: string): Promise<string | null> {
		await navigator.clipboard.writeText(content)
		return null
	}
}
