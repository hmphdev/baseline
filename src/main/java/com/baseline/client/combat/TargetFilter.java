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

	/**
	 * Why this entity may not be attacked, or {@code null} if it may. The
	 * reason is short so a module can show it on the HUD: "range", "tab
	 * list", "team", ... make it obvious why nothing is happening instead
	 * of leaving a filter to silently reject every player.
	 */
	public String rejection(Entity e)
	{
		Minecraft mc = Minecraft.getInstance();
		if(e == mc.player)
			return "you";
		if(!e.isAlive() || e.isRemoved())
			return "dead";
		if(e instanceof ArmorStand)
			return armorStands.on() ? null : "armor stand";
		if(e instanceof EndCrystal)
			return crystals.on() ? null : "crystal";
		if(!(e instanceof LivingEntity living))
			return "not living";

		if(e.isInvisible() && !invisibles.on())
			return "invisible";
		if(living.isSleeping() && !sleeping.on())
			return "sleeping";

		if(e instanceof Player p)
			return playerRejection(mc, p);

		if(e.hasCustomName() && !named.on())
			return "named";
		if(e instanceof AgeableMob a && a.isBaby() && !babies.on())
			return "baby";
		return categoryOf(e).on() ? null : "type";
	}

	public boolean allows(Entity e)
	{
		return rejection(e) == null;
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

	private String playerRejection(Minecraft mc, Player p)
	{
		if(!players.on())
			return "players off";
		if(p.isSpectator())
			return "spectator";
		if(p.isCreative())
			return "creative";
		if(!teammates.on() && mc.player != null && mc.player.isAlliedTo(p))
			return "same team";
		return isBot(mc, p) ? "tab list" : null;
	}

	public boolean isBot(Minecraft mc, Player p)
	{
		if(botCheck.is(BotCheck.OFF) || mc.getConnection() == null)
			return false;
		PlayerInfo info = mc.getConnection().getPlayerInfo(p.getUUID());
		if(info == null)
			// A server that syncs no player list (or hides it for the match)
			// makes absence meaningless — a 1v1 could hide the opponent and
			// the whole filter would then reject every real player. Only call
			// it a bot when the list demonstrably works, i.e. other players
			// we can see are in it.
			return mc.level != null && mc.level.players().stream()
				.anyMatch(o -> o != p
					&& mc.getConnection().getPlayerInfo(o.getUUID()) != null);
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
