package com.blockium.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Draws the cosmetic wings on the local player, whatever client is running.
 *
 * The wings are real Minecraft boxes: the same three hinged plates per side, at
 * the same sizes, hinges and atlas coordinates the launcher preview and the
 * Fabric mod's {@code WingModel} use. The game's own {@code ModelPart} builds
 * and draws them, so the vertex format, the texture filtering and the normals
 * are the ones the client expects.
 *
 * Nothing here is compiled against Minecraft. Every class, constructor and
 * method comes from the name table the launcher resolved for this exact client,
 * and every value is reached through reflection, which is what lets one hook
 * cover vanilla, Fabric, Forge and NeoForge.
 *
 * Three render pipelines are covered here, selected by the signature of the
 * hook the renderer was patched with:
 *
 * <ul>
 * <li>1.20.2 – 1.21.8: the renderer is handed a render state and draws the
 * model into a buffer source right away ({@link #render}).</li>
 * <li>1.15 – 1.20.1: the renderer is handed the entity and draws the model
 * into a buffer source ({@link #renderEntity}).</li>
 * <li>1.21.9 and later: the renderer submits the model to a node collector that
 * draws it later ({@link #renderSubmitted}).</li>
 * </ul>
 *
 * The immediate-mode clients of 1.8 – 1.14 use {@link WingHookLegacy}.
 */
public final class WingHook {
	private static final String RENDERER = "net.minecraft.client.renderer.entity.LivingEntityRenderer";
	private static final String MODEL = "net.minecraft.client.model.HumanoidModel";
	private static final String MODEL_PART = "net.minecraft.client.model.geom.ModelPart";
	private static final String CUBE = "net.minecraft.client.model.geom.ModelPart$Cube";
	private static final String POSE_STACK = "com.mojang.blaze3d.vertex.PoseStack";
	private static final String BUFFERS = "net.minecraft.client.renderer.MultiBufferSource";
	private static final String RENDER_TYPE = "net.minecraft.client.renderer.RenderType";
	private static final String RENDER_STATE = "net.minecraft.client.renderer.entity.state.PlayerRenderState";
	private static final String RENDER_TYPE_26 = "net.minecraft.client.renderer.rendertype.RenderType";
	private static final String RENDER_TYPES_26 = "net.minecraft.client.renderer.rendertype.RenderTypes";
	private static final String COLLECTOR_26 = "net.minecraft.client.renderer.OrderedSubmitNodeCollector";
	private static final String AVATAR_STATE_26 =
		"net.minecraft.client.renderer.entity.state.AvatarRenderState";
	private static final String ENTITY_STATE_26 =
		"net.minecraft.client.renderer.entity.state.EntityRenderState";
	private static final String ENTITY = "net.minecraft.world.entity.Entity";
	private static final String ENTITY_ACCESS = "net.minecraft.world.level.entity.EntityAccess";
	private static final String CLIENT = "net.minecraft.client.Minecraft";

	private static final int MODE_MODERN = 0;
	private static final int MODE_INTERMEDIATE = 1;
	private static final int MODE_FUTURE = 2;

	private static final float PX = 0.0625F;
	private static final float THIN = -0.35F;
	private static final float HINGE_SPREAD = 1.5F;
	private static final float SHOULDER_DROP = 1.5F;
	private static final float BACK_OFFSET = 2.6F;
	private static final float SCALE = 0.9F;
	private static final float ATLAS_SIZE = 64.0F;
	private static final int NO_OVERLAY = 655360;

	private static boolean disabled;
	private static boolean attempted;
	private static boolean failed;
	private static boolean logged;
	private static boolean drawLogged;
	private static boolean debugLogged;
	private static boolean skipLogged;
	private static int preparedMode = -1;

	private static Class<?> poseStackClass;
	private static Class<?> partClass;
	private static Class<?> cubeClass;
	private static Set<Object> cubeFaces;
	private static Class<?> renderTypeClass;
	private static Class<?> clientClass;
	private static Constructor<?> partConstructor;
	private static Constructor<?> partBlank;
	private static Constructor<?> cubeConstructor;
	private static int cubeArity = 15;
	private static Field cubesField;
	private static Field childrenField;
	private static Reflect.Call addChild;
	private static Reflect.Call getModel;
	private static Reflect.Call translateAndRotate;
	private static Reflect.Call partRender;
	private static Reflect.Call pushPose;
	private static Reflect.Call popPose;
	private static Reflect.Call poseTranslate;
	private static boolean translateDoubles;
	private static Reflect.Call poseScale;
	private static Reflect.Call getBuffer;
	private static Reflect.Call wingType;
	private static boolean wingTypeTakesFlag;
	private static Reflect.Call submitPart;
	private static boolean submitPartTakesOutline;
	private static boolean submitPartTakesUv;

	private static Field bodyField;
	private static Field nameField;
	private static Field stateIdField;
	private static Field levelField;
	private static Reflect.Call getLevelEntity;
	private static Field lightCoordsField;
	private static Field texSizeX;
	private static Field texSizeY;
	private static Field playerFieldHandle;
	private static Reflect.Call getEntityId;
	private static Reflect.Call clientInstance;
	private static String playerFieldName;
	private static Object client;

	private static Field fieldX;
	private static Field fieldY;
	private static Field fieldZ;
	private static Field fieldXRot;
	private static Field fieldYRot;
	private static Field fieldZRot;

	private static Object wingsRoot;
	private static Object[] rightPlates;
	private static Object[] leftPlates;
	private static long startedAt = System.nanoTime();

	private WingHook() {
	}

	/**
	 * Entry point for 1.20.2 – 1.21.8, called right after the model was drawn.
	 */
	public static void render(Object renderer, Object state, Object poseStack, Object buffers, int light) {
		draw(renderer, state, poseStack, buffers, light, MODE_MODERN);
	}

	/**
	 * Entry point for 1.15 – 1.20.1, called right after the model was drawn.
	 */
	public static void renderEntity(Object renderer, Object entity, Object poseStack, Object buffers, int light) {
		draw(renderer, entity, poseStack, buffers, light, MODE_INTERMEDIATE);
	}

	/**
	 * Entry point for 1.21.9 and later, called right after the model was
	 * submitted to the node collector.
	 */
	public static void renderSubmitted(Object renderer, Object state, Object poseStack, Object collector) {
		draw(renderer, state, poseStack, collector, -1, MODE_FUTURE);
	}

	private static void draw(
		Object renderer,
		Object state,
		Object poseStack,
		Object sink,
		int light,
		int mode
	) {
		try {
			if (disabled || failed || renderer == null || state == null || poseStack == null || sink == null) {
				return;
			}

			Symbols symbols = SkinHook.symbolsTable();
			if (symbols == null) {
				return;
			}

			if (!attempted) {
				attempted = true;
				disabled = "false".equalsIgnoreCase(System.getProperty("blockium.wings", "true"));
				if (disabled) {
					return;
				}
				if (!SkinHook.prepare(renderer)) {
					return;
				}

				try {
					prepare(symbols, renderer, mode);
					preparedMode = mode;
				} catch (Throwable error) {
					failed = true;
					Log.warn("could not prepare the wing renderer: " + error);
					return;
				}

				logOnce(mode);
			}

			if (failed || preparedMode != mode || wingsRoot == null) {
				return;
			}

			if (!isPlayerRenderer(renderer, symbols)) {
				return;
			}

			Look look;
			if (mode == MODE_MODERN) {
				// The render state names its player, so the look is chosen by
				// that name: the local account keeps its look file, any other
				// player uses what they published to Blockium.
				String name = stateName(state);
				if (name == null || name.isEmpty()) {
					return;
				}
				look = SkinHook.lookForName(name);
			} else if (mode == MODE_INTERMEDIATE) {
				look = SkinHook.lookForEntity(state);
			} else {
				// From 1.21.9 the state only carries the entity id; the drawn
				// player is found through the client level to read its name.
				Look found = null;
				Object entity = entityForState(state);
				if (entity != null) {
					found = SkinHook.lookForEntity(entity);
				}
				if (found == null && isLocalState(state)) {
					found = SkinHook.look();
				}
				look = found;
			}

			if (look == null || !look.hasWings()) {
				return;
			}

			Object identifier;
			try {
				identifier = SkinHook.textureFor("wings", look.wings());
			} catch (Throwable error) {
				Log.warn("could not build the wing texture: " + error);
				return;
			}
			if (identifier == null) {
				return;
			}

			Object model = getModel.invoke(renderer);
			Object body = bodyField.get(model);
			if (body == null) {
				return;
			}

			float time = (System.nanoTime() - startedAt) / 1000000000.0F;
			float open = look.wingsOpen() ? 1.0F : 0.0F;
			poseSide(rightPlates, 1.0F, open, time, look.wingSpeed(), 0.0F);
			poseSide(leftPlates, -1.0F, open, time, look.wingSpeed(), 0.0F);

			if (Boolean.getBoolean("blockium.debug")) {
				Log.debug(
					"wing draw: mode=" + mode + " renderer=" + renderer.getClass().getName()
						+ " model=" + model.getClass().getName() + " body=" + describePart(body)
						+ " root=" + describePart(wingsRoot) + " right=" + describePart(rightPlates[0])
						+ " render=" + partRender.describe() + " type=" + wingType.describe()
						+ " flag=" + wingTypeTakesFlag + " translate=" + poseTranslate.describe()
						+ " scale=" + poseScale.describe() + " doubles=" + translateDoubles
						+ " tr=" + translateAndRotate.describe() + " light=" + light
						+ " texX=" + (texSizeX == null ? "none" : texSizeX.getName())
						+ " texY=" + (texSizeY == null ? "none" : texSizeY.getName())
						+ " bodyField=" + bodyField.getName()
				);
			}

			Object renderType = mode != MODE_FUTURE && wingTypeTakesFlag
				? wingType.invoke(null, identifier, Boolean.TRUE)
				: wingType.invoke(null, identifier);

			pushPose.invoke(poseStack);
			try {
				translateAndRotate.invoke(body, poseStack);
				if (translateDoubles) {
					poseTranslate.invoke(
						poseStack,
						Double.valueOf(0.0),
						Double.valueOf(SHOULDER_DROP * PX),
						Double.valueOf(BACK_OFFSET * PX)
					);
				} else {
					poseTranslate.invoke(
						poseStack,
						Float.valueOf(0.0F),
						Float.valueOf(SHOULDER_DROP * PX),
						Float.valueOf(BACK_OFFSET * PX)
					);
				}
				poseScale.invoke(
					poseStack,
					Float.valueOf(SCALE),
					Float.valueOf(SCALE),
					Float.valueOf(SCALE)
				);

				if (mode == MODE_FUTURE) {
					submitPart(poseStack, sink, renderType, lightOf(state));
				} else {
					Object consumer = getBuffer.invoke(sink, renderType);
					if (Boolean.getBoolean("blockium.debug") && !debugLogged) {
						debugLogged = true;
						Log.debug(
							"wing draw: typeInstance=" + renderType.getClass().getName()
								+ " consumer=" + consumer.getClass().getName()
								+ " sink=" + sink.getClass().getName()
						);
					}
					partRender.invoke(
						wingsRoot,
						poseStack,
						consumer,
						Integer.valueOf(light),
						Integer.valueOf(NO_OVERLAY)
					);
				}
			} finally {
				popPose.invoke(poseStack);
			}

			if (!drawLogged) {
				drawLogged = true;
				Log.info("Wings drawn for " + look.player() + " (open=" + look.wingsOpen() + ")");
			}
		} catch (Throwable error) {
			if (!logged) {
				logged = true;
				Log.warn("could not draw the cosmetic wings: " + error);
			}
		}
	}

	private static void submitPart(Object poseStack, Object collector, Object renderType, int light)
		throws Exception {
		Object uv = submitPartTakesUv ? null : null;
		Object outline = Integer.valueOf(0);
		if (submitPartTakesUv && submitPartTakesOutline) {
			submitPart.invoke(
				collector,
				wingsRoot,
				poseStack,
				renderType,
				Integer.valueOf(light),
				Integer.valueOf(NO_OVERLAY),
				uv,
				outline
			);
		} else if (submitPartTakesUv) {
			submitPart.invoke(
				collector,
				wingsRoot,
				poseStack,
				renderType,
				Integer.valueOf(light),
				Integer.valueOf(NO_OVERLAY),
				uv
			);
		} else {
			submitPart.invoke(
				collector,
				wingsRoot,
				poseStack,
				renderType,
				Integer.valueOf(light),
				Integer.valueOf(NO_OVERLAY)
			);
		}
	}

	private static int lightOf(Object state) {
		if (lightCoordsField == null) {
			return 15728640;
		}
		try {
			return lightCoordsField.getInt(state);
		} catch (Throwable error) {
			return 15728640;
		}
	}

	private static boolean isPlayerRenderer(Object renderer, Symbols symbols) {
		String modern = symbols.runtimeClass(HookTargets.PLAYER_RENDERER);
		String avatar = symbols.runtimeClass(HookTargets.PLAYER_RENDERER_26);
		for (Class<?> type = renderer.getClass(); type != null; type = type.getSuperclass()) {
			String name = type.getName();
			if (name.equals(modern) || name.equals(avatar)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The account name a modern render state carries, or null.
	 */
	private static String stateName(Object state) {
		if (nameField == null) {
			return null;
		}

		try {
			Object name = nameField.get(state);
			return name instanceof String ? (String) name : null;
		} catch (Throwable error) {
			return null;
		}
	}

	/**
	 * The entity a 1.21.9+ render state describes, found through the client
	 * level by the entity id the state carries.
	 *
	 * Returns null when the level is not loaded or the entity left the world; the
	 * caller then still checks the local player by id, so local wings never
	 * depend on this lookup succeeding.
	 */
	private static Object entityForState(Object state) {
		if (stateIdField == null || getEntityId == null || levelField == null
			|| getLevelEntity == null || state == null) {
			return null;
		}

		try {
			if (client == null) {
				if (clientInstance == null) {
					return null;
				}
				client = clientInstance.invoke(null);
			}
			if (client == null) {
				return null;
			}
			Object level = levelField.get(client);
			if (level == null) {
				return null;
			}
			int id = stateIdField.getInt(state);
			return getLevelEntity.invoke(level, Integer.valueOf(id));
		} catch (Throwable error) {
			return null;
		}
	}

	private static String statePlayer(Object state) {
		if (nameField == null) {
			return "<no name field on " + state.getClass().getName() + ">";
		}

		try {
			Object name = nameField.get(state);
			return String.valueOf(name);
		} catch (Throwable error) {
			return "<" + error + ">";
		}
	}

	/**
	 * Whether the entity being drawn is the client's own player.
	 */
	private static boolean isLocalEntity(Object entity) {
		try {
			Object player = localPlayer();
			return player != null && player == entity;
		} catch (Throwable error) {
			return false;
		}
	}

	/**
	 * Whether the render state describes the client's own player.
	 *
	 * From 1.21.9 the state carries the entity id rather than the name, so the
	 * comparison goes through the id.
	 */
	private static boolean isLocalState(Object state) {
		if (stateIdField == null || getEntityId == null) {
			return false;
		}

		try {
			Object player = localPlayer();
			if (player == null) {
				return false;
			}
			Object id = getEntityId.invoke(player);
			return id instanceof Integer && ((Integer) id).intValue() == stateIdField.getInt(state);
		} catch (Throwable error) {
			return false;
		}
	}

	private static Object localPlayer() throws Exception {
		if (client == null) {
			if (clientInstance == null) {
				return null;
			}
			client = clientInstance.invoke(null);
		}
		if (client == null || playerFieldHandle == null) {
			return null;
		}
		return playerFieldHandle.get(client);
	}

	private static void prepare(Symbols symbols, Object renderer, int mode) throws Exception {
		ClassLoader loader = renderer.getClass().getClassLoader();
		if (loader == null) {
			loader = WingHook.class.getClassLoader();
		}

		poseStackClass = load(symbols, loader, POSE_STACK);
		partClass = load(symbols, loader, MODEL_PART);
		cubeClass = load(symbols, loader, CUBE);
		Class<?> rendererClass = load(symbols, loader, RENDERER);

		if (poseStackClass == null || partClass == null || cubeClass == null || rendererClass == null) {
			throw new IllegalStateException("missing renderer classes");
		}

		// The model accessor is the one argument-less method returning the
		// entity model. Asking by shape first survives clients that rename the
		// override through an interface, where the name a table carries for the
		// class is not the one the client runs it under.
		Class<?> entityModel = load(symbols, loader, "net.minecraft.client.model.EntityModel");
		if (entityModel != null) {
			getModel = Reflect.shape(rendererClass, false, entityModel);
		}
		if (getModel == null) {
			getModel = Reflect.method(rendererClass, symbols.method(RENDERER, "getModel"), 0);
		}
		translateAndRotate = Reflect.method(
			partClass,
			symbols.method(MODEL_PART, "translateAndRotate"),
			poseStackClass
		);

		partConstructor = partConstructor(partClass);
		partBlank = partConstructor == null ? blankConstructor(partClass) : null;
		cubeConstructor = cubeConstructor(cubeClass);
		if (cubeConstructor != null) {
			cubeArity = cubeConstructor.getParameterTypes().length;
		}

		if (getModel == null || translateAndRotate == null || cubeConstructor == null
			|| (partConstructor == null && partBlank == null)) {
			throw new IllegalStateException("missing renderer members");
		}

		cubesField = findField(partClass, symbols.field(MODEL_PART, "cubes"));
		if (cubesField == null) {
			cubesField = firstListField(partClass);
		}
		childrenField = firstMapField(partClass);

		if (partConstructor == null) {
			addChild = addChildCall(partClass, symbols.method(MODEL_PART, "addChild"));
			if (cubesField == null || addChild == null) {
				throw new IllegalStateException("missing model part storage");
			}
		}

		partRender = partRender(partClass, symbols.method(MODEL_PART, "render"));
		pushPose = Reflect.method(poseStackClass, symbols.method(POSE_STACK, "pushPose"), 0);
		popPose = Reflect.method(poseStackClass, symbols.method(POSE_STACK, "popPose"), 0);
		poseScale = Reflect.method(
			poseStackClass,
			symbols.method(POSE_STACK, "scale"),
			float.class,
			float.class,
			float.class
		);
		poseTranslate = Reflect.method(
			poseStackClass,
			symbols.method(POSE_STACK, "translate"),
			float.class,
			float.class,
			float.class
		);

		// 1.16 obfuscates both `translate` and `scale` to one name and only
		// publishes the double overload of `translate`, so a float lookup lands
		// on `scale`. Asking for the double overload when the two collide is
		// what keeps the wings from being scaled where they should be moved.
		if (poseTranslate == null || poseTranslate.same(poseScale)) {
			Reflect.Call translated = Reflect.method(
				poseStackClass,
				symbols.method(POSE_STACK, "translate"),
				double.class,
				double.class,
				double.class
			);
			if (translated != null) {
				poseTranslate = translated;
				translateDoubles = true;
			}
		}

		if (partRender == null || pushPose == null || popPose == null || poseTranslate == null
			|| poseScale == null) {
			throw new IllegalStateException("missing wing members");
		}

		Class<?> location = SkinHook.locationClass();
		if (location == null) {
			throw new IllegalStateException("missing resource location class");
		}

		if (mode == MODE_FUTURE) {
			prepareFuture(symbols, loader, location);
		} else {
			prepareBuffered(symbols, loader, location);
		}

		bodyField = findField(symbols, loader, MODEL, "body");
		fieldX = findField(partClass, symbols.field(MODEL_PART, "x"));
		fieldY = findField(partClass, symbols.field(MODEL_PART, "y"));
		fieldZ = findField(partClass, symbols.field(MODEL_PART, "z"));
		fieldXRot = findField(partClass, symbols.field(MODEL_PART, "xRot"));
		fieldYRot = findField(partClass, symbols.field(MODEL_PART, "yRot"));
		fieldZRot = findField(partClass, symbols.field(MODEL_PART, "zRot"));
		texSizeX = findField(partClass, symbols.field(MODEL_PART, "xTexSize"));
		texSizeY = findField(partClass, symbols.field(MODEL_PART, "yTexSize"));

		if (bodyField == null || fieldX == null || fieldY == null
			|| fieldZ == null || fieldXRot == null || fieldYRot == null || fieldZRot == null) {
			throw new IllegalStateException("missing model members");
		}

		clientClass = load(symbols, loader, CLIENT);
		if (clientClass != null) {
			clientInstance = Reflect.singleton(clientClass);
			playerFieldName = symbols.field(CLIENT, "player");
			if (playerFieldName == null) {
				playerFieldName = symbols.field(CLIENT, "thePlayer");
			}
			if (playerFieldName != null) {
				playerFieldHandle = findField(clientClass, playerFieldName);
			}
		}

		if (mode == MODE_MODERN) {
			nameField = findField(symbols, loader, RENDER_STATE, "name");
		}
		if (mode == MODE_FUTURE) {
			prepareFutureEntityLookup(symbols, loader);
		}
		if (mode == MODE_INTERMEDIATE && (clientInstance == null || playerFieldHandle == null)) {
			throw new IllegalStateException("missing local player access");
		}

		buildRig();

		if (Boolean.getBoolean("blockium.debug")) {
			Log.debug(
				"wing prepare: mode=" + mode + " partCtor=" + partConstructor + " partBlank=" + partBlank
					+ " cubeArity=" + cubeArity + " partRender=" + partRender.describe()
					+ " tr=" + translateAndRotate.describe() + " getModel=" + getModel.describe()
					+ " push=" + pushPose.describe() + " pop=" + popPose.describe()
					+ " translate=" + poseTranslate.describe() + " scale=" + poseScale.describe()
					+ " cubesField=" + (cubesField == null ? "none" : cubesField.getName())
					+ " childrenField=" + (childrenField == null ? "none" : childrenField.getName())
					+ " bodyField=" + bodyField.getName()
					+ " wingType=" + (wingType == null ? "none" : wingType.describe())
					+ " getBuffer=" + (getBuffer == null ? "none" : getBuffer.describe())
			);
		}
	}

	private static void prepareBuffered(Symbols symbols, ClassLoader loader, Class<?> location)
		throws Exception {
		Class<?> buffersClass = load(symbols, loader, BUFFERS);
		renderTypeClass = load(symbols, loader, RENDER_TYPE);
		if (buffersClass == null || renderTypeClass == null) {
			throw new IllegalStateException("missing buffer classes");
		}

		getBuffer = Reflect.method(
			buffersClass,
			symbols.method(BUFFERS, "getBuffer"),
			renderTypeClass
		);
		boolean[] flag = new boolean[1];
		wingType = staticFactory(
			renderTypeClass,
			symbols.method(RENDER_TYPE, "entityCutoutNoCull"),
			location,
			renderTypeClass,
			flag
		);
		wingTypeTakesFlag = flag[0];

		if (getBuffer == null || wingType == null) {
			throw new IllegalStateException("missing wing members");
		}
	}

	private static void prepareFuture(Symbols symbols, ClassLoader loader, Class<?> location)
		throws Exception {
		renderTypeClass = load(symbols, loader, RENDER_TYPE_26);
		Class<?> renderTypes = load(symbols, loader, RENDER_TYPES_26);
		if (renderTypeClass == null) {
			throw new IllegalStateException("missing render type class");
		}
		if (renderTypes == null) {
			renderTypes = renderTypeClass;
		}

		boolean[] flag = new boolean[1];
		wingType = staticFactoryNarrow(
			renderTypes,
			symbols.method(RENDER_TYPES_26, "entityCutout"),
			location,
			renderTypeClass,
			flag
		);
		wingTypeTakesFlag = flag[0];
		if (wingType == null) {
			throw new IllegalStateException("missing wing render type factory");
		}

		Class<?> collectorClass = load(symbols, loader, COLLECTOR_26);
		submitPart = submitPartCall(collectorClass, symbols.method(COLLECTOR_26, "submitModelPart"));
		if (submitPart == null) {
			throw new IllegalStateException("missing model part submit");
		}

		int arity = submitPart.arity();
		submitPartTakesUv = arity >= 6;
		submitPartTakesOutline = arity >= 7;

		stateIdField = findField(symbols, loader, AVATAR_STATE_26, "id");
		lightCoordsField = findField(symbols, loader, AVATAR_STATE_26, "lightCoords");
		if (lightCoordsField == null) {
			// The packed light is declared on the common entity render state, which
			// is what the table maps it under.
			lightCoordsField = findField(symbols, loader, ENTITY_STATE_26, "lightCoords");
		}
		Class<?> entityClass = load(symbols, loader, ENTITY);
		if (entityClass != null) {
			getEntityId = Reflect.method(entityClass, symbols.method(ENTITY, "getId"), 0);
		}
		if (getEntityId == null) {
			// Fabric names an override of an interface method with the
			// interface's mapping, which the class's own entry may not carry.
			// The interface method is still invoked on the entity.
			Class<?> access = load(symbols, loader, ENTITY_ACCESS);
			if (access != null) {
				getEntityId = Reflect.method(
					access,
					symbols.method(ENTITY_ACCESS, "getId"),
					0
				);
			}
		}

		if (stateIdField == null || getEntityId == null) {
			throw new IllegalStateException("missing render state identity");
		}
	}

	/**
	 * Resolves how a 1.21.9+ render state's entity id maps to the entity itself.
	 *
	 * The state carries only the id, so the entity - and through its game profile
	 * the account name - comes from the client level's `getEntity(int)`. Both the
	 * level field and the lookup method are found by shape: the field is the one
	 * whose type exposes an `int -> Entity` method, which survives a rename of
	 * either member across versions without a new name table.
	 */
	private static void prepareFutureEntityLookup(Symbols symbols, ClassLoader loader) {
		try {
			Class<?> entityClass = load(symbols, loader, ENTITY);
			if (entityClass == null || clientClass == null) {
				return;
			}

			String levelName = symbols.field(CLIENT, "level");
			if (levelName != null) {
				levelField = findField(clientClass, levelName);
			}

			if (levelField == null) {
				for (Class<?> type = clientClass; type != null && levelField == null; type = type.getSuperclass()) {
					for (Field field : type.getDeclaredFields()) {
						if (Modifier.isStatic(field.getModifiers())) {
							continue;
						}
						Class<?> fieldType = field.getType();
						if (fieldType.isPrimitive() || fieldType == String.class) {
							continue;
						}
						if (Reflect.shape(fieldType, false, entityClass, int.class) != null) {
							Reflect.accessible(field);
							levelField = field;
							break;
						}
					}
				}
			}

			if (levelField != null) {
				getLevelEntity = Reflect.shape(levelField.getType(), false, entityClass, int.class);
			}
		} catch (Throwable error) {
			Log.debug("could not prepare the render state entity lookup: " + error);
		}
	}

	private static Class<?> load(Symbols symbols, ClassLoader loader, String official) {
		try {
			return Class.forName(symbols.internalName(official).replace('/', '.'), false, loader);
		} catch (Throwable missing) {
			return null;
		}
	}

	private static Field findField(Symbols symbols, ClassLoader loader, String owner, String name) {
		Class<?> type = load(symbols, loader, owner);
		if (type == null) {
			return null;
		}
		return findField(type, symbols.field(owner, name));
	}

	private static Field findField(Class<?> owner, String names) {
		if (owner == null || names == null) {
			return null;
		}

		for (String candidate : names.split("\\|")) {
			for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
				try {
					Field field = type.getDeclaredField(candidate);
					Reflect.accessible(field);
					return field;
				} catch (NoSuchFieldException ignored) {
					// Keep walking up: the field may be declared on a parent.
				}
			}
		}

		return null;
	}

	private static Field firstMapField(Class<?> owner) {
		for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (Map.class.isAssignableFrom(field.getType())) {
					Reflect.accessible(field);
					return field;
				}
			}
		}
		return null;
	}

	private static String describePart(Object part) {
		if (part == null) {
			return "null";
		}
		try {
			String text = part.getClass().getSimpleName()
				+ "{x=" + fieldX.getFloat(part) + ",y=" + fieldY.getFloat(part)
				+ ",z=" + fieldZ.getFloat(part) + ",xr=" + fieldXRot.getFloat(part)
				+ ",yr=" + fieldYRot.getFloat(part) + ",zr=" + fieldZRot.getFloat(part);
			if (cubesField != null) {
				Object cubes = cubesField.get(part);
				text += ",cubes=" + (cubes instanceof Collection ? ((Collection<?>) cubes).size() : "?");
			}
			if (childrenField != null) {
				Object children = childrenField.get(part);
				text += ",children=" + (children instanceof Map ? ((Map<?, ?>) children).keySet() : "?");
			}
			return text + "}";
		} catch (Throwable error) {
			return part.getClass().getName() + "<" + error + ">";
		}
	}

	private static Field firstListField(Class<?> owner) {
		for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (List.class.isAssignableFrom(field.getType())) {
					Reflect.accessible(field);
					return field;
				}
			}
		}
		return null;
	}

	private static Constructor<?> partConstructor(Class<?> type) {
		for (Constructor<?> constructor : type.getDeclaredConstructors()) {
			Class<?>[] parameters = constructor.getParameterTypes();
			if (parameters.length == 2 && List.class.isAssignableFrom(parameters[0])
				&& Map.class.isAssignableFrom(parameters[1])) {
				Reflect.accessible(constructor);
				return constructor;
			}
		}
		return null;
	}

	private static Constructor<?> blankConstructor(Class<?> type) {
		for (Constructor<?> constructor : type.getDeclaredConstructors()) {
			if (constructor.getParameterTypes().length == 0) {
				Reflect.accessible(constructor);
				return constructor;
			}
		}
		return null;
	}

	private static Constructor<?> cubeConstructor(Class<?> type) {
		for (Constructor<?> constructor : type.getDeclaredConstructors()) {
			Class<?>[] parameters = constructor.getParameterTypes();
			if (parameters.length != 14 && parameters.length != 15) {
				continue;
			}

			boolean fits = parameters[0] == int.class && parameters[1] == int.class;
			for (int index = 2; index <= 10 && fits; index++) {
				fits = parameters[index] == float.class;
			}
			fits = fits && parameters[11] == boolean.class
				&& parameters[12] == float.class
				&& parameters[13] == float.class;
			if (!fits) {
				continue;
			}

			Reflect.accessible(constructor);
			return constructor;
		}
		return null;
	}

	private static Reflect.Call addChildCall(Class<?> partClass, String names) {
		for (Class<?> type = partClass; type != null; type = type.getSuperclass()) {
			for (Method method : type.getDeclaredMethods()) {
				if (method.getParameterTypes().length != 1
					|| method.getParameterTypes()[0] != partClass) {
					continue;
				}
				if (names != null && !matchesName(method, names)) {
					continue;
				}
				Reflect.accessible(method);
				return Reflect.Call.of(method);
			}
		}

		// A client whose table does not name `addChild` still has exactly one
		// method that attaches a part to a part.
		for (Method method : partClass.getDeclaredMethods()) {
			Class<?>[] parameters = method.getParameterTypes();
			if (!Modifier.isStatic(method.getModifiers()) && parameters.length == 1
				&& parameters[0] == partClass) {
				Reflect.accessible(method);
				return Reflect.Call.of(method);
			}
		}
		return null;
	}

	private static boolean matchesName(Method method, String names) {
		for (String candidate : names.split("\\|")) {
			if (method.getName().equals(candidate)) {
				return true;
			}
		}
		return false;
	}

	private static Reflect.Call partRender(Class<?> type, String names) {
		if (type == null) {
			return null;
		}

		if (names != null) {
			for (String candidate : names.split("\\|")) {
				Reflect.Call named = partRenderNamed(type, candidate);
				if (named != null) {
					return named;
				}
			}
		}

		// A table names one overload per readable name. A client that renames
		// members per descriptor (Forge's SRG) gives each render overload its
		// own name, so the mapped one can land on a sibling that does not draw
		// the part. The draw method is the only one with this exact shape.
		for (Class<?> owner = type; owner != null; owner = owner.getSuperclass()) {
			for (Method method : owner.getDeclaredMethods()) {
				if (drawsPart(method)) {
					Reflect.accessible(method);
					return Reflect.Call.of(method);
				}
			}
		}
		return null;
	}

	private static Reflect.Call partRenderNamed(Class<?> type, String name) {
		for (Class<?> owner = type; owner != null; owner = owner.getSuperclass()) {
			for (Method method : owner.getDeclaredMethods()) {
				if (method.getName().equals(name) && drawsPart(method)) {
					Reflect.accessible(method);
					return Reflect.Call.of(method);
				}
			}
		}
		return null;
	}

	private static boolean drawsPart(Method method) {
		if ((method.getModifiers() & (Modifier.STATIC | Modifier.ABSTRACT | Modifier.NATIVE)) != 0) {
			return false;
		}
		Class<?>[] parameters = method.getParameterTypes();
		return parameters.length == 4
			&& parameters[0] == poseStackClass
			&& parameters[2] == int.class
			&& parameters[3] == int.class;
	}

	/**
	 * Finds a static factory on a game class: a named one first, then any static
	 * method with the right parameter and return shape.
	 *
	 * The two-argument form is accepted too and reported through `flag`, because
	 * some clients only publish `entityCutoutNoCull(identifier, boolean)`.
	 */
	private static Reflect.Call staticFactory(
		Class<?> owner,
		String names,
		Class<?> argument,
		Class<?> returnType,
		boolean[] flag
	) {
		Class<?>[] one = new Class<?>[] { argument };
		Class<?>[] two = new Class<?>[] { argument, boolean.class };

		// The two-argument overload is tried first. A short obfuscated name is
		// shared by several factories, and the one-argument name that happens to
		// be listed first (`armorCutoutNoCull` in 1.16 and 1.20) draws the armor
		// glint; only the two-argument overload is unambiguously `entityCutoutNoCull`.
		if (names != null) {
			for (String name : names.split("\\|")) {
				Reflect.Call call = scanStatic(owner, name, two, returnType);
				if (call != null) {
					flag[0] = true;
					return call;
				}
			}
			for (String name : names.split("\\|")) {
				Reflect.Call call = scanStatic(owner, name, one, returnType);
				if (call != null) {
					flag[0] = false;
					return call;
				}
			}
		}

		Reflect.Call call = scanAnyStatic(owner, one, returnType);
		if (call != null) {
			flag[0] = false;
			return call;
		}
		call = scanAnyStatic(owner, two, returnType);
		if (call != null) {
			flag[0] = true;
		}
		return call;
	}

	private static Reflect.Call staticFactoryNarrow(
		Class<?> owner,
		String names,
		Class<?> argument,
		Class<?> returnType,
		boolean[] flag
	) {
		Class<?>[] one = new Class<?>[] { argument };
		if (names != null) {
			for (String name : names.split("\\|")) {
				Reflect.Call call = scanStatic(owner, name, one, returnType);
				if (call != null) {
					flag[0] = false;
					return call;
				}
			}
		}
		Reflect.Call call = scanAnyStatic(owner, one, returnType);
		flag[0] = false;
		return call;
	}

	private static Reflect.Call scanStatic(Class<?> owner, String name, Class<?>[] shape, Class<?> returnType) {
		for (Method method : owner.getMethods()) {
			if (!method.getName().equals(name) || !Modifier.isStatic(method.getModifiers())) {
				continue;
			}
			if (fits(method, shape, returnType)) {
				Reflect.accessible(method);
				return Reflect.Call.of(method);
			}
		}
		return null;
	}

	private static Reflect.Call scanAnyStatic(Class<?> owner, Class<?>[] shape, Class<?> returnType) {
		for (Method method : owner.getMethods()) {
			if (!Modifier.isStatic(method.getModifiers())) {
				continue;
			}
			if (fits(method, shape, returnType)) {
				Reflect.accessible(method);
				return Reflect.Call.of(method);
			}
		}
		return null;
	}

	private static boolean fits(Method method, Class<?>[] shape, Class<?> returnType) {
		if (returnType != null && !returnType.isAssignableFrom(method.getReturnType())) {
			return false;
		}
		Class<?>[] parameters = method.getParameterTypes();
		if (parameters.length != shape.length) {
			return false;
		}
		for (int index = 0; index < shape.length; index++) {
			if (shape[index] == null) {
				continue;
			}
			if (parameters[index] != shape[index]) {
				// An interface or superclass parameter accepts the wanted type too.
				if (!parameters[index].isAssignableFrom(shape[index])) {
					return false;
				}
			}
		}
		return true;
	}

	private static Reflect.Call submitPartCall(Class<?> collectorClass, String names) {
		if (collectorClass == null) {
			return null;
		}

		Method best = null;
		int bestArity = -1;
		for (Method method : collectorClass.getMethods()) {
			if (names != null && !matchesName(method, names)) {
				continue;
			}
			if (Modifier.isStatic(method.getModifiers())) {
				continue;
			}
			Class<?>[] parameters = method.getParameterTypes();
			if (parameters.length < 5 || parameters.length > 8) {
				continue;
			}
			if (parameters[0] != partClass || parameters[1] != poseStackClass
				|| parameters[2] != renderTypeClass
				|| parameters[3] != int.class || parameters[4] != int.class) {
				continue;
			}
			// Prefer the plain `(part, pose, type, light, overlay)` form: it needs
			// no UV mapping and no outline value.
			if (best == null || parameters.length < bestArity) {
				best = method;
				bestArity = parameters.length;
			}
		}

		if (best == null) {
			return null;
		}
		Reflect.accessible(best);
		return Reflect.Call.of(best);
	}

	private static Object newCube(
		int u,
		int v,
		float x,
		float y,
		float z,
		float sizeX,
		float sizeY,
		float sizeZ,
		float growZ,
		boolean mirror
	) throws Exception {
		Object[] arguments = cubeArity == 15
			? new Object[] {
				Integer.valueOf(u),
				Integer.valueOf(v),
				Float.valueOf(x),
				Float.valueOf(y),
				Float.valueOf(z),
				Float.valueOf(sizeX),
				Float.valueOf(sizeY),
				Float.valueOf(sizeZ),
				Float.valueOf(0.0F),
				Float.valueOf(0.0F),
				Float.valueOf(growZ),
				Boolean.valueOf(mirror),
				Float.valueOf(ATLAS_SIZE),
				Float.valueOf(ATLAS_SIZE),
				visibleFaces(),
			}
			: new Object[] {
				Integer.valueOf(u),
				Integer.valueOf(v),
				Float.valueOf(x),
				Float.valueOf(y),
				Float.valueOf(z),
				Float.valueOf(sizeX),
				Float.valueOf(sizeY),
				Float.valueOf(sizeZ),
				Float.valueOf(0.0F),
				Float.valueOf(0.0F),
				Float.valueOf(growZ),
				Boolean.valueOf(mirror),
				Float.valueOf(ATLAS_SIZE),
				Float.valueOf(ATLAS_SIZE),
			};
		return cubeConstructor.newInstance(arguments);
	}

	/**
	 * Every face of a cube, as the cube constructor's face set expects them.
	 *
	 * A cube only builds the faces its set names, so an empty set builds no
	 * geometry at all. The face type is reached through the cube's polygon
	 * constructor rather than through a name: it is an enum with one constant
	 * per direction on every client generation.
	 */
	private static Set<Object> visibleFaces() throws Exception {
		if (cubeFaces != null) {
			return cubeFaces;
		}

		Class<?> direction = null;
		for (Field field : cubeClass.getDeclaredFields()) {
			Class<?> type = field.getType();
			if (!type.isArray()) {
				continue;
			}
			for (Constructor<?> constructor : type.getComponentType().getDeclaredConstructors()) {
				for (Class<?> parameter : constructor.getParameterTypes()) {
					if (parameter.isEnum() && parameter.getEnumConstants() != null
						&& parameter.getEnumConstants().length == 6) {
						direction = parameter;
					}
				}
			}
		}

		if (direction == null) {
			throw new IllegalStateException("missing cube face directions");
		}

		Set<Object> faces = new HashSet<Object>();
		for (Object constant : direction.getEnumConstants()) {
			faces.add(constant);
		}
		cubeFaces = faces;
		return faces;
	}

	@SuppressWarnings("unchecked")
	private static Object newPart(List<Object> cubes, Map<String, Object> children, float x) throws Exception {
		Object part;
		if (partConstructor != null) {
			part = partConstructor.newInstance(cubes, children);
		} else {
			part = partBlank.newInstance();
			List<Object> target = (List<Object>) cubesField.get(part);
			if (target == null) {
				throw new IllegalStateException("model part has no cube list");
			}
			for (Object cube : cubes) {
				target.add(cube);
			}
			for (Object child : children.values()) {
				addChild.invoke(part, child);
			}
		}

		// The wing atlas is authored in a 64x64 UV space (the shipped 128x128 image
		// covers the same 0..1 range), matching the Fabric mod's
		// `TexturedModelData.of(data, 64, 64)`. A height of 32 sends the lower
		// plates' V coordinates past the artwork.
		if (texSizeX != null) {
			texSizeX.setFloat(part, 64.0F);
		}
		if (texSizeY != null) {
			texSizeY.setFloat(part, 64.0F);
		}
		fieldX.setFloat(part, x);
		return part;
	}

	private static void buildRig() throws Exception {
		Object right = buildSide(false);
		Object left = buildSide(true);

		Map<String, Object> children = new HashMap<String, Object>();
		children.put("right", right);
		children.put("left", left);

		if (partConstructor != null) {
			wingsRoot = partConstructor.newInstance(new ArrayList<Object>(), children);
		} else {
			List<Object> none = new ArrayList<Object>();
			wingsRoot = newPart(none, children, 0.0F);
		}
	}

	/**
	 * Builds one wing, three plates hinged one on the next, mirroring the
	 * launcher preview's geometry.
	 */
	private static Object buildSide(boolean growsLeft) throws Exception {
		float p1 = growsLeft ? 1.0F : -1.0F;

		List<Object> thirdCubes = new ArrayList<Object>();
		thirdCubes.add(newCube(20, 6, originX(growsLeft, 6.0F), -0.5F, -0.5F, 6.0F, 1.0F, 1.0F, 0.0F, growsLeft));
		thirdCubes.add(newCube(0, 28, originX(growsLeft, 6.0F), 0.5F, -0.5F, 6.0F, 11.0F, 1.0F, THIN, growsLeft));
		Object third = newPart(thirdCubes, Collections.<String, Object>emptyMap(), p1 * 6.0F);

		Map<String, Object> secondChildren = new HashMap<String, Object>();
		secondChildren.put("s3", third);
		List<Object> secondCubes = new ArrayList<Object>();
		secondCubes.add(newCube(20, 3, originX(growsLeft, 6.0F), -0.5F, -0.5F, 6.0F, 1.0F, 1.0F, 0.0F, growsLeft));
		secondCubes.add(newCube(0, 14, originX(growsLeft, 7.0F), 0.5F, -0.5F, 7.0F, 12.0F, 1.0F, THIN, growsLeft));
		secondCubes.add(newCube(20, 18, originX(growsLeft, 6.0F), 0.5F, -0.95F, 6.0F, 7.0F, 1.0F, THIN, growsLeft));
		secondCubes.add(newCube(40, 0, -0.5F, -2.5F, -0.5F, 1.0F, 2.0F, 1.0F, 0.0F, growsLeft));
		Object second = newPart(secondCubes, secondChildren, p1 * 7.0F);

		Map<String, Object> firstChildren = new HashMap<String, Object>();
		firstChildren.put("s2", second);
		List<Object> firstCubes = new ArrayList<Object>();
		firstCubes.add(newCube(20, 0, originX(growsLeft, 7.0F), -0.5F, -0.5F, 7.0F, 1.0F, 1.0F, 0.0F, growsLeft));
		firstCubes.add(newCube(0, 0, originX(growsLeft, 8.0F), 0.5F, -0.5F, 8.0F, 12.0F, 1.0F, THIN, growsLeft));
		firstCubes.add(newCube(20, 10, originX(growsLeft, 7.0F), 0.5F, -0.95F, 7.0F, 6.0F, 1.0F, THIN, growsLeft));
		Object first = newPart(firstCubes, firstChildren, 0.0F);

		Object[] plates = new Object[] { first, second, third };
		if (growsLeft) {
			leftPlates = plates;
		} else {
			rightPlates = plates;
		}

		Map<String, Object> wingChildren = new HashMap<String, Object>();
		wingChildren.put("s1", first);
		return newPart(
			new ArrayList<Object>(),
			wingChildren,
			growsLeft ? HINGE_SPREAD : -HINGE_SPREAD
		);
	}

	private static float originX(boolean growsLeft, float width) {
		return growsLeft ? 0.0F : -width;
	}

	private static void poseSide(Object[] plates, float sign, float open, float time, float speed, float extra)
		throws Exception {
		float phase = time * 3.0F * speed * (1.0F + extra);
		float[] roll = new float[] {
			lerp(-15.0F, 8.0F + 30.0F * wave(phase), open),
			lerp(-6.0F, 22.0F * wave(phase - 0.55F), open),
			lerp(-4.0F, 16.0F * wave(phase - 1.1F), open),
		};
		float[] yaw = new float[] {
			lerp(75.0F, 26.0F, open),
			lerp(14.0F, 4.0F, open),
			lerp(10.0F, 2.0F, open),
		};

		for (int index = 0; index < plates.length; index++) {
			Object part = plates[index];
			fieldXRot.setFloat(part, 0.0F);
			fieldYRot.setFloat(part, (float) Math.toRadians(sign * yaw[index]));
			fieldZRot.setFloat(part, (float) Math.toRadians(sign * roll[index]));
		}
	}

	private static float lerp(float from, float to, float amount) {
		return from + (to - from) * amount;
	}

	private static float wave(float x) {
		return (float) Math.sin(x + 0.4F * (float) Math.sin(x));
	}

	private static void logOnce(int mode) {
		String pipeline = mode == MODE_FUTURE
			? "submitted model part"
			: (mode == MODE_INTERMEDIATE ? "buffered entity model" : "buffered render state model");
		Log.info("Skin/Cape/Wings Renderer Initialized: " + MODEL_PART + " wing rig (" + pipeline + ")");
		Log.info("Player Renderer Attached");
	}
}
