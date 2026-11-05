package com.baseline.client;

import java.util.HashSet;
import java.util.Set;

import com.baseline.client.compat.Compat;
import com.baseline.client.config.ClientOptions;
import com.baseline.client.gui.Keys;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;

/**
 * Edge-triggered module and GUI hotkeys, polled once per tick while no screen
 * is open (so typing in chat never toggles anything).
 */
final class Keybinds
{
	private final ModuleManager modules;
	private final ClientOptions options;
	private final Set<Integer> held = new HashSet<>();
	
	Keybinds(ModuleManager modules, ClientOptions options)
	{
		this.modules = modules;
		this.options = options;
	}
	
	void tick()
	{
		if(Compat.screen() != null)
		{
			held.clear();
			return;
		}
		
		if(pressed(options.guiKey))
		{
			Baseline.openGui();
			return;
		}
		for(Module m : modules.all())
			if(pressed(m.key()))
			{
				m.toggle();
				Baseline.config().markDirty();
			}
	}
	
	private boolean pressed(int key)
	{
		if(Keys.isNone(key))
			return false;
		boolean down = Compat.isKeyDown(key);
		if(!down)
		{
			held.remove(key);
			return false;
		}
		return held.add(key);
	}
}
