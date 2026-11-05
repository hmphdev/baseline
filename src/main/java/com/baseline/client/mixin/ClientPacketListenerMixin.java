package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;

import com.baseline.client.compat.Compat;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin
{
	@Inject(method = "handleSoundEvent", at = @At("HEAD"))
	private void baseline$sound(ClientboundSoundPacket packet, CallbackInfo ci)
	{
		// The handler first runs on the network thread, then re-queues itself
		// on the client thread. Only publish the client-thread pass.
		if(Minecraft.getInstance().isSameThread())
			Baseline.events().post(new Events.SoundHeard(packet));
	}

	@Inject(method = "handleSetEntityMotion", at = @At("TAIL"))
	private void baseline$motion(ClientboundSetEntityMotionPacket packet,
		CallbackInfo ci)
	{
		Minecraft mc = Minecraft.getInstance();
		if(!mc.isSameThread() || mc.player == null || mc.level == null)
			return;
		int id = Compat.motionEntityId(packet);
		if(id == mc.player.getId())
			Baseline.events().post(
				new Events.Knockback(mc.player.getDeltaMovement()));
		else
		{
			var e = mc.level.getEntity(id);
			if(e != null)
				Baseline.events().post(
					new Events.EntityMotion(e, e.getDeltaMovement()));
		}
	}
}
