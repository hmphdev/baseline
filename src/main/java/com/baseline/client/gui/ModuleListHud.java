package com.baseline.client.gui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.baseline.client.combat.Reach;
import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.modules.HudModule;
import com.baseline.client.modules.HudModule.Corner;

import net.minecraft.client.Minecraft;
import net.minecraft.world.effect.MobEffectInstance;

/**
 * Watermark in the top-left corner and the enabled modules, longest first,
 * in the chosen corner. Both scale with the HUD module's Scale setting; the
 * list also shrinks to fit the screen (Auto fit). Modules slide in and out
 * when toggled.
 */
public final class ModuleListHud
{
	/** Gap to the screen edge, GUI pixels. */
	private static final int MARGIN = 3;
	/** Text padding inside a row and the accent bar width, local pixels. */
	private static final int PAD = 4, BAR = 2;
	/** Smallest size Auto fit shrinks the list to. */
	private static final double MIN_FIT = 0.4;

	private final ModuleManager modules;
	private final Anim anim = new Anim();
	private final List<Line> lines = new ArrayList<>();

	public ModuleListHud(ModuleManager modules)
	{
		this.modules = modules;
	}

	private record Line(String name, String suffix, int width, float shown)
	{}

	/** Laid-out size of the list, for tests. */
	public record Layout(float x1, float y1, float x2, float y2, double scale)
	{}

	private static Layout lastLayout;

	/** Screen rectangle the list covered last frame, null if none drawn. */
	public static Layout lastLayout()
	{
		return lastLayout;
	}

	public void paint(Canvas c)
	{
		HudModule hud = modules.get(HudModule.class);
		Minecraft mc = Minecraft.getInstance();
		lastLayout = null;
		if(hud == null || !hud.isEnabled() || Compat.hudHidden())
			return;
		anim.frame();

		int sw = mc.getWindow().getGuiScaledWidth();
		int sh = mc.getWindow().getGuiScaledHeight();
		double gui = mc.getWindow().getGuiScale();
		Corner corner = hud.corner.get();

		float wmBottom = 0;
		if(hud.watermark.on())
		{
			float s = (float)snap(hud.scale.value(), gui, hud.crisp.on(),
				false);
			c.push(MARGIN, MARGIN, s);
			int h = watermark(c, hud.info.on(), mc);
			c.pop();
			wmBottom = MARGIN + h * s;
		}

		collect(c, hud.suffixes.on());
		if(lines.isEmpty())
			return;
		int lh = c.lineHeight() + 3;
		int widest = lines.get(0).width() + PAD * 2 + BAR;
		// fit against the final height, not the sliding one, so the size
		// settles once instead of following the animation
		float rows = 0, target = 0;
		for(Line l : lines)
		{
			rows += l.shown();
			target += l.shown() > 0.5F ? 1 : 0;
		}
		float height = Math.max(rows, target) * lh;

		// free band along the chosen side
		float top = MARGIN, bottom = sh - MARGIN;
		boolean sharesWatermark = !corner.right() && wmBottom > 0;
		if(corner == Corner.TOP_RIGHT)
			top += effectsOffset(mc);
		if(sharesWatermark)
			top = wmBottom + 3;

		double scale = hud.scale.value();
		boolean squeezed = false;
		if(hud.autoFit.on())
		{
			double fit = Math.min((bottom - top) / height,
				sw * 0.45 / widest);
			if(fit < scale)
			{
				scale = Math.max(MIN_FIT, fit);
				squeezed = true;
			}
		}
		scale = anim.to("scale", (float)scale, 12);
		float s = (float)snap(scale, gui, hud.crisp.on(), squeezed);

		float ax = corner.right() ? sw - MARGIN : MARGIN;
		float ay = corner.bottom() ? bottom : top;
		c.push(ax, ay, s);
		drawRows(c, corner, lh);
		c.pop();

		float w = widest * s, h = height * s;
		float x1 = corner.right() ? ax - w : ax;
		float y1 = corner.bottom() ? ay - h : ay;
		lastLayout = new Layout(x1, y1, x1 + w, y1 + h, s);
	}

	private void collect(Canvas c, boolean suffixes)
	{
		lines.clear();
		for(Module m : modules.all())
		{
			if(m instanceof HudModule)
				continue;
			float shown = anim.to(m, m.isEnabled() ? 1 : 0, 14);
			if(shown <= 0.01F)
				continue;
			String suffix = suffixes ? m.suffix() : null;
			int w = c.textWidth(m.name())
				+ (suffix == null ? 0 : c.textWidth(" " + suffix));
			lines.add(new Line(m.name(), suffix, w, shown));
		}
		lines.sort(Comparator.comparingInt(Line::width).reversed());
	}

	/**
	 * Rows in local coordinates: (0, 0) is the corner the list hangs from,
	 * rows grow away from the screen edge and down (or up from the bottom).
	 */
	private void drawRows(Canvas c, Corner corner, int lh)
	{
		boolean right = corner.right(), up = corner.bottom();
		float total = 0;
		for(Line l : lines)
			total += lh * l.shown();

		float cursor = 0;
		for(int i = 0; i < lines.size(); i++)
		{
			Line l = lines.get(i);
			float a = l.shown();
			int rowW = l.width() + PAD * 2 + BAR;
			// slide out towards the screen edge
			int slide = Math.round((1 - a) * (rowW + MARGIN + 4));
			int x1 = right ? -rowW + slide : -slide;
			int x2 = x1 + rowW;
			int y1 = Math.round(up ? -cursor - lh : cursor);
			int y2 = y1 + lh;

			// background; the inner corners of each step are rounded (the
			// top one only on the first row, the rows above cover the rest)
			int bg = Theme.fade(Theme.HUD_BG, a);
			boolean first = i == 0;
			boolean stepNext = i == lines.size() - 1
				|| lines.get(i + 1).width() < l.width();
			boolean roundTop = up ? stepNext : first;
			boolean roundBottom = up ? first : stepNext;
			int ox1 = right ? x1 + 1 : x1, ox2 = right ? x2 : x2 - 1;
			c.fill(x1, y1 + 1, x2, y2 - 1, bg);
			c.fill(roundTop ? ox1 : x1, y1, roundTop ? ox2 : x2, y1 + 1, bg);
			c.fill(roundBottom ? ox1 : x1, y2 - 1, roundBottom ? ox2 : x2, y2,
				bg);

			// accent bar on the screen edge, one smooth gradient down the
			// whole stack (top row darkest)
			float t1 = total <= 0 ? 0 : (up ? total - cursor - lh : cursor)
				/ total;
			float t2 = t1 + lh / Math.max(1, total);
			int cTop = Theme.mix(Theme.ACCENT, Theme.ACCENT_LIGHT, t1);
			int cBot = Theme.mix(Theme.ACCENT, Theme.ACCENT_LIGHT, t2);
			int bx = right ? x2 - BAR : x1;
			c.gradient(bx, y1, bx + BAR, y2, Theme.fade(cTop, a),
				Theme.fade(cBot, a));

			int tx = right ? x1 + PAD : x1 + BAR + PAD;
			int ty = y1 + 2;
			c.text(l.name(), tx, ty, Theme.fade(Theme.TEXT, a), true);
			if(l.suffix() != null)
				c.text(l.suffix(), tx + c.textWidth(l.name() + " "), ty,
					Theme.fade(Theme.TEXT_DIM, a), true);
			cursor += lh * a;
		}
	}

	/**
	 * Snaps a HUD scale so each font pixel covers a whole number of screen
	 * pixels (sharp text). A list that has to shrink rounds down so it
	 * still fits.
	 */
	static double snap(double scale, double guiScale, boolean crisp,
		boolean down)
	{
		if(!crisp || guiScale <= 0)
			return scale;
		double px = scale * guiScale;
		double whole = down ? Math.floor(px + 1e-3) : Math.round(px);
		// below one screen pixel per font pixel, only a fractional size fits
		if(whole < 1)
			return down ? scale : 1 / guiScale;
		return whole / guiScale;
	}

	/**
	 * GUI pixels the vanilla status-effect icons take in the top-right
	 * corner, so the list starts below them.
	 */
	private static int effectsOffset(Minecraft mc)
	{
		if(mc.player == null)
			return 0;
		boolean good = false, bad = false;
		for(MobEffectInstance e : mc.player.getActiveEffects())
		{
			if(!e.showIcon())
				continue;
			if(e.getEffect().value().isBeneficial())
				good = true;
			else
				bad = true;
		}
		return bad ? 50 : good ? 24 : 0;
	}

	/** Draws the watermark at the local origin, returns its height. */
	private static int watermark(Canvas c, boolean info, Minecraft mc)
	{
		String name = "Baseline";
		String stats = null;
		if(info)
		{
			stats = mc.getFps() + " fps";
			int ping = Reach.pingMs();
			if(ping > 0 && !mc.isLocalServer())
				stats += "  " + ping + " ms";
		}
		int nameW = c.textWidth(name);
		int h = c.lineHeight() + 6;
		int w = 12 + nameW + 6;
		if(stats != null)
			// reserve room for three-digit FPS so the pill doesn't twitch
			w += 4 + Math.max(c.textWidth(stats),
				c.textWidth(stats.replaceFirst("^\\d+", "000")));
		c.roundRect(0, 0, w, h, 3, Theme.HUD_BG);
		c.roundRect(4, h / 2 - 2, 8, h / 2 + 2, 2, Theme.ACCENT);
		c.text(name, 12, 3, Theme.TEXT, true);
		if(stats != null)
		{
			int sx = 12 + nameW + 5;
			c.fill(sx, 3, sx + 1, h - 3, Theme.alpha(Theme.TEXT_DIM, 110));
			c.text(stats, sx + 5, 3, Theme.TEXT_MID, true);
		}
		return h;
	}
}
