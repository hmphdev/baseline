package com.baseline.client.gui;

import java.util.Comparator;
import java.util.List;

import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.modules.HudModule;

import net.minecraft.client.Minecraft;

/** Top-right list of enabled modules, longest first. */
public final class ModuleListHud
{
	private final ModuleManager modules;
	
	public ModuleListHud(ModuleManager modules)
	{
		this.modules = modules;
	}
	
	public void paint(Canvas c)
	{
		HudModule hud = modules.get(HudModule.class);
		Minecraft mc = Minecraft.getInstance();
		if(hud == null || !hud.isEnabled() || Compat.hudHidden())
			return;
		
		List<String> lines = modules.all().stream()
			.filter(m -> m.isEnabled() && !(m instanceof HudModule))
			.map(ModuleListHud::label)
			.sorted(Comparator.comparingInt(c::textWidth).reversed()).toList();
		
		int screenW = mc.getWindow().getGuiScaledWidth();
		int y = 2;
		if(hud.watermark.on())
			c.text("Baseline", 3, 3, Theme.ACCENT, true);
		for(String line : lines)
		{
			int w = c.textWidth(line);
			c.text(line, screenW - w - 3, y, Theme.TEXT, true);
			y += c.lineHeight() + 1;
		}
	}
	
	private static String label(Module m)
	{
		String suffix = m.suffix();
		return suffix == null ? m.name() : m.name() + " §7" + suffix;
	}
}
