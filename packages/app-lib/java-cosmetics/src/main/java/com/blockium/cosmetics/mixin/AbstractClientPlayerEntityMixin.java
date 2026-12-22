package com.blockium.cosmetics.mixin;

import com.blockium.cosmetics.BlockiumCosmetics;
import com.blockium.cosmetics.Look;

import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.util.SkinTextures;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swaps the skin, cape and arm model of the local player for the ones chosen in
 * Blockium.
 *
 * Going through `getSkinTextures` means the game itself draws the look, so it
 * appears in singleplayer and on servers, in third person and in the inventory
 * without any server-side support. The arm model is applied even when the look
 * carries no skin payload: the wardrobe lets a player restyle the arms of any
 * skin, including the default one their account already has.
 */
@Mixin(AbstractClientPlayerEntity.class)
public abstract class AbstractClientPlayerEntityMixin {
	@Inject(method = "getSkinTextures", at = @At("RETURN"), cancellable = true)
	private void blockium$applyLook(CallbackInfoReturnable<SkinTextures> info) {
		final AbstractClientPlayerEntity player = (AbstractClientPlayerEntity) (Object) this;
		final Look look = BlockiumCosmetics.lookFor(player.getGameProfile().getName());
		if (look == null) {
			return;
		}

		final SkinTextures original = info.getReturnValue();
		final Identifier skin = look.skinId();
		final Identifier cape = look.capeId();

		info.setReturnValue(
			new SkinTextures(
				skin != null ? skin : original.texture(),
				original.textureUrl(),
				cape != null ? cape : original.capeTexture(),
				original.elytraTexture(),
				look.slim() ? SkinTextures.Model.SLIM : SkinTextures.Model.WIDE,
				original.secure()
			)
		);
	}
}
