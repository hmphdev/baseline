package com.baseline.client.modules;

import java.util.List;

import com.baseline.client.render.EspModule;
import com.baseline.client.render.EspStyle;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Enemy;

/** Shows mobs through walls, colored by how dangerous they are. */
public final class MobESP extends EspModule
{
	private static final int HOSTILE = 0xFF5A5A;
	private static final int NEUTRAL = 0xFFC04D;
	private static final int PASSIVE = 0x5BE37D;
	
	private final Choice<EspStyle> style = add(new Choice<>("Style",
		"Box: a frame drawn on screen. Glow: the game's own outline, through"
			+ " walls. Tracers: a line from the middle of the screen to each"
			+ " one.",
		EspStyle.BOX));
	private final Toggle hostiles = add(new Toggle("Hostiles",
		"Monsters (red).", true));
	private final Toggle neutrals = add(new Toggle("Neutrals",
		"Mobs that only fight back: endermen, piglins, wolves (orange).",
		true));
	private final Toggle passive = add(new Toggle("Passive",
		"Animals, villagers, golems (green).", false));
	private final Toggle healthBar = add(new Toggle("Health bar",
		"Health bar beside the box.", true))
		.visibleWhen(() -> style.get().box());
	private final Toggle names = add(new Toggle("Names",
		"Mob name above the box.", false))
		.visibleWhen(() -> style.get().box());
	private final Slider range = add(new Slider("Range",
		"Furthest mob to show, in blocks.", 48, 8, 256, 8));
	
	public MobESP()
	{
		super("MobESP", "Shows mobs through walls.");
	}
	
	@Override
	public void collect(float partialTick, List<EspTarget> out)
	{
		boolean box = style.get().box(), tracers = style.get().tracers();
		if(!box && !tracers)
			return;
		for(Entity e : mc.level.entitiesForRendering())
		{
			int color = colorOf(e);
			if(color < 0)
				continue;
			LivingEntity l = (LivingEntity)e;
			out.add(new EspTarget(lerpedBox(e, partialTick), color,
				box && names.on() ? e.getName().getString() : null,
				box && healthBar.on() ? l.getHealth() / Math.max(1, l.getMaxHealth())
					: -1,
				box, false, tracers));
		}
	}
	
	@Override
	public int glowColor(Entity e)
	{
		return style.get().glow() ? colorOf(e) : -1;
	}
	
	/** The mob's color if it is shown, otherwise -1. */
	private int colorOf(Entity e)
	{
		if(!(e instanceof Mob) || !e.isAlive()
			|| distSq(e) > range.value() * range.value())
			return -1;
		if(e instanceof NeutralMob)
			return neutrals.on() ? NEUTRAL : -1;
		if(e instanceof Enemy)
			return hostiles.on() ? HOSTILE : -1;
		return passive.on() ? PASSIVE : -1;
	}
}
