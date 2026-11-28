package com.baseline.client.event;

import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** All events fired by Baseline's hooks. */
public final class Events
{
	private Events()
	{}
	
	/**
	 * Start of keybind handling in the client tick, i.e. where a real click
	 * would be processed. Combat automation that "clicks" runs here.
	 */
	public static final class InputPhase
	{
		public static final InputPhase INSTANCE = new InputPhase();
		
		private InputPhase()
		{}
	}
	
	/**
	 * Fired once per frame, before vanilla applies the accumulated mouse
	 * movement. Adding to it is the same as moving a real mouse this frame.
	 */
	public static final class MouseTurn
	{
		private double dx;
		private double dy;

		public void add(double dx, double dy)
		{
			this.dx += dx;
			this.dy += dy;
		}

		public double dx()
		{
			return dx;
		}

		public double dy()
		{
			return dy;
		}
	}

	/** End of the client tick. */
	public static final class TickEnd
	{
		public static final TickEnd INSTANCE = new TickEnd();
		
		private TickEnd()
		{}
	}
	
	/** Fired right before the client sends an attack on {@code target}. */
	public record BeforeAttack(Entity target)
	{}
	
	/** Fired when the attack key is processed (hit, miss or block). */
	public static final class AttackKey
	{
		private final HitResult hit;
		private boolean cancelled;

		public AttackKey(HitResult hit)
		{
			this.hit = hit;
		}

		public HitResult hit()
		{
			return hit;
		}

		/** Drops this click before it reaches the game. */
		public void cancel()
		{
			cancelled = true;
		}

		public boolean cancelled()
		{
			return cancelled;
		}
	}
	
	/** Sound packet, delivered on the client thread. */
	public record SoundHeard(ClientboundSoundPacket packet)
	{}

	/**
	 * The server set our own velocity (knockback). Fired on the client
	 * thread after it was applied, before this tick's input and movement.
	 */
	/** Right-click on a block, before vanilla handles it (any source). */
	public record UseItemOn(net.minecraft.world.InteractionHand hand,
		net.minecraft.world.phys.BlockHitResult hit)
	{}

	public record Knockback(Vec3 motion)
	{}

	/** The server set another entity's velocity (e.g. knockback from a hit). */
	public record EntityMotion(net.minecraft.world.entity.Entity entity,
		Vec3 motion)
	{}

	/**
	 * An outgoing packet on the raw connection, before it hits the wire:
	 * listeners may replace the packet (see {@link #setPacket}) or cancel
	 * it. Catches packets from any mod, even during login/config.
	 */
	public static final class PacketOut
	{
		private net.minecraft.network.protocol.Packet<?> packet;
		private boolean cancelled;

		public PacketOut(net.minecraft.network.protocol.Packet<?> packet)
		{
			this.packet = packet;
		}

		public net.minecraft.network.protocol.Packet<?> packet()
		{
			return packet;
		}

		public void setPacket(net.minecraft.network.protocol.Packet<?> packet)
		{
			this.packet = packet;
		}

		public void cancel()
		{
			cancelled = true;
		}

		public boolean cancelled()
		{
			return cancelled;
		}
	}
}
