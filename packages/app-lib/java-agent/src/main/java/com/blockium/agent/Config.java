package com.blockium.agent;

/**
 * Everything the launcher hands to the agent.
 *
 * System properties are used rather than arguments so the values survive a
 * relaunch through the same JVM command line, and so a development build can
 * pass them without rebuilding the agent.
 */
final class Config {
	private static final String PREFIX = "blockium.";

	private final String look;
	private final String mappings;
	private final String version;
	private final String loader;
	private final String namespace;
	private final String gameDir;
	private final String site;

	private Config(
		String look,
		String mappings,
		String version,
		String loader,
		String namespace,
		String gameDir,
		String site
	) {
		this.look = look;
		this.mappings = mappings;
		this.version = version;
		this.loader = loader;
		this.namespace = namespace;
		this.gameDir = gameDir;
		this.site = site;
	}

	static Config load() {
		return new Config(
			System.getProperty(PREFIX + "look"),
			System.getProperty(PREFIX + "mappings"),
			System.getProperty(PREFIX + "version", "unknown"),
			System.getProperty(PREFIX + "loader", "vanilla"),
			System.getProperty(PREFIX + "namespace", "obfuscated"),
			System.getProperty(PREFIX + "gameDir", "."),
			System.getProperty(PREFIX + "site", "")
		);
	}

	String look() {
		return look;
	}

	String mappings() {
		return mappings;
	}

	String version() {
		return version;
	}

	String loader() {
		return loader;
	}

	String namespace() {
		return namespace;
	}

	String gameDir() {
		return gameDir;
	}

	/**
	 * The Blockium website origin the launcher reads other players' looks from,
	 * or an empty string when the launcher did not provide one.
	 */
	String site() {
		return site == null ? "" : site;
	}

	boolean hasLook() {
		return look != null && !look.isEmpty();
	}

	boolean hasMappings() {
		return mappings != null && !mappings.isEmpty();
	}

	/**
	 * A configuration for a version, without reading system properties.
	 *
	 * Used by the offline checks, which need to ask the adapters about a version
	 * the current JVM was not started for.
	 */
	static Config forTest(String version) {
		return new Config(null, null, version, "vanilla", "obfuscated", ".", "");
	}

	@Override
	public String toString() {
		return "look=" + look + ", mappings=" + mappings + ", version=" + version
			+ ", loader=" + loader + ", gameDir=" + gameDir;
	}
}
