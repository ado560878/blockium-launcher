package com.blockium.agent;

import java.lang.instrument.Instrumentation;

/**
 * Entry point of the Blockium cosmetics agent.
 *
 * `-javaagent` is the only delivery mechanism that exists in every supported
 * client: vanilla has no mod loader, Forge and NeoForge load their own format,
 * Fabric and Quilt load another, and their formats changed between 1.8 and 1.21.
 * A JVM agent is attached by the launcher itself, so the same cosmetics reach a
 * game no matter which loader, if any, started it.
 *
 * The agent deliberately does nothing until it knows which classes to touch: a
 * Minecraft class name differs between the obfuscated client, the Fabric
 * intermediary namespace and the Forge SRG namespace, so every name it needs
 * comes from the mapping file the launcher resolves for the exact version being
 * started.
 */
public final class Agent {
	private Agent() {
	}

	public static void premain(String arguments, Instrumentation instrumentation) {
		start(instrumentation);
	}

	/**
	 * Makes the agent usable through the attach API as well.
	 *
	 * The launcher attaches at start-up, but keeping this path alive means a
	 * development build can be attached to an already running game instead of
	 * restarting it on every change.
	 */
	public static void agentmain(String arguments, Instrumentation instrumentation) {
		start(instrumentation);
	}

	private static void start(Instrumentation instrumentation) {
		Config config = Config.load();

		Log.info("Java Runtime Detected: " + currentJavaMajor() + " (" + System.getProperty("java.version") + ")");
		Log.info("Minecraft Version Detected: " + config.version());
		Log.info(
			"Client Type Detected: " + config.loader()
				+ " (" + config.namespace() + " names)"
		);

		if (!config.hasLook()) {
			Log.warn("no look file was provided; the game keeps its own appearance");
			return;
		}

		Symbols symbols;
		try {
			symbols = config.hasMappings()
				? Symbols.load(java.nio.file.Paths.get(config.mappings()))
				: Symbols.identity();
		} catch (Throwable error) {
			Log.error("could not read the game's name table: " + error);
			return;
		}

		if (!config.hasMappings() && !"official".equals(config.namespace())) {
			Log.warn(
				"no name table was provided for " + config.version()
					+ "; the cosmetics cannot be attached to this client yet"
			);
			return;
		}

		SkinHook.init(config, symbols);
		// The Fabric mod (built for one game version) checks this and steps
		// aside: the agent draws both the local player and every other Blockium
		// user uniformly, so letting the mod draw too would double the wings.
		System.setProperty("blockium.agent", "true");
		instrumentation.addTransformer(new GameTransformer(config, symbols), false);
		Log.info("Cosmetic Engine Initialized for " + config.version());
		Log.info(
			"attached to " + config.version() + " (" + config.loader() + ", "
				+ symbols.describe() + ", Java " + currentJavaMajor() + ")"
		);
	}

	/**
	 * The Java release running the game, used to pick the adapter generation.
	 *
	 * `Runtime.version()` only exists on Java 9 and later, and this class is
	 * compiled for Java 8, so it is reached reflectively and the specification
	 * version is the fallback.
	 */
	static int currentJavaMajor() {
		try {
			Object version = Runtime.class.getMethod("version").invoke(null);
			return (Integer) version.getClass().getMethod("feature").invoke(version);
		} catch (Throwable ignored) {
			return javaMajorFromSpecification();
		}
	}

	private static int javaMajorFromSpecification() {
		String version = System.getProperty("java.specification.version", "1.8");
		if (version.startsWith("1.")) {
			return Integer.parseInt(version.substring(2));
		}
		int dot = version.indexOf('.');
		return Integer.parseInt(dot < 0 ? version : version.substring(0, dot));
	}
}
