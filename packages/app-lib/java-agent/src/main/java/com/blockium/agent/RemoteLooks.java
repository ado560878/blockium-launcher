package com.blockium.agent;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Keeps the looks other Blockium launcher users published, so the client can
 * draw their skins, capes and wings in multiplayer.
 *
 * The launcher publishes the local player's look to the Blockium website; every
 * client running the agent reads that list back and fetches the published PNGs
 * in the background. The render hooks then ask for a look by player name, and a
 * remote player is drawn exactly like the local one: same textures, same arm
 * model, same wings.
 *
 * The network never runs on the render thread: a single daemon thread refreshes
 * the list periodically and swaps an immutable map in place. A failed refresh
 * keeps the previous map, so a brief outage does not make the cosmetics vanish
 * mid-session. Everything here sticks to Java 8 APIs because the agent loads on
 * every client from 1.8 onwards.
 */
final class RemoteLooks {
	private static final long REFRESH_MS = 8000L;
	private static final int TIMEOUT_MS = 5000;
	private static final int MAX_INDEX_BYTES = 2 * 1024 * 1024;
	private static final int MAX_SKIN_BYTES = 256 * 1024;
	private static final int MAX_CAPE_BYTES = 256 * 1024;
	private static final int MAX_WINGS_BYTES = 64 * 1024;
	private static final byte[] PNG_SIGNATURE = new byte[] {
		(byte) 0x89, (byte) 0x50, (byte) 0x4E, (byte) 0x47
	};

	private static volatile Map<String, Look> looks = Collections.emptyMap();
	private static boolean started;
	private static String lastError;
	private static long lastErrorAt;

	private RemoteLooks() {
	}

	/**
	 * Starts the background refresh once for this class loader.
	 *
	 * Called both from the agent's own copy of the hooks and from the copy the
	 * game's loader prepares on Fabric; each copy has its own map, and both read
	 * the same public list.
	 */
	static void start(String site) {
		final String origin = normalize(site);
		if (origin.isEmpty()) {
			return;
		}

		synchronized (RemoteLooks.class) {
			if (started) {
				return;
			}
			started = true;
		}

		Thread thread = new Thread(new Runnable() {
			@Override
			public void run() {
				loop(origin);
			}
		}, "blockium-remote-looks");
		thread.setDaemon(true);
		thread.start();
		Log.info("Remote look sync started (" + origin + ")");
	}

	/**
	 * The published look of one player, or null when none is known.
	 */
	static Look look(String name) {
		if (name == null || name.isEmpty()) {
			return null;
		}

		Map<String, Look> current = looks;
		if (current.isEmpty()) {
			return null;
		}

		return current.get(name.toLowerCase(Locale.ROOT));
	}

	private static String normalize(String site) {
		if (site == null) {
			return "";
		}

		String origin = site.trim();
		while (origin.endsWith("/")) {
			origin = origin.substring(0, origin.length() - 1);
		}
		return origin;
	}

	private static void loop(String origin) {
		Map<String, byte[]> cache = new HashMap<String, byte[]>();

		while (true) {
			try {
				Map<String, Look> next = refresh(origin, cache);
				if (next != null) {
					looks = next;
				}
				lastError = null;
			} catch (Throwable error) {
				logFailure(error);
			}

			try {
				Thread.sleep(REFRESH_MS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			}
		}
	}

	private static void logFailure(Throwable error) {
		String message = String.valueOf(error);
		long now = System.currentTimeMillis();

		if (message.equals(lastError) && now - lastErrorAt < 60000L) {
			return;
		}

		lastError = message;
		lastErrorAt = now;
		Log.warn("could not refresh the remote looks: " + message);
	}

	private static Map<String, Look> refresh(String origin, Map<String, byte[]> cache)
		throws IOException {
		byte[] body = get(origin + "/api/cosmetics", MAX_INDEX_BYTES, TIMEOUT_MS);
		Object root = new Json(new String(body, StandardCharsets.UTF_8)).parse();

		Map<String, Object> index = asObject(root);
		if (index == null) {
			throw new IOException("the cosmetics answer is not an object");
		}

		Object rawPlayers = index.get("players");
		if (!(rawPlayers instanceof List)) {
			return Collections.emptyMap();
		}

		Map<String, Look> previous = looks;
		Map<String, Look> next = new HashMap<String, Look>();
		Set<String> used = new HashSet<String>();

		for (Object item : (List<?>) rawPlayers) {
			Map<String, Object> entry = asObject(item);
			if (entry == null) {
				continue;
			}

			String player = string(entry.get("player"));
			if (!isValidPlayerName(player)) {
				continue;
			}

			String key = player.toLowerCase(Locale.ROOT);
			boolean slim = booleanValue(entry.get("slim"), false);
			boolean wingsOpen = booleanValue(entry.get("wingsOpen"), true);
			float wingSpeed = (float) numberValue(entry.get("wingSpeed"), 1.0);

			String skinUrl = absolute(origin, string(entry.get("skinUrl")));
			String capeUrl = entry.get("cape") instanceof Map
				? absolute(origin, string(entry.get("capeUrl")))
				: null;
			String wingsUrl = entry.get("wings") instanceof Map
				? absolute(origin, string(entry.get("wingsUrl")))
				: null;

			try {
				byte[] skin = texture(cache, used, skinUrl, MAX_SKIN_BYTES);
				byte[] cape = texture(cache, used, capeUrl, MAX_CAPE_BYTES);
				byte[] wings = texture(cache, used, wingsUrl, MAX_WINGS_BYTES);

				if (skin == null && cape == null && wings == null) {
					continue;
				}

				next.put(key, Look.of(player, skin, cape, wings, slim, wingsOpen, wingSpeed));
			} catch (Throwable error) {
				// One unreachable texture should not hide a player who was
				// already drawn; keep what the previous pass had for them.
				Look fallback = previous.get(key);
				if (fallback != null) {
					next.put(key, fallback);
				}
			}
		}

		cache.keySet().retainAll(used);
		return next;
	}

	private static byte[] texture(
		Map<String, byte[]> cache,
		Set<String> used,
		String url,
		int maxBytes
	) throws IOException {
		if (url == null || url.isEmpty()) {
			return null;
		}

		used.add(url);

		byte[] cached = cache.get(url);
		if (cached != null) {
			return cached;
		}

		byte[] bytes = get(url, maxBytes, TIMEOUT_MS);
		if (bytes.length < 33 || !isPng(bytes)) {
			throw new IOException("not a PNG: " + url);
		}

		cache.put(url, bytes);
		return bytes;
	}

	private static boolean isPng(byte[] bytes) {
		for (int index = 0; index < PNG_SIGNATURE.length; index++) {
			if (bytes[index] != PNG_SIGNATURE[index]) {
				return false;
			}
		}
		return true;
	}

	private static byte[] get(String url, int maxBytes, int timeoutMs) throws IOException {
		HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setConnectTimeout(timeoutMs);
		connection.setReadTimeout(timeoutMs);
		connection.setRequestMethod("GET");
		connection.setInstanceFollowRedirects(false);
		connection.setRequestProperty("Accept", "*/*");
		connection.setRequestProperty("User-Agent", "BlockiumLauncher");

		try {
			int status = connection.getResponseCode();
			if (status < 200 || status >= 300) {
				throw new IOException("HTTP " + status + " from " + url);
			}

			InputStream stream = connection.getInputStream();
			try {
				return readAll(stream, maxBytes, url);
			} finally {
				try {
					stream.close();
				} catch (IOException ignored) {
					// The body is already read or abandoned.
				}
			}
		} finally {
			connection.disconnect();
		}
	}

	private static byte[] readAll(InputStream stream, int maxBytes, String url)
		throws IOException {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		byte[] buffer = new byte[8192];

		while (true) {
			int read = stream.read(buffer);
			if (read < 0) {
				break;
			}
			if (output.size() + read > maxBytes) {
				throw new IOException("response is too large: " + url);
			}
			output.write(buffer, 0, read);
		}

		return output.toByteArray();
	}

	private static String absolute(String origin, String value) {
		if (value == null || value.isEmpty()) {
			return null;
		}
		if (value.startsWith("/")) {
			return origin + value;
		}
		if (value.startsWith("http://") || value.startsWith("https://")) {
			return value;
		}
		return null;
	}

	private static boolean isValidPlayerName(String name) {
		if (name == null || name.isEmpty() || name.length() > 16) {
			return false;
		}
		for (int index = 0; index < name.length(); index++) {
			char current = name.charAt(index);
			boolean valid = (current >= 'a' && current <= 'z')
				|| (current >= 'A' && current <= 'Z')
				|| (current >= '0' && current <= '9')
				|| current == '_';
			if (!valid) {
				return false;
			}
		}
		return true;
	}

	private static Map<String, Object> asObject(Object value) {
		if (!(value instanceof Map)) {
			return null;
		}
		@SuppressWarnings("unchecked")
		Map<String, Object> map = (Map<String, Object>) value;
		return map;
	}

	private static String string(Object value) {
		return value instanceof String ? (String) value : null;
	}

	private static boolean booleanValue(Object value, boolean fallback) {
		return value instanceof Boolean ? ((Boolean) value).booleanValue() : fallback;
	}

	private static double numberValue(Object value, double fallback) {
		return value instanceof Number ? ((Number) value).doubleValue() : fallback;
	}

	/**
	 * The smallest JSON reader that can decode the cosmetics list.
	 *
	 * The agent cannot depend on a JSON library because it loads before the game
	 * and may run in a loader with its own class path; the response is our own
	 * server's, so a compact recursive parser is enough.
	 */
	private static final class Json {
		private final String text;
		private int pos;

		private Json(String text) {
			this.text = text;
		}

		private Object parse() {
			Object value = value();
			skipSpace();
			if (pos != text.length()) {
				throw error("trailing characters");
			}
			return value;
		}

		private Object value() {
			skipSpace();
			if (pos >= text.length()) {
				throw error("unexpected end");
			}

			char current = text.charAt(pos);
			if (current == '{') {
				return object();
			}
			if (current == '[') {
				return array();
			}
			if (current == '"') {
				return string();
			}
			if (text.startsWith("true", pos)) {
				pos += 4;
				return Boolean.TRUE;
			}
			if (text.startsWith("false", pos)) {
				pos += 5;
				return Boolean.FALSE;
			}
			if (text.startsWith("null", pos)) {
				pos += 4;
				return null;
			}
			return number();
		}

		private Map<String, Object> object() {
			Map<String, Object> map = new LinkedHashMap<String, Object>();
			pos++;
			skipSpace();
			if (peek('}')) {
				pos++;
				return map;
			}

			while (true) {
				skipSpace();
				if (pos >= text.length() || text.charAt(pos) != '"') {
					throw error("expected a key");
				}
				String key = string();
				skipSpace();
				expect(':');
				map.put(key, value());
				skipSpace();
				if (peek(',')) {
					pos++;
					continue;
				}
				expect('}');
				return map;
			}
		}

		private List<Object> array() {
			List<Object> list = new ArrayList<Object>();
			pos++;
			skipSpace();
			if (peek(']')) {
				pos++;
				return list;
			}

			while (true) {
				list.add(value());
				skipSpace();
				if (peek(',')) {
					pos++;
					continue;
				}
				expect(']');
				return list;
			}
		}

		private String string() {
			StringBuilder result = new StringBuilder();
			pos++;
			while (pos < text.length()) {
				char current = text.charAt(pos++);
				if (current == '"') {
					return result.toString();
				}
				if (current != '\\') {
					result.append(current);
					continue;
				}
				if (pos >= text.length()) {
					throw error("unfinished escape");
				}
				char escape = text.charAt(pos++);
				switch (escape) {
					case '"':
					case '\\':
					case '/':
						result.append(escape);
						break;
					case 'b':
						result.append('\b');
						break;
					case 'f':
						result.append('\f');
						break;
					case 'n':
						result.append('\n');
						break;
					case 'r':
						result.append('\r');
						break;
					case 't':
						result.append('\t');
						break;
					case 'u':
						if (pos + 4 > text.length()) {
							throw error("unfinished unicode escape");
						}
						try {
							result.append((char) Integer.parseInt(text.substring(pos, pos + 4), 16));
						} catch (NumberFormatException bad) {
							throw error("bad unicode escape");
						}
						pos += 4;
						break;
					default:
						throw error("bad escape");
				}
			}
			throw error("unfinished string");
		}

		private Object number() {
			int start = pos;
			while (pos < text.length()) {
				char current = text.charAt(pos);
				if ((current >= '0' && current <= '9') || current == '-'
					|| current == '+' || current == '.' || current == 'e'
					|| current == 'E') {
					pos++;
				} else {
					break;
				}
			}
			if (pos == start) {
				throw error("unexpected character");
			}
			try {
				return Double.valueOf(text.substring(start, pos));
			} catch (NumberFormatException bad) {
				throw error("bad number");
			}
		}

		private void skipSpace() {
			while (pos < text.length() && text.charAt(pos) <= ' ') {
				pos++;
			}
		}

		private boolean peek(char expected) {
			return pos < text.length() && text.charAt(pos) == expected;
		}

		private void expect(char expected) {
			if (pos >= text.length() || text.charAt(pos) != expected) {
				throw error("expected '" + expected + "'");
			}
			pos++;
		}

		private IllegalArgumentException error(String message) {
			return new IllegalArgumentException(message + " at " + pos);
		}
	}
}
