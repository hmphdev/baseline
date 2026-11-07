package com.baseline.client.xray;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Valuable ores XRay can show, each with its own color. */
public enum OreKind
{
	DIAMOND("Diamond", 0x4AEDD9, Blocks.DIAMOND_ORE,
		Blocks.DEEPSLATE_DIAMOND_ORE),
	ANCIENT_DEBRIS("Ancient debris", 0xB4583A, Blocks.ANCIENT_DEBRIS),
	EMERALD("Emerald", 0x17DD62, Blocks.EMERALD_ORE,
		Blocks.DEEPSLATE_EMERALD_ORE),
	GOLD("Gold", 0xFCEE4B, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
		Blocks.NETHER_GOLD_ORE),
	IRON("Iron", 0xD8AF93, Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
		Blocks.RAW_IRON_BLOCK),
	REDSTONE("Redstone", 0xFF3B3B, Blocks.REDSTONE_ORE,
		Blocks.DEEPSLATE_REDSTONE_ORE),
	LAPIS("Lapis", 0x3D6BFF, Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE),
	COPPER("Copper", 0xE0773F, Blocks.COPPER_ORE,
		Blocks.DEEPSLATE_COPPER_ORE, Blocks.RAW_COPPER_BLOCK),
	COAL("Coal", 0x6B6B6B, Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE),
	QUARTZ("Quartz", 0xEDE6DA, Blocks.NETHER_QUARTZ_ORE);
	
	private static final Map<Block, OreKind> BY_BLOCK = new IdentityHashMap<>();
	static
	{
		for(OreKind k : values())
			for(Block b : k.blocks)
				BY_BLOCK.put(b, k);
	}
	
	private final String label;
	public final int color;
	private final Block[] blocks;
	
	OreKind(String label, int color, Block... blocks)
	{
		this.label = label;
		this.color = color;
		this.blocks = blocks;
	}
	
	/** The kind of this block, null if it is not a tracked ore. */
	public static OreKind of(BlockState state)
	{
		return BY_BLOCK.get(state.getBlock());
	}
	
	public static boolean isOre(BlockState state)
	{
		return BY_BLOCK.containsKey(state.getBlock());
	}
	
	/**
	 * The block state to draw for a simulated ore at this height: the
	 * deepslate variant below y 0, or the plain one.
	 */
	public BlockState displayState(int y, boolean nether)
	{
		if(this == GOLD && nether)
			return Blocks.NETHER_GOLD_ORE.defaultBlockState();
		if(this == QUARTZ || this == ANCIENT_DEBRIS)
			return blocks[0].defaultBlockState();
		return (y < 0 && blocks.length > 1 ? blocks[1] : blocks[0])
			.defaultBlockState();
	}
	
	/** True for the deepslate variant of an overworld ore. */
	static boolean deepslate(BlockState state)
	{
		Block b = state.getBlock();
		return b == Blocks.DEEPSLATE_DIAMOND_ORE
			|| b == Blocks.DEEPSLATE_EMERALD_ORE
			|| b == Blocks.DEEPSLATE_GOLD_ORE || b == Blocks.DEEPSLATE_IRON_ORE
			|| b == Blocks.DEEPSLATE_REDSTONE_ORE
			|| b == Blocks.DEEPSLATE_LAPIS_ORE
			|| b == Blocks.DEEPSLATE_COPPER_ORE
			|| b == Blocks.DEEPSLATE_COAL_ORE;
	}
	
	@Override
	public String toString()
	{
		return label;
	}
}
