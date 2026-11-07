package com.baseline.client;

import com.baseline.client.combat.ShieldWatch;
import com.baseline.client.compat.Compat;
import com.baseline.client.config.ClientOptions;
import com.baseline.client.config.ConfigStore;
import com.baseline.client.event.EventBus;
import com.baseline.client.event.Events;
import com.baseline.client.gui.ClickGui;
import com.baseline.client.gui.ModuleListHud;
import com.baseline.client.module.ModuleManager;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

public final class Baseline implements ClientModInitializer
{
	private static EventBus events;
	private static ModuleManager modules;
	private static ConfigStore config;
	private static ClientOptions options;
	private static ShieldWatch shields;
	
	@Override
	public void onInitializeClient()
	{
		events = new EventBus();
		options = new ClientOptions();
		modules = new ModuleManager();
		shields = new ShieldWatch(events);
		
		Modules.registerAll(modules);
		
		config = new ConfigStore(
			FabricLoader.getInstance().getConfigDir().resolve("baseline.json"),
			modules, options);
		config.load();
		
		ClientTickEvents.END_CLIENT_TICK
			.register(mc -> events.post(Events.TickEnd.INSTANCE));

		Keybinds keybinds = new Keybinds(modules, options);
		com.baseline.client.combat.TickActions.install(events);
		com.baseline.client.combat.PlacedWebs.install(events);
		events.subscribe(Events.TickEnd.class, e -> {
			keybinds.tick();
			config.saveIfDirty();
		});
		
		// world overlays first: the module list stays on top
		Compat.registerHud("esp", new com.baseline.client.render.EspHud()::paint);
		Compat.registerHud("widgets", c -> {
			for(com.baseline.client.module.Module m : modules.all())
				if(m instanceof com.baseline.client.render.HudWidgetModule w)
					w.paint(c);
		});
		Compat.registerHud("module_list", new ModuleListHud(modules)::paint);
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> {
			// fullbright must not end up in options.txt
			com.baseline.client.modules.XRay.restoreGamma();
			config.save();
		});
	}
	
	public static EventBus events()
	{
		return events;
	}
	
	public static ModuleManager modules()
	{
		return modules;
	}
	
	public static ConfigStore config()
	{
		return config;
	}
	
	public static ClientOptions options()
	{
		return options;
	}
	
	/** Shared shield-state tracker used by combat modules. */
	public static ShieldWatch shields()
	{
		return shields;
	}
	
	public static void openGui()
	{
		Compat.setScreen(new ClickGui(modules));
	}
}
