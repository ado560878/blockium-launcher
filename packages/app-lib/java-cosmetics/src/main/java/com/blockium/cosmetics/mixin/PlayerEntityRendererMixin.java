package com.blockium.cosmetics.mixin;

import com.blockium.cosmetics.CosmeticFeatureRenderer;

import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.LivingEntityRenderer;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds the cosmetic wings to every player renderer.
 *
 * The game builds one renderer per arm model, so injecting into the constructor
 * attaches the wings to both of them without searching the renderer list later.
 */
@Mixin(PlayerEntityRenderer.class)
public abstract class PlayerEntityRendererMixin
	extends LivingEntityRenderer<AbstractClientPlayerEntity, PlayerEntityRenderState, PlayerEntityModel> {
	private PlayerEntityRendererMixin() {
		super(null, null, 0.0F);
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void blockium$addWings(CallbackInfo info) {
		this.addFeature(new CosmeticFeatureRenderer(this));
	}
}
