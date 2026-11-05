package com.baseline.client.modules;

import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Toggle;

public final class HudModule extends Module
{
	public final Toggle watermark =
		add(new Toggle("Watermark", "Show the client name.", true));
	
	public HudModule()
	{
		super("HUD", "Shows enabled modules on screen.", Category.CLIENT);
		setEnabled(true);
	}
}
