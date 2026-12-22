package com.blockium.agent;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads the look file the launcher writes.
 *
 * The file is small and machine written, so it is parsed with a scanner instead
 * of a JSON library: the agent loads before the game and cannot rely on anything
 * the game or a mod brings. The scanner only understands the top-level object and
 * the value types the launcher actually emits, which is enough to read a skin, a
 * cape, the arm model and the wing settings.
 */
final class Look {
	private final String player;
	private final byte[] skin;
	private final byte[] cape;
	private final byte[] wings;
	private final boolean slim;
	private final boolean wingsOpen;
	private final float wingSpeed;

	private Look(
		String player,
		byte[] skin,
		byte[] cape,
		byte[] wings,
		boolean slim,
		boolean wingsOpen,
		float wingSpeed
	) {
		this.player = player;
		this.skin = skin;
		this.cape = cape;
		this.wings = wings;
		this.slim = slim;
		this.wingsOpen = wingsOpen;
		this.wingSpeed = wingSpeed;
	}

	static Look empty() {
		return new Look("", null, null, null, false, true, 1.0F);
	}

	/**
	 * A look assembled from textures fetched for another player.
	 *
	 * The remote list carries the same fields the launcher writes locally, so a
	 * remote look is the same value as the local one once it is decoded.
	 */
	static Look of(
		String player,
		byte[] skin,
		byte[] cape,
		byte[] wings,
		boolean slim,
		boolean wingsOpen,
		float wingSpeed
	) {
		float speed = wingSpeed;
		if (Float.isNaN(speed) || Float.isInfinite(speed) || speed <= 0.0F) {
			speed = 1.0F;
		} else if (speed < 0.1F) {
			speed = 0.1F;
		} else if (speed > 4.0F) {
			speed = 4.0F;
		}

		return new Look(
			player == null ? "" : player,
			nonEmpty(skin),
			nonEmpty(cape),
			nonEmpty(wings),
			slim,
			wingsOpen,
			speed
		);
	}

	private static byte[] nonEmpty(byte[] bytes) {
		return bytes == null || bytes.length == 0 ? null : bytes;
	}

	/**
	 * Whether this look belongs to the named player, ignoring case the way the
	 * game treats account names.
	 */
	boolean matches(String name) {
		return name != null && !player.isEmpty() && player.equalsIgnoreCase(name);
	}

	String player() {
		return player;
	}

	byte[] skin() {
		return skin;
	}

	byte[] cape() {
		return cape;
	}

	byte[] wings() {
		return wings;
	}

	boolean slim() {
		return slim;
	}

	boolean wingsOpen() {
		return wingsOpen;
	}

	float wingSpeed() {
		return wingSpeed;
	}

	boolean hasSkin() {
		return skin != null;
	}

	boolean hasCape() {
		return cape != null;
	}

	boolean hasWings() {
		return wings != null;
	}

	static Look parse(String text) {
		String player = stringValue(text, "player");
		byte[] skin = textureValue(text, "skin");
		byte[] cape = textureValue(text, "cape");
		byte[] wings = textureValue(text, "wings");
		boolean slim = booleanValue(text, "slim");
		boolean wingsOpen = booleanValueOr(text, "wingsOpen", true);
		float wingSpeed = (float) numberValue(text, "wingSpeed", 1.0);

		return new Look(player, skin, cape, wings, slim, wingsOpen, wingSpeed);
	}

	/**
	 * Reads a top-level string, or null.
	 *
	 * The scanner walks key by key instead of searching for a substring, so a
	 * player named `cape` cannot be mistaken for the cape texture.
	 */
	private static String stringValue(String text, String key) {
		int index = valueStart(text, key);
		if (index < 0) {
			return null;
		}
		return readString(text, index);
	}

	/**
	 * Reads a base64 payload, or null when it is missing or not valid base64.
	 *
	 * Decoding here means a corrupted file produces no texture instead of a
	 * half-drawn one, which is the useful behaviour for a cosmetic.
	 */
	private static byte[] textureValue(String text, String key) {
		String encoded = stringValue(text, key);
		if (encoded == null || encoded.isEmpty()) {
			return null;
		}

		try {
			byte[] bytes = Base64.getDecoder().decode(encoded);
			return bytes.length == 0 ? null : bytes;
		} catch (IllegalArgumentException error) {
			Log.warn("ignoring a " + key + " that is not valid base64");
			return null;
		}
	}

	private static boolean booleanValue(String text, String key) {
		return booleanValueOr(text, key, false);
	}

	private static boolean booleanValueOr(String text, String key, boolean fallback) {
		int index = valueStart(text, key);
		if (index < 0) {
			return fallback;
		}

		if (text.startsWith("true", index)) {
			return true;
		}
		if (text.startsWith("false", index)) {
			return false;
		}
		return fallback;
	}

	private static double numberValue(String text, String key, double fallback) {
		int index = valueStart(text, key);
		if (index < 0) {
			return fallback;
		}

		int end = index;
		while (end < text.length()) {
			char current = text.charAt(end);
			if ((current >= '0' && current <= '9') || current == '-' || current == '.'
				|| current == 'e' || current == 'E' || current == '+') {
				end++;
			} else {
				break;
			}
		}

		try {
			return Double.parseDouble(text.substring(index, end));
		} catch (NumberFormatException error) {
			return fallback;
		}
	}

	/**
	 * The first character after the colon of a top-level key.
	 *
	 * Only depth-one keys are considered. A nested object is skipped wholesale, so
	 * a future field group inside the look cannot shadow a real top-level key.
	 */
	private static int valueStart(String text, String key) {
		int depth = 0;
		int index = 0;

		while (index < text.length()) {
			char current = text.charAt(index);

			if (current == '{' || current == '[') {
				depth++;
				index++;
				continue;
			}

			if (current == '}' || current == ']') {
				depth--;
				index++;
				continue;
			}

			if (current == '"') {
				int end = skipString(text, index);
				String found = unescape(text.substring(index + 1, end - 1));

				int colon = end;
				while (colon < text.length() && Character.isWhitespace(text.charAt(colon))) {
					colon++;
				}

				if (depth == 1 && key.equals(found) && colon < text.length()
					&& text.charAt(colon) == ':') {
					int value = colon + 1;
					while (value < text.length()
						&& Character.isWhitespace(text.charAt(value))) {
						value++;
					}
					return value;
				}

				index = end;
				continue;
			}

			index++;
		}

		return -1;
	}

	private static int skipString(String text, int quote) {
		int index = quote + 1;
		while (index < text.length()) {
			char current = text.charAt(index);
			if (current == '\\') {
				index += 2;
				continue;
			}
			if (current == '"') {
				return index + 1;
			}
			index++;
		}
		return text.length();
	}

	private static String readString(String text, int start) {
		if (start >= text.length() || text.charAt(start) != '"') {
			return null;
		}

		int end = skipString(text, start);
		if (end <= start + 1) {
			return "";
		}

		return unescape(text.substring(start + 1, end - 1));
	}

	/**
	 * Turns JSON escapes back into characters.
	 *
	 * The launcher writes a base64 payload, so only `\/` and the escapes a JSON
	 * writer may emit for it can appear in practice; unicode escapes are decoded
	 * anyway so a player name with an accent survives.
	 */
	private static String unescape(String value) {
		if (value.indexOf('\\') < 0) {
			return value;
		}

		StringBuilder result = new StringBuilder(value.length());
		int index = 0;

		while (index < value.length()) {
			char current = value.charAt(index);

			if (current != '\\' || index + 1 >= value.length()) {
				result.append(current);
				index++;
				continue;
			}

			char escape = value.charAt(index + 1);
			index += 2;

			switch (escape) {
				case 'n':
					result.append('\n');
					break;
				case 't':
					result.append('\t');
					break;
				case 'r':
					result.append('\r');
					break;
				case 'b':
					result.append('\b');
					break;
				case 'f':
					result.append('\f');
					break;
				case 'u':
					if (index + 4 <= value.length()) {
						try {
							result.append((char) Integer.parseInt(value.substring(index, index + 4), 16));
						} catch (NumberFormatException ignored) {
							result.append('?');
						}
						index += 4;
					}
					break;
				default:
					result.append(escape);
			}
		}

		return result.toString();
	}

	/**
	 * Reads the look from disk, at most once per file change.
	 *
	 * The wardrobe can change while the game is running, and the game calls the
	 * skin accessor extremely often. Comparing the modification time and size is
	 * enough to notice a rewrite without touching the file on every call.
	 */
	static final class Source {
		private final Path path;
		private long checkedAt;
		private long lastModified = -1;
		private long lastSize = -1;
		private Look look = Look.empty();

		Source(String path) {
			this.path = Paths.get(path);
		}

		Look current() {
			long now = System.currentTimeMillis();
			if (now - checkedAt < 500L) {
				return look;
			}
			checkedAt = now;

			try {
				long modified = Files.getLastModifiedTime(path).toMillis();
				long size = Files.size(path);
				if (modified == lastModified && size == lastSize) {
					return look;
				}

				lastModified = modified;
				lastSize = size;

				byte[] bytes = Files.readAllBytes(path);
				look = Look.parse(new String(bytes, StandardCharsets.UTF_8));
				return look;
			} catch (Exception error) {
				if (lastModified == -1) {
					Log.warn("could not read the look file: " + error);
					lastModified = -2;
				}
				return look;
			}
		}
	}

	static InputStream stream(byte[] bytes) {
		return new ByteArrayInputStream(bytes);
	}

	static Map<String, String> emptyMap() {
		return new HashMap<String, String>();
	}

	static boolean isStatic(Method method) {
		return Modifier.isStatic(method.getModifiers());
	}

	static Constructor<?> onlyConstructor(Class<?> type) {
		Constructor<?>[] constructors = type.getDeclaredConstructors();
		return constructors.length == 1 ? constructors[0] : null;
	}
}
