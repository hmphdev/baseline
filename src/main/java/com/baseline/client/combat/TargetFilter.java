package com.baseline.client.combat;

import java.util.List;

import com.baseline.client.setting.Setting;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Reusable set of "who may be attacked" settings for any combat module. */
public final class TargetFilter
{
	public final Toggle players =
		new Toggle("Players", "Attack other players.", true);
	public final Toggle hostiles =
		new Toggle("Hostiles", "Attack hostile mobs.", true);
	public final Toggle passives =
		new Toggle("Passives", "Attack animals, villagers and golems.", false);
	public final Toggle invisibles =
		new Toggle("Invisibles", "Attack invisible entities.", true);
	public final Toggle teammates = new Toggle("Teammates",
		"Attack players on your scoreboard team.", false);
	public final Toggle ignoreBots = new Toggle("Ignore bots",
		"Skip players missing from the tab list (typical anti-cheat bots).",
		true);
	
	public List<Setting<?>> settings()
	{
		return List.of(players, hostiles, passives, invisibles, teammates,
			ignoreBots);
	}
	
	public boolean allows(Entity e)
	{
		Minecraft mc = Minecraft.getInstance();
		if(e == mc.player || !e.isAlive() || e.isRemoved()
			|| !(e instanceof LivingEntity) || e instanceof ArmorStand)
			return false;
		if(e.isInvisible() && !invisibles.on())
			return false;
		
		if(e instanceof Player p)
		{
			if(!players.on() || p.isSpectator() || p.isCreative())
				return false;
			if(!teammates.on() && mc.player != null && mc.player.isAlliedTo(p))
				return false;
			if(ignoreBots.on() && mc.getConnection() != null
				&& mc.getConnection().getPlayerInfo(p.getUUID()) == null)
				return false;
			return true;
		}
		return e instanceof Enemy ? hostiles.on() : passives.on();
	}
}
