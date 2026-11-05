package com.baseline.client.vmixin;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.baseline.client.compat.View;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;

/** Captures the matrices the level is drawn with, for HUD overlays. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin
{
	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void baseline$captureView(GraphicsResourceAllocator allocator,
		DeltaTracker delta, boolean outline, Camera camera,
		Matrix4f viewRotation, Matrix4f projection, Matrix4f cullProjection,
		GpuBufferSlice fog, Vector4f fogColor, boolean sky, CallbackInfo ci)
	{
		var pos = camera.position();
		View.set(projection, viewRotation, pos.x, pos.y, pos.z);
	}
}
