package com.baseline.client.modules;

import java.util.List;

import com.baseline.client.render.EspModule;
import com.baseline.client.render.EspStyle;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;

/** Shows dropped items through walls. */
public final class ItemESP extends EspModule
{
	private static final int COLOR = 0xFFE36E;
	
	private final Choice<EspStyle> style = add(new Choice<>("Style",
		"Box: a frame drawn on screen. Glow: the game's own outline, through"
			+ " walls. Tracers: a line from the middle of the screen to each"
			+ " one.",
		EspStyle.BOX));
	private final Toggle names = add(new Toggle("Names",
		"Item name and count above the box.", true))
		.visibleWhen(() -> style.get().box());
	private final Slider range = add(new Slider("Range",
		"Furthest item to show, in blocks.", 32, 8, 128, 8));
	
	public ItemESP()
	{
		super("ItemESP", "Shows dropped items through walls.");
	}
	
	@Override
	public void collect(float partialTick, List<EspTarget> out)
	{
		boolean box = style.get().box(), tracers = style.get().tracers();
		if(!box && !tracers)
			return;
		for(Entity e : mc.level.entitiesForRendering())
		{
			if(!shows(e))
				continue;
			var stack = ((ItemEntity)e).getItem();
			String label = null;
			if(box && names.on())
				label = stack.getHoverName().getString()
					+ (stack.getCount() > 1 ? " x" + stack.getCount() : "");
			out.add(new EspTarget(lerpedBox(e, partialTick).inflate(0.1),
				COLOR, label, -1, box, true, tracers));
		}
	}
	
	@Override
	public int glowColor(Entity e)
	{
		return style.get().glow() && shows(e) ? COLOR : -1;
	}
	
	private boolean shows(Entity e)
	{
		return e instanceof ItemEntity && e.isAlive()
			&& distSq(e) <= range.value() * range.value();
	}
}
