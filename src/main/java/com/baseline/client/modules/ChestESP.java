package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.List;

import com.baseline.client.event.Events;
import com.baseline.client.render.EspModule;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.CrafterBlockEntity;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.level.block.entity.TrappedChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;

/**
 * Shows storage blocks through walls. Loaded chunks are scanned every half
 * second, not every frame, so it stays cheap on slow devices.
 */
public final class ChestESP extends EspModule
{
	private static final int CHEST = 0xFFAE4D;
	private static final int TRAPPED = 0xFF5A5A;
	private static final int ENDER = 0xB66BFF;
	private static final int BARREL = 0xC8925A;
	private static final int SHULKER = 0xFF7AD9;
	private static final int OTHER = 0xA8B0BC;
	private static final int SCAN_TICKS = 10;
	
	public enum Style
	{
		BOX("Box"),
		BOX_TRACERS("Box + tracers");
		
		private final String label;
		
		Style(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	private final Choice<Style> style = add(new Choice<>("Style",
		"Box: a frame drawn on screen. Tracers: a line from the middle of the"
			+ " screen to each one.",
		Style.BOX));
	private final Toggle chests = add(new Toggle("Chests",
		"Chests and copper chests (orange).", true));
	private final Toggle trapped = add(new Toggle("Trapped chests",
		"Trapped chests (red).", true));
	private final Toggle ender = add(new Toggle("Ender chests",
		"Ender chests (purple).", true));
	private final Toggle barrels = add(new Toggle("Barrels",
		"Barrels (brown).", true));
	private final Toggle shulkers = add(new Toggle("Shulker boxes",
		"Shulker boxes (pink).", true));
	private final Toggle others = add(new Toggle("Other storage",
		"Hoppers, furnaces, dispensers, droppers and crafters (gray).",
		false));
	private final Toggle fill = add(new Toggle("Fill",
		"Tint the inside of each box.", true));
	private final Slider range = add(new Slider("Range",
		"Furthest block to show, in blocks. Larger ranges scan more chunks"
			+ " (slow on phones).",
		48, 16, 128, 16));
	
	private record Found(AABB box, int color)
	{}
	
	private List<Found> found = List.of();
	private int sinceScan = SCAN_TICKS;
	
	public ChestESP()
	{
		super("ChestESP", "Shows chests and other storage through walls.");
	}
	
	@Override
	protected void onEnable()
	{
		sinceScan = SCAN_TICKS;
		listen(Events.TickEnd.class, e -> {
			if(++sinceScan >= SCAN_TICKS)
			{
				sinceScan = 0;
				scan();
			}
		});
	}
	
	@Override
	protected void onDisable()
	{
		found = List.of();
	}
	
	/** The number of storage blocks found by the last scan. */
	public int count()
	{
		return found.size();
	}
	
	@Override
	public String suffix()
	{
		return found.isEmpty() ? null : String.valueOf(found.size());
	}
	
	@Override
	public void collect(float partialTick, List<EspTarget> out)
	{
		for(Found f : found)
			out.add(new EspTarget(f.box(), f.color(), null, -1, true,
				fill.on(), style.is(Style.BOX_TRACERS)));
	}
	
	private void scan()
	{
		if(mc.player == null || mc.level == null)
		{
			found = List.of();
			return;
		}
		double r = range.value();
		int chunks = (int)Math.ceil(r / 16);
		int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
		List<Found> list = new ArrayList<>();
		var source = mc.level.getChunkSource();
		double px = mc.player.getX(), py = mc.player.getY(),
			pz = mc.player.getZ();
		for(int x = cx - chunks; x <= cx + chunks; x++)
			for(int z = cz - chunks; z <= cz + chunks; z++)
			{
				LevelChunk chunk =
					(LevelChunk)source.getChunk(x, z, ChunkStatus.FULL, false);
				if(chunk == null)
					continue;
				for(BlockEntity be : chunk.getBlockEntities().values())
				{
					BlockPos pos = be.getBlockPos();
					if(pos.distToCenterSqr(px, py, pz) > r * r)
						continue;
					int color = colorOf(be);
					if(color < 0)
						continue;
					AABB box = boxOf(be);
					if(box != null)
						list.add(new Found(box, color));
				}
			}
		found = list;
	}
	
	private int colorOf(BlockEntity be)
	{
		// subclasses first: a trapped chest is also a chest
		if(be instanceof TrappedChestBlockEntity)
			return trapped.on() ? TRAPPED : -1;
		if(be instanceof ChestBlockEntity)
			return chests.on() ? CHEST : -1;
		if(be instanceof EnderChestBlockEntity)
			return ender.on() ? ENDER : -1;
		if(be instanceof BarrelBlockEntity)
			return barrels.on() ? BARREL : -1;
		if(be instanceof ShulkerBoxBlockEntity)
			return shulkers.on() ? SHULKER : -1;
		if(be instanceof HopperBlockEntity
			|| be instanceof AbstractFurnaceBlockEntity
			|| be instanceof DispenserBlockEntity
			|| be instanceof CrafterBlockEntity)
			return others.on() ? OTHER : -1;
		return -1;
	}
	
	/** The block's outline; a double chest is one box (null: skip half). */
	private static AABB boxOf(BlockEntity be)
	{
		BlockPos pos = be.getBlockPos();
		if(!(be instanceof ChestBlockEntity || be instanceof EnderChestBlockEntity))
			return new AABB(pos);
		// chests are 14/16 wide and tall
		AABB box = new AABB(pos.getX() + 1 / 16.0, pos.getY(),
			pos.getZ() + 1 / 16.0, pos.getX() + 15 / 16.0,
			pos.getY() + 14 / 16.0, pos.getZ() + 15 / 16.0);
		var state = be.getBlockState();
		if(be instanceof ChestBlockEntity && state.hasProperty(ChestBlock.TYPE)
			&& state.getValue(ChestBlock.TYPE) != ChestType.SINGLE)
		{
			// one box for both halves, drawn by the left half
			if(state.getValue(ChestBlock.TYPE) == ChestType.RIGHT)
				return null;
			Direction d = ChestBlock.getConnectedDirection(state);
			box = box.expandTowards(d.getStepX(), 0, d.getStepZ());
		}
		return box;
	}
}
