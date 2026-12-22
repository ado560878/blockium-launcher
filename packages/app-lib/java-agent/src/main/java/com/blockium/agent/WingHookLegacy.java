package com.blockium.agent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Draws the cosmetic wings on the local player for the immediate-mode clients of
 * 1.8 – 1.12, and for 1.13 – 1.14 whose player model is still built from
 * {@code ModelRenderer} parts.
 *
 * These clients predate the vertex-consumer model pipeline: a model part owns a
 * list of boxes and draws itself through the fixed-function matrix stack. The
 * wings are therefore built from the game's own {@code ModelRenderer}, bound to
 * the wing texture through the texture manager, and drawn right after the player
 * model inside the renderer's pushed matrix, which is the frame the model itself
 * was drawn in.
 *
 * The hook is called by the patched renderer right after the model draw, for
 * every living entity it draws; only the call that runs for the player renderer
 * and the local player does any work.
 */
public final class WingHookLegacy {
	private static final String RENDERER = "net.minecraft.client.renderer.entity.RendererLivingEntity";
	private static final String MODEL_BASE = "net.minecraft.client.model.ModelBase";
	private static final String MODEL_BIPED = "net.minecraft.client.model.ModelBiped";
	private static final String MODEL_RENDERER = "net.minecraft.client.model.ModelRenderer";
	private static final String GL_STATE = "net.minecraft.client.renderer.GlStateManager";
	private static final String TEXTURE_MANAGER = "net.minecraft.client.renderer.texture.TextureManager";
	private static final String CLIENT = "net.minecraft.client.Minecraft";

	private static final float PX = 0.0625F;
	private static final float THIN = -0.35F;
	private static final float HINGE_SPREAD = 1.5F;
	private static final float SHOULDER_DROP = 1.5F;
	private static final float BACK_OFFSET = 2.6F;
	private static final float SCALE = 0.9F;

	private static boolean disabled;
	private static boolean attempted;
	private static boolean failed;
	private static boolean logged;
	private static boolean drawLogged;
	private static boolean skipLogged;

	private static Class<?> partClass;
	private static Class<?> glClass;
	private static Class<?> clientClass;
	private static Constructor<?> partCtor;
	private static Constructor<?> partCtorSized;
	private static Reflect.Call rendererModel;
	private static Field rendererModelField;
	private static Reflect.Call partRender;
	private static Reflect.Call addBox;
	private static Reflect.Call addChild;
	private static Reflect.Call pushMatrix;
	private static Reflect.Call popMatrix;
	private static Reflect.Call translate;
	private static Reflect.Call rotate;
	private static Reflect.Call scale;
	private static Reflect.Call color;
	private static Reflect.Call getTextureManager;
	private static Reflect.Call bindTexture;
	private static Reflect.Call clientInstance;

	private static Field bodyField;
	private static Field playerField;
	private static Field rpX;
	private static Field rpY;
	private static Field rpZ;
	private static Field angleX;
	private static Field angleY;
	private static Field angleZ;
	private static Field textureWidth;
	private static Field textureHeight;
	private static Field textureOffsetX;
	private static Field textureOffsetY;
	private static Field showModel;
	private static Field hidden;
	private static Field mirror;

	private static Object client;
	private static Object textureManager;
	private static Object wingsRoot;
	private static Object[] rightPlates;
	private static Object[] leftPlates;
	private static long startedAt = System.nanoTime();

	private WingHookLegacy() {
	}

	/**
	 * Called by the patched renderer right after the player model was drawn.
	 */
	public static void render(Object renderer, Object entity) {
		try {
			if (disabled || failed || renderer == null || entity == null) {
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
					prepare(symbols, renderer);
				} catch (Throwable error) {
					failed = true;
					Log.warn("could not prepare the legacy wing renderer: " + error);
					return;
				}

				logOnce();
			}

			if (failed || wingsRoot == null) {
				return;
			}

			if (!isPlayerRenderer(renderer, symbols)) {
				return;
			}

			// The local player keeps the look file; anyone else is drawn with
			// the look they published to Blockium, matched by account name.
			Look look = SkinHook.lookForEntity(entity);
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

			Object model = modelOf(renderer);
			Object body = model == null ? null : bodyField.get(model);
			if (body == null) {
				return;
			}

			float time = (System.nanoTime() - startedAt) / 1000000000.0F;
			float open = look.wingsOpen() ? 1.0F : 0.0F;
			poseSide(rightPlates, 1.0F, open, time, look.wingSpeed());
			poseSide(leftPlates, -1.0F, open, time, look.wingSpeed());

			bindTexture.invoke(textureManager, identifier);

			float px = rpX.getFloat(body) * PX;
			float py = rpY.getFloat(body) * PX;
			float pz = rpZ.getFloat(body) * PX;
			float rx = (float) Math.toDegrees(angleX.getFloat(body));
			float ry = (float) Math.toDegrees(angleY.getFloat(body));
			float rz = (float) Math.toDegrees(angleZ.getFloat(body));

			pushMatrix.invoke(null);
			try {
				translate.invoke(null, f(px), f(py), f(pz));
				rotate.invoke(null, f(rz), f(0.0F), f(0.0F), f(1.0F));
				rotate.invoke(null, f(ry), f(0.0F), f(1.0F), f(0.0F));
				rotate.invoke(null, f(rx), f(1.0F), f(0.0F), f(0.0F));
				scale.invoke(null, f(SCALE), f(SCALE), f(SCALE));
				if (color != null) {
					color.invoke(null, f(1.0F), f(1.0F), f(1.0F), f(1.0F));
				}
				partRender.invoke(wingsRoot, f(PX));
			} finally {
				popMatrix.invoke(null);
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

	private static Float f(float value) {
		return Float.valueOf(value);
	}

	private static boolean isPlayerRenderer(Object renderer, Symbols symbols) {
		String name = symbols.runtimeClass(HookTargets.PLAYER_RENDERER_LEGACY);
		for (Class<?> type = renderer.getClass(); type != null; type = type.getSuperclass()) {
			if (type.getName().equals(name)) {
				return true;
			}
		}
		return false;
	}

	private static void prepare(Symbols symbols, Object renderer) throws Exception {
		ClassLoader loader = renderer.getClass().getClassLoader();
		if (loader == null) {
			loader = WingHookLegacy.class.getClassLoader();
		}

		partClass = load(symbols, loader, MODEL_RENDERER);
		Class<?> baseClass = load(symbols, loader, MODEL_BASE);
		Class<?> rendererClass = load(symbols, loader, RENDERER);
		glClass = load(symbols, loader, GL_STATE);
		Class<?> textureClass = load(symbols, loader, TEXTURE_MANAGER);
		clientClass = load(symbols, loader, CLIENT);

		if (partClass == null || baseClass == null || rendererClass == null
			|| textureClass == null || clientClass == null) {
			throw new IllegalStateException("missing legacy renderer classes");
		}

		// 1.8 – 1.12 expose `getMainModel`. 1.7.10 predates that accessor and keeps
		// the model in the `mainModel` field, so either one is accepted.
		String accessor = symbols.method(RENDERER, "getMainModel");
		rendererModel = accessor == null ? null : Reflect.method(rendererClass, accessor, 0);
		if (rendererModel == null) {
			rendererModelField = findField(symbols, loader, RENDERER, "mainModel");
			if (rendererModelField == null) {
				throw new IllegalStateException("missing model accessor");
			}
		}

		partCtor = Reflect.constructor(partClass, baseClass);
		partCtorSized = partCtor == null ? Reflect.constructor(partClass, baseClass, int.class, int.class) : null;
		if (partCtor == null && partCtorSized == null) {
			throw new IllegalStateException("missing model renderer constructor");
		}

		partRender = Reflect.method(partClass, symbols.method(MODEL_RENDERER, "render"), float.class);
		addBox = addBoxCall(partClass, symbols.method(MODEL_RENDERER, "addBox"));
		addChild = addChildCall(partClass, symbols.method(MODEL_RENDERER, "addChild"));
		if (partRender == null || addBox == null || addChild == null) {
			throw new IllegalStateException("missing model renderer members");
		}

		if (glClass != null) {
			pushMatrix = Reflect.method(glClass, symbols.method(GL_STATE, "pushMatrix"), 0);
			popMatrix = Reflect.method(glClass, symbols.method(GL_STATE, "popMatrix"), 0);
			translate = Reflect.method(
				glClass,
				symbols.method(GL_STATE, "translate"),
				float.class,
				float.class,
				float.class
			);
			rotate = Reflect.method(
				glClass,
				symbols.method(GL_STATE, "rotate"),
				float.class,
				float.class,
				float.class,
				float.class
			);
			scale = Reflect.method(
				glClass,
				symbols.method(GL_STATE, "scale"),
				float.class,
				float.class,
				float.class
			);
			color = Reflect.method(
				glClass,
				symbols.method(GL_STATE, "color"),
				float.class,
				float.class,
				float.class,
				float.class
			);
		} else {
			// 1.7.10 has no GlStateManager: the matrix stack is the raw fixed
			// function pipeline of LWJGL's GL11, called the same way.
			Class<?> gl11 = loadGl11(loader);
			if (gl11 != null) {
				glClass = gl11;
				pushMatrix = Reflect.method(gl11, "glPushMatrix");
				popMatrix = Reflect.method(gl11, "glPopMatrix");
				translate = Reflect.method(
					gl11,
					"glTranslatef",
					float.class,
					float.class,
					float.class
				);
				rotate = Reflect.method(
					gl11,
					"glRotatef",
					float.class,
					float.class,
					float.class,
					float.class
				);
				scale = Reflect.method(gl11, "glScalef", float.class, float.class, float.class);
				color = Reflect.method(
					gl11,
					"glColor4f",
					float.class,
					float.class,
					float.class,
					float.class
				);
			}
		}

		if (pushMatrix == null || popMatrix == null || translate == null || rotate == null
			|| scale == null) {
			throw new IllegalStateException("missing matrix stack members");
		}

		clientInstance = Reflect.singleton(clientClass);
		if (clientInstance == null) {
			throw new IllegalStateException("missing client accessor");
		}
		client = clientInstance.invoke(null);

		getTextureManager = Reflect.method(clientClass, symbols.method(CLIENT, "getTextureManager"), 0);
		if (getTextureManager == null) {
			throw new IllegalStateException("missing texture manager accessor");
		}
		textureManager = getTextureManager.invoke(client);
		bindTexture = Reflect.method(
			textureClass,
			symbols.method(TEXTURE_MANAGER, "bindTexture"),
			SkinHook.locationClass()
		);
		if (textureManager == null || bindTexture == null) {
			throw new IllegalStateException("missing texture binding");
		}

		bodyField = findField(symbols, loader, MODEL_BIPED, "bipedBody");
		playerField = findField(clientClass, symbols.field(CLIENT, "thePlayer"));
		rpX = findField(partClass, symbols.field(MODEL_RENDERER, "rotationPointX"));
		rpY = findField(partClass, symbols.field(MODEL_RENDERER, "rotationPointY"));
		rpZ = findField(partClass, symbols.field(MODEL_RENDERER, "rotationPointZ"));
		angleX = findField(partClass, symbols.field(MODEL_RENDERER, "rotateAngleX"));
		angleY = findField(partClass, symbols.field(MODEL_RENDERER, "rotateAngleY"));
		angleZ = findField(partClass, symbols.field(MODEL_RENDERER, "rotateAngleZ"));
		textureWidth = findField(partClass, symbols.field(MODEL_RENDERER, "textureWidth"));
		textureHeight = findField(partClass, symbols.field(MODEL_RENDERER, "textureHeight"));
		textureOffsetX = findField(partClass, symbols.field(MODEL_RENDERER, "textureOffsetX"));
		textureOffsetY = findField(partClass, symbols.field(MODEL_RENDERER, "textureOffsetY"));
		showModel = findField(partClass, symbols.field(MODEL_RENDERER, "showModel"));
		hidden = findField(partClass, symbols.field(MODEL_RENDERER, "isHidden"));
		mirror = findField(partClass, symbols.field(MODEL_RENDERER, "mirror"));

		if (bodyField == null || playerField == null || rpX == null || rpY == null || rpZ == null
			|| angleX == null || angleY == null || angleZ == null || textureOffsetX == null
			|| textureOffsetY == null) {
			throw new IllegalStateException("missing model members");
		}

		Object model = modelOf(renderer);
		if (model == null) {
			throw new IllegalStateException("renderer has no model yet");
		}

		buildRig(model);
	}

	/**
	 * The player model the renderer is drawing: through the accessor when the
	 * client has one, otherwise through the field that holds it.
	 */
	private static Object modelOf(Object renderer) throws Exception {
		if (rendererModel != null) {
			return rendererModel.invoke(renderer);
		}
		return rendererModelField == null ? null : rendererModelField.get(renderer);
	}

	/**
	 * LWJGL's GL11 class, however it is reached from the game's loader.
	 */
	private static Class<?> loadGl11(ClassLoader loader) {
		try {
			return Class.forName("org.lwjgl.opengl.GL11", false, loader);
		} catch (Throwable missing) {
			// The launch wrapper of Forge does not always expose LWJGL to the
			// game loader; the agent's own loader sees the same jar.
		}
		try {
			return Class.forName("org.lwjgl.opengl.GL11", false, WingHookLegacy.class.getClassLoader());
		} catch (Throwable missing) {
			return null;
		}
	}

	private static final String CHANNEL_ENTITY = "net.minecraft.entity.Entity";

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
					// Declared on a parent.
				}
			}
		}
		return null;
	}

	private static boolean matchesName(Method method, String names) {
		if (names == null) {
			return false;
		}
		for (String candidate : names.split("\\|")) {
			if (method.getName().equals(candidate)) {
				return true;
			}
		}
		return false;
	}

	private static Reflect.Call addBoxCall(Class<?> partClass, String names) {
		Reflect.Call fallback = null;
		for (Class<?> type = partClass; type != null; type = type.getSuperclass()) {
			for (Method method : type.getDeclaredMethods()) {
				Class<?>[] parameters = method.getParameterTypes();
				if (parameters.length != 7
					|| parameters[0] != float.class || parameters[1] != float.class
					|| parameters[2] != float.class || parameters[3] != int.class
					|| parameters[4] != int.class || parameters[5] != int.class
					|| parameters[6] != float.class) {
					continue;
				}
				Reflect.accessible(method);
				if (matchesName(method, names)) {
					return Reflect.Call.of(method);
				}
				if (fallback == null) {
					fallback = Reflect.Call.of(method);
				}
			}
		}
		return fallback;
	}

	private static Reflect.Call addChildCall(Class<?> partClass, String names) {
		Reflect.Call fallback = null;
		for (Class<?> type = partClass; type != null; type = type.getSuperclass()) {
			for (Method method : type.getDeclaredMethods()) {
				Class<?>[] parameters = method.getParameterTypes();
				if (Modifier.isStatic(method.getModifiers()) || parameters.length != 1
					|| parameters[0] != partClass) {
					continue;
				}
				Reflect.accessible(method);
				if (matchesName(method, names)) {
					return Reflect.Call.of(method);
				}
				if (fallback == null) {
					fallback = Reflect.Call.of(method);
				}
			}
		}
		return fallback;
	}

	private static Object newPart(Object model, float rpXValue, float rpYValue, float rpZValue)
		throws Exception {
		Object part = partCtor != null
			? partCtor.newInstance(model)
			: partCtorSized.newInstance(model, Integer.valueOf(64), Integer.valueOf(64));
		// The wing atlas is authored in a 64x64 UV space (the shipped 128x128 image
		// covers the same 0..1 range), so every box's unwrap has to be divided by
		// 64 on both axes. A 64x32 texture height puts the UVs of the lower plates
		// past the end of the atlas, where the artwork is transparent.
		if (textureWidth != null) {
			textureWidth.setFloat(part, 64.0F);
		}
		if (textureHeight != null) {
			textureHeight.setFloat(part, 64.0F);
		}
		if (showModel != null) {
			showModel.setBoolean(part, true);
		}
		if (hidden != null) {
			hidden.setBoolean(part, false);
		}
		rpX.setFloat(part, rpXValue);
		rpY.setFloat(part, rpYValue);
		rpZ.setFloat(part, rpZValue);
		return part;
	}

	private static void box(
		Object part,
		float x,
		float y,
		float z,
		int sizeX,
		int sizeY,
		int sizeZ,
		float growZ
	) throws Exception {
		addBox.invoke(
			part,
			Float.valueOf(x),
			Float.valueOf(y),
			Float.valueOf(z),
			Integer.valueOf(sizeX),
			Integer.valueOf(sizeY),
			Integer.valueOf(sizeZ),
			Float.valueOf(growZ)
		);
	}

	/**
	 * Adds one box to a plate as its own child part.
	 *
	 * A part unwraps every box it holds from its single texture offset, while the
	 * wing atlas gives each box of a plate its own spot. Carrying the box on a
	 * part with no rotation of its own keeps the plate's hinge untouched and gives
	 * the box its atlas offset. The mirror flag is read while the box is added, so
	 * it is set on the box's part before the box exists.
	 */
	private static void boxPart(
		Object model,
		Object plate,
		boolean mirrored,
		int atlasU,
		int atlasV,
		float x,
		float y,
		float z,
		int sizeX,
		int sizeY,
		int sizeZ,
		float growZ
	) throws Exception {
		Object part = newPart(model, 0.0F, 0.0F, 0.0F);
		setMirror(part, mirrored);
		textureOffsetX.setInt(part, atlasU);
		textureOffsetY.setInt(part, atlasV);
		box(part, x, y, z, sizeX, sizeY, sizeZ, growZ);
		addChild.invoke(plate, part);
	}

	private static void buildRig(Object model) throws Exception {
		rightPlates = new Object[3];
		leftPlates = new Object[3];

		Object right = buildSide(model, false, rightPlates);
		Object left = buildSide(model, true, leftPlates);

		wingsRoot = newPart(model, 0.0F, SHOULDER_DROP, BACK_OFFSET);
		addChild.invoke(wingsRoot, right);
		addChild.invoke(wingsRoot, left);
	}

	private static Object buildSide(Object model, boolean growsLeft, Object[] plates) throws Exception {
		float p1 = growsLeft ? 1.0F : -1.0F;

		Object third = newPart(model, p1 * 6.0F, 0.0F, 0.0F);
		boxPart(model, third, growsLeft, 20, 6, originX(growsLeft, 6.0F), -0.5F, -0.5F, 6, 1, 1, 0.0F);
		boxPart(model, third, growsLeft, 0, 28, originX(growsLeft, 6.0F), 0.5F, -0.5F, 6, 11, 1, THIN);

		Object second = newPart(model, p1 * 7.0F, 0.0F, 0.0F);
		boxPart(model, second, growsLeft, 20, 3, originX(growsLeft, 6.0F), -0.5F, -0.5F, 6, 1, 1, 0.0F);
		boxPart(model, second, growsLeft, 0, 14, originX(growsLeft, 7.0F), 0.5F, -0.5F, 7, 12, 1, THIN);
		boxPart(model, second, growsLeft, 20, 18, originX(growsLeft, 6.0F), 0.5F, -0.95F, 6, 7, 1, THIN);
		boxPart(model, second, growsLeft, 40, 0, -0.5F, -2.5F, -0.5F, 1, 2, 1, 0.0F);
		addChild.invoke(second, third);

		Object first = newPart(model, 0.0F, 0.0F, 0.0F);
		boxPart(model, first, growsLeft, 20, 0, originX(growsLeft, 7.0F), -0.5F, -0.5F, 7, 1, 1, 0.0F);
		boxPart(model, first, growsLeft, 0, 0, originX(growsLeft, 8.0F), 0.5F, -0.5F, 8, 12, 1, THIN);
		boxPart(model, first, growsLeft, 20, 10, originX(growsLeft, 7.0F), 0.5F, -0.95F, 7, 6, 1, THIN);
		addChild.invoke(first, second);

		plates[0] = first;
		plates[1] = second;
		plates[2] = third;

		Object hinge = newPart(model, growsLeft ? HINGE_SPREAD : -HINGE_SPREAD, 0.0F, 0.0F);
		addChild.invoke(hinge, first);
		return hinge;
	}

	private static void setMirror(Object part, boolean mirrored) {
		if (mirror == null) {
			return;
		}
		try {
			mirror.setBoolean(part, mirrored);
		} catch (Throwable ignored) {
			// A part without a mirror flag draws unmirrored; the geometry is unchanged.
		}
	}

	private static float originX(boolean growsLeft, float width) {
		return growsLeft ? 0.0F : -width;
	}

	private static void poseSide(Object[] plates, float sign, float open, float time, float speed)
		throws Exception {
		float phase = time * 3.0F * speed;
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
			angleX.setFloat(part, 0.0F);
			angleY.setFloat(part, (float) Math.toRadians(sign * yaw[index]));
			angleZ.setFloat(part, (float) Math.toRadians(sign * roll[index]));
		}
	}

	private static float lerp(float from, float to, float amount) {
		return from + (to - from) * amount;
	}

	private static float wave(float x) {
		return (float) Math.sin(x + 0.4F * (float) Math.sin(x));
	}

	private static void logOnce() {
		Log.info("Skin/Cape/Wings Renderer Initialized: " + MODEL_RENDERER + " wing rig (legacy immediate model)");
		Log.info("Player Renderer Attached");
	}
}
