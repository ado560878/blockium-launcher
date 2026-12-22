package com.blockium.agent;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Appends a hook call to a renderer method, at the point where the model has
 * just been drawn.
 *
 * The hook draws the wings in the same frame the player model was drawn in:
 * after the renderer has applied the player's rotation, the flip and the model
 * offset, and before it restores the pose stack. Calling it any later would put
 * the wings at the entity's feet, unrotated, so the call is inserted directly
 * after the model draw (or model submit) instruction rather than at the end of
 * the method.
 *
 * Each generation draws its model through a different call shape. The patch
 * recognises them by shape, not by name: obfuscated, intermediary, SRG and
 * readable namespaces all describe the same call.
 */
final class RendererPatch {
	/**
	 * 1.20.2 – 1.21.8: the renderer takes the render state, the pose stack, the
	 * buffer source and the packed light, and calls the model's
	 * {@code renderToBuffer(pose, consumer, light, overlay, ...)}.
	 */
	static final int MODERN = 0;

	/**
	 * 1.16 – 1.20.1: the renderer takes the entity, two partial ticks, the pose
	 * stack, the buffer source and the packed light, and calls the model's
	 * {@code renderToBuffer(pose, consumer, light, overlay[, r, g, b, a])}.
	 */
	static final int INTERMEDIATE = 1;

	/**
	 * 1.21.9 and later: the renderer submits the model to the node collector with
	 * {@code submitModel(model, state, pose, renderType, light, ...)}.
	 */
	static final int FUTURE = 2;

	/**
	 * 1.8 – 1.12: the renderer calls {@code model.render(entity, limbSwing,
	 * limbSwingAmount, ageInTicks, netHeadYaw, headPitch, scale)} in immediate
	 * mode.
	 */
	static final int LEGACY = 3;

	private RendererPatch() {
	}

	/**
	 * Inserts a static hook call right after the model draw of the matching
	 * render method, or returns null when the class has no such method.
	 *
	 * The hook is called with the given local slots of the render method, in
	 * order; an integer slot is loaded with ILOAD and any other slot with ALOAD.
	 */
	static byte[] insert(
		byte[] classFile,
		String poseStack,
		int mode,
		int[] slots,
		boolean[] intSlots,
		String hook,
		String hookMethod,
		String hookDescriptor
	) {
		if (poseStack == null) {
			return null;
		}

		ClassNode node = new ClassNode();
		new org.objectweb.asm.ClassReader(classFile).accept(node, 0);

		String poseDescriptor = "L" + poseStack + ";";
		boolean patched = false;

		for (MethodNode method : node.methods) {
			if (!matchesShape(method, mode, poseDescriptor)) {
				continue;
			}

			AbstractInsnNode anchor = findAnchor(node, method, mode, poseDescriptor);
			if (anchor == null) {
				continue;
			}

			InsnList call = new InsnList();
			for (int index = 0; index < slots.length; index++) {
				call.add(new VarInsnNode(intSlots[index] ? Opcodes.ILOAD : Opcodes.ALOAD, slots[index]));
			}
			call.add(new MethodInsnNode(Opcodes.INVOKESTATIC, hook, hookMethod, hookDescriptor, false));
			method.instructions.insert(anchor, call);
			patched = true;
			break;
		}

		if (!patched) {
			return null;
		}

		org.objectweb.asm.ClassWriter writer =
			new org.objectweb.asm.ClassWriter(org.objectweb.asm.ClassWriter.COMPUTE_MAXS);

		try {
			node.accept(writer);
		} catch (Throwable error) {
			Log.warn("could not rewrite the renderer: " + error);
			return null;
		}

		return writer.toByteArray();
	}

	private static boolean matchesShape(MethodNode method, int mode, String poseDescriptor) {
		if ((method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
			return false;
		}

		// A generic class gets a bridge overload that only forwards to the real
		// method. Patching both would draw the wings twice.
		if ((method.access & (Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC)) != 0) {
			return false;
		}

		if (method.instructions == null || method.instructions.size() == 0) {
			return false;
		}

		if (Type.getReturnType(method.desc).getSort() != Type.VOID) {
			return false;
		}

		Type[] arguments = Type.getArgumentTypes(method.desc);

		switch (mode) {
			case MODERN:
				return arguments.length == 4
					&& arguments[0].getSort() == Type.OBJECT
					&& isDescriptor(arguments[1], poseDescriptor)
					&& arguments[2].getSort() == Type.OBJECT
					&& arguments[3].getSort() == Type.INT;
			case INTERMEDIATE:
				return arguments.length == 6
					&& arguments[0].getSort() == Type.OBJECT
					&& arguments[1].getSort() == Type.FLOAT
					&& arguments[2].getSort() == Type.FLOAT
					&& isDescriptor(arguments[3], poseDescriptor)
					&& arguments[4].getSort() == Type.OBJECT
					&& arguments[5].getSort() == Type.INT;
			case FUTURE:
				return arguments.length == 4
					&& arguments[0].getSort() == Type.OBJECT
					&& isDescriptor(arguments[1], poseDescriptor)
					&& arguments[2].getSort() == Type.OBJECT
					&& arguments[3].getSort() == Type.OBJECT;
			case LEGACY:
				// The outer render method takes the entity and its position
				// (entity, x, y, z, yaw, pitch); the method that actually draws
				// the model takes the entity and the six animation values
				// (entity, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw,
				// headPitch, scale). Both are patched: which one calls the model
				// depends on the version.
				if (arguments.length == 6) {
					return arguments[0].getSort() == Type.OBJECT
						&& arguments[1].getSort() == Type.DOUBLE
						&& arguments[2].getSort() == Type.DOUBLE
						&& arguments[3].getSort() == Type.DOUBLE
						&& arguments[4].getSort() == Type.FLOAT
						&& arguments[5].getSort() == Type.FLOAT;
				}

				if (arguments.length == 7 && arguments[0].getSort() == Type.OBJECT) {
					for (int index = 1; index < 7; index++) {
						if (arguments[index].getSort() != Type.FLOAT) {
							return false;
						}
					}
					return true;
				}

				return false;
			default:
				return false;
		}
	}

	private static AbstractInsnNode findAnchor(
		ClassNode node,
		MethodNode method,
		int mode,
		String poseDescriptor
	) {
		for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
			if (!(insn instanceof MethodInsnNode)) {
				continue;
			}

			MethodInsnNode call = (MethodInsnNode) insn;
			if (call.getOpcode() != Opcodes.INVOKEVIRTUAL && call.getOpcode() != Opcodes.INVOKEINTERFACE) {
				continue;
			}

			// On the immediate-mode clients the outer render method and the
			// method that draws the model both take an entity and six floats;
			// the outer one calls the inner one on itself. Anchoring on that
			// self-call would put the hook in the outer method, which players
			// reach through a subclass override and whose own call may sit in
			// a branch that only the glow pass takes. The model draw itself is
			// always a call on the model class, so only a call that leaves this
			// class is the one to follow.
			if (mode == LEGACY && node.name.equals(call.owner)) {
				continue;
			}

			Type[] arguments = Type.getArgumentTypes(call.desc);
			if (Type.getReturnType(call.desc).getSort() != Type.VOID) {
				continue;
			}

			if (mode == MODERN || mode == INTERMEDIATE) {
				// model.renderToBuffer(pose, consumer, light, overlay[, color] / [r, g, b, a])
				if (arguments.length >= 4
					&& isDescriptor(arguments[0], poseDescriptor)
					&& arguments[1].getSort() == Type.OBJECT
					&& isPrimitive(arguments[2])
					&& isPrimitive(arguments[3])) {
					return insn;
				}
			} else if (mode == FUTURE) {
				// collector.submitModel(model, state, pose, renderType, light, overlay,
				//                      color, uvMapping, outline)
				// 26.1 inserts the atlas sprite and the crumbling overlay before the
				// outline, which makes the same call ten arguments long:
				// collector.submitModel(model, state, pose, renderType, light, overlay,
				//                      color, sprite, uvMapping, crumblingOverlay)
				if ((arguments.length == 9 || arguments.length == 10)
					&& arguments[2].getSort() == Type.OBJECT
					&& isDescriptor(arguments[2], poseDescriptor)
					&& arguments[3].getSort() == Type.OBJECT
					&& arguments[4].getSort() == Type.INT
					&& arguments[8].getSort() == Type.INT) {
					return insn;
				}
			} else if (mode == LEGACY) {
				// model.render(entity, limbSwing, limbSwingAmount, ageInTicks,
				//              netHeadYaw, headPitch, scale)
				if (arguments.length == 7
					&& arguments[0].getSort() == Type.OBJECT
					&& arguments[1].getSort() == Type.FLOAT
					&& arguments[6].getSort() == Type.FLOAT) {
					return insn;
				}
			}
		}

		return null;
	}

	private static boolean isDescriptor(Type type, String descriptor) {
		return type.getSort() == Type.OBJECT && descriptor.equals(type.getDescriptor());
	}

	private static boolean isPrimitive(Type type) {
		int sort = type.getSort();
		return sort == Type.INT || sort == Type.FLOAT;
	}
}
