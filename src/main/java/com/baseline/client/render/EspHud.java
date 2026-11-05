package com.baseline.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.compat.View;
import com.baseline.client.gui.Theme;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;

/**
 * Draws every enabled ESP's targets on the HUD: a 2D frame around each
 * world box, with optional fill, health bar, label and tracer. Far targets
 * are drawn first so nearer ones stay readable on top.
 */
public final class EspHud
{
	private final Minecraft mc = Minecraft.getInstance();
	private final List<EspTarget> targets = new ArrayList<>();
	private final float[] rect = new float[4];
	private final float[] point = new float[2];
	private float tracerWidth = 0.5f;
	
	public void paint(Canvas c)
	{
		if(mc.player == null || mc.level == null)
			return;
		boolean any = false;
		for(EspModule m : Esp.modules())
			any |= m.isEnabled();
		if(!any)
			return;
		
		Compat.updateView();
		if(!View.ready())
			return;
		
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		targets.clear();
		for(EspModule m : Esp.modules())
			if(m.isEnabled())
				m.collect(partial, targets);
		if(targets.isEmpty())
			return;
		
		double cx = View.camX(), cy = View.camY(), cz = View.camZ();
		targets.sort(Comparator.comparingDouble(
			(EspTarget t) -> t.box().getCenter().distanceToSqr(cx, cy, cz))
			.reversed());
		
		// one screen pixel, two on big GUI scales
		double scale = mc.getWindow().getGuiScale();
		tracerWidth = (float)((scale >= 3 ? 2 : 1) / scale);
		int w = mc.getWindow().getGuiScaledWidth();
		int h = mc.getWindow().getGuiScaledHeight();
		for(EspTarget t : targets)
			draw(c, t, w, h);
	}
	
	private void draw(Canvas c, EspTarget t, int screenW, int screenH)
	{
		int color = 0xFF000000 | t.color();
		AABB box = t.box();
		
		if(t.tracer())
		{
			var center = box.getCenter();
			if(View.project(center.x, center.y, center.z, point))
				c.line(screenW / 2f, screenH / 2f, point[0], point[1],
					tracerWidth, Theme.alpha(t.color(), 0xD0));
		}
		
		if(!t.frame() || !View.frame(box, rect))
			return;
		int x1 = Math.round(rect[0]), y1 = Math.round(rect[1]);
		int x2 = Math.round(rect[2]), y2 = Math.round(rect[3]);
		if(x2 < 0 || y2 < 0 || x1 > screenW || y1 > screenH)
			return;
		// keep tiny far boxes visible
		if(x2 - x1 < 3)
		{
			int mid = (x1 + x2) / 2;
			x1 = mid - 1;
			x2 = mid + 2;
		}
		if(y2 - y1 < 3)
		{
			int mid = (y1 + y2) / 2;
			y1 = mid - 1;
			y2 = mid + 2;
		}
		
		if(t.fill())
			c.fill(x1, y1, x2, y2, Theme.alpha(t.color(), 0x30));
		c.outline(x1 - 1, y1 - 1, x2 + 1, y2 + 1, 0x90000000);
		c.outline(x1, y1, x2, y2, color);
		c.outline(x1 + 1, y1 + 1, x2 - 1, y2 - 1, 0x50000000);
		
		if(t.health() >= 0)
		{
			float hp = Math.min(1, t.health());
			int top = y2 - Math.round((y2 - y1) * hp);
			c.fill(x1 - 5, y1 - 1, x1 - 2, y2 + 1, 0x90000000);
			c.fill(x1 - 4, top, x1 - 3, y2,
				0xFF000000 | EspModule.healthColor(hp));
		}
		
		if(t.label() != null)
		{
			int tw = c.textWidth(t.label());
			int lx = (x1 + x2) / 2 - tw / 2;
			int ly = y1 - c.lineHeight() - 4;
			c.roundRect(lx - 3, ly - 2, lx + tw + 3, ly + c.lineHeight() + 1, 2,
				Theme.HUD_BG);
			c.fill(lx - 3, ly + c.lineHeight(), lx + tw + 3,
				ly + c.lineHeight() + 1, color);
			c.text(t.label(), lx, ly, Theme.TEXT, true);
		}
	}
}
