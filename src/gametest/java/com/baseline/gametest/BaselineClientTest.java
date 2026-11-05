package com.baseline.gametest;

import java.util.ArrayList;

import com.baseline.client.Baseline;
import com.baseline.client.gui.ClickGui;
import com.baseline.client.module.Module;
import com.baseline.client.modules.AttributeSwap;
import com.baseline.client.modules.TBot;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Setting;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.level.levelgen.presets.WorldPresets;

/**
 * End-to-end checks on a real client and integrated server:
 * 1. TBot alone hits the target with the held sword (sword loses durability).
 * 2. TBot + AttributeSwap: the stick is swapped in on the attack tick, the
 *    hit still deals sword damage and the sword keeps its durability.
 * Also captures screenshots of the click GUI and HUD.
 */
public final class BaselineClientTest implements FabricClientGameTest
{
	@Override
	public void runTest(ClientGameTestContext ctx)
	{
		// software rendering in CI is slow: keep the world tiny and flat
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(2);
			mc.options.simulationDistance().set(5);
			mc.options.framerateLimit().set(30);
			mc.options.menuBackgroundBlurriness().set(0);
		});
		try(TestSingleplayerContext sp = ctx.worldBuilder()
			.adjustSettings(state -> {
				var flat = new ArrayList<>(state.getNormalPresetList());
				flat.addAll(state.getAltPresetList());
				flat.stream().filter(e -> e.preset() != null
					&& e.preset().is(WorldPresets.FLAT)).findFirst()
					.ifPresent(state::setWorldType);
			}).create())
		{
			TestServerContext server = sp.getServer();
			ctx.waitTicks(20);
			server.runCommand("gamerule doMobSpawning false");
			server.runCommand("gamerule doDaylightCycle false");
			server.runCommand("time set noon");
			server.runCommand("gamemode survival @a");
			server.runCommand("effect give @a resistance infinite 255 true");
			
			testTBotAlone(ctx, server);
			testAttributeSwap(ctx, server);
			screenshots(ctx);
		}
	}
	
	private void testTBotAlone(ClientGameTestContext ctx,
		TestServerContext server)
	{
		setUpArena(ctx, server);
		configureTBot(ctx);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			Baseline.modules().get(TBot.class).setEnabled(true);
		});
		ctx.waitTicks(50);
		ctx.runOnClient(mc -> Baseline.modules().get(TBot.class)
			.setEnabled(false));
		
		float damage = golemDamage(server);
		int swordWear = ctx.computeOnClient(
			mc -> mc.player.getInventory().getItem(0).getDamageValue());
		log("TBot alone: golem took " + damage + " damage, sword wear "
			+ swordWear);
		check(damage >= 7, "TBot did not hit the golem (damage " + damage + ")");
		check(swordWear > 0, "Sword should lose durability without swapping");
		killGolems(server);
	}
	
	private void testAttributeSwap(ClientGameTestContext ctx,
		TestServerContext server)
	{
		setUpArena(ctx, server);
		configureTBot(ctx);
		ctx.runOnClient(mc -> {
			AttributeSwap swap = Baseline.modules().get(AttributeSwap.class);
			setChoice(swap, "Mode", "SIMPLE");
			set(swap, "Slot", 2.0);
			set(swap, "Swap back", true);
			set(swap, "Swap-back delay", 1.0);
			swap.setEnabled(true);
			Baseline.modules().get(TBot.class).setEnabled(true);
		});
		ctx.waitTicks(50);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
		});
		ctx.waitTicks(5);
		
		float damage = golemDamage(server);
		int swordWear = ctx.computeOnClient(
			mc -> mc.player.getInventory().getItem(0).getDamageValue());
		int selected = ctx.computeOnClient(
			mc -> mc.player.getInventory().getSelectedSlot());
		log("AttributeSwap: golem took " + damage + " damage, sword wear "
			+ swordWear + ", selected slot " + selected);
		// stick hits deal 1; sword-attribute hits deal 7 each
		check(damage >= 7, "Swapped hits did not keep sword damage ("
			+ damage + ")");
		check(swordWear == 0,
			"Sword lost durability although the stick took the hits");
		check(selected == 0, "Did not swap back to the sword");
		killGolems(server);
	}
	
	private void screenshots(ClientGameTestContext ctx)
	{
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(true);
			Baseline.modules().get(AttributeSwap.class).setEnabled(true);
			setChoice(Baseline.modules().get(AttributeSwap.class), "Mode",
				"SMART");
		});
		ctx.waitTicks(5);
		ctx.takeScreenshot("baseline-hud");
		ctx.setScreen(() -> new ClickGui(Baseline.modules()));
		ctx.waitTicks(5);
		ctx.takeScreenshot("baseline-clickgui");
		ctx.setScreen(() -> null);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
		});
	}
	
	// -------------------------------------------------------------- helpers
	
	private void setUpArena(ClientGameTestContext ctx, TestServerContext server)
	{
		killGolems(server);
		server.runCommand("clear @a");
		server.runCommand("item replace entity @a hotbar.0 with diamond_sword");
		server.runCommand("item replace entity @a hotbar.1 with stick");
		server.runCommand("tp @a 0.5 -60 0.5 0 0");
		ctx.waitTicks(3);
		ctx.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
		server.runCommand(
			"summon iron_golem 0.5 -60 3.2 {NoAI:1b,Rotation:[180f,0f]}");
		ctx.waitTicks(10);
	}
	
	private void configureTBot(ClientGameTestContext ctx)
	{
		ctx.runOnClient(mc -> {
			TBot t = Baseline.modules().get(TBot.class);
			setChoice(t, "Targets", "ANYTHING");
			setChoice(t, "Timing", "COOLDOWN");
			set(t, "Charge", 100.0);
			set(t, "Jitter", 0.0);
			set(t, "Reaction", 0.0);
			set(t, "Skip chance", 0.0);
			set(t, "Crit timing", false);
			set(t, "Smash timing", false);
		});
	}
	
	private float golemDamage(TestServerContext server)
	{
		return server.computeOnServer(s -> {
			float total = 0;
			for(var level : s.getAllLevels())
				for(var e : level.getAllEntities())
					if(e instanceof IronGolem g)
						total += g.getMaxHealth() - g.getHealth();
			return total;
		});
	}
	
	private void killGolems(TestServerContext server)
	{
		server.runCommand("kill @e[type=iron_golem]");
	}
	
	@SuppressWarnings("unchecked")
	private static <T> void set(Module m, String name, T value)
	{
		for(Setting<?> s : m.settings())
			if(s.name().equals(name))
			{
				((Setting<T>)s).set(value);
				return;
			}
		throw new AssertionError("No setting " + name + " in " + m.name());
	}
	
	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void setChoice(Module m, String name, String option)
	{
		for(Setting<?> s : m.settings())
			if(s.name().equals(name) && s instanceof Choice c)
			{
				c.fromJson(new com.google.gson.JsonPrimitive(option));
				return;
			}
		throw new AssertionError("No choice " + name + " in " + m.name());
	}
	
	private static void check(boolean ok, String message)
	{
		if(!ok)
			throw new AssertionError(message);
	}
	
	private static void log(String msg)
	{
		System.out.println("[Baseline test] " + msg);
	}
	
}
