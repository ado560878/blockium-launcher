package com.blockium.cosmetics;

import net.minecraft.client.model.Dilation;
import net.minecraft.client.model.ModelData;
import net.minecraft.client.model.ModelPart;
import net.minecraft.client.model.ModelPartBuilder;
import net.minecraft.client.model.ModelPartData;
import net.minecraft.client.model.ModelTransform;
import net.minecraft.client.model.TexturedModelData;

/**
 * The wing rig: three hinged plates per side, built as real Minecraft boxes.
 *
 * The plate sizes, hinges and artwork coordinates come from the launcher's
 * preview, so the wings the game draws match the wings the wardrobe shows. The
 * atlas is 64x64 and every plate unwraps into its own corner of it.
 *
 * The preview and this model describe the same shape in different frames. The
 * preview faces -z with y up and the character's right on +x; a Minecraft model
 * faces -z with y running DOWN and the character's right on -x. Moving between
 * them keeps x, keeps y's sign (both count downwards for the body) and negates z,
 * which is why the plate offsets below are the preview's with z flipped.
 *
 * Plates are thinned with a dilation rather than a smaller box: the dilation
 * moves the geometry without touching the unwrap, so the artwork still lands
 * where the atlas puts it.
 */
public final class WingModel {
	/** Minecraft pixels per block, the unit the launcher geometry is authored in. */
	private static final float PX = 0.0625F;

	/** Pulls a one-pixel plate down to 0.3 px, the plate thickness of the preview. */
	private static final Dilation THIN = new Dilation(0.0F, 0.0F, -0.35F);

	/** Hinge distance from the body centre on x, matching the preview's spread. */
	private static final float HINGE_SPREAD = 1.5F;

	/** Hinge distance below the shoulder line, matching the preview. */
	private static final float SHOULDER_DROP = 1.5F;

	/**
	 * Hinge distance behind the body centre, matching the preview.
	 *
	 * A player's body is 4 px deep, so its back surface sits 2 px behind the
	 * centre. 2.6 px puts the plates on that surface instead of floating behind
	 * the player.
	 */
	private static final float BACK_OFFSET = 2.6F;

	private final ModelPart root;
	private final ModelPart[] rightSegments;
	private final ModelPart[] leftSegments;

	public WingModel() {
		final ModelData data = new ModelData();
		final ModelPartData modelRoot = data.getRoot();

		final ModelPartData right = modelRoot.addChild(
			"right",
			ModelPartBuilder.create(),
			ModelTransform.origin(-HINGE_SPREAD, 0.0F, 0.0F)
		);
		final ModelPartData left = modelRoot.addChild(
			"left",
			ModelPartBuilder.create(),
			ModelTransform.origin(HINGE_SPREAD, 0.0F, 0.0F)
		);

		buildSide(right, false);
		buildSide(left, true);

		this.root = TexturedModelData.of(data, 64, 64).createModel();

		rightSegments = segments(this.root.getChild("right"));
		leftSegments = segments(this.root.getChild("left"));
	}

	/** The three plates of one wing, outermost last, in the order they hinge. */
	private static ModelPart[] segments(ModelPart wing) {
		final ModelPart first = wing.getChild("s1");
		final ModelPart second = first.getChild("s2");
		return new ModelPart[] { first, second, second.getChild("s3") };
	}

	/**
	 * Where a plate starts on x, so both wings can read from one atlas.
	 *
	 * The atlas is drawn for the wing that grows towards -x, so the other one is
	 * its mirror: the same box placed on the far side of its hinge and unpainted
	 * backwards.
	 */
	private static float originX(boolean growsLeft, float width) {
		return growsLeft ? 0.0F : -width;
	}

	/** Hinge distance from the previous plate, pointing the way the wing grows. */
	private static float pivot(boolean growsLeft, float distance) {
		return (growsLeft ? 1.0F : -1.0F) * distance;
	}

	/**
	 * Adds the three plates of one wing.
	 *
	 * The z coordinates are the preview's negated: the preview's `+z` points at
	 * the viewer while a Minecraft model's points at its back, so a membrane the
	 * preview puts slightly behind its hinge stays behind it here.
	 */
	private static void buildSide(ModelPartData parent, boolean growsLeft) {
		final ModelPartData first = parent.addChild(
			"s1",
			ModelPartBuilder
				.create()
				.mirrored(growsLeft)
				.uv(20, 0)
				.cuboid(originX(growsLeft, 7.0F), -0.5F, -0.5F, 7.0F, 1.0F, 1.0F)
				.uv(0, 0)
				.cuboid(originX(growsLeft, 8.0F), 0.5F, -0.5F, 8.0F, 12.0F, 1.0F, THIN)
				.uv(20, 10)
				.cuboid(originX(growsLeft, 7.0F), 0.5F, -0.95F, 7.0F, 6.0F, 1.0F, THIN),
			ModelTransform.NONE
		);

		final ModelPartData second = first.addChild(
			"s2",
			ModelPartBuilder
				.create()
				.mirrored(growsLeft)
				.uv(20, 3)
				.cuboid(originX(growsLeft, 6.0F), -0.5F, -0.5F, 6.0F, 1.0F, 1.0F)
				.uv(0, 14)
				.cuboid(originX(growsLeft, 7.0F), 0.5F, -0.5F, 7.0F, 12.0F, 1.0F, THIN)
				.uv(20, 18)
				.cuboid(originX(growsLeft, 6.0F), 0.5F, -0.95F, 6.0F, 7.0F, 1.0F, THIN)
				.uv(40, 0)
				.cuboid(-0.5F, -2.5F, -0.5F, 1.0F, 2.0F, 1.0F),
			ModelTransform.origin(pivot(growsLeft, 7.0F), 0.0F, 0.0F)
		);

		final ModelPartData third = second.addChild(
			"s3",
			ModelPartBuilder
				.create()
				.mirrored(growsLeft)
				.uv(20, 6)
				.cuboid(originX(growsLeft, 6.0F), -0.5F, -0.5F, 6.0F, 1.0F, 1.0F)
				.uv(0, 28)
				.cuboid(originX(growsLeft, 6.0F), 0.5F, -0.5F, 6.0F, 11.0F, 1.0F, THIN),
			ModelTransform.origin(pivot(growsLeft, 6.0F), 0.0F, 0.0F)
		);
	}

	/** Poses the plates for a given openness and animation phase. */
	public void pose(float open, float time, float speed, float extra) {
		final float phase = time * 3.0F * speed * (1.0F + extra);
		final float[][] poses = new float[][] {
			{ lerp(-15.0F, 8.0F + 30.0F * wave(phase), open), lerp(75.0F, 26.0F, open) },
			{ lerp(-6.0F, 22.0F * wave(phase - 0.55F), open), lerp(14.0F, 4.0F, open) },
			{ lerp(-4.0F, 16.0F * wave(phase - 1.1F), open), lerp(10.0F, 2.0F, open) },
		};

		poseSide(this.rightSegments, poses, 1.0F);
		poseSide(this.leftSegments, poses, -1.0F);
	}

	/**
	 * Writes one side's angles.
	 *
	 * A Minecraft part turns as `roll`, then `yaw`, then `pitch`, which is the
	 * same order the preview poses the plates in, so the reference angles go
	 * straight in: `roll` tips the wing up and down, `yaw` sweeps it back. The
	 * two wings take opposite signs, exactly like the mirrored preview wing.
	 */
	private static void poseSide(ModelPart[] parts, float[][] poses, float sign) {
		for (int index = 0; index < parts.length; index++) {
			parts[index].roll = (float) Math.toRadians(sign * poses[index][0]);
			parts[index].yaw = (float) Math.toRadians(sign * poses[index][1]);
			parts[index].pitch = 0.0F;
		}
	}

	/** Draws both wings. */
	public void render(
		net.minecraft.client.util.math.MatrixStack matrices,
		net.minecraft.client.render.VertexConsumer vertices,
		int light
	) {
		this.root.render(
			matrices,
			vertices,
			light,
			net.minecraft.client.render.OverlayTexture.DEFAULT_UV
		);
	}

	/**
	 * Hangs the pair off the torso, where the preview's torso measurement put it:
	 * 1.5 px below the shoulder line and 2.6 px behind the body centre, which is
	 * the back face of a 4 px deep body.
	 */
	public static void place(net.minecraft.client.util.math.MatrixStack matrices) {
		matrices.translate(0.0F, SHOULDER_DROP * PX, BACK_OFFSET * PX);
		matrices.scale(0.9F, 0.9F, 0.9F);
	}

	private static float lerp(float from, float to, float amount) {
		return from + (to - from) * amount;
	}

	private static float wave(float x) {
		return (float) Math.sin(x + 0.4 * Math.sin(x));
	}
}
