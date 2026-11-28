package com.baseline.client.mixin;

import java.util.concurrent.ConcurrentLinkedQueue;

import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;

import com.baseline.client.Baseline;
import com.baseline.client.event.Events;

/**
 * Packet-level interception on the raw Netty connection, before the packet
 * reaches the channel: lets listeners replace or cancel outgoing packets —
 * including ones sent during the login/config phase by other mods — which
 * the higher-level ClientPacketListener hook cannot see.
 */
@Mixin(Connection.class)
public abstract class ConnectionMixin
	extends SimpleChannelInboundHandler<Packet<?>>
{
	private final ConcurrentLinkedQueue<Events.PacketOut> baseline$events =
		new ConcurrentLinkedQueue<>();

	@ModifyVariable(
		method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V",
		at = @At("HEAD"), argsOnly = true)
	private Packet<?> baseline$modifyPacket(Packet<?> packet)
	{
		Events.PacketOut event = new Events.PacketOut(packet);
		baseline$events.add(event);
		Baseline.events().post(event);
		return event.packet();
	}

	@Inject(
		method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V",
		at = @At("HEAD"), cancellable = true)
	private void baseline$onSend(Packet<?> packet,
		@Nullable ChannelFutureListener callback, CallbackInfo ci)
	{
		Events.PacketOut event = baseline$eventFor(packet);
		if(event == null)
			return;
		if(event.cancelled())
			ci.cancel();
		baseline$events.remove(event);
	}

	private Events.PacketOut baseline$eventFor(Packet<?> packet)
	{
		for(Events.PacketOut event : baseline$events)
			if(event.packet() == packet)
				return event;
		return null;
	}
}
