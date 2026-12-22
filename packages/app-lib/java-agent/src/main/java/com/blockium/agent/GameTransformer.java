package com.blockium.agent;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;

/**
 * Patches the game classes the cosmetics need as they are loaded.
 *
 * Load-time transformation is what makes the agent loader independent: the class
 * being modified is whichever one the running client actually uses, and every
 * name in the patch comes from the table the launcher resolved for that client.
 *
 * A class the agent does not care about pays for one map lookup and nothing else.
 */
final class GameTransformer implements ClassFileTransformer {
	private final Config config;
	private final Symbols symbols;
	private final Map<String, String> targetOfName = new HashMap<String, String>();
	private final Map<String, Boolean> reported = new HashMap<String, Boolean>();

	GameTransformer(Config config, Symbols symbols) {
		this.config = config;
		this.symbols = symbols;

		for (String official : HookTargets.HOOK_CLASSES) {
			targetOfName.put(symbols.internalName(official), official);
		}
	}

	@Override
	public byte[] transform(
		ClassLoader loader,
		String className,
		Class<?> beingRedefined,
		ProtectionDomain protectionDomain,
		byte[] classFile
	) {
		if (className == null) {
			return null;
		}

		String official = targetOfName.get(className);
		if (official == null) {
			return null;
		}

		reportOnce(official, className);

		// The patched class links to the hook, and on a loader that isolates the
		// game the hook is not on its class path yet. Registering it here, before
		// the class is defined, is what keeps that link from failing at run time.
		LoaderBridge.expose(loader);

		// A client this build has never seen may hand over bytecode the patcher
		// cannot follow: a loader that rewrote the method it targets, or a game
		// version whose frames use an attribute the bundled ASM predates. Letting
		// that throw would abort the class definition and take the game down, so
		// the class is handed back untouched instead and the reason is logged.
		try {
			return Adapters.patch(config, symbols, official, classFile);
		} catch (Throwable error) {
			Log.warn(
				"could not patch " + className.replace('/', '.')
					+ " and left it as it was: " + error
			);
			return null;
		}
	}

	private void reportOnce(String official, String className) {
		if (reported.put(official, Boolean.TRUE) != null) {
			return;
		}

		Log.info(
			"reached " + HookTargets.label(official) + " as "
				+ className.replace('/', '.')
		);
	}
}
