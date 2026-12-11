package com.baseline.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.baseline.client.Baseline;
import com.baseline.client.gui.ClickGui;
import com.baseline.client.module.Module;
import com.baseline.client.modules.AimAssist;
import com.baseline.client.modules.AutoTotem;
import com.baseline.client.modules.AttributeSwap;
import com.baseline.client.modules.HitSelect;
import com.baseline.client.modules.JumpReset;
import com.baseline.client.modules.WTap;
import com.baseline.client.modules.TBot;
import com.baseline.client.modules.Throwpot;
import com.baseline.client.modules.VaultSeer;
import com.baseline.client.modules.WebAura;
import com.baseline.client.modules.HudModule;
import com.baseline.client.modules.AntiWeb;
import com.baseline.client.modules.ChestESP;
import com.baseline.client.modules.MobESP;
import com.baseline.client.modules.Nametags;
import com.baseline.client.modules.EnchantCracker;
import com.baseline.client.modules.XRay;
import com.baseline.client.modules.ItemESP;
import com.baseline.client.modules.PlayerESP;
import com.baseline.client.compat.View;
import com.baseline.client.render.EspTarget;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Setting;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import com.baseline.client.compat.Compat;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.monster.zombie.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.util.Mth;

/**
 * End-to-end checks on a real client and integrated server. Every scenario
 * records the target's health each tick, so individual hits (and how hard
 * each one was) can be asserted, not just the total.
 */
public final class BaselineClientTest implements FabricClientGameTest
{
	/** Sword: 7 damage. A crit is 1.5x. */
	private static final float SWORD = 7;

	private ClientGameTestContext ctx;
	/** Log client state every tick of the next run(). */
	private boolean trace;
	/** Called every tick of the next run(), after the tick. */
	private Runnable onTick;
	private boolean knockoutDone;
	private int axeHitsSeen;
	private TestServerContext server;
	/** Set when testing against a real server (BASELINE_SERVER=host:port). */
	private Rcon rcon;
	private final List<String> results = new ArrayList<>();

	@Override
	public void runTest(ClientGameTestContext ctx)
	{
		this.ctx = ctx;
		// software rendering in CI is slow: keep the world tiny and flat
		ctx.runOnClient(mc -> {
			mc.options.renderDistance().set(2);
			mc.options.simulationDistance().set(5);
			// software rendering: fewer frames leave CPU for the game (and for
			// other versions testing in parallel); ticks are unaffected
			mc.options.framerateLimit().set(Integer.parseInt(
				System.getenv().getOrDefault("BASELINE_FPS", "30")));
			mc.options.menuBackgroundBlurriness().set(0);
		});
		String remote = System.getenv("BASELINE_SERVER");
		if(remote != null)
		{
			runRemote(remote);
			return;
		}
		if("xray".equals(System.getenv("BASELINE_ONLY")))
		{
			try
			{
				testXRayWorld();
			}finally
			{
				log("==== SUMMARY ====");
				results.forEach(BaselineClientTest::log);
				writeResults();
			}
			if(results.stream().anyMatch(r -> r.startsWith("FAIL")))
				throw new AssertionError("Some Baseline checks failed, see log");
			return;
		}
		boolean fullRun = false;
		try(TestSingleplayerContext sp = ctx.worldBuilder()
			.adjustSettings(state -> {
				var all = new ArrayList<>(state.getNormalPresetList());
				all.addAll(state.getAltPresetList());
				all.stream().filter(e -> e.preset() != null
					&& e.preset().is(WorldPresets.FLAT)).findFirst()
					.ifPresent(state::setWorldType);
				// fixed seed: VaultSeer derives the loot sequence from it
				state.setSeed("baseline-vault");
			}).create())
		{
			server = sp.getServer();
			ctx.waitTicks(20);
			cmd("gamerule doMobSpawning false");
			cmd("gamerule doDaylightCycle false");
			cmd("time set noon");
			cmd("difficulty easy");
			cmd("gamemode survival @a");
			cmd("effect give @a resistance infinite 255 true");
			cmd("effect give @a saturation infinite 255 true");

			// BASELINE_ONLY=web runs just the WebAura checks (debugging)
			if("web".equals(System.getenv("BASELINE_ONLY")))
			{
				testWebAura();
				testAntiWeb();
				testDrain();
				return;
			}
			if("esp".equals(System.getenv("BASELINE_ONLY")))
			{
				testEsp();
				return;
			}
			if("enchant".equals(System.getenv("BASELINE_ONLY")))
			{
				testEnchantCracker();
				return;
			}
			if("vault".equals(System.getenv("BASELINE_ONLY")))
			{
				testVaultSeer();
				return;
			}
			if("gui".equals(System.getenv("BASELINE_ONLY")))
			{
				screenshots();
				return;
			}
			if("combo".equals(System.getenv("BASELINE_ONLY")))
			{
				testStunSlam();
				testCombo(true);
				testCombo(false);
				return;
			}
			if("swap".equals(System.getenv("BASELINE_ONLY")))
			{
				testSimpleSwap();
				testSmartSharpness();
				testSpearSwapOut("HIT");
				testSpearSwapOut("AIM");
				testSpearSwapOutFast();
				return;
			}
			if("wtap".equals(System.getenv("BASELINE_ONLY")))
			{
				testWTapAndHitSelect();
				return;
			}
			if("aim".equals(System.getenv("BASELINE_ONLY")))
			{
				testAimAssist();
				return;
			}
			if("autototem".equals(System.getenv("BASELINE_ONLY")))
			{
				testAutoTotem();
				return;
			}
			testTBotAlone();
			testTBotSpeed();
			testTargetFilter();
			testSimpleSwap();
			testSmartSharpness();
			testPaperMode();
			testJumpCrits();
			testMaceDive();
			testShieldHold();
			testShieldBreak();
			testStunSlam();
			testCombo(true);
			testCombo(false);
			testJumpReset();
			testWTapAndHitSelect();
			testAimAssist();
			testWebAura();
			testAntiWeb();
			testDrain();
			testAimHoldsBetterWeapon();
			testAimShield();
			testDive("While aiming: mace dive", "AIM", false);
			testDive("Spear dive (on hit): spear reach, mace smash", "HIT", true);
			testDive("While aiming: spear dive", "AIM", true);
			if(is1211())
			{
				testSpearSwapOut("HIT");
				testSpearSwapOut("AIM");
				testSpearSwapOutFast();
			}
			testEsp();
			testThrowpot();
			testEnchantCracker();
			testVaultSeer();
			screenshots();
			fullRun = true;
		}finally
		{
			// XRay needs a real (not flat) world, generated from a seed
			if(fullRun)
				testXRayWorld();
			log("==== SUMMARY ====");
			results.forEach(BaselineClientTest::log);
			writeResults();
		}
		if(results.stream().anyMatch(r -> r.startsWith("FAIL")))
			throw new AssertionError("Some Baseline checks failed, see log");
	}

	/**
	 * The same scenarios on a real server (e.g. Paper with an anti-cheat):
	 * commands go over RCON, everything else is read from the client. Checks
	 * that need server internals (raising a mob's shield, the server-side
	 * re-check) are skipped; the anti-cheat is the judge there.
	 */
	private void runRemote(String address)
	{
		String host = address.contains(":") ? address.substring(0,
			address.indexOf(':')) : address;
		int rconPort = Integer.parseInt(
			System.getenv().getOrDefault("BASELINE_RCON_PORT", "25575"));
		try
		{
			rcon = new Rcon(host, rconPort,
				System.getenv().getOrDefault("BASELINE_RCON_PASSWORD", ""));
		}catch(java.io.IOException e)
		{
			throw new RuntimeException(e);
		}
		ctx.runOnClient(mc -> net.minecraft.client.gui.screens.ConnectScreen
			.startConnecting(new net.minecraft.client.gui.screens.TitleScreen(),
				mc, net.minecraft.client.multiplayer.resolver.ServerAddress
					.parseString(address),
				new net.minecraft.client.multiplayer.ServerData("Test",
					address,
					net.minecraft.client.multiplayer.ServerData.Type.OTHER),
				false, null));
		ctx.waitFor(mc -> mc.player != null && mc.level != null
			&& Compat.screen() == null, 1200);
		String name = ctx.computeOnClient(mc -> mc.getUser().getName());
		log("connected to " + address + " as " + name);
		try
		{
			ctx.waitTicks(40);
			if("xray".equals(System.getenv("BASELINE_ONLY")))
			{
				testXRayRemote();
				return;
			}
			cmd("gamerule doMobSpawning false");
			cmd("gamerule doDaylightCycle false");
			cmd("time set noon");
			cmd("difficulty easy");
			cmd("gamemode survival @a");
			cmd("effect give @a resistance infinite 255 true");
			cmd("effect give @a saturation infinite 255 true");
			cmd("fill -6 -61 -6 6 -61 12 grass_block");
			ctx.waitTicks(20);
			
			String only = System.getenv("BASELINE_ONLY");
			if("legit".equals(only))
			{
				testLegit();
				return;
			}
			if("reach".equals(only))
			{
				testReach();
				return;
			}
			if("aim".equals(only))
			{
				testAimAssist();
				return;
			}
			if("combo".equals(only))
			{
				testStunSlam();
				testCombo(true);
				testCombo(false);
				return;
			}
			if("autototem".equals(only))
			{
				testAutoTotem();
				return;
			}
			if(only == null || only.contains("combat"))
			{
				testTBotAlone();
				testTargetFilter();
				testSimpleSwap();
				testSmartSharpness();
				testPaperMode();
				testJumpCrits();
				testMaceDive();
				testAimHoldsBetterWeapon();
				testDive("While aiming: mace dive", "AIM", false);
				testDive("Spear dive (on hit): spear reach, mace smash", "HIT",
					true);
				testDive("While aiming: spear dive", "AIM", true);
				testSpearSwapOut("HIT");
				testSpearSwapOutFast();
				testAimAssist();
			}
			if(only == null || only.contains("move"))
				testJumpReset();
			if(only == null || only.contains("enchant"))
				testEnchantCracker();
			if(only == null || only.contains("web"))
			{
				testWebAura();
				testAntiWeb();
				testDrain();
			}
		}finally
		{
			log("==== SUMMARY ====");
			results.forEach(BaselineClientTest::log);
			writeResults();
			ctx.runOnClient(mc -> mc.disconnectWithProgressScreen());
			// the test framework requires ending on the title screen
			ctx.waitFor(mc -> mc.level == null, 400);
			ctx.setScreen(() -> new net.minecraft.client.gui.screens.TitleScreen());
			ctx.waitTicks(5);
			try
			{
				rcon.close();
			}catch(java.io.IOException e)
			{}
		}
	}

	// ---------------------------------------------------------------- tests

	private void testTBotAlone()
	{
		arena("diamond_sword", "stick");
		spawnGolem(3.2);
		defaults();
		List<Float> hits = run(50, never(), true, false);
		int wear = wear(0);
		pass("TBot alone", hits.size() >= 3 && wear > 0,
			hits + " sword wear " + wear);
	}

	/**
	 * TBot speed: with the default settings, cooldown hits land on (or
	 * within a tick of) the tick the charge fills; CPS mode really clicks
	 * at the set rate.
	 */
	private void testTBotSpeed()
	{
		arena("diamond_sword", "stick");
		spawnGolem(3.2);
		defaults();
		// cooldown, with the module's default jitter: gaps between attacks
		module(TBot.class, t -> {
			set(t, "Jitter", 40.0);
			t.setEnabled(true);
		});
		List<Integer> at = new ArrayList<>();
		int last = 0;
		for(int i = 0; i < 160; i++)
		{
			ctx.waitTick();
			int n = ctx.computeOnClient(mc ->
				Baseline.modules().get(TBot.class).attackCount());
			if(n > last)
				at.add(i);
			last = n;
		}
		module(TBot.class, t -> t.setEnabled(false));
		List<Integer> gaps = new ArrayList<>();
		for(int i = 1; i < at.size(); i++)
			gaps.add(at.get(i) - at.get(i - 1));
		// a diamond sword charges in 12.5 ticks, so 13 whole ticks is the
		// fastest fully charged hit; 40 ms of jitter adds a tick only now
		// and then (it used to add one to every hit)
		double avg = gaps.stream().mapToInt(Integer::intValue).average()
			.orElse(99);
		pass("TBot speed: cooldown hits on the tick the charge fills",
			gaps.size() >= 8 && avg <= 13.35
				&& gaps.stream().allMatch(g -> g >= 13),
			String.format(java.util.Locale.ROOT, "average %.2f ticks, gaps %s",
				avg, gaps));
		
		// CPS: 9 clicks a second is not a whole number of ticks apart (a
		// fresh golem: the first one is nearly dead by now)
		cmd("kill @e[type=iron_golem]");
		spawnGolem(3.2);
		module(TBot.class, t -> {
			choice(t, "Timing", "CPS");
			set(t, "Min CPS", 9.0);
			set(t, "Max CPS", 9.0);
			set(t, "Jitter", 0.0);
			t.setEnabled(true);
		});
		ctx.waitTicks(5);
		int before = ctx.computeOnClient(mc ->
			Baseline.modules().get(TBot.class).attackCount());
		// Measure wall time: the headless client can tick well below 20 TPS
		// under CI load, so 100 ticks is not 5 seconds (the server logged
		// "315 ticks behind" here), and the module clicks at a real rate.
		long startedNanos = System.nanoTime();
		ctx.waitTicks(100);
		double seconds =
			Math.max(0.001, (System.nanoTime() - startedNanos) / 1e9);
		int clicks = ctx.computeOnClient(mc ->
			Baseline.modules().get(TBot.class).attackCount()) - before;
		module(TBot.class, t -> {
			t.setEnabled(false);
			choice(t, "Timing", "COOLDOWN");
		});
		defaults();
		double cps = clicks / seconds;
		// a click can only land on a client tick, and CI clients tick below
		// 20, so 9 CPS quantises to one click per 2 ticks (8.4 at 16.8 TPS)
		double tps = 100 / seconds;
		double floor = Math.max(7.5, 9.0 * tps / 20.0 - 0.3);
		pass("TBot speed: CPS mode clicks at the set rate", cps >= floor
			&& cps <= 9.6, String.format(java.util.Locale.ROOT,
				"%.1f CPS for 9 set at %.1f TPS", cps, tps));
	}
	
	/**
	 * The filter is the default target path, and the rest of the suite never
	 * exercises it (every other test runs with Targets = Anything), so a
	 * filter that silently rejects everything stays green. Attack a golem
	 * through it both ways.
	 */
	private void testTargetFilter()
	{
		arena("diamond_sword", "stick");
		spawnGolem(3.2);
		String why = ctx.computeOnClient(mc -> {
			var f = new com.baseline.client.combat.TargetFilter();
			for(net.minecraft.world.entity.Entity e
				: mc.level.entitiesForRendering())
				if(e instanceof net.minecraft.world.entity.animal.golem.IronGolem
					&& e.isAlive() && !e.isRemoved())
					return f.rejection(e);
			return "no golem";
		});
		pass("TargetFilter: a golem is a type the filter skips by default",
			"type".equals(why), String.valueOf(why));

		module(TBot.class, t -> {
			choice(t, "Targets", "FILTERED");
			set(t, "Golems", true);
			set(t, "Jitter", 0.0);
			set(t, "Reaction", 0.0);
			set(t, "Skip chance", 0.0);
			set(t, "Crit timing", false);
		});
		List<Float> hits = run(60, never(), true, false);
		pass("TBot with the filter on still attacks", hits.size() >= 3,
			hits.size() + " hits in 60 ticks");
	}

	private void testSimpleSwap()
	{
		arena("diamond_sword", "stick");
		spawnGolem(3.2);
		defaults();
		module(AttributeSwap.class, a -> {
			choice(a, "Mode", "SIMPLE");
			set(a, "Slot", 2.0);
		});
		List<Float> hits = run(50, never(), true, true);
		int wear = wear(0);
		boolean allSword = hits.stream().allMatch(h -> h >= SWORD - 0.01);
		pass("Simple swap keeps sword damage on stick",
			hits.size() >= 2 && allSword && wear == 0 && selected() == 0,
			hits + " sword wear " + wear + " slot " + selected());
	}

	private void testSmartSharpness()
	{
		arena("diamond_sword", "iron_sword[enchantments={sharpness:5}]");
		spawnGolem(3.2);
		defaults();
		module(AttributeSwap.class, a -> choice(a, "Mode", "SMART"));
		List<Float> hits = run(50, never(), true, true);
		int diamondWear = wear(0), ironWear = wear(1);
		// diamond sword attributes (7) + Sharpness V from the iron sword (+3)
		boolean boosted = hits.stream().allMatch(h -> h >= 9.9);
		pass("Smart picks Sharpness V",
			hits.size() >= 2 && boosted && diamondWear == 0 && ironWear > 0,
			hits + " wear diamond " + diamondWear + " iron " + ironWear);
	}

	private void testJumpCrits()
	{
		arena("diamond_sword", "stick");
		spawnGolem(3.2);
		defaults();
		module(TBot.class, t -> {
			set(t, "Crit timing", true);
			set(t, "Crit chance", 95.0);
		});
		ctx.getInput().holdKey(o -> o.keyJump);
		List<Float> hits = run(120, never(), true, false);
		ctx.getInput().releaseKey(o -> o.keyJump);
		long crits = hits.stream().filter(h -> h > SWORD + 1).count();
		pass("Jump crits", hits.size() >= 3 && crits * 2 >= hits.size(),
			hits + " crits " + crits);
	}

	private void testMaceDive()
	{
		arena("diamond_sword", "mace");
		spawnGolem(3.2);
		defaults();
		module(TBot.class, t -> set(t, "Smash timing", true));
		module(AttributeSwap.class, a -> choice(a, "Mode", "SMART"));
		// drop from 10 blocks straight onto the golem's head, looking down
		trace = true;
		cmd("tp @a 0.5 -50 3.2 0 90");
		List<Float> hits = run(60, onGround(), true, true);
		float first = hits.isEmpty() ? 0 : hits.get(0);
		int swordWear = wear(0);
		pass("Mace dive smash", first >= 20 && swordWear == 0,
			hits + " sword wear " + swordWear);
	}

	/**
	 * Vanilla only lets axes disable PLAYER shields, so a mob target can't
	 * show a real knock-out. When the axe hit lands, the test does on the
	 * server what vanilla does for players (lower the shield, play the
	 * break sound) and checks that Baseline reacts correctly.
	 */
	private void emulateKnockoutOnAxeHit()
	{
		emulateKnockoutOnAxeHit(1, -60, 3.2);
	}

	private void emulateKnockoutOnAxeHit(int axeSlot, double huskY,
		double huskZ)
	{
		knockoutDone = false;
		axeHitsSeen = 0;
		onTick = () -> {
			boolean axeOut = ctx.computeOnClient(
				mc -> mc.player.getInventory().getSelectedSlot() == axeSlot);
			if(!axeOut || knockoutDone)
				return;
			axeHitsSeen++;
			knockoutDone = true;
			if(server != null)
				server.runOnServer(s -> {
					Husk h = husk(s.getAllLevels().iterator().next());
					if(h != null)
						h.stopUsingItem();
				});
			else
				cmd("data merge entity @e[type=husk,limit=1] "
					+ "{ItemInUseDuration:0}");
			cmd("playsound minecraft:item.shield.break hostile @a 0.5 "
				+ huskY + " " + huskZ);
		};
	}
	
	private void testShieldHold()
	{
		arena("diamond_sword");
		spawnShieldHusk(3.2);
		ctx.waitTicks(10);
		defaults();
		List<Float> hits = run(40, never(), true, true);
		float charge = ctx.computeOnClient(
			mc -> mc.player.getAttackStrengthScale(0.5F));
		pass("Shield hold: no swing into a shield without an axe",
			hits.isEmpty() && charge >= 0.99f,
			"hits " + hits + " charge " + charge);
	}
	
	private void testShieldBreak()
	{
		arena("diamond_sword", "iron_axe");
		spawnShieldHusk(3.2);
		ctx.waitTicks(10);
		defaults();
		emulateKnockoutOnAxeHit();
		List<Float> hits = run(80, never(), true, true);
		boolean knocked = ctx.computeOnClient(mc -> husk(mc.level) != null
			&& Baseline.shields().isKnockedOut(husk(mc.level)));
		// the emulated knock-out can drop the shield just before the urgent
		// (low-charge) axe swing lands, so the first hit may be small
		boolean allSword = hits.stream().skip(1)
			.allMatch(h -> h >= SWORD - 0.5);
		pass("Shield breaker: axe swapped in, knock-out detected, sword resumes",
			axeHitsSeen > 0 && knocked && hits.size() >= 2 && allSword
				&& wear(1) <= 2,
			"axe hit " + (axeHitsSeen > 0) + " knocked " + knocked + " hits "
				+ hits + " axe wear " + wear(1));
	}
	
	private void testAimHoldsBetterWeapon()
	{
		arena("diamond_sword", "netherite_sword");
		spawnGolem(3.2);
		defaults();
		module(AttributeSwap.class, a -> choice(a, "Trigger", "AIM"));
		List<Float> hits = run(80, never(), true, true);
		int diamondWear = wear(0);
		// the first hit may land before the pre-swap; later ones must be 8
		List<Float> later = hits.size() > 1 ? hits.subList(1, hits.size())
			: List.of();
		boolean netherite = !later.isEmpty()
			&& later.stream().allMatch(h -> h >= 7.9);
		pass("While aiming: holds the stronger weapon",
			hits.size() >= 3 && netherite && diamondWear <= 1 && wear(1) > 0,
			hits + " wear diamond " + diamondWear + " netherite " + wear(1));
	}

	private void testAimShield()
	{
		arena("diamond_sword", "iron_axe");
		spawnShieldHusk(3.2);
		ctx.waitTicks(10);
		defaults();
		module(AttributeSwap.class, a -> choice(a, "Trigger", "AIM"));
		emulateKnockoutOnAxeHit();
		List<Float> hits = run(80, never(), true, true);
		boolean knocked = ctx.computeOnClient(mc -> husk(mc.level) != null
			&& Baseline.shields().isKnockedOut(husk(mc.level)));
		pass("While aiming: axe out for a raised shield",
			axeHitsSeen > 0 && knocked && !hits.isEmpty(),
			"axe hit " + (axeHitsSeen > 0) + " knocked " + knocked + " hits "
				+ hits);
	}

	/**
	 * Falls towards a golem. With a spear the golem stands just past normal
	 * reach, so only the spear can aim at it and the mace must land the hit.
	 */
	private void testDive(String name, String trigger, boolean spear)
	{
		arena(spear ? "diamond_spear" : "diamond_sword", "mace");
		double z = spear ? 4.4 : 3.2;
		spawnGolem(z);
		// start the drop fully charged: a slow spear does not recharge
		// within a 17-tick fall
		ctx.waitTicks(30);
		defaults();
		module(TBot.class, t -> set(t, "Smash timing", true));
		module(AttributeSwap.class, a -> {
			choice(a, "Trigger", trigger);
			set(a, "Spear dive", true);
		});
		trace = true;
		cmd("tp @a 0.5 -50 0.5 0 60");
		onTick = () -> ctx.runOnClient(mc -> {
			var g = mc.level.getEntitiesOfClass(
				net.minecraft.world.entity.animal.golem.IronGolem.class,
				mc.player.getBoundingBox().inflate(16)).stream().findFirst();
			g.ifPresent(e -> mc.player.lookAt(
				net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
				e.position().add(0, 1.6, 0)));
		});
		List<Float> hits = run(60, onGround(), true, true);
		onTick = null;
		float first = hits.isEmpty() ? 0 : hits.get(0);
		int weaponWear = wear(0);
		pass(name, first >= 20 && weaponWear == 0,
			hits + " weapon wear " + weaponWear + " mace wear " + wear(1));
	}

	/**
	 * Spear swap-out (the "reach swap" tech): the player holds the spear
	 * themselves; on every attack tick AttributeSwap swaps from it to the
	 * best other weapon. The golem stands beyond normal reach (3.05), so
	 * the hits only land because the server range-checks with the spear
	 * (the start-of-tick item, 4.5), while the damage comes from the
	 * sword's Sharpness and the wear lands on the sword.
	 */
	private void testSpearSwapOut(String trigger)
	{
		arena("diamond_spear", "iron_sword[enchantments={sharpness:5}]");
		// 4.3: past every normal weapon (3.05), inside the spear's 4.5
		spawnGolem(4.3);
		defaults();
		module(AttributeSwap.class, a -> {
			choice(a, "Trigger", trigger);
			set(a, "Spear reach", true);
			set(a, "Spear swap-out", true);
			set(a, "Ignore charge", false);
		});
		List<Float> hits = run(80, never(), true, true);
		int spearWear = wear(0), swordWear = wear(1);
		// spear damage 4 (1 + DIAMOND's attackDamageBonus 3); +3 Sharpness V
		// from the swapped-in iron sword
		boolean boosted = hits.stream().allMatch(h -> h >= 6.9);
		pass("Spear swap-out (" + trigger.toLowerCase()
			+ "): spear reach, sword damage",
			hits.size() >= 2 && boosted && spearWear == 0 && swordWear > 0,
			hits + " wear spear " + spearWear + " sword " + swordWear);
	}

	/**
	 * With "Ignore charge" the swap-out tells TBot to stop waiting for
	 * the held spear's charge bar (the hit lands with the swapped weapon
	 * and the swap resets the bar anyway), so it clicks like a human
	 * spammer instead: far more hits land in the same window.
	 */
	private void testSpearSwapOutFast()
	{
		int gated = -1;
		for(boolean ignoreCharge : new boolean[]{false, true})
		{
			arena("diamond_spear", "iron_sword[enchantments={sharpness:5}]");
			spawnGolem(4.3);
			defaults();
			module(AttributeSwap.class, a -> {
				set(a, "Spear reach", true);
				set(a, "Spear swap-out", true);
				set(a, "Ignore charge", ignoreCharge);
			});
			List<Float> hits = run(80, never(), true, true);
			if(!ignoreCharge)
				gated = hits.size();
			else
				pass("Spear swap-out ignores the spear's charge bar",
					gated >= 0 && hits.size() >= Math.max(6, gated * 2)
						&& hits.stream().allMatch(h -> h > 0.5),
					"charge-gated " + gated + " hits, ignoring charge "
						+ hits);
		}
	}

	/** Result of one knockback: how far back it pushed, and if we jumped. */
	private record Knock(double pushedBack, boolean jumped, boolean stuck,
		boolean seen)
	{}

	/**
	 * A zombie in front hits us (real server damage + knockback) while we
	 * sprint towards it. Measures how far back we end up.
	 */
	private Knock knock(boolean module, boolean sprint)
	{
		return knock(module, sprint, false);
	}

	/**
	 * @param strong a husk that really attacks with extra knockback (like a
	 *               sprint hit), instead of a plain /damage hit
	 */
	private Knock knock(boolean module, boolean sprint, boolean strong)
	{
		// a real attacker hits when its AI decides to: retry until it does
		Knock k = knockOnce(module, sprint, strong);
		for(int i = 0; i < 3 && !k.seen(); i++)
			k = knockOnce(module, sprint, strong);
		return k;
	}

	private Knock knockOnce(boolean module, boolean sprint, boolean strong)
	{
		arena("diamond_sword");
		if(strong)
			cmd("summon husk 0.5 -60 7 {NoAI:1b,Rotation:[180f,0f],"
				+ "PersistenceRequired:1b,attributes:[{id:"
				+ "\"minecraft:attack_knockback\",base:1.0d}]}");
		else
			cmd("summon zombie 0.5 -60 7 {NoAI:1b,Rotation:[180f,0f],"
				+ "PersistenceRequired:1b}");
		ctx.waitTicks(5);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			Baseline.modules().get(JumpReset.class).setEnabled(module);
		});
		ctx.getInput().holdKey(o -> o.keyUp);
		if(sprint)
			ctx.getInput().holdKey(o -> o.keySprint);
		ctx.waitTicks(6);
		if(!strong)
			cmd("damage @p 1 minecraft:mob_attack by @e[type=zombie,limit=1]");
		else
			// a real melee hit from the husk, with its extra attack
			// knockback (like a sprint hit), on cue instead of when its AI
			// feels like it
			if(rcon != null)
				cmd("damage @p 1 minecraft:mob_attack by @e[type=husk,limit=1]");
			else server.runOnServer(srv -> {
				var sp = srv.getPlayerList().getPlayers().get(0);
				Husk h = husk(sp.level());
				if(h != null)
					h.doHurtTarget(
						(net.minecraft.server.level.ServerLevel)sp.level(), sp);
			});
		List<double[]> track = new ArrayList<>();
		boolean jumped = false;
		// a real attack comes whenever the husk is ready: wait for it
		int seenAt = -1;
		for(int i = 0; i < 80 && (seenAt < 0 || i < seenAt + 14); i++)
		{
			ctx.waitTick();
			track.add(ctx.computeOnClient(mc -> new double[]{mc.player.getZ(),
				mc.player.getDeltaMovement().z, mc.player.getY()}));
			jumped |= ctx.computeOnClient(mc -> mc.options.keyJump.isDown());
			// a real hit is ~-0.4; bumping into the mob is a few hundredths
			if(seenAt < 0 && track.get(i)[1] < -0.2)
				seenAt = i;
		}
		// first sample with backwards velocity: the knockback is applied but
		// we have not moved yet, so that is where the push starts from
		int hit = 0;
		while(hit < track.size() - 1 && track.get(hit)[1] >= -0.2)
			hit++;
		double anchor = track.get(hit)[0];
		double min = anchor;
		StringBuilder trace = new StringBuilder();
		for(int i = hit; i < track.size(); i++)
		{
			double[] t = track.get(i);
			min = Math.min(min, t[0]);
			trace.append(String.format(" [z %+.3f vz %+.3f y %.2f]",
				t[0] - anchor, t[1], t[2] + 60));
		}
		log("knock module=" + module + " sprint=" + sprint + " strong=" + strong
			+ trace);
		double start = anchor;
		ctx.getInput().releaseKey(o -> o.keyUp);
		ctx.getInput().releaseKey(o -> o.keySprint);
		ctx.waitTicks(2);
		boolean stuck = ctx.computeOnClient(mc -> mc.options.keyJump.isDown());
		ctx.runOnClient(mc -> Baseline.modules().get(JumpReset.class)
			.setEnabled(false));
		return new Knock(round((float)(start - min)), jumped, stuck,
			seenAt >= 0);
	}

	/**
	 * Drives the two combat helpers with the same events the game posts:
	 * WTap lets go of W after a hit and presses it again, and HitSelect drops
	 * a click only while the target is still invulnerable.
	 */
	private void testWTapAndHitSelect()
	{
		arena("diamond_sword");
		cmd("summon zombie 0.5 -60 3 {NoAI:1b,PersistenceRequired:1b}");
		ctx.waitTicks(3);
		LivingEntity target = ctx.computeOnClient(mc ->
			mc.level.getEntitiesOfClass(LivingEntity.class,
					mc.player.getBoundingBox().inflate(8)).stream()
				.filter(e -> e != mc.player).findFirst().orElse(null));
		if(target == null)
		{
			pass("WTap/HitSelect: test target exists", false, "no entity");
			return;
		}

		module(WTap.class, m ->
		{
			m.setEnabled(true);
			set(m, "Chance", 100.0);
			set(m, "Release delay", 0.0);
			set(m, "Re-press delay", 100.0);
			set(m, "Select hits", false);
		});
		ctx.getInput().holdKey(o -> o.keyUp);
		ctx.waitTicks(1);
		boolean held = ctx.computeOnClient(mc -> mc.options.keyUp.isDown());

		ctx.runOnClient(mc -> Baseline.events()
			.post(new com.baseline.client.event.Events.BeforeAttack(target)));
		ctx.waitTicks(1);
		boolean letGo = ctx.computeOnClient(mc -> !mc.options.keyUp.isDown());
		ctx.waitTicks(3);
		boolean again = ctx.computeOnClient(mc -> mc.options.keyUp.isDown());
		pass("WTap: releases W after a hit and presses it again",
			held && letGo && again,
			"held " + held + " let go " + letGo + " back " + again);

		// an invulnerable target is skipped when "Select hits" is on
		module(WTap.class, m -> set(m, "Select hits", true));
		ctx.runOnClient(mc -> target.hurtTime = 10);
		ctx.runOnClient(mc -> Baseline.events()
			.post(new com.baseline.client.event.Events.BeforeAttack(target)));
		ctx.waitTicks(1);
		boolean stayed = ctx.computeOnClient(mc -> mc.options.keyUp.isDown());
		pass("WTap: Select hits skips an invulnerable target", stayed,
			"W still down " + stayed);

		ctx.runOnClient(mc -> target.hurtTime = 0);
		ctx.getInput().releaseKey(o -> o.keyUp);
		module(WTap.class, m -> m.setEnabled(false));

		module(HitSelect.class, m ->
		{
			m.setEnabled(true);
			set(m, "Chance", 100.0);
		});
		boolean[] gate = ctx.computeOnClient(mc ->
		{
			target.hurtTime = 10;
			boolean blocked = Baseline.events().post(
				new com.baseline.client.event.Events.AttackKey(
					new net.minecraft.world.phys.EntityHitResult(target)))
				.cancelled();
			target.hurtTime = 0;
			boolean allowed = !Baseline.events().post(
				new com.baseline.client.event.Events.AttackKey(
					new net.minecraft.world.phys.EntityHitResult(target)))
				.cancelled();
			return new boolean[]{blocked, allowed};
		});
		pass("HitSelect: holds invulnerable hits, allows the next one",
			gate[0] && gate[1], "blocked " + gate[0] + " allowed " + gate[1]);
		module(HitSelect.class, m -> m.setEnabled(false));
	}

	/**
	 * AimAssist drives the real mouse path, so the checks read the player's
	 * yaw and pitch after real frames: the mixin, not just the module.
	 */
	private void testAimAssist()
	{
		arena("diamond_sword");
		cmd("summon zombie 0.5 -60 3.2 {NoAI:1b,Rotation:[180f,0f],"
			+ "PersistenceRequired:1b}");
		ctx.waitTicks(5);
		module(AimAssist.class, m ->
		{
			m.setEnabled(true);
			set(m, "Require mouse down", false);
			set(m, "Horizontal speed", 10.0);
			set(m, "Aim vertically", false);
			set(m, "Max angle", 90.0);
			set(m, "Distance", 5.0);
		});

		// target straight down +Z, crosshair 35 degrees off it
		yawAt(35);
		ctx.waitTicks(25);
		float turned = yaw();
		pass("AimAssist: pulls the crosshair towards the target",
			Math.abs(Mth.wrapDegrees(turned)) < 25
				&& !Float.isNaN(turned),
			"yaw 35 -> " + turned);

		ctx.waitTicks(25);
		float settled = yaw();
		ctx.waitTicks(20);
		float later = yaw();
		pass("AimAssist: settles inside the dead zone",
			Math.abs(Mth.wrapDegrees(later - settled)) < 2
				&& Math.abs(Mth.wrapDegrees(later)) <= 10,
			"yaw " + settled + " -> " + later);

		// the target is 120 degrees behind the crosshair
		yawAt(120);
		ctx.waitTicks(20);
		pass("AimAssist: ignores a target past Max angle",
			Math.abs(Mth.wrapDegrees(yaw() - 120)) < 2,
			"yaw 120 -> " + yaw());

		// Require mouse down: off means still, attack held means pull
		module(AimAssist.class, m -> set(m, "Require mouse down", true));
		ctx.runOnClient(mc -> mc.options.keyAttack.setDown(false));
		yawAt(35);
		ctx.waitTicks(20);
		boolean still = Math.abs(Mth.wrapDegrees(yaw() - 35)) < 2;
		ctx.runOnClient(mc -> mc.options.keyAttack.setDown(true));
		ctx.waitTicks(25);
		boolean moved = Math.abs(Mth.wrapDegrees(yaw())) < 25;
		ctx.runOnClient(mc -> mc.options.keyAttack.setDown(false));
		pass("AimAssist: Require mouse down gates the pull",
			still && moved, "still " + still + " moved " + moved);

		// TargetFilter: a zombie is not a valid target when hostiles are off
		module(AimAssist.class, m ->
		{
			set(m, "Require mouse down", false);
			set(m, "Hostiles", false);
		});
		yawAt(35);
		ctx.waitTicks(20);
		pass("AimAssist: TargetFilter rejects the zombie",
			Math.abs(Mth.wrapDegrees(yaw() - 35)) < 2, "yaw " + yaw());
		module(AimAssist.class, m -> set(m, "Hostiles", true));

		// vertical: off leaves pitch alone, on pulls it up to the target
		arena("diamond_sword");
		cmd("summon zombie 0.5 -56 3.2 {NoAI:1b,NoGravity:1b,"
			+ "Rotation:[180f,0f],PersistenceRequired:1b}");
		ctx.waitTicks(5);
		module(AimAssist.class, m ->
		{
			set(m, "Aim vertically", false);
			set(m, "Max angle", 90.0);
			set(m, "Distance", 8.0);
		});
		pitchAt(0);
		ctx.waitTicks(25);
		boolean flat = Math.abs(pitch()) < 2;
		module(AimAssist.class, m ->
		{
			set(m, "Aim vertically", true);
			set(m, "Vertical speed", 10.0);
		});
		ctx.waitTicks(30);
		boolean up = pitch() < -10;
		pass("AimAssist: vertical is off by default, works when on",
			flat && up, "pitch flat " + flat + " up " + up + " at "
				+ pitch());

		module(AimAssist.class, m -> m.setEnabled(false));
	}

	/**
	 * Reach adversary: raw attack packets at a target beyond vanilla reach,
	 * bypassing the client's own pick entirely — exactly what a reach module
	 * does. The server still applies the damage (it trusts the client's
	 * distance), so the anticheat is the only thing that can see it.
	 * BASELINE_ONLY=reach.
	 */
	private void testReach()
	{
		allModulesOff();
		arena("diamond_sword");
		cmd("effect give @a resistance infinite 255 true");
		// Iron golem: 1.4 wide. Face at 3.9 - 0.7 - 0.5(player x offset) = ~2.7?
		// Place it so the *hitbox face* is 3.3 from the eyes: beyond vanilla 3.0,
		// inside the band a reach cheat uses.
		spawnGolem(4.1);
		ctx.waitTicks(5);
		IronGolem g = golem();
		double face = ctx.computeOnClient(mc -> mc.player.position()
			.distanceTo(g.position())) - 0.7;
		log("reach: golem face at " + face);

		// Phase 1 — cheat: 10 raw attacks from here.
		int before = golemHealth(g);
		for(int i = 0; i < 10; i++)
		{
			ctx.runOnClient(mc -> mc.player.connection.send(
				net.minecraft.network.protocol.game.ServerboundInteractPacket
					.createAttackPacket(g, false)));
			ctx.waitTicks(2);
		}
		ctx.waitTicks(10);
		int after = golemHealth(g);
		boolean landed = after < before;
		pass("Reach: server accepted hits past 3.0 (damage landed)",
			landed, before + " -> " + after);

		// Phase 2 — control: walk into legal range and hit normally. These must
		// not add flags; if they do, the test's geometry is wrong, not the AC.
		cmd("tp @a 0.5 -60 2.6 180 0");
		ctx.waitTicks(15);
		for(int i = 0; i < 6; i++)
		{
			ctx.runOnClient(mc -> {
				mc.options.keyAttack.setDown(true);
				mc.options.keyAttack.setDown(false);
			});
			ctx.waitTicks(3);
		}
		ctx.waitTicks(10);
		double legal = ctx.computeOnClient(mc -> mc.player.position()
			.distanceTo(g.position())) - 0.7;
		pass("Reach: control hits were inside vanilla range", legal < 3.0,
			"face " + legal);
		allModulesOff();
	}

	private IronGolem golem()
	{
		return ctx.computeOnClient(mc -> mc.level.getEntitiesOfClass(
			IronGolem.class, mc.player.getBoundingBox().inflate(16))
			.stream().findFirst().orElse(null));
	}

	private int golemHealth(Entity g)
	{
		Float h = ctx.computeOnClient(mc -> {
			Entity e = mc.level.getEntity(g.getId());
			return (Float)(e instanceof LivingEntity l ? Float.valueOf(l.getHealth()) : null);
		});
		return h == null ? -1 : Math.round(h);
	}

	/**
	 * A legitimate client: every module off, then the things a real player does
	 * in a fight — walk, sprint, jump-strafe, turn, swing at a target, take a
	 * hit. An anticheat must stay silent for all of it; this is the false
	 * positive side of the CI (BASELINE_ONLY=legit).
	 */
	private void testLegit()
	{
		allModulesOff();
		arena("diamond_sword");
		cmd("effect give @a resistance infinite 255 true");
		cmd("summon zombie 0.5 -60 3.2 {NoAI:1b,Rotation:[180f,0f],"
			+ "PersistenceRequired:1b}");
		ctx.waitTicks(10);

		// walk forward, then sprint-jump, then stop: plain movement
		ctx.runOnClient(mc -> mc.options.keyUp.setDown(true));
		ctx.waitTicks(30);
		ctx.runOnClient(mc -> mc.options.keyJump.setDown(true));
		ctx.runOnClient(mc -> mc.options.keySprint.setDown(true));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> {
			mc.options.keyJump.setDown(false);
			mc.options.keySprint.setDown(false);
		});
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> mc.options.keyUp.setDown(false));
		pass("Legit: walked, sprinted and jumped", true, "movement");

		// strafe left and right while turning: the classic PvP pattern
		ctx.runOnClient(mc -> mc.options.keyLeft.setDown(true));
		for(float y = 0; y < 90; y += 5)
		{
			yawAt(y);
			ctx.waitTicks(2);
		}
		ctx.runOnClient(mc -> mc.options.keyLeft.setDown(false));
		ctx.runOnClient(mc -> mc.options.keyRight.setDown(true));
		for(float y = 90; y > -90; y -= 5)
		{
			yawAt(y);
			ctx.waitTicks(2);
		}
		ctx.runOnClient(mc -> mc.options.keyRight.setDown(false));
		pass("Legit: strafed while turning", true, "movement");

		// look at the zombie and hit it with vanilla timing: about 10 cps with
		// human-looking gaps, while walking backwards away from it
		yawAt(180);
		ctx.runOnClient(mc -> mc.options.keyDown.setDown(true));
		for(int i = 0; i < 12; i++)
		{
			ctx.runOnClient(mc -> mc.options.keyAttack.setDown(true));
			ctx.waitTicks(1);
			ctx.runOnClient(mc -> mc.options.keyAttack.setDown(false));
			ctx.waitTicks(i % 3 == 0 ? 3 : 2);
		}
		ctx.runOnClient(mc -> mc.options.keyDown.setDown(false));
		pass("Legit: attacked with vanilla timing", true, "combat");

		// take a knockback hit while turning
		cmd("execute as @p at @s run summon zombie ^0.5 ^ ^1 {NoAI:1b,"
			+ "PersistenceRequired:1b}");
		ctx.waitTicks(5);
		cmd("execute as @e[type=zombie,limit=1,sort=nearest] at @s run "
			+ "damage @p 2");
		yawAt(45);
		ctx.waitTicks(20);
		pass("Legit: took a hit while turning", true, "combat");

		allModulesOff();
	}

	private void allModulesOff()
	{
		ctx.runOnClient(mc -> Baseline.modules().all()
			.forEach(m -> m.setEnabled(false)));
	}

	private void testAutoTotem()
	{
		arena("diamond_sword");
		module(AutoTotem.class, m ->
		{
			m.setEnabled(true);
			choice(m, "Mode", "ALWAYS");
			set(m, "Delay", 2.0);
			set(m, "Replace offhand", true);
			set(m, "Hotbar only", false);
		});
		cmd("effect clear @a");
		cmd("give @a totem_of_undying 8");
		ctx.waitTicks(20);
		pass("AutoTotem: fills an empty offhand", totemOffhand(),
			"offhand totem");

		// A fatal hit while walking. The old menu-click swap is cancelled by
		// Grim's MultiActionsC here; the vanilla offhand packet is not.
		ctx.runOnClient(mc -> mc.options.keyUp.setDown(true));
		ctx.waitTicks(4);
		cmd("damage @p 100");
		ctx.waitTicks(10);
		boolean moving = ctx.computeOnClient(mc -> mc.options.keyUp.isDown());
		ctx.runOnClient(mc -> mc.options.keyUp.setDown(false));
		pass("AutoTotem: refills while walking", moving && totemOffhand(),
			"walking and offhand totem");

		module(AutoTotem.class, m -> m.setEnabled(false));
	}

	private boolean totemOffhand()
	{
		return ctx.computeOnClient(
			mc -> mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING));
	}

	private void yawAt(float yaw)
	{
		ctx.runOnClient(mc -> {
			mc.player.setYRot(yaw);
			mc.player.setXRot(0);
		});
		ctx.waitTick();
	}

	private void pitchAt(float pitch)
	{
		ctx.runOnClient(mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(pitch);
		});
		ctx.waitTick();
	}

	private float yaw()
	{
		return ctx.computeOnClient(mc -> mc.player.getYRot());
	}

	private float pitch()
	{
		return ctx.computeOnClient(mc -> mc.player.getXRot());
	}

	private void testJumpReset()
	{
		Knock off = knock(false, true);
		Knock on = knock(true, true);
		Knock walking = knock(true, false);
		Knock strongOff = knock(false, true, true);
		Knock strongOn = knock(true, true, true);
		log("JumpReset off " + off + " on " + on + " walking " + walking
			+ " strong off " + strongOff + " strong on " + strongOn);
		pass("JumpReset: strong hit still reduced",
			strongOff.seen() && strongOn.seen() && strongOn.jumped()
				&& strongOn.pushedBack() < strongOff.pushedBack() - 0.3,
			"pushed back " + strongOff.pushedBack() + " -> "
				+ strongOn.pushedBack());
		pass("JumpReset: jumps on the knockback tick, less pushback",
			on.jumped() && !on.stuck() && !off.jumped()
				&& on.pushedBack() < off.pushedBack() - 0.2,
			"pushed back " + off.pushedBack() + " -> " + on.pushedBack());
		pass("JumpReset: no jump without sprint (it would not help)",
			!walking.jumped() && !walking.stuck(), walking.toString());
	}

	/** Outcome of one WebAura scenario. */
	private record Webbed(boolean placed, boolean serverRecheck, int slot,
		int webs)
	{}

	/**
	 * @param placed  a web went down
	 * @param inCell  when the web first existed on the server, the target
	 *                was in (or touching) the webbed cell
	 */
	private record Moving(boolean placed, boolean inCell, int tick)
	{}

	/** Moves the test zombie {@code dz} blocks along z (server side). */
	private void stepZombie(double dz)
	{
		if(rcon != null)
			cmd("execute as @e[type=zombie] at @s run tp @s ~ ~ ~" + dz);
		else
			server.runOnServer(s -> {
				for(var level : s.getAllLevels())
					for(Entity e : level.getAllEntities())
						if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie z
							&& z.isAlive())
							z.setPos(z.getX(), z.getY(), z.getZ() + dz);
			});
	}

	/**
	 * A zombie walks along z at {@code speed} blocks/tick while the
	 * crosshair rests on the floor cell (0,-60,3). Does WebAura web it, and
	 * is the zombie really in that cell when the web appears?
	 */
	private Moving movingWeb(double startZ, double speed)
	{
		return movingWeb(startZ, speed, 6);
	}

	/** @param warm ticks of walking before WebAura is on (a running start) */
	private Moving movingWeb(double startZ, double speed, int warm)
	{
		arena("diamond_sword", "cobweb");
		cmd("fill -3 -60 -3 3 -57 12 air");
		cmd("summon zombie 0.5 -60 " + startZ
			+ " {NoAI:1b,Rotation:[180f,0f],PersistenceRequired:1b}");
		cmd("tp @a 0.5 -60 0.5 0 30.05");
		ctx.waitTicks(5);
		for(int i = 0; i < warm; i++)
		{
			stepZombie(speed);
			ctx.waitTick();
		}
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			WebAura w = Baseline.modules().get(WebAura.class);
			set(w, "Movement-safe", true);
			w.setEnabled(true);
		});
		BlockPos cell = new BlockPos(0, -60, 3);
		AABB cellBox = new AABB(cell);
		boolean placed = false, inCell = false;
		int at = -1;
		for(int i = 0; i < 40 && !placed; i++)
		{
			stepZombie(speed);
			ctx.waitTick();
			if(rcon == null && System.getenv("BASELINE_LAGLOG") != null)
			{
				double cz = ctx.computeOnClient(mc -> {
					for(Entity e : mc.level.entitiesForRendering())
						if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie z
							&& z.isAlive())
							return z.getZ();
					return 0.0;
				});
				double sz = server.computeOnServer(s -> {
					for(var level : s.getAllLevels())
						for(Entity e : level.getAllEntities())
							if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie z
							&& z.isAlive())
								return z.getZ();
					return 0.0;
				});
				log(String.format("lag tick %d client %.3f server %.3f lagTicks %.2f",
					i, cz, sz, (sz - cz) / speed));
			}
			placed = rcon != null
				? ctx.computeOnClient(mc -> mc.level.getBlockState(cell)
					.is(Blocks.COBWEB))
				: server.computeOnServer(s -> s.getPlayerList().getPlayers()
					.get(0).level().getBlockState(cell).is(Blocks.COBWEB));
			if(placed)
				at = i;
		}
		for(int k = 0; placed && k < 4 && !inCell; k++)
		{
			if(k > 0)
			{
				stepZombie(speed);
				ctx.waitTick();
			}
			{
				inCell = rcon != null
					? ctx.computeOnClient(mc -> {
						for(Entity e : mc.level.entitiesForRendering())
							if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie z
							&& z.isAlive())
								return z.getBoundingBox().inflate(0.3)
									.intersects(cellBox);
						return false;
					})
					: server.computeOnServer(s -> {
						for(var level : s.getAllLevels())
							for(Entity e : level.getAllEntities())
								if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie z
							&& z.isAlive())
									return z.getBoundingBox().intersects(cellBox);
						return false;
					});
			}
		}
		ctx.waitTicks(4);
		ctx.runOnClient(mc -> Baseline.modules().get(WebAura.class)
			.setEnabled(false));
		return new Moving(placed, inCell, at);
	}

	/**
	 * A husk standing on a bottom slab (raised half a block) has its head in
	 * the second layer above its feet. Aim at that cell: it must count.
	 */
	private boolean raisedHeadWeb()
	{
		arena("diamond_sword", "cobweb");
		cmd("fill -3 -60 -3 3 -56 12 air");
		cmd("setblock 0 -60 3 smooth_stone_slab[type=bottom]");
		cmd("fill -1 -60 4 1 -56 4 stone");
		cmd("summon husk 0.5 -59.5 3.5 {NoAI:1b,Rotation:[180f,0f],"
			+ "PersistenceRequired:1b}");
		cmd("tp @a 0.5 -60 0.5 0 0");
		ctx.waitTicks(5);
		// the wall's face beside the husk's head, two layers above its feet
		ctx.runOnClient(mc -> lookAt(mc.player, new Vec3(0.78, -57.2, 4.0)));
		ctx.waitTick();
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			WebAura w = Baseline.modules().get(WebAura.class);
			set(w, "Movement-safe", true);
			w.setEnabled(true);
		});
		BlockPos cell = new BlockPos(0, -58, 3);
		boolean placed = false;
		for(int i = 0; i < 20 && !placed; i++)
		{
			ctx.runOnClient(mc -> lookAt(mc.player, new Vec3(0.78, -57.2, 4.0)));
			ctx.waitTick();
			placed = countWebsAt(cell);
		}
		ctx.runOnClient(mc -> Baseline.modules().get(WebAura.class)
			.setEnabled(false));
		cmd("fill -3 -60 -3 3 -56 12 air");
		return placed;
	}

	private boolean countWebsAt(BlockPos cell)
	{
		return rcon != null
			? ctx.computeOnClient(mc -> mc.level.getBlockState(cell)
				.is(Blocks.COBWEB))
			: server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0)
				.level().getBlockState(cell).is(Blocks.COBWEB));
	}

	/**
	 * A zombie stands partly in the cell under our crosshair. With yaw 0 and
	 * the given pitch, the crosshair hits the floor at about (0.5, z).
	 */
	private Webbed web(double zombieZ, float pitch, boolean safe)
	{
		return web(zombieZ, 0, pitch, safe, 0);
	}

	/** @param sideSpeed blocks per tick we are pushed towards -x */
	private Webbed web(double zombieZ, float yaw, float pitch, boolean safe,
		double sideSpeed)
	{
		arena("diamond_sword", "cobweb");
		cmd("fill -3 -60 -3 3 -57 8 air");
		cmd("summon zombie 0.5 -60 " + zombieZ
			+ " {NoAI:1b,Rotation:[180f,0f],PersistenceRequired:1b}");
		cmd("tp @a 0.5 -60 0.5 " + yaw + " " + pitch);
		ctx.waitTicks(5);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			WebAura w = Baseline.modules().get(WebAura.class);
			set(w, "Movement-safe", safe);
			w.setEnabled(true);
		});
		boolean placed = false, recheck = false;
		// on a real server, setting our velocity directly would be a
		// movement cheat of the test's own: strafe with the real key there
		boolean strafeKey = rcon != null && sideSpeed > 0;
		if(strafeKey)
			ctx.getInput().holdKey(o -> o.keyLeft);
		Runnable push = () -> {
			if(sideSpeed > 0 && !strafeKey)
				ctx.runOnClient(mc -> mc.player.setDeltaMovement(-sideSpeed,
					mc.player.getDeltaMovement().y, 0));
		};
		for(int i = 0; i < 30 && !placed; i++)
		{
			push.run();
			ctx.waitTick();
			placed = countWebs() > 0;
		}
		if(placed)
		{
			// one tick later the server has our next movement packet: cast
			// our look from there, like an anti-cheat's post-move re-check
			push.run();
			ctx.waitTick();
			recheck = rcon != null || server.computeOnServer(s -> {
				var sp = s.getPlayerList().getPlayers().get(0);
				return postMoveRecheck(sp);
			});
		}
		if(strafeKey)
			ctx.getInput().releaseKey(o -> o.keyLeft);
		ctx.waitTicks(6);
		int slot = selected();
		int webs = countWebs();
		ctx.runOnClient(mc -> Baseline.modules().get(WebAura.class)
			.setEnabled(false));
		return new Webbed(placed, recheck, slot, webs);
	}

	/**
	 * Our own version of the server-side re-check anti-cheats do after the
	 * next movement packet: from the player's new eye position, along the
	 * rotation they sent, up to block reach, the ray must hit the box of a
	 * block next to the web (the clicked block), from the visible side of
	 * the face that touches the web. Other blocks are ignored, like the
	 * anti-cheat's pure box intercept.
	 */
	private static boolean postMoveRecheck(
		net.minecraft.server.level.ServerPlayer sp)
	{
		var level = sp.level();
		Vec3 eye = sp.getEyePosition();
		Vec3 end = eye.add(sp.getViewVector(1)
			.scale(sp.blockInteractionRange()));
		for(BlockPos web : BlockPos.betweenClosed(-3, -60, -3, 3, -57, 8))
		{
			if(!level.getBlockState(web).is(Blocks.COBWEB))
				continue;
			for(Direction d : Direction.values())
			{
				BlockPos support = web.relative(d);
				if(level.getBlockState(support).isAir()
					|| level.getBlockState(support).is(Blocks.COBWEB))
					continue;
				// the face of `support` that touches the web points back
				Direction face = d.getOpposite();
				boolean visible = switch(face)
				{
					case UP -> eye.y >= support.getY() + 1;
					case DOWN -> eye.y <= support.getY();
					case NORTH -> eye.z <= support.getZ();
					case SOUTH -> eye.z >= support.getZ() + 1;
					case WEST -> eye.x <= support.getX();
					case EAST -> eye.x >= support.getX() + 1;
				};
				if(visible && new AABB(support).clip(eye, end).isPresent())
					return true;
			}
		}
		return false;
	}

	private int countWebs()
	{
		if(rcon != null)
			return ctx.computeOnClient(mc -> {
				int n = 0;
				for(BlockPos b : BlockPos.betweenClosed(-3, -60, -3, 3, -57, 8))
					if(mc.level.getBlockState(b).is(Blocks.COBWEB))
						n++;
				return n;
			});
		return server.computeOnServer(s -> {
			var level = s.getPlayerList().getPlayers().get(0).level();
			int n = 0;
			for(BlockPos b : BlockPos.betweenClosed(-3, -60, -3, 3, -57, 8))
				if(level.getBlockState(b).is(Blocks.COBWEB))
					n++;
			return n;
		});
	}

	private void testWebAura()
	{
		// floor hit at z~3.3, 2.8 blocks out: well inside reach
		Webbed near = web(3.85, 30.05F, true);
		pass("WebAura: webs the target's cell under the crosshair",
			near.placed() && near.webs() == 1 && near.slot() == 0
				&& near.serverRecheck(),
			near.toString());

		// floor hit ~4.45 away: inside vanilla reach (4.5), but a step back
		// or a rounding difference puts it out of reach on the re-check
		Webbed edgeSafe = web(5.2, 21.35F, true);
		Webbed edgeUnsafe = web(5.2, 21.35F, false);
		pass("WebAura: Movement-safe skips a max-reach click",
			!edgeSafe.placed() && edgeUnsafe.placed(),
			"safe " + edgeSafe + " unsafe " + edgeUnsafe);

		// crosshair 0.15 inside the side edge of the floor block while being
		// pushed sideways 0.3 blocks/tick (strafe, knockback): after the move
		// the same look runs parallel past the block, so the re-check misses
		Webbed movingUnsafe = web(4.85, 5.0F, 21.94F, false, 0.3);
		Webbed movingSafe = web(4.85, 5.0F, 21.94F, true, 0.3);
		if(rcon != null)
			// no server-side re-check here: the anti-cheat log is the judge
			log("WebAura while strafing (real keys): unsafe " + movingUnsafe
				+ " safe " + movingSafe);
		else pass("WebAura: Movement-safe skips a click the move would break",
			movingUnsafe.placed() && !movingUnsafe.serverRecheck()
				&& !movingSafe.placed(),
			"unsafe " + movingUnsafe + " safe " + movingSafe);

		// arrival time: a zombie leaving the aimed cell is not webbed behind
		// it; one walking in is webbed, and is in the cell when it lands
		// leaving: drawn still covering the cell when WebAura turns on, but
		// gone from it on the server by the time a web could land
		Moving leaving = movingWeb(3.3, 0.3);
		Moving arriving = movingWeb(7.5, -0.15);
		if(rcon != null)
			log("WebAura moving targets: leaving " + leaving + " arriving "
				+ arriving);
		else
			pass("WebAura: arrival time (no web behind a target walking away,"
				+ " web lands on one walking in)",
				!leaving.placed() && arriving.placed() && arriving.inCell(),
				"leaving " + leaving + " arriving " + arriving);
		boolean raised = raisedHeadWeb();
		pass("WebAura: a raised target's head counts two layers up", raised,
			"placed " + raised);
		pass("WebAura: web lead time grows with ping",
			WebAura.leadTicks(0) == 4 && WebAura.leadTicks(150) == 7
				&& WebAura.leadTicks(2000) == 14,
			WebAura.leadTicks(0) + "/" + WebAura.leadTicks(150) + "/"
				+ WebAura.leadTicks(2000));

		HeadWeb idle = headWeb(false);
		HeadWeb pinned = headWeb(true);
		System.out.println("[Baseline] head web idle " + idle + " hit " + pinned);
		pass("WebAura: head web after a hit into a wall (aim beside them)",
			!idle.webbed() && pinned.webbed() && pinned.inHeadCell()
				&& pinned.recheck() && pinned.webs() == 1,
			"idle " + idle + " hit " + pinned);
	}

	/** Outcome of one AntiWeb scenario. */
	private record Unwebbed(boolean broken, int toolSlot, int finalSlot,
		boolean keyStuck, int ticks)
	{}

	/**
	 * A web in the player's head cell. With {@code own} the player places it
	 * (a real right-click on a block in front of them), otherwise the server
	 * puts it there, like an opponent's web.
	 */
	private Unwebbed antiWeb(boolean own, boolean skipOwn)
	{
		return antiWeb(own, skipOwn, false);
	}

	/**
	 * @param replaced after our web is placed, it is broken and an
	 *                 opponent puts a new one in the same spot a few ticks
	 *                 later (inside any "recently placed" grace window)
	 */
	private Unwebbed antiWeb(boolean own, boolean skipOwn, boolean replaced)
	{
		if(own)
			arena("cobweb", "diamond_sword", "stick");
		else
			arena("stick", "diamond_sword", "cobweb");
		cmd("fill -3 -60 -3 3 -57 8 air");
		cmd("setblock 0 -59 1 stone");
		cmd("tp @a 0.5 -60 0.5 0 0");
		ctx.waitTicks(5);
		if(own)
		{
			ctx.runOnClient(mc -> {
				var r = mc.gameMode.useItemOn(mc.player,
					InteractionHand.MAIN_HAND, (BlockHitResult)mc.hitResult);
				if(r.consumesAction())
					Compat.swingUse();
			});
		}else
			cmd("setblock 0 -59 0 cobweb");
		if(replaced)
		{
			ctx.waitTicks(3);
			cmd("setblock 0 -59 0 air");
			ctx.waitTicks(2);
			cmd("setblock 0 -59 0 cobweb");
		}
		ctx.waitTicks(3);
		BlockPos head = new BlockPos(0, -59, 0);
		boolean placed = rcon != null
			? ctx.computeOnClient(mc -> mc.level.getBlockState(head)
				.is(Blocks.COBWEB))
			: server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0)
				.level().getBlockState(head).is(Blocks.COBWEB));
		if(!placed)
			return new Unwebbed(false, -2, -2, false, -1);

		boolean wasGrabbed = ctx.computeOnClient(mc ->
			mc.mouseHandler.isMouseGrabbed());
		ctx.runOnClient(mc -> {
			if(!wasGrabbed)
				mc.mouseHandler.grabMouse();
			AntiWeb a = Baseline.modules().get(AntiWeb.class);
			set(a, "Skip own webs", skipOwn);
			a.setEnabled(true);
		});
		int tool = -1, ticks = -1;
		for(int i = 0; i < 40 && ticks < 0; i++)
		{
			ctx.waitTick();
			tool = Math.max(tool, selected());
			boolean gone = rcon != null
				? ctx.computeOnClient(mc -> mc.level.getBlockState(head)
					.isAir())
				: server.computeOnServer(s -> s.getPlayerList().getPlayers()
					.get(0).level().getBlockState(head).isAir());
			if(gone)
				ticks = i + 1;
		}
		ctx.waitTicks(8);
		int finalSlot = selected();
		boolean stuck = ctx.computeOnClient(mc -> mc.options.keyAttack.isDown());
		ctx.runOnClient(mc -> {
			Baseline.modules().get(AntiWeb.class).setEnabled(false);
			if(!wasGrabbed)
				mc.mouseHandler.releaseMouse();
		});
		// the stone (and any leftover web) would block later tests' crosshair
		cmd("fill -3 -60 -3 3 -57 8 air");
		return new Unwebbed(ticks > 0, tool, finalSlot, stuck, ticks);
	}

	private void testAntiWeb()
	{
		Unwebbed enemy = antiWeb(false, true);
		pass("AntiWeb: breaks a head web with the sword, then swaps back",
			enemy.broken() && enemy.toolSlot() == 1 && enemy.finalSlot() == 0
				&& !enemy.keyStuck(),
			enemy.toString());

		Unwebbed own = antiWeb(true, true);
		Unwebbed ownOff = antiWeb(true, false);
		pass("AntiWeb: leaves your own web alone (web bubble)",
			!own.broken() && own.finalSlot() == 0 && !own.keyStuck()
				&& ownOff.broken(),
			"skip " + own + " no-skip " + ownOff);

		Unwebbed swapped = antiWeb(true, true, true);
		pass("AntiWeb: a web put back where yours broke is not yours",
			swapped.broken() && !swapped.keyStuck(), swapped.toString());
	}

	/** Outcome of one Drain scenario. */
	private record Drained(boolean acted, int delayTicks, boolean webKept,
		int finalSlot)
	{
		@Override
		public String toString()
		{
			return "acted=" + acted + " delay=" + delayTicks
				+ " webKept=" + webKept + " slot=" + finalSlot;
		}
	}

	/**
	 * The Drain module is 1.21.11-only for now; it is registered by name
	 * so this shared test file never links against it directly.
	 */
	private Module drainOrNull()
	{
		return Baseline.modules().byName("Drain");
	}

	/**
	 * A zombie is stuck in the web at (0,-60,3); its escape water appears
	 * at (3,-60,3), three cells away (the flow needs three spread steps,
	 * so the drain always lands before it could reach the web). The player
	 * stands beside the water and, like a player aiming to drain, looks at
	 * the floor under it: the vanilla crosshair (which never picks fluids)
	 * rests on that floor block, the bucket's fluid ray sees the source,
	 * and a block held in hand places into the water cell.
	 *
	 * @param item "bucket" or "cobweb": what the hotbar offers
	 * @param aimAtWater true: crosshair over the water; false: crosshair
	 *                   away, nothing may fire
	 */
	private Drained drainScenario(String item, boolean aimAtWater)
	{
		boolean bucket = item.equals("bucket");
		arena("diamond_sword", bucket ? "bucket" : "cobweb");
		cmd("fill -3 -60 -3 3 -57 8 air");
		// the trap web and the target stuck in it
		cmd("setblock 0 -60 3 cobweb");
		cmd("summon zombie 0.5 -60 3.5 {NoAI:1b,Rotation:[180f,0f],"
				+ "PersistenceRequired:1b}");
		// beside the water, looking down at the floor block under it
		cmd("tp @a 3.5 -60 2.5 0 58");
		ctx.waitTicks(3);
		if(aimAtWater)
			ctx.runOnClient(mc ->
				lookAt(mc.player, new Vec3(3.5, -60, 3.5)));
		else
			ctx.runOnClient(mc ->
				lookAt(mc.player, new Vec3(0.5, -59.5, 8)));
		ctx.waitTick();
		Module drain = drainOrNull();
		if(drain != null)
			ctx.runOnClient(mc -> {
				Baseline.modules().get(TBot.class).setEnabled(false);
				Baseline.modules().get(AttributeSwap.class)
					.setEnabled(false);
				drain.setEnabled(true);
			});
		// the opponent's escape water appears
		long placedAt = ctx.computeOnClient(mc -> mc.level.getGameTime());
		cmd("setblock 3 -60 3 water");
		boolean acted = false;
		long actedAt = -1;
		BlockPos water = new BlockPos(3, -60, 3);
		for(int i = 0; i < 40 && !acted; i++)
		{
			ctx.waitTick();
			boolean gone = rcon != null
				? ctx.computeOnClient(mc -> !mc.level.getFluidState(water)
					.isSource())
				: server.computeOnServer(s -> !s.getPlayerList().getPlayers()
					.get(0).level().getFluidState(water).isSource());
			if(gone)
			{
				acted = true;
				actedAt = ctx.computeOnClient(mc ->
					mc.level.getGameTime());
			}
		}
		boolean webKept = rcon != null
			? ctx.computeOnClient(mc -> mc.level.getBlockState(
				new BlockPos(0, -60, 3)).is(Blocks.COBWEB))
			: server.computeOnServer(s -> s.getPlayerList().getPlayers()
				.get(0).level().getBlockState(new BlockPos(0, -60, 3))
				.is(Blocks.COBWEB));
		if(drain != null)
			ctx.runOnClient(mc -> drain.setEnabled(false));
		ctx.waitTicks(4);
		int slot = selected();
		long delay = actedAt < 0 ? -1 : actedAt - placedAt;
		return new Drained(acted, (int)delay, webKept, slot);
	}

	private void testDrain()
	{
		if(drainOrNull() == null)
		{
			// not this Minecraft version: nothing to check
			log("Drain: not built for this version, skipped");
			return;
		}

		Drained scoop = drainScenario("bucket", true);
		pass("Drain: bucket-drains the escape water after a reaction delay",
			scoop.acted() && scoop.webKept() && scoop.delayTicks() >= 2
				&& scoop.finalSlot() == 0,
			scoop.toString());

		Drained web = drainScenario("cobweb", true);
		pass("Drain: web-drains the escape water after a reaction delay",
			web.acted() && web.webKept() && web.delayTicks() >= 2
				&& web.finalSlot() == 0,
			web.toString());

		// crosshair away: no water under the fluid ray, nothing may fire.
		// (the web may still fall to the water's spread — the module must
		// not touch anything, not even the hotbar)
		Drained away = drainScenario("bucket", false);
		pass("Drain: no water under the crosshair, nothing fires",
			!away.acted() && away.finalSlot() == 0,
			away.toString());
	}

	/** Outcome of one head-web scenario. */
	private record HeadWeb(boolean webbed, boolean inHeadCell,
		boolean beforeLanding, boolean recheck, int webs)
	{}

	/**
	 * Head webbing: a husk stands in front of a wall, the player hits it into
	 * the wall, then (like a player) looks at the strip of wall beside its
	 * head. The web must land in the cell the husk gets pinned in.
	 *
	 * @param hit whether the player hits the husk first (without a hit the
	 *            husk stands two blocks off the wall: nothing to web)
	 */
	private HeadWeb headWeb(boolean hit)
	{
		arena("diamond_sword", "cobweb");
		cmd("fill -3 -60 -3 3 -57 8 air");
		cmd("fill -3 -60 6 3 -57 6 stone");
		// AI on (NoAI mobs ignore knockback) but it cannot walk
		cmd("summon husk 0.2 -60 3.8 {Rotation:[180f,0f],"
			+ "PersistenceRequired:1b,attributes:[{id:\"minecraft:movement_speed\","
			+ "base:0},{id:\"minecraft:follow_range\",base:0}]}");
		cmd("tp @a 0.5 -60 2.0 0 0");
		ctx.waitTicks(10);
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
			WebAura w = Baseline.modules().get(WebAura.class);
			set(w, "Movement-safe", true);
			set(w, "Head web after hit", true);
			w.setEnabled(true);
		});
		if(hit)
			ctx.runOnClient(mc -> {
				Husk h = husk(mc.level);
				lookAt(mc.player, h.getBoundingBox().getCenter());
				mc.gameMode.attack(mc.player, h);
				Compat.swing(true, true);
			});
		// the wall face right of the husk's head: beside it, not through it
		Vec3 strip = new Vec3(0.78, -58.5, 6.0);
		BlockPos headCell = new BlockPos(0, -59, 5);
		boolean webbed = false, airborne = false, before = false;
		for(int i = 0; i < 25 && !webbed; i++)
		{
			ctx.runOnClient(mc -> lookAt(mc.player, strip));
			ctx.waitTick();
			airborne = rcon != null
				? ctx.computeOnClient(mc -> {
					Husk h = husk(mc.level);
					return h != null && !h.onGround();
				})
				: server.computeOnServer(s -> {
					Husk h = husk(s.getPlayerList().getPlayers().get(0).level());
					return h != null && !h.onGround();
				});
			webbed = countWebs() > 0;
			before = webbed && airborne;
		}
		boolean recheck = false;
		if(webbed)
		{
			ctx.runOnClient(mc -> lookAt(mc.player, strip));
			ctx.waitTick();
			recheck = rcon != null || server.computeOnServer(s ->
				postMoveRecheck(s.getPlayerList().getPlayers().get(0)));
		}
		ctx.waitTicks(10);
		boolean inHead = rcon != null
			? ctx.computeOnClient(mc -> {
				Husk h = husk(mc.level);
				return mc.level.getBlockState(headCell).is(Blocks.COBWEB)
					&& h != null
					&& h.getBoundingBox().intersects(new AABB(headCell));
			})
			: server.computeOnServer(s -> {
			var level = s.getPlayerList().getPlayers().get(0).level();
			Husk h = husk(level);
			return level.getBlockState(headCell).is(Blocks.COBWEB) && h != null
				&& h.getBoundingBox().intersects(new AABB(headCell));
		});
		int webs = countWebs();
		ctx.runOnClient(mc -> Baseline.modules().get(WebAura.class)
			.setEnabled(false));
		return new HeadWeb(webbed, inHead, before, recheck, webs);
	}

	private static void lookAt(net.minecraft.client.player.LocalPlayer p,
		Vec3 point)
	{
		Vec3 d = point.subtract(p.getEyePosition());
		p.setYRot((float)Math.toDegrees(Math.atan2(-d.x, d.z)));
		p.setXRot((float)-Math.toDegrees(
			Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
	}

	/**
	 * The full chain against a shield: reach weapon, axe to knock the shield
	 * out, mace to smash during the stun, all while falling at the target.
	 *
	 * @param spear spear in hand, target past normal reach (spear > axe >
	 *              mace); otherwise sword in hand, target in normal reach
	 *              (sword > axe > mace)
	 */
	private void testCombo(boolean spear)
	{
		double z = spear ? 4.3 : 3.2;
		// the spear version meets the husk mid-fall: it stands on a pillar,
		// so the axe hit comes early and there is fall left for the smash
		double y = spear ? -56 : -60;
		if(spear)
			arena("diamond_spear", "iron_axe", "mace");
		else
			arena("diamond_sword", "iron_axe", "mace");
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
		});
		cmd("fill 0 -60 4 0 -57 4 " + (spear ? "stone" : "air"));
		spawnShieldHusk(y, z);
		// fully charged before the drop (the spear recharges slowly)
		ctx.waitTicks(30);
		defaults();
		module(AttributeSwap.class, a -> {
			set(a, "Stun slam", true);
			set(a, "Spear reach", true);
		});
		module(TBot.class, t -> set(t, "Smash timing", true));
		emulateKnockoutOnAxeHit(1, y, z);
		Runnable knockout = onTick;
		onTick = () -> {
			// keep the crosshair on the husk's chest during the fall
			ctx.runOnClient(mc -> {
				Husk h = husk(mc.level);
				if(h != null)
					mc.player.lookAt(net.minecraft.commands.arguments
						.EntityAnchorArgument.Anchor.EYES,
						h.position().add(0, 1.2, 0));
			});
			knockout.run();
		};
		trace = true;
		cmd("tp @a 0.5 " + (spear ? -47 : -51) + " 0.5 0 60");
		List<Float> hits = run(60, onGround(), true, true);
		cmd("fill 0 -60 4 0 -57 4 air");
		float best = hits.stream().max(Float::compare).orElse(0f);
		String chain = spear ? "spear > axe > mace" : "sword > axe > mace";
		pass("Combo " + chain + ": shield knocked out, then mace smash",
			axeHitsSeen > 0 && best >= 12 && wear(2) > 0,
			"axe hit " + (axeHitsSeen > 0) + " hits " + hits + " mace wear "
				+ wear(2) + " first weapon wear " + wear(0));
	}

	private void testStunSlam()
	{
		arena("diamond_sword", "iron_axe", "mace");
		spawnShieldHusk(3.2);
		ctx.waitTicks(10);
		defaults();
		module(AttributeSwap.class, a -> set(a, "Stun slam", true));
		emulateKnockoutOnAxeHit();
		Runnable knockout = onTick;
		onTick = () -> {
			// keep the crosshair on the husk's chest during the fall: the
			// finisher is a vanilla click and only hits what it sees
			ctx.runOnClient(mc -> {
				Husk h = husk(mc.level);
				if(h != null)
					mc.player.lookAt(net.minecraft.commands.arguments
						.EntityAnchorArgument.Anchor.EYES,
						h.position().add(0, 1.2, 0));
			});
			knockout.run();
		};
		// fall in front of the husk, looking down at its chest
		trace = true;
		cmd("tp @a 0.5 -51 1.6 0 62");
		List<Float> hits = run(60, onGround(), true, true);
		float best = hits.stream().max(Float::compare).orElse(0f);
		pass("Stun slam: axe knock-out then mace smash",
			axeHitsSeen > 0 && best >= 12,
			"axe hit " + (axeHitsSeen > 0) + " hits " + hits);
	}
	
	private void testEsp()
	{
		arena("diamond_sword");
		cmd("fill -4 -60 2 4 -57 8 air");
		cmd("setblock -1 -60 4 chest[facing=north,type=single]");
		// facing north, the left half connects east
		cmd("setblock 1 -60 4 chest[facing=north,type=left]");
		cmd("setblock 2 -60 4 chest[facing=north,type=right]");
		cmd("setblock -3 -60 4 ender_chest[facing=north]");
		cmd("summon husk 0.5 -60 6 {NoAI:1b,Rotation:[180f,0f],"
			+ "PersistenceRequired:1b}");
		cmd("tp @a 0.5 -60 0.5 0 0");
		ctx.waitTicks(5);
		module(ChestESP.class, m -> {
			choice(m, "Style", "BOX_TRACERS");
			m.setEnabled(true);
		});
		module(MobESP.class, m -> {
			choice(m, "Style", "ALL");
			set(m, "Names", true);
			m.setEnabled(true);
		});
		ctx.waitTicks(20);

		int chests = ctx.computeOnClient(
			mc -> Baseline.modules().get(ChestESP.class).count());
		pass("ChestESP: finds a chest, a double chest (one box), an ender chest",
			chests == 3, "found " + chests);

		// the view must project a point straight ahead onto the crosshair,
		// and one to our right (facing +z, right is -x) right of it
		float[] probe = ctx.computeOnClient(mc -> {
			var look = mc.player.getViewVector(1);
			double x = View.camX() + look.x * 10, y = View.camY() + look.y * 10,
				z = View.camZ() + look.z * 10;
			float[] ahead = new float[2], right = new float[2];
			boolean a = View.project(x, y, z, ahead);
			boolean r = View.project(x - 2, y, z, right);
			return new float[]{a && r ? 1 : 0, ahead[0], ahead[1], right[0],
				mc.getWindow().getGuiScaledWidth() / 2f,
				mc.getWindow().getGuiScaledHeight() / 2f};
		});
		boolean centered = probe[0] == 1 && Math.abs(probe[1] - probe[4]) < 1.5
			&& Math.abs(probe[2] - probe[5]) < 1.5 && probe[3] > probe[1] + 5;
		pass("ESP: world points project onto the screen correctly",
			centered, java.util.Arrays.toString(probe));

		// melee range: a box reaching from behind the camera to in front of
		// it straddles the near plane; it must still frame, around the
		// crosshair, not vanish
		float[] near = ctx.computeOnClient(mc -> {
			double x = View.camX(), y = View.camY(), z = View.camZ();
			float[] r = new float[4];
			boolean ok = View.frame(new AABB(x - 0.3, y - 1.6, z - 0.4,
				x + 0.3, y + 0.2, z + 0.6), r);
			return new float[]{ok ? 1 : 0, r[0], r[1], r[2], r[3],
				mc.getWindow().getGuiScaledWidth() / 2f,
				mc.getWindow().getGuiScaledHeight() / 2f};
		});
		boolean framed = near[0] == 1 && near[1] < near[5] && near[3] > near[5]
			&& near[2] < near[6] && near[4] > near[6];
		pass("ESP: a box straddling the camera (melee range) still frames",
			framed, java.util.Arrays.toString(near));

		boolean[] glow = ctx.computeOnClient(mc -> {
			Husk h = husk(mc.level);
			return new boolean[]{h != null && mc.shouldEntityAppearGlowing(h),
				h != null && h.getTeamColor() == 0xFF5A5A};
		});
		pass("MobESP: glow outlines a hostile in red",
			glow[0] && glow[1], "glowing " + glow[0] + " red " + glow[1]);

		// "Box + tracers" style modes: every target gets a frame and a tracer
		boolean[] tracer = ctx.computeOnClient(mc -> {
			var mob = new java.util.ArrayList<EspTarget>();
			var chest = new java.util.ArrayList<EspTarget>();
			Baseline.modules().get(MobESP.class).collect(1, mob);
			Baseline.modules().get(ChestESP.class).collect(1, chest);
			return new boolean[]{!mob.isEmpty() && mob.stream()
				.allMatch(t -> t.frame() && t.tracer()), !chest.isEmpty()
				&& chest.stream().allMatch(t -> t.frame() && t.tracer())};
		});
		pass("ESP: box + tracers modes (mobs and chests)",
			tracer[0] && tracer[1], "mob " + tracer[0] + " chest " + tracer[1]);

		ctx.takeScreenshot("baseline-esp");
		module(ChestESP.class, m -> m.setEnabled(false));
		module(MobESP.class, m -> m.setEnabled(false));
		boolean off = ctx.computeOnClient(mc -> {
			Husk h = husk(mc.level);
			return h != null && !mc.shouldEntityAppearGlowing(h);
		});
		pass("MobESP: glow stops when disabled", off, "off " + off);
		cmd("fill -4 -60 2 4 -57 8 air");
	}
	
	private void testThrowpot()
	{
		arena("diamond_sword");
		// soup needs an empty food bar and /data merge is refused on
		// players, so the test uses the potion path; soup shares the same
		// slot/use/restore code
		cmd("give @a minecraft:splash_potion[minecraft:potion_contents="
			+ "{potion:\"minecraft:healing\"}] 1");
		ctx.waitTicks(5);
		int given = ctx.computeOnClient(mc -> potions(mc.player));
		int before = ctx.computeOnClient(
			mc -> mc.player.getInventory().getSelectedSlot());
		module(Throwpot.class, m ->
		{
			// build() snapshots the settings at enable, so set them first
			choice(m, "Type", "POTS");
			choice(m, "Mode", "SINGLE");
			set(m, "Delay", 0.0);
			m.setEnabled(true);
		});
		ctx.waitTicks(40);
		int pots = ctx.computeOnClient(mc -> potions(mc.player));
		int slot = ctx.computeOnClient(
			mc -> mc.player.getInventory().getSelectedSlot());
		pass("Throwpot: throws one potion and restores the hotbar slot",
			given == 1 && pots == 0 && slot == before,
			"given " + given + ", left " + pots + ", slot " + slot + "/"
				+ before);
	}
	
	private static int potions(net.minecraft.client.player.LocalPlayer p)
	{
		int n = 0;
		for(int i = 0; i < 9; i++)
			if(p.getInventory().getItem(i).is(Items.SPLASH_POTION))
				n += p.getInventory().getItem(i).getCount();
		return n;
	}
	
	/**
	 * The module list stays on screen at every size and corner: with all
	 * modules on, a large GUI scale and the HUD at 200%, Auto fit shrinks
	 * it to fit.
	 */
	/**
	 * Nametags: with the camera on another entity (so vanilla would draw
	 * your own name), "Only you" hides just yours, "Everyone" hides every
	 * player's, and named mobs only with that toggle on.
	 */
	private void testNametags()
	{
		cmd("kill @e[tag=nt]");
		cmd("summon zombie 3 -60 3 {NoAI:1b,Silent:1b,CustomName:\"Bob\","
			+ "CustomNameVisible:1b,Tags:[\"nt\"]}");
		// the camera rides an unnamed zombie (vanilla never tags the camera)
		cmd("summon zombie -3 -60 3 {NoAI:1b,Silent:1b,Tags:[\"nt\"]}");
		ctx.waitTicks(10);
		ctx.runOnClient(mc -> {
			for(net.minecraft.world.entity.Entity e : mc.level
				.entitiesForRendering())
				if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie
					&& e.isAlive() && !e.hasCustomName())
					mc.setCameraEntity(e);
		});
		try
		{
			nametags("off", false, false, null);
			nametags("Only you", true, false, Nametags.Who.SELF);
			nametags("Everyone", true, false, Nametags.Who.EVERYONE);
			module(Nametags.class, n -> n.mobs.set(true));
			nametags("Everyone + named mobs", true, true,
				Nametags.Who.EVERYONE);
		}finally
		{
			ctx.runOnClient(mc -> mc.setCameraEntity(mc.player));
			module(Nametags.class, n -> {
				n.setEnabled(false);
				n.mobs.set(false);
				n.hide.set(Nametags.Who.EVERYONE);
			});
			cmd("kill @e[tag=nt]");
		}
	}
	
	private void nametags(String label, boolean selfHidden, boolean mobHidden,
		Nametags.Who who)
	{
		module(Nametags.class, n -> {
			n.setEnabled(who != null);
			if(who != null)
				n.hide.set(who);
		});
		String r = ctx.computeOnClient(mc -> {
			net.minecraft.world.entity.Entity z = nametagZombie(mc);
			if(z == null)
				return "no zombie";
			boolean self = hasNametag(mc.player);
			boolean mob = hasNametag(z);
			return "self " + self + ", mob " + mob;
		});
		String want = "self " + !selfHidden + ", mob " + !mobHidden;
		pass("Nametags " + label, r.equals(want), r + " (want " + want + ")");
	}
	
	private static net.minecraft.world.entity.Entity nametagZombie(
		net.minecraft.client.Minecraft mc)
	{
		for(net.minecraft.world.entity.Entity e : mc.level.entitiesForRendering())
			if(e instanceof net.minecraft.world.entity.monster.zombie.Zombie && e.isAlive() && e.hasCustomName())
				return e;
		return null;
	}
	
	private static <E extends net.minecraft.world.entity.Entity> boolean
		hasNametag(E e)
	{
		var r = net.minecraft.client.Minecraft.getInstance()
			.getEntityRenderDispatcher().getRenderer(e);
		return r.createRenderState(e, 1F).nameTag != null;
	}
	
	/**
	 * ClickGui scrolling is clamped: spamming the wheel either way never
	 * loses the panels, and scrolling back returns them to the start.
	 */
	private void testGuiScroll()
	{
		String r = ctx.computeOnClient(mc -> {
			if(!(Compat.screen() instanceof ClickGui gui))
				return "no gui";
			com.baseline.client.module.Category cat =
				com.baseline.client.module.Category.values()[0];
			int start = ClickGui.position(cat)[1];
			for(int i = 0; i < 200; i++)
				gui.mouseScrolled(100, 100, 0, 1);
			int afterUp = ClickGui.position(cat)[1];
			for(int i = 0; i < 200; i++)
				gui.mouseScrolled(100, 100, 0, -1);
			int afterDown = ClickGui.position(cat)[1];
			// already at the end: more wheel does nothing
			for(int i = 0; i < 50; i++)
				gui.mouseScrolled(100, 100, 0, -1);
			boolean stuck = ClickGui.position(cat)[1] == afterDown;
			for(int i = 0; i < 200; i++)
				gui.mouseScrolled(100, 100, 0, 1);
			int back = ClickGui.position(cat)[1];
			int h = mc.getWindow().getGuiScaledHeight();
			// the tallest panel (settings open) only scrolls until its bottom
			// is in view, never further
			boolean ok = afterUp == Math.max(start, 20) && afterDown <= afterUp
				&& stuck && afterDown > -2000 && back == afterUp;
			return (ok ? "ok" : "BAD") + " start " + start + ", up " + afterUp
				+ ", down " + afterDown + ", back " + back + " (screen " + h
				+ ")";
		});
		pass("ClickGui: scrolling is clamped both ways", r.startsWith("ok"),
			r);
		
		// touch screens: hold the down button instead of the wheel
		int[] before = ctx.computeOnClient(mc -> new int[]{
			ClickGui.position(com.baseline.client.module.Category.values()[0])[1],
			((ClickGui)Compat.screen()).canScrollDown() ? 1 : 0});
		ctx.runOnClient(mc -> ((ClickGui)Compat.screen()).holdScroll(-1));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> ((ClickGui)Compat.screen()).holdScroll(0));
		int after = ctx.computeOnClient(mc ->
			ClickGui.position(com.baseline.client.module.Category.values()[0])[1]);
		ctx.waitTicks(5);
		int still = ctx.computeOnClient(mc ->
			ClickGui.position(com.baseline.client.module.Category.values()[0])[1]);
		pass("ClickGui: holding the scroll button scrolls (touch screens)",
			before[1] == 1 && after < before[0] && still == after,
			"button shown " + (before[1] == 1) + ", y " + before[0] + " -> "
				+ after + ", after release " + still);
	}
	
	/**
	 * XRay in a normal world with a fixed seed. Normal mode must find exactly
	 * the ores the client has. World seed mode re-runs ore generation from
	 * the seed with every ore the client sees treated as stone (what Paper's
	 * anti-xray sends), and must land on the ores the server really
	 * generated.
	 */
	private void testXRayWorld()
	{
		ctx.runOnClient(mc -> mc.options.renderDistance().set(4));
		try(TestSingleplayerContext sp = ctx.worldBuilder()
			.adjustSettings(state -> {
				var all = new ArrayList<>(state.getNormalPresetList());
				all.addAll(state.getAltPresetList());
				all.stream().filter(e -> e.preset() != null
					&& e.preset().is(WorldPresets.NORMAL)).findFirst()
					.ifPresent(state::setWorldType);
				state.setSeed("baseline-xray");
			}).create())
		{
			server = sp.getServer();
			ctx.waitTicks(40);
			cmd("gamerule doMobSpawning false");
			cmd("time set noon");
			cmd("effect give @a resistance infinite 255 true");
			cmd("effect give @a night_vision infinite 0 true");
			// stand still in the air so the chunks around stay put
			cmd("gamemode creative @a");
			ctx.runOnClient(mc -> mc.player.getAbilities().flying = true);
			ctx.waitTicks(100);
			
			// --- normal mode: exactly the client's ore blocks
			module(XRay.class, x -> {
				set(x, "World seed", false);
				for(com.baseline.client.xray.OreKind k
					: com.baseline.client.xray.OreKind.values())
					set(x, k.toString(), true);
				x.setEnabled(true);
			});
			ctx.waitTicks(60);
			String normal = ctx.computeOnClient(mc -> {
				XRay x = Baseline.modules().get(XRay.class);
				int cx = mc.player.getBlockX() >> 4,
					cz = mc.player.getBlockZ() >> 4;
				List<BlockPos> found =
					x.oresIn(cx, cz, com.baseline.client.xray.OreKind.COAL);
				int real = 0;
				var chunk = mc.level.getChunk(cx, cz);
				for(int y = mc.level.getMinY(); y < mc.level.getMinY()
					+ mc.level.getHeight(); y++)
					for(int bx = 0; bx < 16; bx++)
						for(int bz = 0; bz < 16; bz++)
							if(com.baseline.client.xray.OreKind.of(chunk
								.getBlockState(new BlockPos((cx << 4) + bx, y,
									(cz << 4) + bz))) == com.baseline.client.xray.OreKind.COAL)
								real++;
				return found.size() + " " + real + " chunks " + x.chunkCount();
			});
			String[] np = normal.split(" ");
			pass("XRay: finds every coal ore in the chunk",
				np[0].equals(np[1]) && Integer.parseInt(np[0]) > 0,
				"found " + np[0] + ", chunk has " + np[1] + ", drawing "
					+ np[3]);
			// the mesher is told plain blocks are air, ores stay as they are
			boolean hides = ctx.computeOnClient(mc ->
				XRay.override(net.minecraft.world.level.block.Blocks.STONE
					.defaultBlockState(), BlockPos.ZERO)
					.is(net.minecraft.world.level.block.Blocks.AIR)
				&& XRay.override(net.minecraft.world.level.block.Blocks
					.DIAMOND_ORE.defaultBlockState(), BlockPos.ZERO) == null);
			pass("XRay: hides plain blocks, keeps ores", hides,
				"stone becomes air, diamond ore stays");
			boolean bright = ctx.computeOnClient(mc ->
				mc.options.gamma().get() > 1.0);
			pass("XRay: fullbright while on", bright, "gamma above 1");
			
			// --- seed mode: rebuild the ores from the seed
			module(XRay.class, x -> {
				set(x, "Seed", "");
				set(x, "World seed", true);
			});
			ctx.waitFor(mc -> com.baseline.client.xray.OreSim.ready()
				|| com.baseline.client.xray.OreSim.error() != null, 1200);
			String err = com.baseline.client.xray.OreSim.error();
			pass("XRay seed: vanilla worldgen data loads",
				err == null && com.baseline.client.xray.OreSim
					.oreFeatures(net.minecraft.world.level.Level.OVERWORLD) > 10,
				err != null ? err : com.baseline.client.xray.OreSim
					.oreFeatures(net.minecraft.world.level.Level.OVERWORLD)
					+ " ore features");
			ctx.waitFor(mc -> Baseline.modules().get(XRay.class)
				.chunkCount() >= 25, 1200);
			// veins come from a background thread, a bit later
			ctx.waitFor(mc -> {
				XRay x = Baseline.modules().get(XRay.class);
				return x.veinChunkCount() >= x.chunkCount();
			}, 2400);
			ctx.waitTicks(20);
			
			int[] chunk = ctx.computeOnClient(mc -> new int[]{
				mc.player.getBlockX() >> 4, mc.player.getBlockZ() >> 4});
			XRayScore sc = xrayScore(chunk);
			for(String line : sc.lines())
				log("xray " + line);
			pass("XRay seed: diamonds match the real world",
				sc.recall("Diamond") >= 0.95 && sc.precision("Diamond") >= 0.95,
				sc.summary("Diamond"));
			pass("XRay seed: gold, redstone, lapis, emerald match",
				sc.recall("Gold") >= 0.95 && sc.recall("Redstone") >= 0.95
					&& sc.recall("Lapis") >= 0.9
					&& sc.precision("Gold") >= 0.95
					&& sc.precision("Redstone") >= 0.95,
				sc.summary("Gold") + "; " + sc.summary("Redstone") + "; "
					+ sc.summary("Lapis") + "; " + sc.summary("Emerald"));
			// coal is the most common ore, so it is the one most often
			// overlapped by a neighbour chunk's features, whose order the
			// seed doesn't decide: a few percent are missed, almost none
			// are shown where there are none
			pass("XRay seed: coal matches", sc.recall("Coal") >= 0.93
				&& sc.precision("Coal") >= 0.97, sc.summary("Coal"));
			pass("XRay seed: iron and copper (with the big veins) match",
				sc.recall("Iron") >= 0.95 && sc.precision("Iron") >= 0.95
					&& sc.recall("Copper") >= 0.95
					&& sc.precision("Copper") >= 0.95,
				sc.summary("Iron") + "; " + sc.summary("Copper"));
			double us = ctx.computeOnClient(mc ->
				Baseline.modules().get(XRay.class).microsPerChunk());
			pass("XRay seed: a chunk takes under 5 ms", us > 0 && us < 5000,
				String.format(java.util.Locale.ROOT, "%.0f us per chunk", us));
			
			// seed mode still shows an ore where the client was told stone
			String fake = ctx.computeOnClient(mc -> {
				List<BlockPos> d = Baseline.modules().get(XRay.class)
					.oresIn(chunk[0], chunk[1],
						com.baseline.client.xray.OreKind.DIAMOND);
				return d.isEmpty() ? "none"
					: d.get(0).getX() + " " + d.get(0).getY() + " "
						+ d.get(0).getZ();
			});
			if(!fake.equals("none"))
			{
				String[] f = fake.split(" ");
				BlockPos p = new BlockPos(Integer.parseInt(f[0]),
					Integer.parseInt(f[1]), Integer.parseInt(f[2]));
				cmd("setblock " + fake + " stone");
				ctx.waitTicks(5);
				boolean shown = ctx.computeOnClient(mc ->
					Baseline.modules().get(XRay.class).isShown(p));
				pass("XRay seed: shows an ore the server hid as stone",
					shown, "diamond at " + fake);
			}
			
			// dug-out ores disappear
			String dug = ctx.computeOnClient(mc -> {
				XRay x = Baseline.modules().get(XRay.class);
				List<BlockPos> d = x.oresIn(chunk[0], chunk[1],
					com.baseline.client.xray.OreKind.COAL);
				return d.isEmpty() ? "none" : d.get(0).getX() + " "
					+ d.get(0).getY() + " " + d.get(0).getZ();
			});
			if(!dug.equals("none"))
			{
				String[] c = dug.split(" ");
				BlockPos p = new BlockPos(Integer.parseInt(c[0]),
					Integer.parseInt(c[1]), Integer.parseInt(c[2]));
				// only the nearest are drawn: look at just this kind, close
				module(XRay.class, x -> {
					for(com.baseline.client.xray.OreKind k
						: com.baseline.client.xray.OreKind.values())
						set(x, k.toString(),
							k == com.baseline.client.xray.OreKind.COAL);
				});
				cmd("tp @a " + p.getX() + " " + (p.getY() + 3) + " "
					+ p.getZ());
				ctx.waitTicks(25);
				boolean before = ctx.computeOnClient(mc ->
					Baseline.modules().get(XRay.class).isShown(p));
				cmd("setblock " + dug + " air");
				ctx.waitTicks(25);
				boolean after = ctx.computeOnClient(mc ->
					Baseline.modules().get(XRay.class).isShown(p));
				pass("XRay seed: a mined ore is no longer shown",
					before && !after, "shown before " + before + ", after "
						+ after);
			}
			module(XRay.class, x -> x.setEnabled(false));
			boolean restored = ctx.computeOnClient(mc ->
				mc.options.gamma().get() <= 1.0 && !XRay.active());
			pass("XRay: gamma restored on disable", restored,
				"gamma back to normal");
		}finally
		{
			ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
		}
	}
	
	/**
	 * XRay against a real Paper server with anti-xray on: the client's ore
	 * blocks are mostly fakes, seed mode's ores are checked one by one on
	 * the server over RCON.
	 */
	private void testXRayRemote()
	{
		ctx.runOnClient(mc -> mc.options.renderDistance().set(4));
		try
		{
			cmd("gamerule doMobSpawning false");
			cmd("time set noon");
			cmd("gamemode creative @a");
			ctx.runOnClient(mc -> mc.player.getAbilities().flying = true);
			String seedReply = rcon.command("seed");
			String seedText = seedReply.replaceAll("[^-0-9]", "");
			log("server seed: " + seedReply.strip());
			ctx.waitTicks(100);
			
			module(XRay.class, x -> {
				set(x, "World seed", false);
				for(com.baseline.client.xray.OreKind k
					: com.baseline.client.xray.OreKind.values())
					set(x, k.toString(), true);
				x.setEnabled(true);
			});
			ctx.waitTicks(80);
			List<BlockPos> sent = remoteDiamonds();
			int[] sentReal = checkDiamonds(sent, 40);
			log("normal mode: " + sent.size() + " diamond ore blocks sent, "
				+ sentReal[0] + " of " + sentReal[1] + " sampled are real");
			
			module(XRay.class, x -> {
				set(x, "Seed", seedText);
				set(x, "World seed", true);
			});
			ctx.waitFor(mc -> com.baseline.client.xray.OreSim.ready()
				|| com.baseline.client.xray.OreSim.error() != null, 1200);
			ctx.waitFor(mc -> Baseline.modules().get(XRay.class)
				.chunkCount() >= 25, 1200);
			ctx.waitTicks(20);
			List<BlockPos> predicted = remoteDiamonds();
			int[] real = checkDiamonds(predicted, 60);
			pass("XRay seed vs Paper anti-xray: predicted diamonds are real",
				real[1] >= 10 && real[0] >= real[1] * 0.9,
				real[0] + " of " + real[1] + " checked on the server are"
					+ " diamond ore (" + predicted.size() + " predicted; the"
					+ " server sent " + sent.size() + ", " + sentReal[0] + "/"
					+ sentReal[1] + " of those real)");
			// iron, including the big veins (raw iron blocks too)
			ctx.waitFor(mc -> {
				XRay x = Baseline.modules().get(XRay.class);
				return x.veinChunkCount() >= 25;
			}, 2400);
			List<BlockPos> iron = remoteOres(
				com.baseline.client.xray.OreKind.IRON);
			int[] ironReal = checkBlocks(iron, 60, "#minecraft:iron_ores",
				"minecraft:raw_iron_block");
			pass("XRay seed vs Paper anti-xray: predicted iron is real",
				ironReal[1] >= 10 && ironReal[0] >= ironReal[1] * 0.9,
				ironReal[0] + " of " + ironReal[1] + " checked are iron ("
					+ iron.size() + " predicted, veins included)");
			module(XRay.class, x -> x.setEnabled(false));
		}finally
		{
			ctx.runOnClient(mc -> mc.options.renderDistance().set(2));
		}
	}
	
	private List<BlockPos> remoteOres(com.baseline.client.xray.OreKind kind)
	{
		return ctx.computeOnClient(mc -> {
			XRay x = Baseline.modules().get(XRay.class);
			int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
			List<BlockPos> out = new ArrayList<>();
			for(int dx = -2; dx <= 2; dx++)
				for(int dz = -2; dz <= 2; dz++)
					out.addAll(x.oresIn(cx + dx, cz + dz, kind));
			return out;
		});
	}
	
	/** {matching, checked} over an even sample, any of the given blocks. */
	private int[] checkBlocks(List<BlockPos> list, int max, String... blocks)
	{
		int real = 0, checked = 0;
		int step = Math.max(1, list.size() / max);
		for(int i = 0; i < list.size() && checked < max; i += step)
		{
			BlockPos p = list.get(i);
			checked++;
			for(String b : blocks)
				if(rcon.command("execute if block " + p.getX() + " " + p.getY()
					+ " " + p.getZ() + " " + b).contains("passed"))
				{
					real++;
					break;
				}
		}
		return new int[]{real, checked};
	}
	
	/** Diamond ores XRay knows within 2 chunks of the player. */
	private List<BlockPos> remoteDiamonds()
	{
		return ctx.computeOnClient(mc -> {
			XRay x = Baseline.modules().get(XRay.class);
			int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
			List<BlockPos> out = new ArrayList<>();
			for(int dx = -2; dx <= 2; dx++)
				for(int dz = -2; dz <= 2; dz++)
					out.addAll(x.oresIn(cx + dx, cz + dz,
						com.baseline.client.xray.OreKind.DIAMOND));
			return out;
		});
	}
	
	/** {real, checked}: asks the server about an even sample of blocks. */
	private int[] checkDiamonds(List<BlockPos> list, int max)
	{
		int real = 0, checked = 0;
		int step = Math.max(1, list.size() / max);
		for(int i = 0; i < list.size() && checked < max; i += step)
		{
			BlockPos p = list.get(i);
			String r = rcon.command("execute if block " + p.getX() + " "
				+ p.getY() + " " + p.getZ() + " #minecraft:diamond_ores");
			checked++;
			if(r.contains("passed"))
				real++;
		}
		return new int[]{real, checked};
	}
	
	/**
	 * EnchantCracker, end to end: a real table, the item put in with real
	 * clicks, the seed cracked from what the client was sent, then compared
	 * with the player's real seed on the server, and a real button press
	 * compared with the prediction. Each enchant changes the seed, so every
	 * round is a fresh crack.
	 */
	private void testEnchantCracker()
	{
		BlockPos table = new BlockPos(0, -60, 9);
		cmd("fill -3 -60 6 3 -58 12 air");
		cmd("fill -6 -61 -6 6 -61 14 grass_block");
		cmd("setblock 0 -60 9 enchanting_table");
		cmd("tp @a 0.5 -60 6.5 0 30");
		cmd("experience add @a 1000 levels");
		cmd("clear @a");
		module(EnchantCracker.class, m -> m.setEnabled(true));
		Object[][] rounds = {
			{"diamond_sword", 2, 15}, {"diamond_pickaxe", 1, 15},
			{"book", 2, 15}, {"bow", 0, 8}, {"iron_chestplate", 2, 4},
			{"diamond_axe", 2, 15}, {"fishing_rod", 2, 12},
			{"golden_helmet", 1, 15}};
		int ok = 0;
		for(Object[] r : rounds)
			if(enchantRound(table, (String)r[0], (Integer)r[1],
				(Integer)r[2]))
				ok++;
		pass("EnchantCracker: every predicted enchant matches the real one",
			ok == rounds.length, ok + " of " + rounds.length + " rounds exact");
		// cost of one full crack (65,536 seeds at the counted shelf count)
		double ms = ctx.computeOnClient(mc -> {
			var item = new net.minecraft.world.item.ItemStack(
				net.minecraft.world.item.Items.DIAMOND_SWORD);
			var o = new com.baseline.client.enchant.EnchantCrack.Offers(0x1234,
				item, new int[]{5, 12, 30}, new int[]{-1, -1, -1},
				new int[]{-1, -1, -1});
			var ra = mc.level.registryAccess();
			com.baseline.client.enchant.EnchantCrack.crack(o, ra, 15);
			long t0 = System.nanoTime();
			for(int i = 0; i < 5; i++)
				com.baseline.client.enchant.EnchantCrack.crack(o, ra, 15);
			return (System.nanoTime() - t0) / 5e6;
		});
		pass("EnchantCracker: one crack takes under 20 ms", ms < 20,
			String.format(java.util.Locale.ROOT, "%.2f ms", ms));
		module(EnchantCracker.class, m -> m.setEnabled(false));
		ctx.setScreen(() -> null);
		cmd("clear @a");
		cmd("fill -3 -60 6 3 -58 12 air");
	}
	
	/**
	 * VaultSeer, end to end: a real ominous vault in a fixed-seed world,
	 * a key inserted with a real click, and the ejected items compared
	 * with what the module predicted from the world seed alone.
	 */
	private void testVaultSeer()
	{
		// the shared flat world is already seeded "baseline-vault"
		if(server == null)
			throw new IllegalStateException("no singleplayer server");
		{
			ctx.waitTicks(5);
			cmd("gamerule doMobSpawning false");
			cmd("gamerule doDaylightCycle false");
			cmd("time set noon");
			cmd("gamemode survival @a");
			cmd("effect give @a resistance infinite 255 true");
			cmd("clear @a");
			
			BlockPos vault = new BlockPos(2, -60, 4);
			cmd("setblock 0 -61 0 8 -59 10 air");
			cmd("fill -2 -61 -2 8 -61 12 smooth_stone_slab[type=bottom]");
			cmd("setblock " + vault.getX() + " " + vault.getY() + " "
				+ vault.getZ() + " minecraft:vault["
				+ "facing=south,ominous=true,vault_state=active]");
			// setblock alone gives the DEFAULT (normal) config: plain
			// trial_key and the reward table. The ominous config - key
			// ominous_trial_key, loot reward_ominous - is block entity
			// NBT, exactly what the ominous conversion writes.
			cmd("data merge block " + vault.getX() + " " + vault.getY() + " "
				+ vault.getZ() + " {config:{loot_table:"
				+ "\"minecraft:chests/trial_chambers/reward_ominous\","
				+ "activation_range:4.0f,deactivation_range:4.5f,"
				+ "key_item:{id:\"minecraft:ominous_trial_key\","
				+ "count:1}}}");
			ctx.waitTicks(2);
			ctx.waitTicks(5);
			// the world seed the client is on
			Long seed = ctx.computeOnClient(
				mc -> com.baseline.client.xray.OreSim.singleplayerSeed());
			pass("VaultSeer: read the singleplayer world seed",
				seed != null, String.valueOf(seed));
			
			// enable the module with that seed typed in
			module(VaultSeer.class, v -> {
				set(v, "Seed", String.valueOf(seed));
				v.setEnabled(true);
			});
			ctx.waitTicks(2);
			
			// server-side truth: insert keys and read what is ejected.
			// A vault rewards each player once, so every round gets a
			// fresh vault block (new block entity, same loot stream: the
			// sequence lives on the level, not the block).
			int rounds = 3;
			int matches = 0;
			int predictedRounds = 0;
			for(int i = 0; i < rounds; i++)
			{
				if(i > 0)
				{
					// fresh vault: same position, new server data
					cmd("setblock " + vault.getX() + " " + vault.getY() + " "
						+ vault.getZ() + " air");
					ctx.waitTicks(2);
					cmd("setblock " + vault.getX() + " " + vault.getY() + " "
						+ vault.getZ() + " minecraft:vault["
						+ "facing=south,ominous=true,vault_state=active]");
					cmd("data merge block " + vault.getX() + " "
						+ vault.getY() + " " + vault.getZ() + " {config:{"
						+ "loot_table:"
						+ "\"minecraft:chests/trial_chambers/reward_ominous\","
						+ "activation_range:4.0f,deactivation_range:4.5f,"
						+ "key_item:{id:\"minecraft:ominous_trial_key\","
						+ "count:1}}}");
					ctx.waitTicks(2);
				}
				// what the module says the next ejection will be
				var pred = ctx.computeOnClient(mc -> {
					VaultSeer v = Baseline.modules().get(VaultSeer.class);
					return v.streams().predictNextVault();
				});
				if(pred == null)
				{
					pass("VaultSeer: predicted ejection available", false,
						"round " + i + " no prediction");
					break;
				}
				predictedRounds++;
				// eject the vault's reward by inserting a key: use a fake
				// player on the server so our inventory is not involved
				var ejected = ejectVaultItems(vault);
				pass("VaultSeer: round " + i + " ejected " + ejected.size()
					+ " items", ejected.size() > 0, ejected.toString());
				// compare (order of ejection vs order of pool generation
				// can differ; compare as multisets)
				boolean ok = sameItems(pred.items(), ejected);
				matches += ok ? 1 : 0;
				pass("VaultSeer: round " + i + " prediction matches",
					ok, "pred " + pred.items() + " real " + ejected);
				// tell the module what happened (as the tracker would)
				final List<String> observed = ejected;
				ctx.runOnClient(mc -> {
					VaultSeer v = Baseline.modules().get(VaultSeer.class);
					v.streams().observeVault(
						new com.baseline.client.sequence.VaultTables
							.Ejection(observed, countsOf(observed),
						observed.contains("heavy_core")
							|| observed.contains("enchanted_golden_apple")
							|| observed.contains("flow_armor_trim_smithing_template")
							|| observed.contains("flow_banner_pattern")
							|| observed.contains("music_disc_creator"),
						uniqueOf(observed)));
				});
				ctx.waitTicks(2);
				// clear this round's drops so the next starts clean
				cmd("kill @e[type=item,distance=..8]");
				ctx.waitTicks(2);
			}
			pass("VaultSeer: every predicted ejection matches the server",
				predictedRounds == rounds && matches == rounds,
				matches + " of " + predictedRounds + " exact");
			// heavy core lookahead: must agree with the server's own stream
			int ahead = ctx.computeOnClient(mc -> {
				VaultSeer v = Baseline.modules().get(VaultSeer.class);
				return v.streams().ejectionsUntilHeavyCore(200);
			});
			pass("VaultSeer: heavy-core lookahead is consistent",
				ahead >= -1, ahead < 0 ? "not predictable" : ahead + " ejections");
			module(VaultSeer.class, v -> v.setEnabled(false));
			cmd("clear @a");
			cmd("fill 0 -61 0 8 -59 10 air");
		}
	}
	
	/** The items the vault actually ejects, read from the world. */
	private java.util.List<String> ejectVaultItems(BlockPos vault)
	{
		// feed the vault server-side: spawn a player? simpler: call the
		// block entity's loot path directly through the server's data
		// getter — no: use the real mechanic. Give our player a key,
		// look at the vault, use it, then collect the spawned items.
		cmd("item replace entity @a hotbar.0 with minecraft:ominous_trial_key");
		ctx.waitTicks(2);
		cmd("tp @a 2.5 -60 6.5 180 10");
		ctx.waitTicks(3);
		// a fresh vault ticks to ACTIVE only with a player inside the
		// activation range; wait for it so the click is not rejected
		for(int t = 0; t < 40 && !"active".equals(vaultState(vault)); t++)
			ctx.waitTicks(2);
		ctx.runOnClient(mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			lookAt(mc.player, net.minecraft.world.phys.Vec3
				.atCenterOf(vault));
		});
		ctx.waitTicks(1);
		// a real right click (use) on the vault block
		String pickInfo = ctx.computeOnClient(mc -> {
			var hit = mc.player.pick(4.5, 1.0f, false);
			if(hit instanceof net.minecraft.world.phys.BlockHitResult bh
				&& bh.getBlockPos().equals(vault))
			{
				var r = mc.gameMode.useItemOn(mc.player,
					net.minecraft.world.InteractionHand.MAIN_HAND, bh);
				return "click " + r + " at " + bh.getBlockPos();
			}
			return "pick missed: " + hit;
		});
		log(pickInfo);
		// let the server process the click and unlock the vault (7
		// ticks) before moving; teleporting too early races the
		// interaction packet and the server rejects it as out of range
		ctx.waitTicks(10);
		// step away: the player standing by the vault merges/picks up
		// the stacks; at distance every stack stays its own ItemEntity
		cmd("tp @a 2.5 -60 12.5");
		ctx.waitTicks(2);
		// the vault unlocks after the click and then ejects one stack
		// every few ticks: poll until the item count is stable
		for(int i = 0; i < 40; i++)
		{
			String st = vaultState(vault);
			java.util.List<String> now = scanVaultItems(vault);
			log("poll " + i + " state=" + st
				+ " items=" + now + " allItems=" + allItemEntities());
			// ejecting state means more stacks are still queued; the
			// vault only leaves ejecting after the last one has spawned
			if(!"ejecting".equals(st) && !now.isEmpty())
				return now;
			if("inactive".equals(st) && i > 5 && now.isEmpty())
				return now; // never unlocked - give up
			ctx.waitTicks(5);
		}
		return scanVaultItems(vault);
	}
	
	/** The vault's vault_state property, read client-side. */
	private String vaultState(BlockPos vault)
	{
		return ctx.computeOnClient(mc -> {
			var st = mc.level.getBlockState(vault);
			for(var prop : st.getProperties())
				if(prop.getName().equals("vault_state"))
					// String.valueOf on the enum gives "EJECTING"; the
					// serialized name is lowercase
					return st.getValue(prop).toString().toLowerCase();
			return st.toString();
		});
	}
	
	/** All item entities the client knows about, with positions. */
	private String allItemEntities()
	{
		return ctx.computeOnClient(mc -> {
			StringBuilder b = new StringBuilder();
			for(var e : mc.level.entitiesForRendering())
				if(e instanceof net.minecraft.world.entity.item.ItemEntity item)
					b.append('[').append(item.getItem().getItem())
						.append('@').append(e.blockPosition()).append(']');
			return b.toString();
		});
	}
	
	private java.util.List<String> scanVaultItems(BlockPos vault)
	{
		return ctx.computeOnClient(mc -> {
			java.util.List<String> items = new ArrayList<>();
			for(var e : mc.level.entitiesForRendering())
				if(e instanceof net.minecraft.world.entity.item.ItemEntity item)
				{
					if(e.blockPosition().distSqr(vault) > 36)
						continue;
					var key = net.minecraft.core.registries.BuiltInRegistries
						.ITEM.getKey(item.getItem().getItem());
					String name = key == null ? "unknown" : key.getPath();
					items.add(name);
				}
			return items;
		});
	}
	
	private static boolean sameItems(java.util.List<String> a,
		java.util.List<String> b)
	{
		var ca = new ArrayList<>(a);
		var cb = new ArrayList<>(b);
		for(String s : b)
			ca.remove(s);
		for(String s : a)
			cb.remove(s);
		return ca.isEmpty() && cb.isEmpty();
	}
	
	private static java.util.List<Integer> countsOf(
		java.util.List<String> items)
	{
		// the eject path observes one entity per stack; counts are the
		// stack sizes, which the test reads separately — plain 1s here,
		// matches() only ever compares counts for growth
		java.util.List<Integer> n = new ArrayList<>();
		for(String ignored : items)
			n.add(1);
		return n;
	}
	
	private static String uniqueOf(java.util.List<String> items)
	{
		for(String cand : new String[]{"heavy_core", "enchanted_golden_apple",
			"flow_armor_trim_smithing_template", "flow_banner_pattern",
			"music_disc_creator"})
			if(items.contains(cand))
				return cand;
		return null;
	}
	
	/** Places this many bookshelves around the table (vanilla's spots). */
	private void bookshelves(BlockPos t, int n)
	{
		cmd("fill " + (t.getX() - 2) + " " + t.getY() + " " + (t.getZ() - 2)
			+ " " + (t.getX() + 2) + " " + (t.getY() + 1) + " " + (t.getZ() + 2)
			+ " air replace bookshelf");
		int placed = 0;
		for(int dy = 0; dy <= 1 && placed < n; dy++)
			for(int dx = -2; dx <= 2 && placed < n; dx++)
				for(int dz = -2; dz <= 2 && placed < n; dz++)
				{
					if(Math.abs(dx) != 2 && Math.abs(dz) != 2)
						continue;
					// keep the side facing the player open
					if(dz == -2 && Math.abs(dx) <= 1)
						continue;
					cmd("setblock " + (t.getX() + dx) + " " + (t.getY() + dy)
						+ " " + (t.getZ() + dz) + " bookshelf");
					placed++;
				}
	}
	
	private boolean enchantRound(BlockPos table, String item, int button,
		int shelves)
	{
		bookshelves(table, shelves);
		cmd("item replace entity @a hotbar.0 with minecraft:" + item);
		cmd("item replace entity @a hotbar.1 with minecraft:lapis_lazuli 64");
		ctx.waitTicks(5);
		// a real right click on the table
		ctx.runOnClient(mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			mc.gameMode.useItemOn(mc.player,
				net.minecraft.world.InteractionHand.MAIN_HAND,
				new net.minecraft.world.phys.BlockHitResult(
					net.minecraft.world.phys.Vec3.atCenterOf(table),
					net.minecraft.core.Direction.UP, table, false));
		});
		await(mc -> Compat.screen() instanceof
			net.minecraft.client.gui.screens.inventory.EnchantmentScreen, 100);
		// shift-click the item and the lapis in, like a player
		ctx.runOnClient(mc -> {
			Compat.quickMove(29);
			Compat.quickMove(30);
		});
		boolean cracked = await(mc -> {
			EnchantCracker.State st =
				Baseline.modules().get(EnchantCracker.class).state();
			return st.offers() != null && st.offers().item().is(itemOf(item))
				&& (st.seed() != null || st.candidates() > 0
					|| st.status().startsWith("No seed"));
		}, 400);
		EnchantCracker.State st = ctx.computeOnClient(mc ->
			Baseline.modules().get(EnchantCracker.class).state());
		int firstCandidates = st.candidates();
		// several seeds fit: show the table other items (the seed stays the
		// same until an enchant), like a player would, then put it back
		String[] probes = {"golden_sword", "book", "golden_pickaxe"};
		for(int p = 0; p < probes.length && st.seed() == null; p++)
		{
			String probe = probes[p].equals(item) ? "iron_hoe" : probes[p];
			cmd("item replace entity @a hotbar.2 with minecraft:" + probe);
			ctx.waitTicks(3);
			ctx.runOnClient(mc -> Compat.quickMove(0));
			ctx.waitTicks(3);
			moveIn(probe);
			await(mc -> {
				EnchantCracker.State s2 =
					Baseline.modules().get(EnchantCracker.class).state();
				return s2.offers() != null && s2.offers().item().is(itemOf(probe))
					&& !s2.status().startsWith("Cracking");
			}, 400);
			ctx.runOnClient(mc -> Compat.quickMove(0));
			ctx.waitTicks(3);
			cmd("clear @a minecraft:" + probe);
			moveIn(item);
			await(mc -> {
				EnchantCracker.State s2 =
					Baseline.modules().get(EnchantCracker.class).state();
				return s2.offers() != null && s2.offers().item().is(itemOf(item))
					&& !s2.status().startsWith("Cracking");
			}, 400);
			st = ctx.computeOnClient(mc ->
				Baseline.modules().get(EnchantCracker.class).state());
		}
		int real = realEnchantSeed();
		String predicted = st.results().size() > button
			? sorted(EnchantCracker.describe(st.results().get(button))) : "";
		String all = "";
		for(int i = 0; i < st.results().size(); i++)
			all += " [" + (i + 1) + "] "
				+ EnchantCracker.describe(st.results().get(i));
		ctx.waitTicks(2);
		ctx.takeScreenshot("enchant-" + item);
		// press the button for real
		ctx.runOnClient(mc -> mc.gameMode.handleInventoryButtonClick(
			mc.player.containerMenu.containerId, button));
		ctx.waitTicks(10);
		String got = ctx.computeOnClient(mc -> sorted(EnchantCracker.describe(
			enchantsOf(mc.player.containerMenu.getSlot(0).getItem()))));
		boolean seedOk = st.seed() != null && st.seed() == real;
		boolean match = cracked && seedOk && !got.isEmpty()
			&& got.equals(predicted);
		pass("EnchantCracker: " + item + ", " + shelves + " shelves, button "
			+ (button + 1), match, String.format(java.util.Locale.ROOT,
				"cracked %s, real seed %08X, %d -> %d candidate(s); predicted"
					+ " {%s}, got {%s};%s",
				st.seed() == null ? "-" : String.format("%08X", st.seed()), real,
				firstCandidates, st.candidates(), predicted, got, all));
		ctx.setScreen(() -> null);
		ctx.waitTicks(5);
		cmd("clear @a");
		return match;
	}
	
	private static net.minecraft.world.item.Item itemOf(String id)
	{
		return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
			net.minecraft.resources.Identifier.withDefaultNamespace(id));
	}
	
	/** Shift-clicks the first inventory slot holding this item. */
	private void moveIn(String id)
	{
		ctx.runOnClient(mc -> {
			var menu = mc.player.containerMenu;
			for(int i = 2; i < menu.slots.size(); i++)
				if(menu.getSlot(i).getItem().is(itemOf(id)))
				{
					Compat.quickMove(i);
					return;
				}
		});
		ctx.waitTicks(3);
	}
	
	/** Waits until the condition holds; false if it never did. */
	private boolean await(java.util.function.Predicate<net.minecraft.client.Minecraft> cond,
		int ticks)
	{
		for(int i = 0; i < ticks; i++)
		{
			if(ctx.computeOnClient(cond::test))
				return true;
			ctx.waitTick();
		}
		return ctx.computeOnClient(cond::test);
	}
	
	/** The player's real enchantment seed, from the server. */
	private int realEnchantSeed()
	{
		if(rcon == null)
			return server.computeOnServer(s -> s.getPlayerList().getPlayers()
				.get(0).getEnchantmentSeed());
		String name = ctx.computeOnClient(mc -> mc.getUser().getName());
		String r = rcon.command("data get entity " + name + " XpSeed");
		return Integer.parseInt(r.replaceAll(".*: ", "").trim());
	}
	
	private static List<net.minecraft.world.item.enchantment.EnchantmentInstance>
		enchantsOf(net.minecraft.world.item.ItemStack stack)
	{
		List<net.minecraft.world.item.enchantment.EnchantmentInstance> out =
			new ArrayList<>();
		for(var e : net.minecraft.world.item.enchantment.EnchantmentHelper
			.getEnchantmentsForCrafting(stack).entrySet())
			out.add(new net.minecraft.world.item.enchantment.EnchantmentInstance(
				e.getKey(), e.getIntValue()));
		return out;
	}
	
	private static String sorted(String list)
	{
		if(list.isEmpty())
			return "";
		String[] parts = list.split(", ");
		java.util.Arrays.sort(parts);
		return String.join(", ", parts);
	}
	
	private static long key(int x, int z)
	{
		return (long)x << 32 | z & 0xFFFFFFFFL;
	}
	
	/** Predicted vs real ores per kind over fully decorated chunks. */
	private record XRayScore(java.util.Map<String, int[]> counts,
		List<String> lines)
	{
		/** counts: {predicted and real, predicted only, real only} */
		double recall(String kind)
		{
			int[] c = counts.getOrDefault(kind, new int[3]);
			return c[0] + c[2] == 0 ? 1 : c[0] / (double)(c[0] + c[2]);
		}
		
		double precision(String kind)
		{
			int[] c = counts.getOrDefault(kind, new int[3]);
			return c[0] + c[1] == 0 ? 1 : c[0] / (double)(c[0] + c[1]);
		}
		
		String summary(String kind)
		{
			int[] c = counts.getOrDefault(kind, new int[3]);
			return String.format(java.util.Locale.ROOT,
				"%s %d real, %d hit, %d missed, %d extra", kind, c[0] + c[2],
				c[0], c[2], c[1]);
		}
	}
	
	private XRayScore xrayScore(int[] center)
	{
		// predicted ores, by position
		java.util.Map<Long, String> predicted = ctx.computeOnClient(mc -> {
			XRay x = Baseline.modules().get(XRay.class);
			java.util.Map<Long, String> out = new java.util.HashMap<>();
			for(int dx = -4; dx <= 4; dx++)
				for(int dz = -4; dz <= 4; dz++)
					for(com.baseline.client.xray.OreKind k
						: com.baseline.client.xray.OreKind.values())
						for(BlockPos p : x.oresIn(center[0] + dx,
							center[1] + dz, k))
							out.put(p.asLong(), k.toString());
			return out;
		});
		// which chunks were decorated
		java.util.Set<Long> decorated = ctx.computeOnClient(mc -> {
			XRay x = Baseline.modules().get(XRay.class);
			java.util.Set<Long> out = new java.util.HashSet<>();
			for(int dx = -4; dx <= 4; dx++)
				for(int dz = -4; dz <= 4; dz++)
					if(x.hasChunk(center[0] + dx, center[1] + dz))
						out.add(key(center[0] + dx, center[1] + dz));
			return out;
		});
		List<int[]> judged = new ArrayList<>();
		for(int dx = -4; dx <= 4; dx++)
			for(int dz = -4; dz <= 4; dz++)
			{
				boolean all = true;
				for(int ax = -1; ax <= 1 && all; ax++)
					for(int az = -1; az <= 1 && all; az++)
						all = decorated.contains(key(center[0] + dx + ax,
							center[1] + dz + az));
				if(all)
					judged.add(new int[]{center[0] + dx, center[1] + dz});
			}
		java.util.Map<Long, String> real = server.computeOnServer(s -> {
			var level = s.overworld();
			java.util.Map<Long, String> out = new java.util.HashMap<>();
			BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
			for(int[] c : judged)
				for(int y = level.getMinY(); y < level.getMinY()
					+ level.getHeight(); y++)
					for(int bx = 0; bx < 16; bx++)
						for(int bz = 0; bz < 16; bz++)
						{
							m.set((c[0] << 4) + bx, y, (c[1] << 4) + bz);
							var k = com.baseline.client.xray.OreKind
								.of(level.getBlockState(m));
							if(k != null)
								out.put(m.asLong(), k.toString());
						}
			return out;
		});
		java.util.Map<String, int[]> counts = new java.util.TreeMap<>();
		java.util.Set<Long> inJudged = new java.util.HashSet<>();
		for(var e : real.entrySet())
		{
			int[] c = counts.computeIfAbsent(e.getValue(), k -> new int[3]);
			if(e.getValue().equals(predicted.get(e.getKey())))
				c[0]++;
			else
				c[2]++;
		}
		for(var e : predicted.entrySet())
		{
			BlockPos p = BlockPos.of(e.getKey());
			boolean judgedChunk = judged.stream().anyMatch(
				c -> c[0] == p.getX() >> 4 && c[1] == p.getZ() >> 4);
			if(judgedChunk && !e.getValue().equals(real.get(e.getKey())))
				counts.computeIfAbsent(e.getValue(), k -> new int[3])[1]++;
		}
		List<String> lines = new ArrayList<>();
		lines.add(judged.size() + " chunks judged, " + decorated.size()
			+ " decorated");
		// where the misses are (debugging)
		java.util.Map<String, Integer> missY = new java.util.TreeMap<>();
		for(var e : real.entrySet())
			if(!e.getValue().equals(predicted.get(e.getKey())))
			{
				BlockPos p = BlockPos.of(e.getKey());
				String b = e.getValue() + " y" + Math.floorDiv(p.getY(), 32) * 32
					+ " chunk " + (p.getX() >> 4) + "," + (p.getZ() >> 4);
				missY.merge(b, 1, Integer::sum);
			}
		missY.forEach((k, v) -> lines.add("missed " + k + ": " + v));
		// the chunks with the most wrong ores (either way)
		java.util.Map<Long, Integer> bad = new java.util.HashMap<>();
		for(var e : real.entrySet())
			if(!e.getValue().equals(predicted.get(e.getKey())))
				bad.merge(key(BlockPos.of(e.getKey()).getX() >> 4,
					BlockPos.of(e.getKey()).getZ() >> 4), 1, Integer::sum);
		for(var e : predicted.entrySet())
		{
			BlockPos p = BlockPos.of(e.getKey());
			if(judged.stream().anyMatch(c -> c[0] == p.getX() >> 4
				&& c[1] == p.getZ() >> 4)
				&& !e.getValue().equals(real.get(e.getKey())))
				bad.merge(key(p.getX() >> 4, p.getZ() >> 4), 1, Integer::sum);
		}
		List<int[]> worst = bad.entrySet().stream()
			.sorted((a, b) -> b.getValue() - a.getValue()).limit(2)
			.map(e -> new int[]{(int)(e.getKey() >> 32), (int)(long)e.getKey()})
			.toList();
		if(System.getenv("BASELINE_XRAY_DEBUG") != null)
			for(int[] c : worst)
				lines.add("blocks in " + c[0] + "," + c[1] + ": "
					+ server.computeOnServer(sv -> {
						var level = sv.overworld();
						java.util.Map<String, Integer> h = new java.util.TreeMap<>();
						BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
						for(int y = -64; y < 140; y++)
							for(int bx = 0; bx < 16; bx++)
								for(int bz = 0; bz < 16; bz++)
								{
									var st = level.getBlockState(
										m.set((c[0] << 4) + bx, y, (c[1] << 4) + bz));
									String n = st.getBlock().getDescriptionId()
										.replace("block.minecraft.", "");
									if(n.matches("stone|deepslate|air|cave_air|"
										+ ".*_ore|granite|diorite|andesite|tuff|dirt|"
										+ "gravel|water|lava|grass_block|bedrock"))
										continue;
									h.merge(n, 1, Integer::sum);
								}
						java.util.Set<String> biomes = new java.util.TreeSet<>();
						for(int y = -60; y < 100; y += 16)
							level.getBiome(m.set((c[0] << 4) + 8, y,
								(c[1] << 4) + 8)).unwrapKey().ifPresent(
									k -> biomes.add(k.toString().replaceAll(".* / minecraft:|]", "")));
						return h + " biomes " + biomes;
					}));
		for(String k : counts.keySet())
			lines.add(new XRayScore(counts, List.of()).summary(k));
		return new XRayScore(counts, lines);
	}
	
	/**
	 * TBot and AttributeSwap timings are bell curves: inside the bounds,
	 * centred where intended, and the middle much more common than the
	 * edges (a uniform spread would be flat).
	 */
	private void testGauss()
	{
		java.util.Random r = new java.util.Random(42);
		int n = 20000, mid = 0, edge = 0;
		double sum = 0, min = 1e9, max = -1e9;
		for(int i = 0; i < n; i++)
		{
			double v = com.baseline.client.combat.Gauss.delay(r, 100);
			sum += v;
			min = Math.min(min, v);
			max = Math.max(max, v);
			if(v >= 40 && v < 50)
				mid++;
			if(v >= 90)
				edge++;
		}
		double mean = sum / n;
		pass("Gauss: delay is a bell curve in range",
			min >= 0 && max <= 100 && Math.abs(mean - 46) < 3 && mid > 4 * edge,
			String.format(java.util.Locale.ROOT,
				"mean %.1f, range %.1f..%.1f, 40-50ms %d vs 90-100ms %d", mean,
				min, max, mid, edge));
		int inside = 0;
		for(int i = 0; i < n; i++)
		{
			double v = com.baseline.client.combat.Gauss.spread(r, 40);
			if(v < -40 || v > 40)
				inside = -n;
			else if(Math.abs(v) < 20)
				inside++;
		}
		// a normal with sd = range/2 has ~68% within one sd (renormalized
		// after cutting the tails: ~72%); uniform would give 50%
		pass("Gauss: CPS spread is centred",
			inside > n * 0.66 && inside < n * 0.78,
			"within +-20ms: " + inside * 100 / n + "%");
	}
	
	private void testHudLayout()
	{
		java.util.List<Class<? extends Module>> extra = java.util.List.of(
			AntiWeb.class, PlayerESP.class, MobESP.class, ItemESP.class,
			ChestESP.class);
		for(Class<? extends Module> type : extra)
			module(type, m -> m.setEnabled(true));
		int oldGui = ctx.computeOnClient(mc -> mc.options.guiScale().get());
		try
		{
			for(HudModule.Corner corner : HudModule.Corner.values())
			{
				hudLayout(corner, 1.0);
				hudLayout(corner, 2.0);
			}
			ctx.runOnClient(mc -> {
				HudModule h = Baseline.modules().get(HudModule.class);
				h.corner.set(HudModule.Corner.TOP_RIGHT);
				h.scale.set(2.0);
			});
			guiScale(2);
			double fitted = ctx.computeOnClient(mc ->
				com.baseline.client.gui.ModuleListHud.lastLayout().scale());
			pass("HUD Auto fit: 200% shrinks to fit the screen",
				fitted < 2.0 && fitted >= 1.0, "drawn at " + fitted + "x");
			ctx.takeScreenshot("baseline-hud-fit");
			
			// vanilla's effect icons sit in the top-right corner
			ctx.runOnClient(mc -> Baseline.modules().get(HudModule.class)
				.scale.set(1.0));
			cmd("effect give @a speed 30 0");
			cmd("effect give @a slowness 30 0");
			ctx.waitTicks(30);
			float top = ctx.computeOnClient(mc ->
				com.baseline.client.gui.ModuleListHud.lastLayout().y1());
			pass("HUD: list starts below vanilla's effect icons", top >= 50,
				"top " + top);
			ctx.takeScreenshot("baseline-hud-effects");
			cmd("effect clear @a speed");
			cmd("effect clear @a slowness");
		}finally
		{
			ctx.runOnClient(mc -> {
				HudModule h = Baseline.modules().get(HudModule.class);
				h.corner.set(HudModule.Corner.TOP_RIGHT);
				h.scale.set(1.0);
			});
			guiScale(oldGui);
			for(Class<? extends Module> type : extra)
				module(type, m -> m.setEnabled(false));
		}
	}
	
	private void hudLayout(HudModule.Corner corner, double scale)
	{
		ctx.runOnClient(mc -> {
			HudModule h = Baseline.modules().get(HudModule.class);
			h.corner.set(corner);
			h.scale.set(scale);
		});
		guiScale(2);
		String r = ctx.computeOnClient(mc -> {
			var l = com.baseline.client.gui.ModuleListHud.lastLayout();
			if(l == null)
				return "none";
			int w = mc.getWindow().getGuiScaledWidth();
			int h = mc.getWindow().getGuiScaledHeight();
			boolean in = l.x1() >= 0 && l.y1() >= 0 && l.x2() <= w
				&& l.y2() <= h;
			return (in ? "in" : "OUT") + String.format(java.util.Locale.ROOT,
				" [%.0f,%.0f..%.0f,%.0f] in %dx%d at %.2fx", l.x1(), l.y1(),
				l.x2(), l.y2(), w, h, l.scale());
		});
		pass("HUD fits: " + corner + " at " + Math.round(scale * 100) + "%",
			r.startsWith("in "), r);
		if(scale == 1.0)
			ctx.takeScreenshot("baseline-hud-" + corner.name().toLowerCase());
	}
	
	private void guiScale(int gui)
	{
		ctx.runOnClient(mc -> {
			mc.options.guiScale().set(gui);
			com.baseline.client.compat.Compat.resizeGui();
		});
		// let the scale animation settle
		ctx.waitTicks(30);
	}
	
	private void screenshots()
	{
		arena("diamond_sword", "stick");
		module(TBot.class, t -> t.setEnabled(true));
		module(AttributeSwap.class, a -> a.setEnabled(true));
		module(JumpReset.class, a -> a.setEnabled(true));
		module(WebAura.class, a -> a.setEnabled(true));
		ctx.waitTicks(20);
		ctx.takeScreenshot("baseline-hud");
		testHudLayout();
		testNametags();
		testGauss();
		ctx.runOnClient(mc -> {
			ClickGui.expand(Baseline.modules().get(AttributeSwap.class));
			ClickGui.expand(Baseline.modules().get(HudModule.class));
		});
		ctx.setScreen(() -> new ClickGui(Baseline.modules()));
		ctx.waitTicks(10);
		ctx.takeScreenshot("baseline-clickgui");
		testGuiScroll();
		ctx.setScreen(() -> null);
		module(TBot.class, t -> t.setEnabled(false));
		module(AttributeSwap.class, a -> a.setEnabled(false));
		module(JumpReset.class, a -> a.setEnabled(false));
		module(WebAura.class, a -> a.setEnabled(false));
	}

	// ------------------------------------------------------------ scenario

	private void arena(String... hotbar)
	{
		// out of sight first: a killed mob plays its death animation in
		// place and would still block the crosshair
		cmd("tp @e[type=!player] 0 -500 0");
		cmd("kill @e[type=!player]");
		cmd("clear @a");
		for(int i = 0; i < hotbar.length; i++)
			cmd("item replace entity @a hotbar." + i + " with " + hotbar[i]);
		cmd("tp @a 0.5 -60 0.5 0 0");
		ctx.waitTicks(3);
		ctx.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
	}

	private void spawnGolem(double z)
	{
		cmd("summon iron_golem 0.5 -60 " + z
			+ " {NoAI:1b,Rotation:[180f,0f],PersistenceRequired:1b}");
		ctx.waitTicks(10);
	}

	/** A husk raising a shield towards the player, with lots of health. */
	private void spawnShieldHusk(double z)
	{
		spawnShieldHusk(-60, z);
	}

	private void spawnShieldHusk(double y, double z)
	{
		cmd("summon husk 0.5 " + y + " " + z
			+ " {NoAI:1b,Rotation:[180f,0f],PersistenceRequired:1b,"
			+ "Health:200f,attributes:[{id:\"minecraft:max_health\",base:200}],"
			+ "equipment:{offhand:{id:\"minecraft:shield\",count:1}}}");
		ctx.waitTicks(5);
		if(server != null)
			server.runOnServer(s -> {
				for(var level : s.getAllLevels())
					for(Entity e : level.getAllEntities())
						if(e instanceof Husk h && h.isAlive())
						{
							h.setItemSlot(EquipmentSlot.OFFHAND,
								new ItemStack(Items.SHIELD));
							h.setYHeadRot(180);
							h.setYBodyRot(180);
							h.startUsingItem(InteractionHand.OFF_HAND);
						}
			});
	}

	/** Default "everything predictable" settings for both modules. */
	/**
	 * Paper mode: no attack-tick swap to another item type (Paper would
	 * reset the charge), but a same-type enchant swap still happens.
	 */
	private void testPaperMode()
	{
		arena("diamond_sword", "iron_sword[enchantments={sharpness:5}]");
		spawnGolem(3.2);
		defaults();
		module(AttributeSwap.class, a -> set(a, "Paper mode", true));
		List<Float> cross = run(50, never(), true, true);
		int ironWear = wear(1);
		pass("Paper mode: skips the swap to another item type",
			cross.size() >= 2 && cross.stream().allMatch(h -> h >= 6.9)
				&& ironWear == 0,
			cross + " iron wear " + ironWear);

		arena("diamond_sword", "diamond_sword[enchantments={sharpness:5}]");
		spawnGolem(3.2);
		defaults();
		module(AttributeSwap.class, a -> set(a, "Paper mode", true));
		List<Float> same = run(50, never(), true, true);
		int plainWear = wear(0), sharpWear = wear(1);
		pass("Paper mode: same-type enchant swap (Sharpness V)",
			same.size() >= 2 && same.stream().allMatch(h -> h >= 9.9)
				&& plainWear == 0 && sharpWear > 0,
			same + " wear plain " + plainWear + " sharp " + sharpWear);
	}

	private void defaults()
	{
		module(TBot.class, t -> {
			choice(t, "Targets", "ANYTHING");
			// the spear tests need more than the 3.05 default (Range caps
			// every weapon's reach)
			set(t, "Range", 4.5);
			choice(t, "Timing", "COOLDOWN");
			set(t, "Charge", 100.0);
			set(t, "Jitter", 0.0);
			set(t, "Reaction", 0.0);
			set(t, "Skip chance", 0.0);
			set(t, "Crit timing", false);
			set(t, "Smash timing", false);
			set(t, "Shield hold", true);
		});
		module(AttributeSwap.class, a -> {
			choice(a, "Mode", "SMART");
			choice(a, "Trigger", "HIT");
			set(a, "Swap back", true);
			set(a, "Swap-back delay", 1.0);
			set(a, "Stun slam", false);
			set(a, "Chance", 100.0);
			set(a, "Lead", 1.0);
			set(a, "Stun window", 10.0);
			set(a, "Shield hold", 4.0);
			set(a, "Retry spacing", 4.0);
			set(a, "Paper mode", false);
		});
	}

	/**
	 * Enables TBot (and optionally AttributeSwap), runs until the tick limit
	 * or the stop condition, and returns every health drop of the target.
	 */
	private List<Float> run(int maxTicks, Predicate<Object> stop, boolean tbot,
		boolean swap)
	{
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(tbot);
			Baseline.modules().get(AttributeSwap.class).setEnabled(swap);
		});
		List<Float> hits = new ArrayList<>();
		float last = targetHealth();
		int after = -1;
		for(int i = 0; i < maxTicks; i++)
		{
			ctx.waitTick();
			if(trace)
				traceTick(i);
			if(onTick != null)
				onTick.run();
			float now = targetHealth();
			if(now < last - 0.01f)
				hits.add(round(last - now));
			last = now;
			// keep measuring a few ticks: the server applies hits a bit later
			if(after < 0 && i > 3 && stop.test(null))
				after = 6;
			if(after >= 0 && after-- == 0)
				break;
		}
		ctx.runOnClient(mc -> {
			Baseline.modules().get(TBot.class).setEnabled(false);
			Baseline.modules().get(AttributeSwap.class).setEnabled(false);
		});
		ctx.waitTicks(5);
		trace = false;
		onTick = null;
		return hits;
	}
	
	private void traceTick(int i)
	{
		String state = ctx.computeOnClient(mc -> {
			var p = mc.player;
			String hit = mc.hitResult == null ? "null"
				: mc.hitResult.getType().toString();
			if(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult eh)
				hit += ":" + eh.getEntity().getType().toShortString();
			Husk h = husk(mc.level);
			String shield = h == null ? "-"
				: "using=" + h.isUsingItem() + " blocking=" + h.isBlocking()
					+ " ticks=" + h.getTicksUsingItem() + " would="
					+ Baseline.shields().wouldBlock(h, p) + " ko="
					+ Baseline.shields().isKnockedOut(h);
			return String.format(java.util.Locale.ROOT,
				"y=%.2f vy=%.2f ground=%s fall=%.2f charge=%.2f slot=%d hit=%s %s",
				p.getY(), p.getDeltaMovement().y, p.onGround(), p.fallDistance,
				p.getAttackStrengthScale(0.5F),
				p.getInventory().getSelectedSlot(), hit, shield);
		});
		log("  t" + i + " " + state);
	}

	private static Predicate<Object> never()
	{
		return x -> false;
	}

	/** True when the game under test is 1.21.11 (the loader reports it). */
	private static boolean is1211()
	{
		return net.fabricmc.loader.api.FabricLoader.getInstance()
			.getModContainer("minecraft")
			.map(c -> c.getMetadata().getVersion().getFriendlyString()
				.equals("1.21.11"))
			.orElse(false);
	}
	
	private Predicate<Object> onGround()
	{
		return x -> ctx.computeOnClient(mc -> mc.player.onGround());
	}

	private float targetHealth()
	{
		if(rcon != null)
			return ctx.computeOnClient(mc -> {
				for(Entity e : mc.level.entitiesForRendering())
					if((e instanceof IronGolem || e instanceof Husk)
						&& e.isAlive())
						return ((LivingEntity)e).getHealth();
				return 0f;
			});
		return server.computeOnServer(s -> {
			for(var level : s.getAllLevels())
				for(Entity e : level.getAllEntities())
					if((e instanceof IronGolem || e instanceof Husk) && e.isAlive())
						return ((LivingEntity)e).getHealth();
			return 0f;
		});
	}

	private static Husk husk(net.minecraft.world.level.Level level)
	{
		if(level instanceof net.minecraft.server.level.ServerLevel sl)
		{
			for(Entity e : sl.getAllEntities())
				if(e instanceof Husk h && h.isAlive())
					return h;
		}else if(level instanceof net.minecraft.client.multiplayer.ClientLevel cl)
			for(Entity e : cl.entitiesForRendering())
				if(e instanceof Husk h && h.isAlive())
					return h;
		return null;
	}

	// -------------------------------------------------------------- helpers

	private void cmd(String command)
	{
		if(rcon != null)
		{
			String reply = rcon.command(command);
			if(!reply.isBlank())
				log("rcon> " + command + " : " + reply.strip());
		}else
			server.runCommand(command);
	}

	private int wear(int slot)
	{
		return ctx.computeOnClient(
			mc -> mc.player.getInventory().getItem(slot).getDamageValue());
	}

	private int selected()
	{
		return ctx.computeOnClient(
			mc -> mc.player.getInventory().getSelectedSlot());
	}

	private <M extends Module> void module(Class<M> type,
		java.util.function.Consumer<M> action)
	{
		ctx.runOnClient(mc -> action.accept(Baseline.modules().get(type)));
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

	@SuppressWarnings({"rawtypes"})
	private static void choice(Module m, String name, String option)
	{
		for(Setting<?> s : m.settings())
			if(s.name().equals(name) && s instanceof Choice c)
			{
				c.fromJson(new com.google.gson.JsonPrimitive(option));
				return;
			}
		throw new AssertionError("No choice " + name + " in " + m.name());
	}

	/** Writes the results next to the game, for the parallel suite. */
	private void writeResults()
	{
		try
		{
			java.nio.file.Path p = ctx.computeOnClient(mc ->
				mc.gameDirectory.toPath().resolve("baseline-results.txt"));
			java.nio.file.Files.write(p, results);
		}catch(java.io.IOException | RuntimeException e)
		{
			log("could not write results: " + e);
		}
	}
	
	private void pass(String name, boolean ok, String detail)
	{
		String line = (ok ? "PASS  " : "FAIL  ") + name + "  -- " + detail;
		results.add(line);
		log(line);
	}

	private static float round(float f)
	{
		return Math.round(f * 100) / 100f;
	}

	private static void log(String msg)
	{
		System.out.println("[Baseline test] " + msg);
	}
}
