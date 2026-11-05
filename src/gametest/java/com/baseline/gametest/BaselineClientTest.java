package com.baseline.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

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

			testTBotAlone();
			testSimpleSwap();
			testSmartSharpness();
			testJumpCrits();
			testMaceDive();
			testShieldHold();
			testShieldBreak();
			testStunSlam();
			screenshots();
		}finally
		{
			log("==== SUMMARY ====");
			results.forEach(BaselineClientTest::log);
		}
		if(results.stream().anyMatch(r -> r.startsWith("FAIL")))
			throw new AssertionError("Some Baseline checks failed, see log");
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
		knockoutDone = false;
		axeHitsSeen = 0;
		onTick = () -> {
			boolean axeOut = ctx.computeOnClient(
				mc -> mc.player.getInventory().getSelectedSlot() == 1);
			if(!axeOut || knockoutDone)
				return;
			axeHitsSeen++;
			knockoutDone = true;
			server.runOnServer(s -> {
				Husk h = husk(s.getAllLevels().iterator().next());
				if(h != null)
					h.stopUsingItem();
			});
			cmd("playsound minecraft:item.shield.break hostile @a 0.5 -60 3.2");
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
		boolean allSword = hits.stream().allMatch(h -> h >= SWORD - 0.5);
		pass("Shield breaker: axe swapped in, knock-out detected, sword resumes",
			axeHitsSeen > 0 && knocked && hits.size() >= 2 && allSword
				&& wear(1) <= 2,
			"axe hit " + (axeHitsSeen > 0) + " knocked " + knocked + " hits "
				+ hits + " axe wear " + wear(1));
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
	
	private void screenshots()
	{
		arena("diamond_sword", "stick");
		module(TBot.class, t -> t.setEnabled(true));
		module(AttributeSwap.class, a -> a.setEnabled(true));
		ctx.waitTicks(5);
		ctx.takeScreenshot("baseline-hud");
		ctx.runOnClient(mc -> ClickGui.expand(
			Baseline.modules().get(AttributeSwap.class)));
		ctx.setScreen(() -> new ClickGui(Baseline.modules()));
		ctx.waitTicks(5);
		ctx.takeScreenshot("baseline-clickgui");
		ctx.setScreen(() -> null);
		module(TBot.class, t -> t.setEnabled(false));
		module(AttributeSwap.class, a -> a.setEnabled(false));
	}

	// ------------------------------------------------------------ scenario

	private void arena(String... hotbar)
	{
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
		cmd("summon husk 0.5 -60 " + z
			+ " {NoAI:1b,Rotation:[180f,0f],PersistenceRequired:1b,"
			+ "Health:200f,attributes:[{id:\"minecraft:max_health\",base:200}],"
			+ "equipment:{offhand:{id:\"minecraft:shield\",count:1}}}");
		ctx.waitTicks(5);
		server.runOnServer(s -> {
			for(var level : s.getAllLevels())
				for(Entity e : level.getAllEntities())
					if(e instanceof Husk h)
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
		return server.computeOnServer(s -> {
			for(var level : s.getAllLevels())
				for(Entity e : level.getAllEntities())
					if(e instanceof IronGolem || e instanceof Husk)
						return ((LivingEntity)e).getHealth();
			return 0f;
		});
	}

	private static Husk husk(net.minecraft.world.level.Level level)
	{
		if(level instanceof net.minecraft.server.level.ServerLevel sl)
		{
			for(Entity e : sl.getAllEntities())
				if(e instanceof Husk h)
					return h;
		}else if(level instanceof net.minecraft.client.multiplayer.ClientLevel cl)
			for(Entity e : cl.entitiesForRendering())
				if(e instanceof Husk h)
					return h;
		return null;
	}

	// -------------------------------------------------------------- helpers

	private void cmd(String command)
	{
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
