package com.blockium.agent;

import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Substitutes the wardrobe's textures into the values the game is about to use.
 *
 * Where the substitution lands depends on the game generation, but what it does
 * never does: the texture the game would have drawn is replaced by the one chosen
 * in Blockium, and everything else - the player's own skin, their Mojang cape,
 * their arm model - stays as the game resolved it.
 *
 * Every texture created here asks for nearest-neighbour filtering, because the
 * game otherwise applies its own linear filter to an image it did not recognise
 * as pixel art. That single call is what keeps a Blockium cape crisp instead of
 * blurred.
 *
 * This class, and each entry point below it, is public on purpose: the game is
 * loaded by a modding loader in a module of its own, and a package-private hook
 * would fail the access check the moment a patched accessor called it.
 */
public final class SkinHook {
	static final String PLAYER_SKIN = "net.minecraft.client.resources.PlayerSkin";
	static final String PLAYER_SKIN_26 = "net.minecraft.world.entity.player.PlayerSkin";
	static final String ASSET_TEXTURE = "net.minecraft.core.ClientAsset$Texture";
	static final String ASSET_RESOURCE_TEXTURE = "net.minecraft.core.ClientAsset$ResourceTexture";
	static final String IDENTIFIER = "net.minecraft.resources.Identifier";
	private static final String CLIENT = "net.minecraft.client.Minecraft";
	private static final String TEXTURES = "net.minecraft.client.renderer.texture.TextureManager";
	private static final String ABSTRACT_TEXTURE = "net.minecraft.client.renderer.texture.AbstractTexture";
	private static final String DYNAMIC_TEXTURE = "net.minecraft.client.renderer.texture.DynamicTexture";
	private static final String NATIVE_IMAGE = "com.mojang.blaze3d.platform.NativeImage";

	private static Symbols symbols;
	private static Look.Source source;

	private static Class<?> locationClass;
	private static Class<?> assetTextureClass;
	private static Class<?> abstractTextureClass;
	private static Class<?> clientClass;
	private static Class<?> dynamicTextureClass;
	private static Class<?> nativeImageClass;

	private static Reflect.Call clientInstance;
	private static Reflect.Call setFilter;
	private static Reflect.Call nativeImageRead;
	private static Reflect.Call imageIoRead;
	private static String playerField;
	private static Field playerFieldHandle;
	private static LocationFactory locationFactory;
	private static AssetFactory assetFactory;
	private static Registrar registrar;

	private static Object client;
	private static Object textureManager;

	private static final Map<String, Object> CACHED = new HashMap<String, Object>();
	private static final Map<String, Boolean> COMPLAINED = new HashMap<String, Boolean>();

	private SkinHook() {
	}
	public static void init(Config config, Symbols table) {
		symbols = table;
		source = new Look.Source(config.look());
		RemoteLooks.start(config.site());
	}

	/**
	 * Prepares the hook when the game, not the agent, is the one that loaded it.
	 *
	 * Vanilla, Forge and NeoForge let a game class link to the agent's own classes,
	 * so `init` has already run by the time a hook is called. Fabric does not: its
	 * loader keeps the agent jar off the game classpath, so the copy of this class
	 * the game links to is a second one that the agent never initialised. It reads
	 * the same system properties and the same name table, so it can prepare itself
	 * and behave identically.
	 */
	private static boolean ensure() {
		if (symbols != null) {
			return source != null;
		}

		synchronized (SkinHook.class) {
			if (symbols != null) {
				return source != null;
			}

			Config config = Config.load();
			if (!config.hasLook()) {
				return false;
			}

			try {
				symbols = config.hasMappings()
					? Symbols.load(java.nio.file.Paths.get(config.mappings()))
					: Symbols.identity();
				source = new Look.Source(config.look());
				RemoteLooks.start(config.site());
				Log.info(
					"Cosmetic Engine Initialized in the game's own class loader ("
						+ config.namespace() + " names)"
				);
				return true;
			} catch (Throwable error) {
				Log.warn("could not prepare the cosmetics in the game's loader: " + error);
				return false;
			}
		}
	}

	/**
	 * The skin, cape and arm model, for a game that exposes all three as one value.
	 */
	public static Object replace(Object skin, Object player) {
		try {
			if (!resolve(player)) {
				return skin;
			}
			Look look = lookForEntity(player);
			if (look == null || (!look.hasSkin() && !look.hasCape())) {
				return skin;
			}

			return rebuild(skin, look);
		} catch (Throwable error) {
			complain("skin", error);
			return skin;
		}
	}

	/**
	 * The skin texture, for a game that exposes a texture per accessor.
	 */
	public static Object replaceSkin(Object original, Object player) {
		try {
			if (!resolve(player)) {
				return original;
			}
			Look look = lookForEntity(player);
			if (look == null || !look.hasSkin()) {
				return original;
			}

			return texture("skin", look.skin(), original);
		} catch (Throwable error) {
			complain("skin texture", error);
			return original;
		}
	}

	public static Object replaceCape(Object original, Object player) {
		try {
			if (!resolve(player)) {
				return original;
			}
			Look look = lookForEntity(player);
			if (look == null || !look.hasCape()) {
				return original;
			}

			return texture("cape", look.cape(), original);
		} catch (Throwable error) {
			complain("cape", error);
			return original;
		}
	}

	/**
	 * The arm model name, for a game that switches arms with a string.
	 */
	public static Object replaceModel(Object original, Object player) {
		try {
			if (!resolve(player)) {
				return original;
			}
			Look look = lookForEntity(player);
			if (look == null) {
				return original;
			}

			return look.slim() ? "slim" : "default";
		} catch (Throwable error) {
			complain("arm model", error);
			return original;
		}
	}

	/**
	 * Whether a cape is loaded, for a game that gates cape rendering on it.
	 *
	 * Without this the cape would only draw for a player who already has a Mojang
	 * cape, which is exactly the player who does not need a Blockium one.
	 */
	public static boolean hasCape(boolean original, Object player) {
		try {
			if (!resolve(player)) {
				return original;
			}
			Look look = lookForEntity(player);
			if (look == null || !look.hasCape()) {
				return original;
			}

			return true;
		} catch (Throwable error) {
			complain("cape state", error);
			return original;
		}
	}

	static Look look() {
		if (source == null && !ensure()) {
			return null;
		}

		return source.current();
	}

	/**
	 * The look to draw for a player entity the game is rendering.
	 *
	 * The client's own player always uses the local look file, compared by
	 * identity so it works even before a name is available. Every other player
	 * is looked up by the account name on their game profile, which is what
	 * lets the launcher show other Blockium users' skins, capes and wings.
	 */
	static Look lookForEntity(Object player) {
		if (player == null) {
			return null;
		}

		boolean local = false;
		try {
			if (resolve(player)) {
				local = isLocalPlayer(player);
			}
		} catch (Throwable ignored) {
			// A player whose local identity cannot be checked is still looked up
			// by name below.
		}

		if (local) {
			Look own = look();
			if (own != null) {
				return own;
			}
		}

		return lookForName(playerName(player));
	}

	/**
	 * The look that belongs to a player name: the local look when the name is
	 * the local account's, otherwise the one published to Blockium.
	 */
	static Look lookForName(String name) {
		if (name == null || name.isEmpty()) {
			return null;
		}

		Look local = look();
		if (local != null && local.matches(name)) {
			return local;
		}

		return RemoteLooks.look(name);
	}

	private static Reflect.Call profileGetter;
	private static Reflect.Call profileName;
	private static boolean profileResolved;

	/**
	 * The account name on a player entity, reached through the game profile.
	 *
	 * The profile accessor is found by shape - a no-argument method returning
	 * `com.mojang.authlib.GameProfile` - because its name differs between
	 * versions and loaders while the profile type has been the same since 1.8.
	 */
	static String playerName(Object player) {
		if (player == null) {
			return null;
		}

		try {
			if (!profileResolved) {
				profileResolved = true;
				ClassLoader loader = player.getClass().getClassLoader();
				Class<?> profile = null;
				try {
					profile = Class.forName("com.mojang.authlib.GameProfile", false, loader);
				} catch (Throwable missing) {
					try {
						profile = Class.forName(
							"com.mojang.authlib.GameProfile", false,
							SkinHook.class.getClassLoader()
						);
					} catch (Throwable alsoMissing) {
						profile = null;
					}
				}
				if (profile != null) {
					profileGetter = Reflect.shape(player.getClass(), false, profile);
					profileName = Reflect.method(profile, "getName", 0);
				}
			}

			if (profileGetter == null || profileName == null) {
				return null;
			}

			Object profile = profileGetter.invoke(player);
			if (profile == null) {
				return null;
			}
			Object name = profileName.invoke(profile);
			return name instanceof String ? (String) name : null;
		} catch (Throwable error) {
			return null;
		}
	}

	/**
	 * The name table this copy of the hook was prepared with, for the wing hook.
	 */
	static Symbols symbolsTable() {
		if (source == null) {
			ensure();
		}

		return symbols;
	}

	/**
	 * Resolves the game classes against a game object, for the wing hook.
	 */
	static boolean prepare(Object gameObject) {
		return resolve(gameObject);
	}

	/**
	 * Whether the identifier type has been resolved yet.
	 */
	static Class<?> locationClass() {
		return locationClass;
	}

	/**
	 * A registered texture for a texture role, or null when the payload is absent.
	 */
	static Object textureFor(String role, byte[] bytes) throws Exception {
		return texture(role, bytes, null);
	}

	/**
	 * Whether this player is the one the wardrobe belongs to.
	 *
	 * Applying the look to every player would turn a server into a hall of mirrors,
	 * so the client's own player is compared by identity. `LocalPlayer` extends the
	 * class the accessor belongs to, so the comparison is also true when the game
	 * asks through the superclass.
	 */
	private static boolean isLocalPlayer(Object player) throws Exception {
		if (client == null) {
			client = clientInstance.invoke(null);
			if (client == null) {
				return false;
			}
		}

		if (playerFieldHandle == null) {
			playerFieldHandle = Reflect.findField(clientClass, playerField);
			if (playerFieldHandle == null) {
				return false;
			}
		}

		return playerFieldHandle.get(client) == player;
	}

	/**
	 * Resolves the game classes and members the hook uses.
	 *
	 * The class loader comes from the player object rather than from the agent:
	 * Fabric and NeoForge load Minecraft in their own loader, and a name resolved
	 * in the agent's loader would refer to nothing.
	 */
	static boolean resolve(Object player) {
		if (locationClass != null) {
			return true;
		}

		// Under Fabric the game links to its own copy of this class, which the
		// agent never initialised, so the table is read here before any lookup
		// touches it. Without this every hook failed with a null `symbols` until
		// the wing hook happened to run `ensure()` a few seconds later.
		if (symbols == null && !ensure()) {
			return false;
		}

		ClassLoader loader = player == null ? null : player.getClass().getClassLoader();
		if (loader == null) {
			loader = SkinHook.class.getClassLoader();
		}

		locationClass = Reflect.load(symbols, loader, HookTargets.LOCATION_LEGACY);
		if (locationClass == null) {
			locationClass = Reflect.load(symbols, loader, HookTargets.LOCATION);
		}
		if (locationClass == null) {
			locationClass = Reflect.load(symbols, loader, HookTargets.IDENTIFIER);
		}
		abstractTextureClass = Reflect.load(symbols, loader, ABSTRACT_TEXTURE);
		clientClass = Reflect.load(symbols, loader, CLIENT);
		dynamicTextureClass = Reflect.load(symbols, loader, DYNAMIC_TEXTURE);
		nativeImageClass = Reflect.load(symbols, loader, NATIVE_IMAGE);

		// A client whose skin carries textures as assets answers to this class; one
		// with older internals simply does not have it.
		if (locationClass != null) {
			assetTextureClass = Reflect.load(symbols, loader, ASSET_TEXTURE);
			if (assetTextureClass != null) {
				Class<?> resourceTexture = Reflect.load(symbols, loader, ASSET_RESOURCE_TEXTURE);
				assetFactory = AssetFactory.of(resourceTexture, locationClass);
			}
		}

		if (locationClass == null || clientClass == null || dynamicTextureClass == null) {
			complain("classes", new IllegalStateException("missing game classes"));
			return false;
		}

		clientInstance = Reflect.singleton(clientClass);
		playerField = playerFieldName();

		locationFactory = LocationFactory.of(locationClass, identifierFactoryName());

		if (abstractTextureClass != null) {
			setFilter = Reflect.method(
				abstractTextureClass,
				symbols.method(ABSTRACT_TEXTURE, "setFilter"),
				boolean.class,
				boolean.class
			);

			if (setFilter == null) {
				// 1.8 to 1.12 expose the same filter switch as `setBlurMipmap`.
				setFilter = Reflect.method(
					abstractTextureClass,
					symbols.method(ABSTRACT_TEXTURE, "setBlurMipmap"),
					boolean.class,
					boolean.class
				);
			}
		}

		if (nativeImageClass != null) {
			nativeImageRead = Reflect.method(
				nativeImageClass,
				symbols.method(NATIVE_IMAGE, "read"),
				InputStream.class
			);

			if (nativeImageRead == null) {
				// `read` has several overloads and a client that renames members
				// per descriptor names each one separately, so the table's single
				// name can belong to the buffer overload instead of the stream one.
				nativeImageRead = Reflect.shape(
					nativeImageClass,
					true,
					nativeImageClass,
					InputStream.class
				);
			}
		}

		if (nativeImageRead == null) {
			imageIoRead = Reflect.method(
				javax.imageio.ImageIO.class,
				"read",
				InputStream.class
			);
		}

		if (clientInstance == null || playerField == null || locationFactory == null
			|| (nativeImageRead == null && imageIoRead == null)) {
			complain("members", new IllegalStateException("missing game members"));
			return false;
		}

		return true;
	}

	/**
	 * The name of the static factory that builds an identifier, if this client has
	 * one under either of the names the versions gave it.
	 */
	private static String identifierFactoryName() {
		String modern = symbols.method(HookTargets.IDENTIFIER, "fromNamespaceAndPath");
		if (modern != null) {
			return modern;
		}
		return symbols.method(HookTargets.LOCATION, "fromNamespaceAndPath");
	}

	/**
	 * The field holding the local player, under the name the client uses.
	 *
	 * `player` from 1.13 and `thePlayer` before that; both point at the same
	 * value, and asking for the one the client has avoids a version switch.
	 */
	private static String playerFieldName() {
		String modern = symbols.field(CLIENT, "player");
		return modern != null ? modern : symbols.field(CLIENT, "thePlayer");
	}

	/**
	 * Creates a game identifier, however the client's version spells that.
	 *
	 * The way to build one changed twice: `new ResourceLocation(namespace, path)`
	 * until 1.20, a static `of` factory alongside it, and `fromNamespaceAndPath`
	 * from 1.21 with the constructor made private. Resolving by shape instead of
	 * by a single name is what lets one agent cover all of them.
	 */
	private interface LocationFactory {
		Object create(String namespace, String path) throws Exception;

		static LocationFactory of(Class<?> type, String namedMethod) {
			Reflect.Call named = namedMethod == null ? null : Reflect.method(
				type,
				namedMethod,
				String.class,
				String.class
			);
			if (named != null) {
				return (namespace, path) -> named.invoke(null, namespace, path);
			}

			// A public two-string factory, under whatever name the client uses.
			for (Method method : type.getDeclaredMethods()) {
				if (!java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
					continue;
				}
				Class<?>[] parameters = method.getParameterTypes();
				if (parameters.length == 2 && parameters[0] == String.class
					&& parameters[1] == String.class && type.isAssignableFrom(method.getReturnType())) {
					Reflect.accessible(method);
					return (namespace, path) -> method.invoke(null, namespace, path);
				}
			}

			// The last resort is the constructor, which older clients keep public.
			Constructor<?> constructor = Reflect.constructor(type, String.class, String.class);
			if (constructor != null) {
				return (namespace, path) -> constructor.newInstance(namespace, path);
			}

			return null;
		}
	}

	/**
	 * Builds a new skin from the game's own, changing only what the wardrobe set.
	 *
	 * `PlayerSkin` is a record, so its components are read generically: the first
	 * two texture components are the skin and the cape, the two-constant enum is
	 * the arm model, and the rest - the elytra, the secure flag - is carried over
	 * untouched.
	 *
	 * The texture component is an identifier up to 1.21.8 and a client asset from
	 * 1.21.9, which is decided from the component's own type rather than from the
	 * version, so the same code covers both.
	 */
	private static Object rebuild(Object skin, Look look) throws Exception {
		Class<?> skinClass = skin.getClass();
		Method[] components = Records.accessors(skinClass);
		if (components.length == 0) {
			return skin;
		}

		Object[] values = new Object[components.length];
		for (int index = 0; index < components.length; index++) {
			values[index] = components[index].invoke(skin);
		}

		int slot = 0;
		for (int index = 0; index < components.length; index++) {
			Class<?> type = components[index].getReturnType();

			if (assetTextureClass != null && assetTextureClass.isAssignableFrom(type)) {
				int position = slot++;

				if (position == 0 && look.hasSkin()) {
					values[index] = applied("skin", look.skin(), values[index], true);
				} else if (position == 1 && look.hasCape()) {
					values[index] = applied("cape", look.cape(), values[index], true);
				}
				continue;
			}

			if (type == locationClass) {
				int position = slot++;

				if (position == 0 && look.hasSkin()) {
					values[index] = applied("skin", look.skin(), values[index], false);
				} else if (position == 1 && look.hasCape()) {
					values[index] = applied("cape", look.cape(), values[index], false);
				}
				continue;
			}

			if (type.isEnum() && type.getEnumConstants() != null
				&& type.getEnumConstants().length == 2) {
				values[index] = armModel(type, look.slim());
			}
		}

		Constructor<?> constructor = Reflect.constructor(skinClass, components.length);
		if (constructor == null) {
			return skin;
		}

		return constructor.newInstance(values);
	}

	/**
	 * Picks the slim or classic arm model from the game's own enum.
	 *
	 * The constants are identified by the text each one carries, not by its
	 * position or its obfuscated name: the game stores `slim` and `default` in a
	 * field of the constant, and that text survives both obfuscation and the
	 * readable namespace a modding loader gives it.
	 */
	private static Object armModel(Class<?> type, boolean slim) {
		Object[] constants = type.getEnumConstants();
		String wanted = slim ? "slim" : "default";

		for (Object constant : constants) {
			if (wanted.equalsIgnoreCase(carriedText(constant))) {
				return constant;
			}
		}

		return constants[slim ? 0 : 1];
	}

	/**
	 * The text an enum constant carries in its own String field.
	 */
	private static String carriedText(Object constant) {
		String name = ((Enum<?>) constant).name();
		if ("SLIM".equals(name)) {
			return "slim";
		}
		if ("WIDE".equals(name)) {
			return "default";
		}

		for (Field field : constant.getClass().getDeclaredFields()) {
			if (field.getType() != String.class) {
				continue;
			}

			try {
				field.setAccessible(true);
				Object value = field.get(constant);
				if (value instanceof String) {
					return (String) value;
				}
			} catch (Throwable ignored) {
				// A constant that hides its text falls through to the ordinal.
			}
		}

		return null;
	}

	/**
	 * Turns a base64 payload into the value a skin component expects.
	 *
	 * Until 1.21 that value is the texture's identifier. From 26 the game no
	 * longer stores identifiers in `PlayerSkin`: each component is a
	 * `ClientAsset$Texture`, and a `ClientAsset$ResourceTexture` wraps the
	 * identifier. Both wrap the same registered texture, so only the last step
	 * differs.
	 */
	private static Object applied(String role, byte[] bytes, Object original, boolean assets)
		throws Exception {
		Object identifier = texture(role, bytes, null);
		if (identifier == null) {
			return original;
		}

		if (!assets) {
			return identifier;
		}

		Object asset = assetFactory == null ? null : assetFactory.create(identifier);
		if (asset == null) {
			complain("client asset", new IllegalStateException("no resource texture"));
			return original;
		}

		return asset;
	}

	/**
	 * Builds the asset wrapper a 26 client stores instead of a bare identifier.
	 */
	private interface AssetFactory {
		Object create(Object identifier) throws Exception;

		static AssetFactory of(Class<?> type, Class<?> identifierType) {
			// The two-argument form must win. The single-argument one is not
			// "id only": it derives the draw path from the asset id as
			// `textures/<path>.png`, which no registered dynamic texture answers
			// to, and the game then draws the missing-texture checkerboard. The
			// registered texture is both the asset id and the draw path.
			Constructor<?> paired = Reflect.constructor(type, identifierType, identifierType);
			if (paired != null) {
				return (identifier) -> paired.newInstance(identifier, identifier);
			}

			Constructor<?> single = Reflect.constructor(type, identifierType);
			if (single != null) {
				return (identifier) -> single.newInstance(identifier);
			}

			return null;
		}
	}

	/**
	 * Turns a base64 payload into a registered game texture.
	 *
	 * The identifier is derived from the payload, so a texture is registered once
	 * per distinct image and the same saved wardrobe reuses the same identifier
	 * instead of allocating a new texture on every call. That matters because the
	 * game asks for a skin on every frame it draws the player.
	 */
	private static Object texture(String role, byte[] bytes, Object original) throws Exception {
		if (bytes == null) {
			return original;
		}

		String key = role + ":" + Integer.toHexString(java.util.Arrays.hashCode(bytes)) + ":" + bytes.length;
		Object cached = CACHED.get(key);
		if (cached != null) {
			return cached;
		}

		if (!resolveTexture()) {
			return original;
		}

		Object image = readImage(bytes);
		if (image == null) {
			Log.warn("could not decode the " + role + " PNG (" + bytes.length + " bytes)");
			return original;
		}

		Object texture = createTexture(image);
		if (texture == null) {
			return original;
		}

		if (setFilter != null) {
			setFilter.invoke(texture, Boolean.FALSE, Boolean.FALSE);
		}

		Object identifier = registrar.register(texture, role + "/" + key.hashCode());
		if (identifier == null) {
			return original;
		}

		// A texture the manager did not keep is drawn as the missing-texture
		// checkerboard, which looks like a texture bug in the wardrobe. Asking the
		// manager for what it holds under that name says which of the two it was.
		Object held = held(identifier);
		if (held != texture) {
			Log.warn(
				"the " + role + " texture " + identifier
					+ " is not the one the manager holds; it would draw as missing"
			);
		} else {
			Log.info(roleLabel(role) + " Texture Loaded: " + identifier);
		}

		CACHED.put(key, identifier);
		return identifier;
	}

	/**
	 * What the texture manager currently holds under an identifier.
	 *
	 * `getTexture` is the game's own lookup, so it answers exactly the question
	 * the renderer will ask. It is not asked for a texture that is missing from
	 * the manager in the first place: that call would make the game register a
	 * resource-backed placeholder and hide the very mismatch this checks for.
	 */
	private static Object held(Object identifier) {
		try {
			Reflect.Call getTexture = Reflect.method(
				textureManager.getClass(),
				symbols.method(TEXTURES, "getTexture"),
				locationClass
			);
			if (getTexture == null) {
				// `getTexture` also has a two-argument overload, which an SRG
				// client names separately from the identifier lookup used here.
				getTexture = Reflect.shape(
					textureManager.getClass(),
					false,
					abstractTextureClass,
					locationClass
				);
			}
			if (getTexture == null) {
				return null;
			}

			return getTexture.invoke(textureManager, identifier);
		} catch (Throwable error) {
			Log.debug("could not read back " + identifier + ": " + error);
			return null;
		}
	}

	/**
	 * Decodes a PNG the way the client's generation does it.
	 *
	 * 1.13 and later read into a `NativeImage`; 1.8 to 1.12 predate that class and
	 * draw from a `BufferedImage`. Choosing the decoder from what the client
	 * actually has is what lets one agent cover both without a version switch.
	 */
	private static Object readImage(byte[] bytes) throws Exception {
		if (nativeImageRead != null) {
			return nativeImageRead.invoke(null, Look.stream(bytes));
		}

		return imageIoRead.invoke(null, Look.stream(bytes));
	}

	/**
	 * Wraps an image in a texture the game's texture manager accepts.
	 *
	 * `DynamicTexture` gained a label parameter in 1.21 and lost the bare image
	 * constructor, so both shapes are tried; a version that offers neither is
	 * reported instead of silently drawing nothing.
	 */
	private static Object createTexture(Object image) {
		if (textureFactory == null) {
			Class<?> imageClass = image.getClass();
			Constructor<?> plain = Reflect.constructor(dynamicTextureClass, imageClass);

			if (plain != null) {
				textureFactory = new PlainDynamicTexture(plain);
			} else {
				Constructor<?> labelled =
					Reflect.constructor(dynamicTextureClass, Supplier.class, imageClass);
				textureFactory = labelled == null ? null : new LabelledDynamicTexture(labelled);
			}

			if (textureFactory == null) {
				complain("dynamic texture", new IllegalStateException("no usable constructor"));
				return null;
			}
		}

		try {
			return textureFactory.create(image);
		} catch (Exception error) {
			complain("dynamic texture", error);
			return null;
		}
	}

	private interface TextureFactory {
		Object create(Object image) throws Exception;
	}

	private static final class PlainDynamicTexture implements TextureFactory {
		private final Constructor<?> constructor;

		private PlainDynamicTexture(Constructor<?> constructor) {
			this.constructor = constructor;
		}

		@Override
		public Object create(Object image) throws Exception {
			return constructor.newInstance(image);
		}
	}

	private static final class LabelledDynamicTexture implements TextureFactory {
		private final Constructor<?> constructor;
		private final Supplier<String> label = new Supplier<String>() {
			@Override
			public String get() {
				return "blockium";
			}
		};

		private LabelledDynamicTexture(Constructor<?> constructor) {
			this.constructor = constructor;
		}

		@Override
		public Object create(Object image) throws Exception {
			return constructor.newInstance(label, image);
		}
	}

	private static TextureFactory textureFactory;

	/**
	 * Reaches the texture manager and the way it accepts a texture, once.
	 *
	 * 1.20.2 and later register a texture under an identifier the caller builds;
	 * older clients build the identifier themselves from a name. Trying the modern
	 * shape first and falling back keeps one agent working on both.
	 */
	private static boolean resolveTexture() {
		if (registrar != null) {
			return true;
		}

		if (client == null) {
			try {
				client = clientInstance.invoke(null);
			} catch (Exception error) {
				complain("client", error);
				return false;
			}
		}

		if (client == null) {
			return false;
		}

		try {
			Reflect.Call getTextureManager = Reflect.method(
				clientClass,
				symbols.method(CLIENT, "getTextureManager"),
				0
			);
			if (getTextureManager == null) {
				complain("texture manager", new IllegalStateException("no accessor"));
				return false;
			}

			textureManager = getTextureManager.invoke(client);
			if (textureManager == null) {
				return false;
			}

			if (abstractTextureClass != null && locationFactory != null) {
				Reflect.Call register = Reflect.method(
					textureManager.getClass(),
					symbols.method(TEXTURES, "register"),
					locationClass,
					abstractTextureClass
				);

				if (register == null) {
					// `register` is also the legacy name-to-texture overload on
					// 1.17–1.20 clients, and an SRG client names the two
					// separately; the identifier form is the one with this shape.
					register = Reflect.shape(
						textureManager.getClass(),
						false,
						void.class,
						locationClass,
						abstractTextureClass
					);
				}

				if (register != null) {
					registrar = new ModernRegistrar(textureManager, register, locationFactory);
					Log.info("Skin/Cape Provider Initialized: " + TEXTURES + ".register");
					return true;
				}
			}

			Reflect.Call dynamicLocation = Reflect.method(
				textureManager.getClass(),
				symbols.method(TEXTURES, "getDynamicTextureLocation"),
				String.class,
				dynamicTextureClass
			);

			if (dynamicLocation == null) {
				dynamicLocation = Reflect.shape(
					textureManager.getClass(),
					false,
					locationClass,
					String.class,
					dynamicTextureClass
				);
			}

			if (dynamicLocation != null) {
				registrar = new LegacyRegistrar(textureManager, dynamicLocation);
				Log.info("Skin/Cape Provider Initialized: " + TEXTURES + ".getDynamicTextureLocation");
				return true;
			}
		} catch (Exception error) {
			complain("texture manager", error);
			return false;
		}

		complain("texture register", new IllegalStateException("no way to register a texture"));
		return false;
	}

	/**
	 * Registers a texture and returns the identifier the game will draw from.
	 */
	private interface Registrar {
		Object register(Object texture, String name) throws Exception;
	}

	private static final class ModernRegistrar implements Registrar {
		private final Object manager;
		private final Reflect.Call register;
		private final LocationFactory locations;

		private ModernRegistrar(Object manager, Reflect.Call register, LocationFactory locations) {
			this.manager = manager;
			this.register = register;
			this.locations = locations;
		}

		@Override
		public Object register(Object texture, String name) throws Exception {
			Object identifier = locations.create("blockium", name);
			register.invoke(manager, identifier, texture);
			return identifier;
		}
	}

	private static final class LegacyRegistrar implements Registrar {
		private final Object manager;
		private final Reflect.Call dynamicLocation;

		private LegacyRegistrar(Object manager, Reflect.Call dynamicLocation) {
			this.manager = manager;
			this.dynamicLocation = dynamicLocation;
		}

		@Override
		public Object register(Object texture, String name) throws Exception {
			return dynamicLocation.invoke(manager, "blockium/" + name, texture);
		}
	}

	/**
	 * The wardrobe name of a texture role, for the log.
	 */
	private static String roleLabel(String role) {
		if ("skin".equals(role)) {
			return "Skin";
		}
		if ("cape".equals(role)) {
			return "Cape";
		}
		return "Wings";
	}

	private static void complain(String where, Throwable error) {		if (COMPLAINED.put(where, Boolean.TRUE) != null) {
			return;
		}

		Log.warn("could not apply the " + where + ": " + error);
	}
}
