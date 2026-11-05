package com.baseline.client.combat;

import java.util.List;
import java.util.regex.Pattern;

import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Setting;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;

/**
 * Reusable "who may be attacked" settings for any combat module. Every entity
 * falls into exactly one category (first match wins: player, pet, villager,
 * golem, neutral, hostile, animal, other), then the modifiers apply.
 */
public final class TargetFilter
{
	public enum BotCheck
	{
		OFF("Off"),
		TAB_LIST("Tab list"),
		STRICT("Strict");

		private final String label;

		BotCheck(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	private static final Pattern VALID_NAME =
		Pattern.compile("^[A-Za-z0-9_]{3,16}$");

	// categories
	public final Toggle players =
		new Toggle("Players", "Attack other players.", true);
	public final Toggle hostiles = new Toggle("Hostiles",
		"Attack monsters (zombies, skeletons, creepers, ...).", true);
	public final Toggle neutrals = new Toggle("Neutrals",
		"Attack mobs that only fight back (endermen, piglins, bees, ...).",
		false);
	public final Toggle animals = new Toggle("Animals",
		"Attack passive animals (cows, pigs, horses, ...).", false);
	public final Toggle villagers = new Toggle("Villagers",
		"Attack villagers and wandering traders.", false);
	public final Toggle golems =
		new Toggle("Golems", "Attack iron and snow golems.", false);
	public final Toggle pets = new Toggle("Pets",
		"Attack tamed animals (anyone's, including yours).", false);
	public final Toggle otherMobs = new Toggle("Other mobs",
		"Attack everything else alive (bats, fish, ...).", false);
	public final Toggle armorStands =
		new Toggle("Armor stands", "Attack armor stands.", false);
	public final Toggle crystals =
		new Toggle("End crystals", "Attack end crystals.", false);

	// modifiers
	public final Toggle invisibles =
		new Toggle("Invisibles", "Attack invisible entities.", true);
	public final Toggle sleeping =
		new Toggle("Sleeping", "Attack sleeping players and mobs.", false);
	public final Toggle named = new Toggle("Named mobs",
		"Attack mobs with a name tag.", true);
	public final Toggle babies =
		new Toggle("Babies", "Attack baby mobs.", true);
	public final Toggle teammates = new Toggle("Teammates",
		"Attack players on your scoreboard team.", false);
	public final Choice<BotCheck> botCheck = new Choice<>("Bot check",
		"Skip fake players. Tab list: not in the player list. Strict: also"
			+ " invalid names, NPC-style UUIDs and impossible zero ping.",
		BotCheck.TAB_LIST);

	public List<Setting<?>> settings()
	{
		return List.of(players, hostiles, neutrals, animals, villagers, golems,
			pets, otherMobs, armorStands, crystals, invisibles, sleeping, named,
			babies, teammates, botCheck);
	}

	public boolean allows(Entity e)
	{
		Minecraft mc = Minecraft.getInstance();
		if(e == mc.player || !e.isAlive() || e.isRemoved())
			return false;
		if(e instanceof ArmorStand)
			return armorStands.on();
		if(e instanceof EndCrystal)
			return crystals.on();
		if(!(e instanceof LivingEntity living))
			return false;

		if(e.isInvisible() && !invisibles.on())
			return false;
		if(living.isSleeping() && !sleeping.on())
			return false;

		if(e instanceof Player p)
			return allowsPlayer(mc, p);

		if(e.hasCustomName() && !named.on())
			return false;
		if(e instanceof AgeableMob a && a.isBaby() && !babies.on())
			return false;
		return categoryOf(e).on();
	}

	private Toggle categoryOf(Entity e)
	{
		if(e instanceof OwnableEntity o && o.getOwnerReference() != null)
			return pets;
		if(e instanceof AbstractVillager)
			return villagers;
		if(e instanceof AbstractGolem && !(e instanceof Enemy))
			return golems;
		if(e instanceof NeutralMob)
			return neutrals;
		if(e instanceof Enemy)
			return hostiles;
		if(e instanceof Animal)
			return animals;
		return otherMobs;
	}

	private boolean allowsPlayer(Minecraft mc, Player p)
	{
		if(!players.on() || p.isSpectator() || p.isCreative())
			return false;
		if(!teammates.on() && mc.player != null && mc.player.isAlliedTo(p))
			return false;
		return !isBot(mc, p);
	}

	public boolean isBot(Minecraft mc, Player p)
	{
		if(botCheck.is(BotCheck.OFF) || mc.getConnection() == null)
			return false;
		PlayerInfo info = mc.getConnection().getPlayerInfo(p.getUUID());
		if(info == null)
			return true;
		if(botCheck.is(BotCheck.TAB_LIST))
			return false;

		if(!VALID_NAME.matcher(p.getName().getString()).matches())
			return true;
		// Mojang accounts use v4 UUIDs, offline mode v3; NPC plugins use v2
		if(p.getUUID().version() == 2)
			return true;
		// real connections never report exactly 0 ms once we have a ping
		return info.getLatency() == 0 && Reach.pingMs() > 0;
	}
}
