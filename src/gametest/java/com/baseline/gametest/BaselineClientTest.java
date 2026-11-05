package com.baseline.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import com.baseline.client.Baseline;
import com.baseline.client.gui.ClickGui;
import com.baseline.client.module.Module;
import com.baseline.client.modules.AttributeSwap;
import com.baseline.client.modules.JumpReset;
import com.baseline.client.modules.TBot;
import com.baseline.client.modules.WebAura;
import com.baseline.client.modules.HudModule;
import com.baseline.client.modules.AntiWeb;
import com.baseline.client.modules.ChestESP;
import com.baseline.client.modules.MobESP;
import com.baseline.client.modules.Nametags;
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
			mc.options.framerateLimit().set(30);
			mc.options.menuBackgroundBlurriness().set(0);
		});
		String remote = System.getenv("BASELINE_SERVER");
		if(remote != null)
		{
			runRemote(remote);
			return;
		}
		try(TestSingleplayerContext sp = ctx.worldBuilder()
			.adjustSettings(state -> {
				var all = new ArrayList<>(state.getNormalPresetList());
				all.addAll(state.getAltPresetList());
				all.stream().filter(e -> e.preset() != null
					&& e.preset().is(WorldPresets.FLAT)).findFirst()
					.ifPresent(state::setWorldType);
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
				return;
			}
			if("esp".equals(System.getenv("BASELINE_ONLY")))
			{
				testEsp();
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
			testTBotAlone();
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
			testWebAura();
			testAntiWeb();
			testAimHoldsBetterWeapon();
			testAimShield();
			testDive("While aiming: mace dive", "AIM", false);
			testDive("Spear dive (on hit): spear reach, mace smash", "HIT", true);
			testDive("While aiming: spear dive", "AIM", true);
			testEsp();
			screenshots();
		}finally
		{
			log("==== SUMMARY ====");
			results.forEach(BaselineClientTest::log);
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
			if(only == null || only.contains("combat"))
			{
				testTBotAlone();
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
			}
			if(only == null || only.contains("move"))
				testJumpReset();
			if(only == null || only.contains("web"))
			{
				testWebAura();
				testAntiWeb();
			}
		}finally
		{
			log("==== SUMMARY ====");
			results.forEach(BaselineClientTest::log);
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
			server.runOnServer(s -> {
				Husk h = husk(s.getAllLevels().iterator().next());
				if(h != null)
					h.stopUsingItem();
			});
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
