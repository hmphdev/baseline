package com.baseline.client;

import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.modules.AimAssist;
import com.baseline.client.modules.ArmorStatus;
import com.baseline.client.modules.AttributeSwap;
import com.baseline.client.modules.AutoTotem;
import com.baseline.client.modules.Throwpot;
import com.baseline.client.modules.KeyStrokes;
import com.baseline.client.modules.PotionEffects;
import com.baseline.client.modules.HudModule;
import com.baseline.client.modules.Nametags;
import com.baseline.client.modules.XRay;
import com.baseline.client.modules.EnchantCracker;
import com.baseline.client.modules.HitSelect;
import com.baseline.client.modules.JumpReset;
import com.baseline.client.modules.WTap;
import com.baseline.client.modules.TBot;
import com.baseline.client.modules.WebAura;
import com.baseline.client.modules.AntiWeb;
import com.baseline.client.modules.ChestESP;
import com.baseline.client.modules.ClientIDSpoof;
import com.baseline.client.modules.ItemESP;
import com.baseline.client.modules.MobESP;
import com.baseline.client.modules.PlayerESP;
import com.baseline.client.modules.VaultSeer;

/**
 * The single place where features are registered. To add a module: create a
 * class extending Module in the modules package and add one line here.
 */
final class Modules
{
	private Modules()
	{}
	
	static void registerAll(ModuleManager m)
	{
		// Combat
		m.register(new TBot());
		m.register(new AimAssist());
		m.register(new AttributeSwap());
		m.register(new HitSelect());
		m.register(new WTap());
		m.register(new JumpReset());
		m.register(new WebAura());
		m.register(new AntiWeb());
		m.register(new AutoTotem());
		m.register(new Throwpot());
		// 1.21.11 only for now: water stealing in web fights ("draining")
		try
		{
			m.register((Module)Class
				.forName("com.baseline.client.modules.Drain")
				.getDeclaredConstructor().newInstance());
		}catch(ClassNotFoundException e)
		{
			// not built for this Minecraft version
		}catch(ReflectiveOperationException e)
		{
			throw new IllegalStateException("Drain failed to load", e);
		}
		
		// Render
		m.register(new PlayerESP());
		m.register(new MobESP());
		m.register(new ItemESP());
		m.register(new ChestESP());
		m.register(new Nametags());
		m.register(new XRay());
		
		// World
		m.register(new EnchantCracker());
		m.register(new VaultSeer());
		
		// Client
		m.register(new HudModule());
		m.register(new KeyStrokes());
		m.register(new PotionEffects());
		m.register(new ArmorStatus());
		m.register(new ClientIDSpoof());
	}
}
