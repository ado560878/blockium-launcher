package com.blockium.cosmetics.mixin;

import com.blockium.cosmetics.BlockiumCosmetics;

import net.minecraft.client.MinecraftClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the look in step with the launcher.
 *
 * The launcher rewrites the look file before every launch, so a single check per
 * client tick is enough to notice a changed wardrobe between worlds.
 */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {
	@Inject(method = "tick", at = @At("TAIL"))
	private void blockium$syncLook(CallbackInfo info) {
		BlockiumCosmetics.tick();
	}
}
