package com.blockium.agent;

/**
 * Chooses the patch for the renderer generation of the client being started.
 *
 * Minecraft rewrote its player rendering several times, and a patch written for
 * one generation cannot be applied to another: the classes, the accessors and
 * even the value that carries a skin are different. Grouping the patches by
 * generation keeps each one readable and lets the launcher say precisely which
 * games are covered instead of failing silently in game.
 *
 * Which generation a client belongs to is asked of the data, not of its version
 * number: the name table the launcher resolved says which of the candidate
 * classes and members this exact client has. A client that runs readable names
 * has no table, and only then is the version consulted.
 */
final class Adapters {
	private static final String PLAYER_SKIN = "net.minecraft.client.resources.PlayerSkin";
	private static final String STRING = "java/lang/String";

	private Adapters() {
	}

	/**
	 * The renderer generation a Minecraft version belongs to.
	 */
	enum Family {
		/** 1.8 – 1.12. */
		LEGACY,
		/** 1.13 – 1.20.1. */
		INTERMEDIATE,
		/** 1.20.2 – 1.21.8: one `PlayerSkin` record of texture identifiers. */
		MODERN,
		/** 1.21.9 and later: the same record, each texture held as a client asset. */
		FUTURE,
	}

	static Family familyOf(String version) {
		int[] parts = parse(version);

		if (parts[0] >= 2) {
			return Family.FUTURE;
		}

		if (parts[1] <= 12) {
			return Family.LEGACY;
		}

		// The skin record arrived in 1.20.2, not in 1.13: before it the game
		// returned one texture per accessor.
		if (parts[1] <= 19 || (parts[1] == 20 && parts[2] <= 1)) {
			return Family.INTERMEDIATE;
		}

		// From 1.21.9 the record moved to the entity package and its textures
		// became client assets.
		if (parts[1] == 21 && parts[2] >= 9) {
			return Family.FUTURE;
		}

		return Family.MODERN;
	}

	/**
	 * The generation of a client whose names the launcher translated.
	 *
	 * The table is authoritative there: it was built from the mappings of exactly
	 * this client, so a class the table names is a class the client has.
	 */
	static Family familyFor(Config config, Symbols symbols) {
		if (symbols.isIdentity()) {
			return familyOf(config.version());
		}

		if (symbols.knownClass(SkinHook.PLAYER_SKIN_26) != null) {
			return Family.FUTURE;
		}

		if (symbols.knownClass(PLAYER_SKIN) != null) {
			return Family.MODERN;
		}

		if (symbols.method(HookTargets.PLAYER, "getSkinTextureLocation") != null) {
			return Family.INTERMEDIATE;
		}

		if (symbols.method(HookTargets.PLAYER_LEGACY, "getLocationSkin") != null) {
			return Family.LEGACY;
		}

		return familyOf(config.version());
	}

	private static int[] parse(String version) {
		int[] parts = new int[3];
		String[] split = version.split("[.+\\-]");

		for (int index = 0; index < parts.length && index < split.length; index++) {
			try {
				parts[index] = Integer.parseInt(split[index]);
			} catch (NumberFormatException ignored) {
				parts[index] = 0;
			}
		}

		return parts;
	}

	/**
	 * Patches one of the hook classes, or returns null to leave it untouched.
	 */
	static byte[] patch(Config config, Symbols symbols, String official, byte[] classFile) {
		if (HookTargets.isLivingRenderer(official)) {
			return wings(config, symbols, classFile);
		}

		if (!HookTargets.isPlayer(official)) {
			return null;
		}

		// The generations do not overlap in what they expose: a 1.20 class has no
		// `getSkin`, and a 1.21 class has no `getSkinTextureLocation`. Trying each
		// patch in turn therefore finds the one that fits, which matters for a
		// client that runs readable names: it has no table to ask, so its own
		// accessors are the only evidence of its generation.
		for (Family family : order(config, symbols)) {
			byte[] patched = apply(family, symbols, classFile);

			if (patched != null) {
				Log.info("patched the player accessors for a " + family + " client");
				Log.info("Cosmetic Runtime Ready: skin, cape and arm model");
				return patched;
			}
		}

		Log.warn(
			"the player class has no accessor this build knows; "
				+ "that client keeps its own appearance"
		);
		return null;
	}

	/**
	 * The order the generations are tried in: the one the evidence points at
	 * first, then the rest newest first.
	 */
	private static Family[] order(Config config, Symbols symbols) {
		Family hinted = familyFor(config, symbols);
		boolean future = hinted == Family.FUTURE;
		boolean modern = hinted == Family.MODERN;
		boolean intermediate = hinted == Family.INTERMEDIATE;

		if (future) {
			return new Family[] { Family.FUTURE, Family.MODERN, Family.INTERMEDIATE, Family.LEGACY };
		}
		if (modern) {
			return new Family[] { Family.MODERN, Family.FUTURE, Family.INTERMEDIATE, Family.LEGACY };
		}
		if (intermediate) {
			return new Family[] {
				Family.INTERMEDIATE,
				Family.MODERN,
				Family.LEGACY,
				Family.FUTURE
			};
		}

		return new Family[] { Family.LEGACY, Family.INTERMEDIATE, Family.MODERN, Family.FUTURE };
	}

	/**
	 * Inserts the wing hook right after the player model is drawn in the living
	 * entity renderer.
	 *
	 * The hook only draws for the player renderer and the account the look
	 * belongs to, so patching the shared base class covers every player renderer
	 * without touching any other entity. The four render pipelines have different
	 * method shapes, so each is tried in turn; only the one this exact client has
	 * can match its model draw call, and the hook receives the local slots that
	 * pipeline holds the renderer, the state (or entity), the pose stack and the
	 * buffer source in.
	 */
	private static byte[] wings(Config config, Symbols symbols, byte[] classFile) {
		String poseStack = symbols.internalName("com.mojang.blaze3d.vertex.PoseStack");

		for (Family family : order(config, symbols)) {
			byte[] patched;

			switch (family) {
				case MODERN:
					// render(state, poseStack, buffers, light)
					patched = RendererPatch.insert(
						classFile,
						poseStack,
						RendererPatch.MODERN,
						new int[] { 0, 1, 2, 3, 4 },
						new boolean[] { false, false, false, false, true },
						"com/blockium/agent/WingHook",
						"render",
						"(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V"
					);
					break;
				case INTERMEDIATE:
					// render(entity, yaw, pitch, poseStack, buffers, light)
					patched = RendererPatch.insert(
						classFile,
						poseStack,
						RendererPatch.INTERMEDIATE,
						new int[] { 0, 1, 4, 5, 6 },
						new boolean[] { false, false, false, false, true },
						"com/blockium/agent/WingHook",
						"renderEntity",
						"(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;I)V"
					);
					break;
				case FUTURE:
					// submit(state, poseStack, nodeCollector, cameraState)
					patched = RendererPatch.insert(
						classFile,
						poseStack,
						RendererPatch.FUTURE,
						new int[] { 0, 1, 2, 3 },
						new boolean[] { false, false, false, false },
						"com/blockium/agent/WingHook",
						"renderSubmitted",
						"(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)V"
					);
					break;
				default:
					// render(entity, x, y, z, yaw, pitch) and
					// renderModel(entity, limbSwing, ..., scale)
					patched = RendererPatch.insert(
						classFile,
						poseStack,
						RendererPatch.LEGACY,
						new int[] { 0, 1 },
						new boolean[] { false, false },
						"com/blockium/agent/WingHookLegacy",
						"render",
						"(Ljava/lang/Object;Ljava/lang/Object;)V"
					);
					break;
			}

			if (patched != null) {
				Log.info("patched the player renderer for the cosmetic wings (" + family + " pipeline)");
				return patched;
			}
		}

		Log.info("this client's render path has no place for the cosmetic wings yet");
		return null;
	}

	private static byte[] apply(Family family, Symbols symbols, byte[] classFile) {
		switch (family) {
			case FUTURE:
				return future(symbols, classFile);
			case MODERN:
				return modern(symbols, classFile);
			case INTERMEDIATE:
				return intermediate(symbols, classFile);
			default:
				return legacy(symbols, classFile);
		}
	}

	/**
	 * 1.21.9 and later: the record is the same shape as a modern client's, but it
	 * moved package and its textures became client assets, so it needs its own
	 * type name.
	 *
	 * The accessor is looked up by its readable name first and by its return type
	 * second, so a client that renames it still gets patched.
	 */
	private static byte[] future(Symbols symbols, byte[] classFile) {
		String skinType = symbols.internalName(SkinHook.PLAYER_SKIN_26);

		byte[] patched = AccessorPatch.skin(
			classFile,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER, "getSkin"),
				skinType
			)
		);

		if (patched == null) {
			patched = AccessorPatch.skin(classFile, AccessorPatch.Filter.returning(skinType));
		}

		return patched;
	}

	/**
	 * 1.20.2 – 1.21.8: one `PlayerSkin` value carries the skin, the cape and the
	 * arm model, so a single accessor is enough.
	 */
	private static byte[] modern(Symbols symbols, byte[] classFile) {
		return AccessorPatch.skin(
			classFile,
			AccessorPatch.Filter.returning(symbols.internalName(PLAYER_SKIN))
		);
	}

	/**
	 * 1.13 – 1.20.1: one accessor per texture, plus a model name and a flag the
	 * renderer checks before drawing a cape at all.
	 *
	 * Each step starts from the result of the previous one, so a client that only
	 * knows some of these accessors still gets the ones it has.
	 */
	private static byte[] intermediate(Symbols symbols, byte[] classFile) {
		byte[] current = classFile;

		byte[] skin = AccessorPatch.skinTexture(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER, "getSkinTextureLocation"),
				symbols.internalName(HookTargets.LOCATION)
			)
		);
		current = skin == null ? current : skin;

		byte[] cape = AccessorPatch.cape(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER, "getCloakTextureLocation"),
				symbols.internalName(HookTargets.LOCATION)
			)
		);
		current = cape == null ? current : cape;

		byte[] model = AccessorPatch.model(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER, "getModelName"),
				STRING
			)
		);
		current = model == null ? current : model;

		byte[] flag = AccessorPatch.capeFlag(
			current,
			AccessorPatch.Filter.flag(symbols.method(HookTargets.PLAYER, "isCapeLoaded"))
		);
		current = flag == null ? current : flag;

		if (current == classFile) {
			return null;
		}

		return current;
	}

	/**
	 * 1.8 – 1.12: the same idea as the intermediate generation, under the shorter
	 * names that generation used.
	 */
	private static byte[] legacy(Symbols symbols, byte[] classFile) {
		byte[] current = classFile;

		byte[] skin = AccessorPatch.skinTexture(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER_LEGACY, "getLocationSkin"),
				HookTargets.location(symbols)
			)
		);
		current = skin == null ? current : skin;

		byte[] cape = AccessorPatch.cape(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER_LEGACY, "getLocationCape"),
				HookTargets.location(symbols)
			)
		);
		current = cape == null ? current : cape;

		byte[] model = AccessorPatch.model(
			current,
			AccessorPatch.Filter.accessor(
				symbols.method(HookTargets.PLAYER_LEGACY, "getSkinType"),
				STRING
			)
		);
		current = model == null ? current : model;

		if (current == classFile) {
			return null;
		}

		return current;
	}
}
