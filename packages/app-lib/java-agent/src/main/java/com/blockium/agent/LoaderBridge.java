package com.blockium.agent;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.security.CodeSource;
import java.util.HashMap;
import java.util.Map;

/**
 * Makes the agent's classes visible to the loader that runs the game.
 *
 * A JVM agent is loaded by the system class loader, and vanilla, Forge and
 * NeoForge keep the game on a loader that can see it, so a patched game class
 * links straight to {@link SkinHook}. Fabric is the exception: Knot runs the game
 * in its own loader and refuses every class that is only on the system class path,
 * which turns the first call into `NoClassDefFoundError` and takes the game down.
 *
 * Knot can accept an extra jar at run time, so the jar the agent was started from
 * is registered with the game's loader before a patched class is defined. The
 * game then loads its own copy of the hook, which prepares itself from the same
 * system properties the agent was given.
 */
final class LoaderBridge {
	private static final String HOOK = "com.blockium.agent.SkinHook";
	private static final Map<ClassLoader, Boolean> DONE = new HashMap<ClassLoader, Boolean>();

	private LoaderBridge() {
	}

	/**
	 * Registers the agent jar with a loader that cannot see the hook yet.
	 *
	 * Loaders that already resolve the hook are left alone: adding a jar to them
	 * would only give the game a second copy of classes it already has.
	 */
	static void expose(ClassLoader loader) {
		if (loader == null || Boolean.TRUE.equals(DONE.get(loader))) {
			return;
		}

		DONE.put(loader, Boolean.TRUE);

		if (resolves(loader)) {
			return;
		}

		URL jar = agentJar();
		if (jar == null) {
			Log.warn("could not find the agent jar to expose to the game's class loader");
			return;
		}

		// Fabric names the entry point after the loader group it extends: the
		// method is public precisely so a tool can add a jar to the game.
		if (call(loader, "addUrlFwd", URL.class, jar)) {
			Log.info("exposed the cosmetics classes to " + describe(loader));
			return;
		}

		// ModLauncher's module loader (Forge and NeoForge 1.13 – 1.20.1) keeps
		// every package the game's modules own and hands the rest to a fallback
		// loader, which starts out empty. Later builds point it at the system
		// loader on their own; on the older ones the agent's classes stay
		// invisible until the fallback is set here.
		ClassLoader fallback = fallbackLoader(jar);
		if (fallback != null && call(loader, "setFallbackClassLoader", ClassLoader.class, fallback)) {
			Log.info("exposed the cosmetics classes to " + describe(loader));
			return;
		}

		if (loader instanceof URLClassLoader) {
			try {
				Method addURL = URLClassLoader.class.getDeclaredMethod("addURL", URL.class);
				Reflect.accessible(addURL);
				addURL.invoke(loader, jar);
				Log.info("exposed the cosmetics classes to " + describe(loader));
				return;
			} catch (Throwable error) {
				Log.debug("could not add the agent jar to a URL class loader: " + error);
			}
		}

		Log.warn(
			"the game's class loader " + describe(loader)
				+ " cannot see the cosmetics classes and offers no way to add them"
		);
	}

	/**
	 * Whether the loader can already define the hook on its own.
	 *
	 * Asking the loader is the only reliable test: a resource lookup succeeds even
	 * for a class the loader will refuse to define, which is exactly the Fabric
	 * case this class exists for.
	 */
	private static boolean resolves(ClassLoader loader) {
		try {
			Class.forName(HOOK, false, loader);
			return true;
		} catch (Throwable error) {
			return false;
		}
	}

	/**
	 * A loader that can define the hook, preferring the agent's own loader so the
	 * game shares the state the agent prepared at start-up.
	 */
	private static ClassLoader fallbackLoader(URL jar) {
		ClassLoader system = ClassLoader.getSystemClassLoader();
		if (system != null && resolves(system)) {
			return system;
		}

		try {
			return new URLClassLoader(new URL[] { jar }, system);
		} catch (Throwable error) {
			Log.debug("could not build a loader for the agent jar: " + error);
			return null;
		}
	}

	private static boolean call(Object target, String name, Class<?> parameter, Object argument) {
		try {
			Method method = target.getClass().getMethod(name, parameter);
			Reflect.accessible(method);
			method.invoke(target, argument);
			return true;
		} catch (Throwable error) {
			Log.debug("the game's class loader has no " + name + ": " + error);
			return false;
		}
	}

	/**
	 * The jar this class was loaded from.
	 */
	private static URL agentJar() {
		try {
			CodeSource source = LoaderBridge.class.getProtectionDomain().getCodeSource();
			if (source != null && source.getLocation() != null) {
				return source.getLocation();
			}
		} catch (Throwable ignored) {
			// A security manager can deny the question; the fallback below still
			// answers it from the system properties the launcher sets.
		}

		String javaagent = System.getProperty("java.class.path", "");
		for (String entry : javaagent.split(File.pathSeparator)) {
			if (entry.endsWith("blockium-agent.jar")) {
				try {
					return new File(entry).toURI().toURL();
				} catch (Throwable ignored) {
					return null;
				}
			}
		}

		return null;
	}

	private static String describe(ClassLoader loader) {
		return loader.getClass().getName() + "@" + Integer.toHexString(System.identityHashCode(loader));
	}
}
