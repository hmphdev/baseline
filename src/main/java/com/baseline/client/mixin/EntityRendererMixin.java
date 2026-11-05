package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.baseline.client.modules.Nametags;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.world.entity.Entity;

/**
 * Nametags: vanilla asks shouldShowName in exactly one place (when it fills
 * the render state: extractRenderState up to 26.2, extractNameTags in 26.3),
 * so wrapping that call covers every renderer's override.
 */
@Mixin(EntityRenderer.class)
abstract class EntityRendererMixin
{
	@WrapOperation(method = "*",
		at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;shouldShowName(Lnet/minecraft/world/entity/Entity;D)Z"))
	private boolean baseline$hideNametag(EntityRenderer<?, ?> self,
		Entity entity, double distSq, Operation<Boolean> original)
	{
		if(Nametags.hides(entity))
			return false;
		return original.call(self, entity, distSq);
	}
}
