package com.baseline.client.modules;

import java.util.List;

import com.baseline.client.gui.Theme;
import com.baseline.client.render.Esp;
import com.baseline.client.render.EspModule;
import com.baseline.client.render.EspStyle;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/** Shows other players through walls. */
public final class PlayerESP extends EspModule
{
	public enum ColorBy
	{
		DISTANCE("Distance"),
		HEALTH("Health"),
		TEAM("Team");
		
		private final String label;
		
		ColorBy(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	private final Choice<EspStyle> style = add(new Choice<>("Style",
		"Box: a frame drawn on screen. Glow: the game's own outline, through"
			+ " walls. Tracers: a line from the middle of the screen to each"
			+ " one.",
		EspStyle.BOX_GLOW));
	private final Choice<ColorBy> colorBy = add(new Choice<>("Color",
		"Distance: red when close, green when far. Health: red when low."
			+ " Team: their scoreboard team color.",
		ColorBy.DISTANCE));
	private final Toggle names = add(new Toggle("Names",
		"Name, health and distance above the box.", true))
		.visibleWhen(() -> style.get().box());
	private final Toggle healthBar = add(new Toggle("Health bar",
		"Health bar beside the box.", true))
		.visibleWhen(() -> style.get().box());
	private final Toggle invisibles = add(new Toggle("Invisibles",
		"Also show invisible players.", true));
	private final Toggle bots = add(new Toggle("Skip bots",
		"Hide players missing from the tab list (NPCs, anti-cheat bots).",
		true));
	private final Slider range = add(new Slider("Range",
		"Furthest player to show, in blocks.", 128, 16, 512, 16));
	
	public PlayerESP()
	{
		super("PlayerESP", "Shows other players through walls.");
	}
	
	@Override
	public void collect(float partialTick, List<EspTarget> out)
	{
		boolean box = style.get().box(), tracers = style.get().tracers();
		if(!box && !tracers)
			return;
		for(Player p : mc.level.players())
		{
			if(!shows(p))
				continue;
			double dist = Math.sqrt(distSq(p));
			int color = color(p, dist);
			String label = null;
			if(box && names.on())
				label = p.getName().getString() + "  "
					+ Math.round(p.getHealth() + p.getAbsorptionAmount())
					+ "hp  " + Math.round(dist) + "m";
			float hp = box && healthBar.on()
				? p.getHealth() / Math.max(1, p.getMaxHealth()) : -1;
			out.add(new EspTarget(lerpedBox(p, partialTick), color, label, hp,
				box, false, tracers));
		}
	}
	
	@Override
	public int glowColor(Entity e)
	{
		if(!style.get().glow() || !(e instanceof Player p) || !shows(p))
			return -1;
		return color(p, Math.sqrt(distSq(p)));
	}
	
	private boolean shows(Player p)
	{
		if(p == mc.player || !p.isAlive() || p.isSpectator())
			return false;
		if(p.isInvisible() && !invisibles.on())
			return false;
		if(bots.on() && mc.getConnection() != null
			&& mc.getConnection().getPlayerInfo(p.getUUID()) == null)
			return false;
		return distSq(p) <= range.value() * range.value();
	}
	
	private int color(Player p, double dist)
	{
		switch(colorBy.get())
		{
			case HEALTH:
			return healthColor(p.getHealth() / Math.max(1, p.getMaxHealth()));
			case TEAM:
			int c = p.getTeam() == null ? 0xFFFFFF : Esp.vanillaTeamColor(p);
			return c != 0xFFFFFF ? c : Theme.ACCENT & 0xFFFFFF;
			default:
			return distanceColor(dist, range.value());
		}
	}
}
