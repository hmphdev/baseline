package com.baseline.client.sequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * Turns what the client sees near a vault into
 * {@link VaultTables.Ejection} observations: item entities that appear
 * close to a vault block shortly after its ejection sound/state change,
 * grouped per burst. Vault ejections spawn one item at a time (the
 * server's eject loop), but each key insert produces the full list first
 * and ejects them over the next ticks from the vault's position; items
 * therefore cluster at the vault.
 */
public final class VaultTracker
{
	private static final double RADIUS = 2.5;
	/** ticks an item may arrive after the burst started. */
	private static final int WINDOW = 80;
	
	private final Minecraft mc = Minecraft.getInstance();
	private final List<Burst> bursts = new ArrayList<>();
	/** items seen already (entity id -> burst index). */
	private final Map<Integer, Integer> claimed = new HashMap<>();
	private final List<LootStreams.VaultObservation> out = new ArrayList<>();
	private BlockPos lastVaultPos;
	private int vaultCloseTick;
	
	private static final class Burst
	{
		final BlockPos pos;
		int tick;
		final List<ItemEntity> items = new ArrayList<>();
		
		Burst(BlockPos pos, int tick)
		{
			this.pos = pos;
			this.tick = tick;
		}
	}
	
	public void tick()
	{
		if(mc.level == null)
			return;
		int now = (int)mc.level.getLevelData().getGameTime();
		// start a burst when a vault block within sight is in the
		// ejecting state? simpler and version-proof: when a new item
		// entity appears near a vault block.
		for(Entity e : mc.level.entitiesForRendering())
		{
			if(!(e instanceof ItemEntity item) || claimed.containsKey(e.getId()))
				continue;
			BlockPos p = e.blockPosition();
			BlockPos vault = vaultNear(p);
			if(vault == null)
				continue;
			Burst b = bursts.isEmpty() || !bursts.get(bursts.size() - 1).pos.equals(vault)
				|| now - bursts.get(bursts.size() - 1).tick > WINDOW / 2
				? newBurst(vault, now)
				: bursts.get(bursts.size() - 1);
			b.items.add(item);
			claimed.put(e.getId(), bursts.indexOf(b));
		}
		// close bursts past their window
		var it = bursts.iterator();
		while(it.hasNext())
		{
			Burst b = it.next();
			if(now - b.tick < WINDOW)
				continue;
			if(!b.items.isEmpty())
			{
				VaultTables.Ejection ej = toEjection(b);
				if(ej != null)
					out.add(new LootStreams.VaultObservation(ej));
			}
			it.remove();
		}
	}
	
	private Burst newBurst(BlockPos vault, int now)
	{
		Burst b = new Burst(vault, now);
		bursts.add(b);
		return b;
	}
	
	/** Is there a vault block within RADIUS of this position? */
	private BlockPos vaultNear(BlockPos p)
	{
		int r = (int)Math.ceil(RADIUS);
		for(int dx = -r; dx <= r; dx++)
			for(int dy = -r; dy <= r; dy++)
				for(int dz = -r; dz <= r; dz++)
				{
					BlockPos q = p.offset(dx, dy, dz);
					var state = mc.level.getBlockState(q);
					if(state.getBlock() instanceof net.minecraft.world.level.block.VaultBlock)
						return q;
				}
		return null;
	}
	
	private VaultTables.Ejection toEjection(Burst b)
	{
		List<String> items = new ArrayList<>();
		List<Integer> counts = new ArrayList<>();
		Vec3 c = Vec3.atCenterOf(b.pos);
		for(ItemEntity e : b.items)
		{
			if(e.position().distanceTo(c) > RADIUS + 1.5)
				continue; // flew off: an older ejection or a throw
			ItemStack s = e.getItem();
			String name = itemName(s);
			int n = s.getCount();
			int idx = items.indexOf(name);
			if(idx >= 0 && stackable(name))
				counts.set(idx, counts.get(idx) + n);
			else
			{
				items.add(name);
				counts.add(n);
			}
		}
		if(items.isEmpty())
			return null;
		boolean unique = items.contains("heavy_core")
			|| items.contains("enchanted_golden_apple")
			|| items.contains("flow_armor_trim_smithing_template")
			|| items.contains("flow_banner_pattern")
			|| items.contains("music_disc_creator");
		String u = null;
		for(String cand : new String[]{"heavy_core",
			"enchanted_golden_apple", "flow_armor_trim_smithing_template",
			"flow_banner_pattern", "music_disc_creator"})
			if(items.contains(cand))
			{
				u = cand;
				break;
			}
		return new VaultTables.Ejection(items, counts, unique, u);
	}
	
	private static boolean stackable(String name)
	{
		return !name.equals("enchanted_golden_apple")
			&& !name.equals("music_disc_creator")
			&& !name.endsWith("_smithing_template");
	}
	
	private static String itemName(ItemStack s)
	{
		// registry path without namespace ("heavy_core", not
		// "minecraft:heavy_core") — the names VaultTables uses
		var key = net.minecraft.core.registries.BuiltInRegistries.ITEM
			.getKey(s.getItem());
		return key == null ? "unknown" : key.getPath();
	}
	
	/** Drains finished observations. */
	public List<LootStreams.VaultObservation> drain()
	{
		if(out.isEmpty())
			return List.of();
		List<LootStreams.VaultObservation> r = new ArrayList<>(out);
		out.clear();
		return r;
	}
}
