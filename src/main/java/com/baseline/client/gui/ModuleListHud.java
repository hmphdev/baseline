package com.baseline.client.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.modules.HudModule;

import net.minecraft.client.Minecraft;

/**
 * Watermark top-left and the enabled modules top-right, longest first.
 * Modules slide in and out when toggled.
 */
public final class ModuleListHud
{
	private final ModuleManager modules;
	private final Anim anim = new Anim();
	
	public ModuleListHud(ModuleManager modules)
	{
		this.modules = modules;
	}
	
	private record Line(Module module, String name, String suffix, int width,
		float shown)
	{}
	
	public void paint(Canvas c)
	{
		HudModule hud = modules.get(HudModule.class);
		Minecraft mc = Minecraft.getInstance();
		if(hud == null || !hud.isEnabled() || Compat.hudHidden())
			return;
		anim.frame();
		
		if(hud.watermark.on())
			watermark(c);
		
		List<Line> lines = new ArrayList<>();
		for(Module m : modules.all())
		{
			if(m instanceof HudModule)
				continue;
			float shown = anim.to(m, m.isEnabled() ? 1 : 0, 14);
			if(shown <= 0.01F)
				continue;
			String suffix = m.suffix();
			int w = c.textWidth(m.name())
				+ (suffix == null ? 0 : c.textWidth(" " + suffix));
			lines.add(new Line(m, m.name(), suffix, w, shown));
		}
		lines.sort(Comparator.comparingInt(Line::width).reversed());
		
		int screenW = mc.getWindow().getGuiScaledWidth();
		int lh = c.lineHeight() + 3;
		float y = 3;
		for(int i = 0; i < lines.size(); i++)
		{
			Line l = lines.get(i);
			int slide = Math.round((1 - l.shown()) * (l.width() + 12));
			int x = screenW - l.width() - 9 + slide;
			int top = Math.round(y);
			c.fill(x - 4, top, screenW - 3 + slide, top + lh,
				Theme.fade(Theme.HUD_BG, l.shown()));
			// accent bar shades lighter down the list
			int bar = Theme.mix(Theme.ACCENT, Theme.ACCENT_LIGHT,
				lines.size() < 2 ? 0 : i / (float)(lines.size() - 1));
			c.fill(screenW - 3 + slide, top, screenW - 1 + slide, top + lh,
				Theme.fade(bar, l.shown()));
			int ty = top + 2;
			c.text(l.name(), x, ty, Theme.fade(Theme.TEXT, l.shown()), true);
			if(l.suffix() != null)
				c.text(l.suffix(), x + c.textWidth(l.name() + " "), ty,
					Theme.fade(Theme.TEXT_DIM, l.shown()), true);
			y += lh * l.shown();
		}
	}
	
	private static void watermark(Canvas c)
	{
		String name = "Baseline";
		int w = c.textWidth(name) + 14;
		int h = c.lineHeight() + 6;
		c.roundRect(3, 3, 3 + w, 3 + h, 3, Theme.HUD_BG);
		c.roundRect(7, 3 + h / 2 - 2, 11, 3 + h / 2 + 2, 2, Theme.ACCENT);
		c.text(name, 13, 6, Theme.TEXT, true);
	}
}
