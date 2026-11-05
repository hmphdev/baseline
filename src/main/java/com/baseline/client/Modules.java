package com.baseline.client;

import com.baseline.client.module.ModuleManager;
import com.baseline.client.modules.AttributeSwap;
import com.baseline.client.modules.HudModule;
import com.baseline.client.modules.JumpReset;
import com.baseline.client.modules.TBot;
import com.baseline.client.modules.WebAura;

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
		m.register(new AttributeSwap());
		m.register(new JumpReset());
		m.register(new WebAura());
		
		// Client
		m.register(new HudModule());
	}
}
