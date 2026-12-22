package com.blockium.agent;

import java.util.ArrayList;
import java.util.List;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Rewrites an accessor so the cosmetic value is substituted before it is used.
 *
 * Every generation of the game exposes the look through a method that returns a
 * value: a `PlayerSkin` record in 1.21, a texture per accessor before that. The
 * substitution is the same in all of them, so the patch is shared and only the
 * selection of "which method" changes.
 *
 * The body of the original method is moved to a private copy and the original
 * name is turned into a one-line wrapper that calls the copy and then the hook.
 * Editing the body in place would be smaller, but not safe: a compiler is free to
 * declare a stack map frame that drops local slot 0 before a `return`, and the
 * hook needs `this` to tell the local player from everyone else. Moving the body
 * keeps every original frame in a method of its own, where it stays valid, and
 * the wrapper is a straight line of instructions that needs no frame at all.
 *
 * The wrapper keeps the original name and descriptor, so an override in a
 * subclass and a mixin that targets the method both still find it.
 */
final class AccessorPatch {
	private static final String HOOK = "com/blockium/agent/SkinHook";
	private static final String COPY_PREFIX = "blockium$original$";

	private AccessorPatch() {
	}

	/**
	 * Selects the methods a patch may touch.
	 *
	 * A name alone is not enough. In a 1.20 client `isCapeLoaded` is compiled to
	 * `a()Z`, and `a` is the name of dozens of unrelated members in the same class;
	 * patching all of them would corrupt the class. The shape - arity, return type
	 * and argument types - is unique where the name is not.
	 */
	static final class Filter {
		private final String[] names;
		private final int parameters;
		private final String returnsObject;
		private final boolean returnsBoolean;

		private Filter(String[] names, int parameters, String returnsObject, boolean returnsBoolean) {
			this.names = names;
			this.parameters = parameters;
			this.returnsObject = returnsObject;
			this.returnsBoolean = returnsBoolean;
		}

		/** Any method returning the given game type. */
		static Filter returning(String internalName) {
			return internalName == null ? null : new Filter(null, -1, internalName, false);
		}

		/**
		 * A named, no-argument method returning the given game type.
		 *
		 * A null name means the launcher's table could not resolve it, and the
		 * caller has to skip the patch: a filter with no name matches every method
		 * returning that type, which would rewrite far more than intended.
		 *
		 * The name the table supplies may be a list of alternatives separated by
		 * `|`. A Forge client keeps Mojang's class names but answers to SRG member
		 * names, while a NeoForge client of the same era answers to the readable
		 * ones; naming both lets one table patch either without the launcher having
		 * to know which build the player installed.
		 */
		static Filter accessor(String name, String internalName) {
			return name == null || internalName == null
				? null
				: new Filter(split(name), 0, internalName, false);
		}

		/** A named, no-argument method returning a `boolean`. */
		static Filter flag(String name) {
			return name == null ? null : new Filter(split(name), 0, null, true);
		}

		private static String[] split(String names) {
			if (names.indexOf('|') < 0) {
				return new String[] { names };
			}

			return names.split("\\|");
		}

		private boolean anyName(String candidate) {
			if (names == null) {
				return true;
			}

			for (String name : names) {
				if (name.equals(candidate)) {
					return true;
				}
			}

			return false;
		}

		boolean matches(MethodNode method) {
			if (!anyName(method.name)) {
				return false;
			}

			Type result = Type.getReturnType(method.desc);

			if (returnsBoolean) {
				return result.getSort() == Type.BOOLEAN
					&& (parameters < 0 || Type.getArgumentTypes(method.desc).length == parameters);
			}

			if (result.getSort() != Type.OBJECT || !returnsObject.equals(result.getInternalName())) {
				return false;
			}

			return parameters < 0 || Type.getArgumentTypes(method.desc).length == parameters;
		}

		boolean returnsBoolean() {
			return returnsBoolean;
		}
	}

	/**
	 * Applies the skin hook, which receives the value and the player.
	 */
	static byte[] skin(byte[] classFile, Filter filter) {
		return rewrite(classFile, filter, "replace", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
	}

	/**
	 * Applies the skin texture hook, for a generation that returns one texture at a
	 * time instead of a whole look.
	 */
	static byte[] skinTexture(byte[] classFile, Filter filter) {
		return rewrite(classFile, filter, "replaceSkin", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
	}

	/**
	 * Applies a hook that only needs the value, for a texture the player cannot be
	 * derived from.
	 */
	static byte[] cape(byte[] classFile, Filter filter) {
		return rewrite(classFile, filter, "replaceCape", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
	}

	static byte[] model(byte[] classFile, Filter filter) {
		return rewrite(classFile, filter, "replaceModel", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;");
	}

	static byte[] capeFlag(byte[] classFile, Filter filter) {
		return rewrite(classFile, filter, "hasCape", "(ZLjava/lang/Object;)Z");
	}

	private static byte[] rewrite(
		byte[] classFile,
		Filter filter,
		String hookMethod,
		String hookDescriptor
	) {
		if (filter == null) {
			return null;
		}

		ClassNode node = new ClassNode();
		new ClassReader(classFile).accept(node, 0);

		List<MethodNode> targets = new ArrayList<MethodNode>();

		for (MethodNode method : node.methods) {
			if (!filter.matches(method)) {
				continue;
			}

			// The wrapper needs `this` to hand the player to the hook, and a method
			// the game provides already (abstract or native) has no body to call.
			if ((method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
				continue;
			}

			if (method.instructions == null || method.instructions.size() == 0) {
				continue;
			}

			targets.add(method);
		}

		if (targets.isEmpty()) {
			return null;
		}

		for (MethodNode method : targets) {
			String copy = copyName(node, method.name);
			MethodNode body = new MethodNode(
				Opcodes.ASM9,
				Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
				copy,
				method.desc,
				method.signature,
				method.exceptions == null
					? null
					: method.exceptions.toArray(new String[0])
			);

			method.accept(body);
			body.visibleAnnotations = null;
			body.invisibleAnnotations = null;
			body.visibleTypeAnnotations = null;
			body.invisibleTypeAnnotations = null;
			body.parameters = null;
			body.annotationDefault = null;
			body.attrs = null;

			wrap(node.name, method, copy, hookMethod, hookDescriptor);
			node.methods.add(body);
		}

		// The wrapper carries the original frames into its copy, so this class has
		// no frame the patch could invalidate. Only the sizes have to be recounted.
		ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);

		try {
			node.accept(writer);
		} catch (Throwable error) {
			Log.warn("could not rewrite the accessor: " + error);
			return null;
		}

		return writer.toByteArray();
	}

	/**
	 * Replaces a method's body with a call to its copy, then to the hook.
	 */
	private static void wrap(
		String owner,
		MethodNode method,
		String copy,
		String hookMethod,
		String hookDescriptor
	) {
		InsnList code = method.instructions;
		code.clear();

		if (method.tryCatchBlocks != null) {
			method.tryCatchBlocks.clear();
		}
		if (method.localVariables != null) {
			method.localVariables.clear();
		}
		method.visibleLocalVariableAnnotations = null;
		method.invisibleLocalVariableAnnotations = null;

		code.add(new VarInsnNode(Opcodes.ALOAD, 0));
		code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner, copy, method.desc, false));

		Type result = Type.getReturnType(method.desc);

		if (result.getSort() == Type.VOID) {
			code.add(new InsnNode(Opcodes.RETURN));
			return;
		}

		if (result.getSort() != Type.OBJECT && result.getSort() != Type.ARRAY) {
			code.add(new VarInsnNode(Opcodes.ALOAD, 0));
			code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, hookMethod, hookDescriptor, false));
			code.add(new InsnNode(Opcodes.IRETURN));
			return;
		}

		// The hook answers `Object`; the cast is not decorative, because without it
		// the verifier rejects a method that claims a game type and returns `Object`.
		code.add(new VarInsnNode(Opcodes.ALOAD, 0));
		code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, hookMethod, hookDescriptor, false));
		code.add(
			new TypeInsnNode(
				Opcodes.CHECKCAST,
				result.getSort() == Type.ARRAY ? result.getDescriptor() : result.getInternalName()
			)
		);
		code.add(new InsnNode(Opcodes.ARETURN));
	}

	private static String copyName(ClassNode node, String original) {
		String candidate = COPY_PREFIX + original;
		int index = 2;

		while (hasMethod(node, candidate)) {
			candidate = COPY_PREFIX + original + "$" + index++;
		}

		return candidate;
	}

	private static boolean hasMethod(ClassNode node, String name) {
		for (MethodNode method : node.methods) {
			if (name.equals(method.name)) {
				return true;
			}
		}

		return false;
	}
}
