package com.blockium.agent;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Reflection helpers that do not depend on the client's naming.
 *
 * The agent cannot compile against Minecraft: the same source would have to be
 * built once per loader and once per version, which is exactly what the agent
 * exists to avoid. Everything is reached through `java.lang.reflect`, using the
 * name the launcher resolved plus the shape of the member.
 *
 * Matching on shape, and not only on name, is what makes this survive versions
 * that reuse one short obfuscated name for many overloads: `NativeImage` alone
 * has five methods called `a` that take one argument in 1.21.8.
 */
final class Reflect {
	private Reflect() {
	}

	/**
	 * The class a name in the table refers to, loaded by the game's loader.
	 *
	 * Using the loader of a game object rather than the agent's own is essential
	 * under Fabric, where Minecraft classes live in a different class loader.
	 */
	static Class<?> load(Symbols symbols, ClassLoader loader, String official) {
		String name = symbols.internalName(official).replace('/', '.');

		try {
			return Class.forName(name, false, loader);
		} catch (Throwable missing) {
			return null;
		}
	}

	/**
	 * A wrapper around a resolved method, so callers can pass arguments without
	 * knowing the declared types.
	 *
	 * Accessibility is set once, when the method is found: this wrapper sits on the
	 * render path, where the game asks for a player's skin on every frame.
	 */
	static final class Call {
		private final Method method;

		private Call(Method method) {
			this.method = method;
			// A client that runs its game code in a named module may export the
			// class without opening its package, and an open package is what
			// `setAccessible` needs. Public members stay invokable all the same, so
			// a refusal here is not fatal and is not allowed to become one.
			try {
				this.method.setAccessible(true);
			} catch (RuntimeException refused) {
				// The call is still attempted; only a truly private member fails.
			}
		}

		Object invoke(Object target, Object... arguments) throws Exception {
			return method.invoke(target, arguments);
		}

		int arity() {
			return method.getParameterTypes().length;
		}

		boolean same(Call other) {
			return other != null && method.equals(other.method);
		}

		String describe() {
			return method.getDeclaringClass().getName() + "." + method.getName();
		}

		static Call of(Method method) {
			return new Call(method);
		}
	}

	/**
	 * Finds a method by name and the exact parameter types.
	 *
	 * This is the only safe way to reach an overload: an obfuscated class often
	 * has a dozen methods with the same name and arity, and picking the first one
	 * would pass an `InputStream` where a `ByteBuffer` is expected.
	 *
	 * A name may list alternatives separated by `|`, because a Forge client of the
	 * 1.17 era answers to the SRG name while a NeoForge client of the same era
	 * answers to the readable one. Each is tried in turn.
	 */
	static Call method(Class<?> owner, String name, Class<?>... parameters) {
		if (owner == null || name == null) {
			return null;
		}

		for (String alternative : name.split("\\|")) {
			Method match = find(owner, alternative, parameters, true);
			if (match == null) {
				match = find(owner, alternative, parameters, false);
			}

			if (match != null) {
				return new Call(match);
			}
		}

		return null;
	}

	/**
	 * Finds a method by name and arity, for members whose parameter types are
	 * themselves game classes that the agent cannot name.
	 */
	static Call method(Class<?> owner, String name, int arguments) {
		if (owner == null || name == null) {
			return null;
		}

		for (String alternative : name.split("\\|")) {
			for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
				for (Method method : type.getDeclaredMethods()) {
					if (method.getName().equals(alternative)
						&& method.getParameterTypes().length == arguments) {
						accessible(method);
						return new Call(method);
					}
				}
			}
		}

		return null;
	}

	private static Method find(
		Class<?> owner,
		String name,
		Class<?>[] wanted,
		boolean exact
	) {
		for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
			for (Method method : type.getDeclaredMethods()) {
				if (!method.getName().equals(name)) {
					continue;
				}

				Class<?>[] actual = method.getParameterTypes();
				if (actual.length != wanted.length) {
					continue;
				}

				boolean fits = true;
				for (int index = 0; index < actual.length; index++) {
					boolean same = exact
						? actual[index] == wanted[index]
						: actual[index].isAssignableFrom(wanted[index]);
					if (!same) {
						fits = false;
						break;
					}
				}

				if (fits) {
					accessible(method);
					return method;
				}
			}
		}

		return null;
	}

	/**
	 * A no-argument static method that returns an instance of the owner.
	 *
	 * This is how the client singleton is reached: its name differs per namespace
	 * but its shape never does.
	 */
	static Call singleton(Class<?> owner) {
		if (owner == null) {
			return null;
		}

		for (Method method : owner.getMethods()) {
			if (Modifier.isStatic(method.getModifiers())
				&& method.getParameterTypes().length == 0
				&& owner.isAssignableFrom(method.getReturnType())) {
				return new Call(method);
			}
		}

		return null;
	}

	/**
	 * Finds a method by its shape alone, for a client whose table names one
	 * overload of a reused member and misses the ones beside it.
	 *
	 * A client that renames members per descriptor (Forge's SRG) gives each
	 * overload its own name, so the single name a table carries for a readable
	 * member can land on a sibling overload. The shape - static or not, the
	 * return type, the exact parameter types - names the intended method
	 * without knowing what this client calls it. Public methods win over
	 * non-public ones that share the shape, because the public one is the entry
	 * point the game itself calls.
	 */
	static Call shape(Class<?> owner, boolean requireStatic, Class<?> returnType, Class<?>... parameters) {
		if (owner == null) {
			return null;
		}

		Call fallback = null;

		for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
			for (Method method : type.getDeclaredMethods()) {
				if (Modifier.isStatic(method.getModifiers()) != requireStatic) {
					continue;
				}

				if ((method.getModifiers() & (Modifier.ABSTRACT | Modifier.NATIVE)) != 0) {
					continue;
				}

				if (returnType != null && !returnType.isAssignableFrom(method.getReturnType())) {
					continue;
				}

				Class<?>[] actual = method.getParameterTypes();
				if (actual.length != parameters.length) {
					continue;
				}

				boolean fits = true;
				for (int index = 0; index < actual.length; index++) {
					if (actual[index] != parameters[index]) {
						fits = false;
						break;
					}
				}

				if (!fits) {
					continue;
				}

				if (Modifier.isPublic(method.getModifiers())) {
					return new Call(method);
				}

				if (fallback == null) {
					fallback = new Call(method);
				}
			}
		}

		return fallback;
	}

	/**
	 * Reads an instance field by name, regardless of who declared it.
	 */
	static Object field(Object target, String name) throws Exception {
		if (target == null || name == null) {
			return null;
		}

		Field field = findField(target.getClass(), name);
		return field == null ? null : field.get(target);
	}

	/**
	 * The declared field of that name, made accessible.
	 *
	 * Exposed separately because the caller may hold onto it: reading a field
	 * reflectively on the render path costs more than keeping the handle.
	 */
	static Field findField(Class<?> owner, String names) {
		if (owner == null || names == null) {
			return null;
		}

		// A table may list alternatives separated by `|`: a Forge client answers
		// to the SRG field name while a client running readable names keeps the
		// official one. Every alternative is tried, as with methods.
		for (String name : names.split("\\|")) {
			for (Class<?> type = owner; type != null; type = type.getSuperclass()) {
				try {
					Field field = type.getDeclaredField(name);
					try {
						field.setAccessible(true);
					} catch (RuntimeException refused) {
						// A public field in an exported package is still readable; only
						// a private one depends on the package being open.
					}
					return field;
				} catch (NoSuchFieldException ignored) {
					// Keep walking up: the field may be declared on a parent.
				}
			}
		}

		return null;
	}

	/**
	 * The constructor whose parameters are exactly the given types.
	 *
	 * The type list matters: a texture class has both a plain constructor and one
	 * that also takes a label, and picking the wrong one leaves the image
	 * unreachable.
	 */
	static Constructor<?> constructor(Class<?> owner, Class<?>... parameters) {
		if (owner == null) {
			return null;
		}

		for (Constructor<?> constructor : owner.getDeclaredConstructors()) {
			Class<?>[] actual = constructor.getParameterTypes();
			if (actual.length != parameters.length) {
				continue;
			}

			boolean fits = true;
			for (int index = 0; index < actual.length; index++) {
				if (actual[index] != parameters[index]) {
					fits = false;
					break;
				}
			}

			if (fits) {
				accessible(constructor);
				return constructor;
			}
		}

		return null;
	}

	/**
	 * The constructor taking exactly the given number of arguments, used when the
	 * parameter types cannot be named from the agent.
	 */
	static Constructor<?> constructor(Class<?> owner, int arguments) {
		if (owner == null) {
			return null;
		}

		for (Constructor<?> constructor : owner.getDeclaredConstructors()) {
			if (constructor.getParameterTypes().length == arguments) {
				accessible(constructor);
				return constructor;
			}
		}

		return null;
	}

	/**
	 * Makes a member usable from the agent, without insisting on it.
	 *
	 * A client that runs its game code in a named module exports the classes the
	 * agent reaches but may keep their packages closed. `setAccessible` fails there
	 * while the public members it was asked about stay invokable, so a refusal is
	 * swallowed rather than allowed to disable every cosmetic at once.
	 */
	static void accessible(AccessibleObject member) {
		try {
			member.setAccessible(true);
		} catch (RuntimeException refused) {
			// Public members do not need it; private ones will report when used.
		}
	}

	/**
	 * Every method of a class and its parents, used by diagnostics.
	 */
	static List<String> describe(Class<?> owner) {
		List<String> names = new ArrayList<String>();

		if (owner == null) {
			return names;
		}

		for (Method method : owner.getDeclaredMethods()) {
			StringBuilder text = new StringBuilder(method.getName());
			text.append('(');
			Class<?>[] parameters = method.getParameterTypes();
			for (int index = 0; index < parameters.length; index++) {
				if (index > 0) {
					text.append(", ");
				}
				text.append(parameters[index].getSimpleName());
			}
			text.append(')');
			names.add(text.toString());
		}

		return names;
	}
}
