package com.blockium.cosmetics;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.feature.FeatureRenderer;
import net.minecraft.client.render.entity.feature.FeatureRendererContext;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;

/**
 * Draws the cosmetic wings behind a player, using the pose the player model has.
 *
 * Wings hang off the torso rather than the root, so they follow sneaking and the
 * elytra pose exactly like a cape does.
 */
public final class CosmeticFeatureRenderer extends FeatureRenderer<PlayerEntityRenderState, PlayerEntityModel> {
	private final WingModel wings = new WingModel();

	public CosmeticFeatureRenderer(
		FeatureRendererContext<PlayerEntityRenderState, PlayerEntityModel> context
	) {
		super(context);
	}

	@Override
	public void render(
		MatrixStack matrices,
		VertexConsumerProvider vertexConsumers,
		int light,
		PlayerEntityRenderState state,
		float limbAngle,
		float limbDistance
	) {
		if (state.invisible) {
			return;
		}

		final Look look = BlockiumCosmetics.lookFor(state.name);
		if (look == null) {
			return;
		}

		final Identifier texture = look.wingsId();
		if (texture == null) {
			return;
		}

		final float time = state.age / 20.0F;
		final boolean gliding = state.glidingTicks > 0.0F;
		final float open = look.wingsOpen() || gliding ? 1.0F : 0.0F;
		final float extra = gliding ? 0.6F : 0.0F;

		final VertexConsumer vertices = vertexConsumers.getBuffer(RenderLayer.getEntityCutoutNoCull(texture));

		matrices.push();
		this.getContextModel().body.applyTransform(matrices);
		this.wings.pose(open, time, look.wingSpeed(), extra);
		WingModel.place(matrices);
		this.wings.render(matrices, vertices, light);
		matrices.pop();
	}
}
