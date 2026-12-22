package com.blockium.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * The bridge between the names Blockium writes and the names the game answers to.
 *
 * A Minecraft class has three possible runtime names: the obfuscated one in a
 * vanilla jar, the intermediary one under Fabric, and the readable one under
 * modern NeoForge. Which one a client uses is decided by its loader and its
 * version, and writing a separate cosmetic build for each combination would mean
 * dozens of projects.
 *
 * Instead the launcher ships one table per launch, already translated into the
 * names of exactly that client, and the agent reads it. The table is tab
 * separated and deliberately dumb:
 *
 * <pre>
 * C  readable.Class              runtimeName
 * M  readable.Class  methodName   runtimeMethod
 * F  readable.Class  fieldName  type  runtimeField
 * </pre>
 *
 * Keeping the format this plain is what lets the agent stay small and lets the
 * launcher own the awkward parsing of Mojang's and Fabric's mapping dialects.
 */
final class Symbols {
	private final Map<String, String> classNames = new HashMap<String, String>();
	private final Map<String, String> methodNames = new HashMap<String, String>();
	private final Map<String, String> fieldNames = new HashMap<String, String>();

	private Symbols() {
	}

	/**
	 * The table for a client that already runs the readable names.
	 */
	static Symbols identity() {
		return new Symbols();
	}

	static Symbols load(Path file) throws IOException {
		Symbols symbols = new Symbols();

		try (InputStream stream = Files.newInputStream(file);
			 BufferedReader reader = new BufferedReader(
				new InputStreamReader(stream, StandardCharsets.UTF_8)
			 )) {
			String line;

			while ((line = reader.readLine()) != null) {
				if (line.isEmpty() || line.charAt(0) == '#') {
					continue;
				}

				String[] parts = line.split("\t");

				if (parts.length == 3 && "C".equals(parts[0])) {
					symbols.classNames.put(parts[1], parts[2]);
				} else if (parts.length == 4 && "M".equals(parts[0])) {
					symbols.methodNames.put(parts[1] + "#" + parts[2], parts[3]);
				} else if (parts.length == 4 && "F".equals(parts[0])) {
					symbols.fieldNames.put(parts[1] + "#" + parts[2], parts[3]);
				} else if (parts.length == 5 && "F".equals(parts[0])) {
					// A table that carries the field type as well: keep both keys so a
					// reader can ask by name alone or by name and type.
					symbols.fieldNames.put(parts[1] + "#" + parts[2], parts[4]);
					symbols.fieldNames.put(parts[1] + "#" + parts[2] + ":" + parts[3], parts[4]);
				}
			}
		}

		return symbols;
	}

	boolean isUsable() {
		return !classNames.isEmpty();
	}

	/** Whether the table names this class, so the client has it. */
	boolean hasClass(String official) {
		return classNames.containsKey(official);
	}

	/**
	 * The runtime name of a class the table names, or `null` when it does not.
	 *
	 * Unlike {@link #internalName}, this does not fall back to the readable name:
	 * a caller asking whether this client has a class must not be told yes just
	 * because the table was made for a readable one.
	 */
	String knownClass(String official) {
		String mapped = classNames.get(official);
		return mapped == null ? null : mapped.replace('.', '/');
	}

	/** Whether this client runs the readable names, so no lookup is needed. */
	boolean isIdentity() {
		return classNames.isEmpty();
	}

	/**
	 * The runtime name of a class, as a JVM internal name.
	 *
	 * A client that runs the readable names has no table at all, so the readable
	 * name is also its runtime name.
	 */
	String internalName(String official) {
		String mapped = classNames.get(official);
		if (mapped != null) {
			return mapped.replace('.', '/');
		}
		return official.replace('.', '/');
	}

	/**
	 * The runtime name of a class as `Class#getName` spells it.
	 *
	 * The table may store internal names with slashes, as Fabric's do, while a
	 * loaded class reports itself with dots. Normalizing here is what lets a
	 * caller compare the two.
	 */
	String runtimeClass(String official) {
		String mapped = classNames.get(official);
		return mapped != null ? mapped.replace('/', '.') : official;
	}

	/**
	 * The runtime name of a method, or the readable one when this client runs the
	 * readable namespace.
	 *
	 * A member that the table does not mention keeps its readable name only when
	 * the whole client does; otherwise the caller is told the name is unknown, so
	 * a patch never silently targets nothing.
	 */
	String method(String owner, String name) {
		String mapped = methodNames.get(owner + "#" + name);
		if (mapped != null) {
			return mapped;
		}
		return isIdentity() ? name : null;
	}

	String field(String owner, String name, String type) {
		String mapped = fieldNames.get(owner + "#" + name + ":" + type);
		if (mapped != null) {
			return mapped;
		}
		return isIdentity() ? name : null;
	}

	String field(String owner, String name) {
		String mapped = fieldNames.get(owner + "#" + name);
		if (mapped != null) {
			return mapped;
		}
		return isIdentity() ? name : null;
	}

	int classCount() {
		return classNames.size();
	}

	String describe() {
		if (isIdentity()) {
			return "readable names";
		}
		return classNames.size() + " classes";
	}
}
