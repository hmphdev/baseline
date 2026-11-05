package com.baseline.client.gui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.baseline.client.Baseline;
import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.UiScreen;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Setting;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Text;
import com.baseline.client.setting.Toggle;
import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * One draggable panel per category. Left-click a module to toggle it,
 * right-click to show its settings. Layout is rebuilt every frame from the
 * module list, so new modules and settings appear without any GUI changes.
 */
public final class ClickGui extends UiScreen
{
	private static final Map<Category, int[]> POSITIONS =
		new EnumMap<>(Category.class);
	private static final Set<Module> EXPANDED = new HashSet<>();
	
	private final ModuleManager modules;
	private final List<Row> rows = new ArrayList<>();
	
	private Category dragging;
	private int dragDx, dragDy;
	private Slider activeSlider;
	private int sliderX, sliderW;
	/** Module waiting for a key press, or the GUI key itself when null+flag. */
	private Module binding;
	private boolean bindingGuiKey;
	/** Text setting being typed into, if any. */
	private Text editing;
	private String hover;
	private String tipText;
	private long tipSince;
	private final Anim anim = new Anim();
	
	private static final String VERSION = net.fabricmc.loader.api.FabricLoader
		.getInstance().getModContainer("baseline")
		.map(c -> "v" + c.getMetadata().getVersion().getFriendlyString()
			.replaceFirst("\\+.*", ""))
		.orElse("");
	
	public ClickGui(ModuleManager modules)
	{
		super("Baseline");
		this.modules = modules;
		int x = 10;
		for(Category c : Category.values())
		{
			int defaultX = x;
			POSITIONS.computeIfAbsent(c, k -> new int[]{defaultX, 20});
			x += Theme.PANEL_WIDTH + 10;
		}
	}
	
	/** A clickable rectangle and what it represents. */
	private record Row(int x1, int y1, int x2, int y2, Category header,
		Module module, Setting<?> setting, String action)
	{
		boolean contains(double mx, double my)
		{
			return mx >= x1 && mx < x2 && my >= y1 && my < y2;
		}
	}
	
	/** Opens a module's settings the next time the GUI is shown. */
	public static void expand(Module module)
	{
		EXPANDED.add(module);
	}
	
	@Override
	public boolean isPauseScreen()
	{
		return false;
	}
	
	// ------------------------------------------------------------ painting
	
	@Override
	protected void paint(Canvas c, int mx, int my, float delta)
	{
		rows.clear();
		hover = null;
		anim.frame();
		float open = anim.from("open", 0, 1, 12);
		
		c.gradient(0, 0, width, height,
			Theme.alpha(Theme.BACKDROP, Math.round(0x60 * open)),
			Theme.alpha(Theme.BACKDROP, Math.round(0xB0 * open)));
		
		paintFooter(c, mx, my);
		int slide = Math.round((1 - open) * -10);
		for(Category cat : Category.values())
		{
			List<Module> list = modules.in(cat);
			if(!list.isEmpty())
				paintPanel(c, cat, list, mx, my, slide);
		}
		
		paintScrollButtons(c, mx, my);
		paintTooltip(c, mx, my);
	}
	
	private void paintPanel(Canvas c, Category cat, List<Module> list, int mx,
		int my, int slide)
	{
		int[] pos = POSITIONS.get(cat);
		int x = pos[0], y = pos[1] + slide, w = Theme.PANEL_WIDTH;
		
		// heights first, so the panel body is one rounded shape
		int[] open = new int[list.size()];
		int h = Theme.HEADER_HEIGHT + 3;
		for(int i = 0; i < list.size(); i++)
		{
			Module m = list.get(i);
			float e = anim.to(m.name() + "#open", EXPANDED.contains(m) ? 1 : 0,
				16);
			open[i] = Math.round(settingsHeight(m) * e);
			h += Theme.ROW_HEIGHT + open[i];
		}
		
		c.roundRect(x - 1, y + 1, x + w + 1, y + h + 3, Theme.RADIUS + 1,
			Theme.alpha(Theme.SHADOW, 0x30));
		c.roundRect(x, y + 1, x + w, y + h + 2, Theme.RADIUS,
			Theme.alpha(Theme.SHADOW, 0x50));
		c.roundRect(x, y, x + w, y + h, Theme.RADIUS, Theme.BORDER);
		c.roundRect(x + 1, y + 1, x + w - 1, y + h - 1, Theme.RADIUS - 1,
			Theme.PANEL);
		
		paintHeader(c, cat, list, x, y, w);
		rows.add(new Row(x, y, x + w, y + Theme.HEADER_HEIGHT, cat, null,
			null, null));
		y += Theme.HEADER_HEIGHT;
		
		for(int i = 0; i < list.size(); i++)
		{
			Module m = list.get(i);
			paintModule(c, m, x, y, w, mx, my);
			y += Theme.ROW_HEIGHT;
			if(open[i] > 0)
			{
				c.clip(x + 1, y, x + w - 1, y + open[i]);
				paintSettings(c, m, x, y, w, mx, my,
					open[i] == settingsHeight(m));
				c.unclip();
				y += open[i];
			}
		}
	}
	
	private void paintHeader(Canvas c, Category cat, List<Module> list, int x,
		int y, int w)
	{
		int ty = y + (Theme.HEADER_HEIGHT - c.lineHeight()) / 2 + 1;
		c.roundRect(x + Theme.PAD, ty + 1, x + Theme.PAD + 5, ty + 6, 2,
			Theme.ACCENT);
		c.text(cat.toString(), x + Theme.PAD + 9, ty, Theme.TEXT, false);
		long on = list.stream().filter(Module::isEnabled).count();
		String count = on + "/" + list.size();
		c.text(count, x + w - Theme.PAD - c.textWidth(count), ty,
			Theme.TEXT_DIM, false);
		c.fill(x + 1, y + Theme.HEADER_HEIGHT - 1, x + w - 1,
			y + Theme.HEADER_HEIGHT, Theme.DIVIDER);
	}
	
	private void paintModule(Canvas c, Module m, int x, int y, int w, int mx,
		int my)
	{
		int rh = Theme.ROW_HEIGHT;
		boolean over = inside(mx, my, x, y, w, rh);
		float hv = anim.to(m.name() + "#hover", over ? 1 : 0, 18);
		float en = anim.to(m.name() + "#on", m.isEnabled() ? 1 : 0, 14);
		if(over)
			hover = m.description();
		
		if(en > 0)
			c.fill(x + 1, y, x + w - 1, y + rh,
				Theme.alpha(Theme.ACCENT, Math.round(0x1E * en)));
		if(hv > 0)
			c.fill(x + 1, y, x + w - 1, y + rh,
				Theme.alpha(0xFFFFFF, Math.round(0x0E * hv)));
		if(en > 0)
			c.roundRect(x + 3, y + 4, x + 5, y + rh - 4, 1,
				Theme.fade(Theme.ACCENT, en));
		
		int ty = y + (rh - c.lineHeight()) / 2 + 1;
		c.text(m.name(), x + Theme.PAD + 2, ty,
			Theme.mix(Theme.TEXT_MID, Theme.WHITE, Math.max(en, hv * 0.5F)),
			false);
		
		int right = x + w - Theme.PAD;
		// every module has at least the keybind row to expand
		chevron(c, right - 5, y + rh / 2 - 1, EXPANDED.contains(m),
			Theme.mix(Theme.TEXT_DIM, Theme.TEXT, hv));
		right -= 10;
		if(!Keys.isNone(m.key()))
		{
			String k = Keys.name(m.key());
			c.text(k, right - c.textWidth(k), ty, Theme.TEXT_DIM, false);
		}
		rows.add(new Row(x, y, x + w, y + rh, null, m, null, null));
	}
	
	private int settingsHeight(Module m)
	{
		int h = Theme.SETTING_HEIGHT + 4; // keybind row + padding
		for(Setting<?> s : m.settings())
			if(s.isVisible())
				h += rowHeight(s);
		return h;
	}
	
	private static int rowHeight(Setting<?> s)
	{
		return s instanceof Slider ? Theme.SLIDER_HEIGHT : Theme.SETTING_HEIGHT;
	}
	
	private void paintSettings(Canvas c, Module m, int x, int y, int w,
		int mx, int my, boolean clickable)
	{
		int sh = Theme.SETTING_HEIGHT;
		int total = settingsHeight(m);
		c.fill(x + 1, y, x + w - 1, y + total, Theme.SETTINGS_BG);
		c.fill(x + 6, y + 3, x + 7, y + total - 3,
			Theme.alpha(Theme.ACCENT, 0x55));
		int ix = x + 12, right = x + w - Theme.PAD;
		y += 2;
		
		for(Setting<?> s : m.settings())
		{
			if(!s.isVisible())
				continue;
			int rh = rowHeight(s);
			boolean over = inside(mx, my, x, y, w, rh);
			float hv = anim.to(s, over ? 1 : 0, 18);
			if(over)
				hover = s.description();
			if(hv > 0)
				c.fill(x + 7, y, x + w - 1, y + rh,
					Theme.alpha(0xFFFFFF, Math.round(0x0A * hv)));
			int ty = y + (sh - c.lineHeight()) / 2 + 1;
			int nameColor = Theme.mix(Theme.TEXT_MID, Theme.TEXT, hv);
			
			if(s instanceof Toggle t)
			{
				c.text(s.name(), ix, ty, nameColor, false);
				toggleSwitch(c, s, t.on(), right - 14, y + (sh - 8) / 2);
			}else if(s instanceof Text tx)
			{
				c.text(s.name(), ix, ty, nameColor, false);
				textField(c, tx, ix + c.textWidth(s.name()) + 6, right,
					y + 2, y + rh - 2, ty, over);
			}else if(s instanceof Slider sl)
			{
				c.text(s.name(), ix, ty, nameColor, false);
				String v = s.display();
				c.text(v, right - c.textWidth(v), ty, Theme.TEXT_DIM, false);
				slider(c, sl, ix, right, y + rh - 5, over || activeSlider == sl);
			}else
			{
				c.text(s.name(), ix, ty, nameColor, false);
				String v = s.display();
				c.text(v, right - c.textWidth(v), ty,
					Theme.mix(Theme.ACCENT, Theme.ACCENT_LIGHT, hv), false);
			}
			if(clickable)
				rows.add(new Row(ix, y, x + w, y + rh, null, m, s, null));
			y += rh;
		}
		
		// keybind row
		boolean over = inside(mx, my, x, y, w, sh);
		int ty = y + (sh - c.lineHeight()) / 2 + 1;
		c.text("Keybind", ix, ty, over ? Theme.TEXT : Theme.TEXT_MID, false);
		String key = binding == m ? "press a key" : Keys.name(m.key());
		chip(c, key, right, y + 2, binding == m ? Theme.ACCENT : Theme.TEXT_MID,
			over);
		if(clickable)
			rows.add(new Row(ix, y, x + w, y + sh, null, m, null, "bind"));
		if(over)
			hover = "Click, then press a key. Esc or Backspace clears it.";
	}
	
	/** Input box from x1 to x2; shows the end of long text, and a caret. */
	private void textField(Canvas c, Text t, int x1, int x2, int y1, int y2,
		int ty, boolean over)
	{
		boolean active = editing == t;
		c.roundRect(x1, y1, x2, y2, 2, active || over ? Theme.TRACK
			: Theme.CHIP);
		if(active)
			c.outline(x1, y1, x2, y2, Theme.alpha(Theme.ACCENT, 0xC0));
		int room = x2 - x1 - 8;
		String v = t.get();
		boolean empty = v.isEmpty();
		String shown = empty ? (active ? "" : t.placeholder()) : v;
		while(c.textWidth(shown) > room && shown.length() > 1)
			shown = shown.substring(1);
		c.text(shown, x1 + 4, ty, empty ? Theme.TEXT_DIM : Theme.TEXT, false);
		if(active && System.currentTimeMillis() / 500 % 2 == 0)
		{
			int cx = x1 + 4 + c.textWidth(empty ? "" : shown);
			c.fill(cx, ty - 1, cx + 1, ty + c.lineHeight() - 1, Theme.ACCENT);
		}
	}
	
	private void toggleSwitch(Canvas c, Object key, boolean on, int x, int y)
	{
		float k = anim.to(key + "#sw", on ? 1 : 0, 18);
		c.roundRect(x, y, x + 14, y + 8, 4, Theme.mix(Theme.TRACK, Theme.ACCENT, k));
		int kx = x + 1 + Math.round(k * 6);
		c.roundRect(kx, y + 1, kx + 6, y + 7, 3,
			Theme.mix(Theme.TEXT_DIM, Theme.WHITE, k));
	}
	
	private void slider(Canvas c, Slider sl, int x1, int x2, int y,
		boolean active)
	{
		float f = anim.to(sl + "#val", (float)sl.fraction(), 22);
		int fx = x1 + Math.round(f * (x2 - x1));
		c.roundRect(x1, y, x2, y + 2, 1, Theme.TRACK);
		if(fx > x1)
			c.roundRect(x1, y, fx, y + 2, 1, Theme.ACCENT);
		float a = anim.to(sl + "#knob", active ? 1 : 0, 18);
		int r = 2 + Math.round(a);
		c.roundRect(fx - r, y + 1 - r, fx + r, y + 1 + r, r,
			Theme.mix(Theme.ACCENT_LIGHT, Theme.WHITE, a));
	}
	
	/** Small pixel chevron: pointing down when open, right when closed. */
	private static void chevron(Canvas c, int x, int y, boolean down,
		int color)
	{
		for(int i = 0; i < 3; i++)
			if(down)
			{
				c.fill(x + i, y + i, x + i + 1, y + i + 1, color);
				c.fill(x + 4 - i, y + i, x + 5 - i, y + i + 1, color);
			}else
			{
				c.fill(x + 1 + i, y - 1 + i, x + 2 + i, y + i, color);
				c.fill(x + 1 + i, y + 3 - i, x + 2 + i, y + 4 - i, color);
			}
	}
	
	/** Right-aligned rounded label ending at {@code right}; returns its x. */
	private static int chip(Canvas c, String text, int right, int y, int color,
		boolean hover)
	{
		int w = c.textWidth(text) + 8;
		int x = right - w;
		c.roundRect(x, y, right, y + c.lineHeight() + 2, 3,
			hover ? Theme.TRACK : Theme.CHIP);
		c.text(text, x + 4, y + 2, color, false);
		return x;
	}
	
	private void paintFooter(Canvas c, int mx, int my)
	{
		int y = height - c.lineHeight() - 8;
		c.text("Baseline", 8, y + 2, Theme.ACCENT, true);
		c.text(VERSION, 8 + c.textWidth("Baseline "), y + 2, Theme.TEXT_DIM,
			true);
		
		String hint = "Click: toggle   Right-click: settings   Drag: move";
		if(width >= c.textWidth(hint) + 300)
			c.text(hint, (width - c.textWidth(hint)) / 2, y + 2,
				Theme.alpha(Theme.TEXT_DIM, 0xC0), false);
		
		String key = bindingGuiKey ? "press a key"
			: Keys.name(Baseline.options().guiKey);
		String label = "GUI key  " + key;
		int w = c.textWidth(label) + 8;
		boolean over = inside(mx, my, width - 8 - w, y, w, c.lineHeight() + 2);
		int x = chip(c, "GUI key  " + key, width - 8, y,
			bindingGuiKey ? Theme.ACCENT : Theme.TEXT_MID, over);
		rows.add(new Row(x, y, width - 8, y + c.lineHeight() + 2, null, null,
			null, "guikey"));
		if(over)
			hover = "Click, then press the key that opens this screen.";
	}
	
	private void paintTooltip(Canvas c, int mx, int my)
	{
		if(hover == null || dragging != null || activeSlider != null)
		{
			tipText = null;
			return;
		}
		if(!hover.equals(tipText))
		{
			tipText = hover;
			tipSince = System.nanoTime();
		}
		float shown = (System.nanoTime() - tipSince) / 1e9F - 0.35F;
		if(shown <= 0)
			return;
		float a = Math.min(1, shown * 8);
		
		List<String> lines = wrap(c, hover, 170);
		int lh = c.lineHeight() + 1;
		int w = 0;
		for(String l : lines)
			w = Math.max(w, c.textWidth(l));
		int h = lines.size() * lh + 7;
		w += 12;
		int x = Math.min(mx + 10, width - w - 4);
		int y = my + 12;
		if(y + h > height - 4)
			y = my - h - 6;
		
		c.roundRect(x, y, x + w, y + h, 3,
			Theme.fade(Theme.alpha(Theme.ACCENT, 0x90), a));
		c.roundRect(x + 1, y + 1, x + w - 1, y + h - 1, 2,
			Theme.fade(0xF6171B22, a));
		int ty = y + 4;
		for(String l : lines)
		{
			c.text(l, x + 6, ty, Theme.fade(Theme.TEXT, Math.max(0.1F, a)),
				false);
			ty += lh;
		}
	}
	
	private static List<String> wrap(Canvas c, String text, int max)
	{
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for(String word : text.split(" "))
		{
			String next = line.isEmpty() ? word : line + " " + word;
			if(c.textWidth(next) > max && !line.isEmpty())
			{
				out.add(line.toString());
				line = new StringBuilder(word);
			}else
				line = new StringBuilder(next);
		}
		if(!line.isEmpty())
			out.add(line.toString());
		return out;
	}
	
	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick)
	{
		double mx = e.x(), my = e.y();
		if(editing != null)
		{
			editing = null;
			Baseline.config().markDirty();
		}
		int button = e.button();
		for(int i = rows.size() - 1; i >= 0; i--)
		{
			Row r = rows.get(i);
			if(!r.contains(mx, my))
				continue;
			
			if(r.header() != null && button == 0)
			{
				int[] pos = POSITIONS.get(r.header());
				dragging = r.header();
				dragDx = (int)mx - pos[0];
				dragDy = (int)my - pos[1];
			}else if("scrollUp".equals(r.action()))
			{
				holdScroll = 1;
				return true;
			}else if("scrollDown".equals(r.action()))
			{
				holdScroll = -1;
				return true;
			}else if("guikey".equals(r.action()))
				bindingGuiKey = true;
			else if("bind".equals(r.action()))
				binding = r.module();
			else if(r.setting() != null)
				clickSetting(r, mx, button);
			else if(r.module() != null)
			{
				if(button == 0)
					r.module().toggle();
				else if(button == 1 && !EXPANDED.remove(r.module()))
					EXPANDED.add(r.module());
			}
			Baseline.config().markDirty();
			return true;
		}
		return super.mouseClicked(e, doubleClick);
	}
	
	private void clickSetting(Row r, double mx, int button)
	{
		Setting<?> s = r.setting();
		if(s instanceof Toggle t)
			t.flip();
		else if(s instanceof Text tx)
			editing = tx;
		else if(s instanceof Choice<?> ch)
			ch.cycle(button == 1 ? -1 : 1);
		else if(s instanceof Slider sl)
		{
			activeSlider = sl;
			sliderX = r.x1();
			sliderW = r.x2() - r.x1() - Theme.PAD;
			sl.setFraction((mx - sliderX) / sliderW);
		}
	}
	
	@Override
	public boolean mouseDragged(MouseButtonEvent e, double dx, double dy)
	{
		if(activeSlider != null)
		{
			activeSlider.setFraction((e.x() - sliderX) / sliderW);
			Baseline.config().markDirty();
			return true;
		}
		if(dragging != null)
		{
			int[] pos = POSITIONS.get(dragging);
			pos[0] = Math.max(0,
				Math.min(width - Theme.PANEL_WIDTH, (int)e.x() - dragDx));
			pos[1] = Math.max(0,
				Math.min(height - Theme.HEADER_HEIGHT, (int)e.y() - dragDy));
			return true;
		}
		return super.mouseDragged(e, dx, dy);
	}
	
	@Override
	public boolean mouseReleased(MouseButtonEvent e)
	{
		dragging = null;
		activeSlider = null;
		holdScroll = 0;
		return super.mouseReleased(e);
	}
	
	/** Highest the topmost panel scrolls down to, and the gap kept below. */
	private static final int SCROLL_TOP = 20, SCROLL_BOTTOM = 24;
	
	/**
	 * Scrolls all panels together, clamped: wheel up stops once the topmost
	 * header is back at the default height, wheel down once the bottom of
	 * the tallest panel (with its settings open) is in view. Panels that
	 * already fit don't move.
	 */
	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy)
	{
		scrollBy((int)Math.round(sy * 12));
		return true;
	}
	
	/** How far the panels can still move: {down room, up room}, >= 0. */
	private int[] scrollRoom()
	{
		int top = Integer.MAX_VALUE, bottom = Integer.MIN_VALUE;
		for(Category cat : Category.values())
		{
			List<Module> list = modules.in(cat);
			int[] pos = POSITIONS.get(cat);
			if(list.isEmpty() || pos == null)
				continue;
			top = Math.min(top, pos[1]);
			bottom = Math.max(bottom, pos[1] + panelHeight(list));
		}
		if(top == Integer.MAX_VALUE)
			return new int[]{0, 0};
		return new int[]{Math.max(0, SCROLL_TOP - top),
			Math.max(0, bottom - (height - SCROLL_BOTTOM))};
	}
	
	/** Moves all panels by {@code shift} (positive: down), clamped. */
	private void scrollBy(int shift)
	{
		int[] room = scrollRoom();
		shift = shift > 0 ? Math.min(shift, room[0])
			: Math.max(shift, -room[1]);
		for(int[] pos : POSITIONS.values())
			pos[1] += shift;
	}
	
	// --------------------------------------------------- touch scrolling
	
	/** Hold-to-scroll buttons: +1 held up, -1 held down, 0 none. */
	private int holdScroll;
	private float scrollCarry;
	private static final int SCROLL_BUTTON = 18;
	/** Pixels a second while a scroll button is held. */
	private static final float SCROLL_SPEED = 260;
	
	/**
	 * Up and down buttons on the right edge, for touch screens (no wheel):
	 * hold one to scroll. Only shown while there is somewhere to go.
	 */
	private void paintScrollButtons(Canvas c, int mx, int my)
	{
		int[] room = scrollRoom();
		if(holdScroll != 0)
		{
			scrollCarry += holdScroll * SCROLL_SPEED * anim.dt();
			int step = (int)scrollCarry;
			if(step != 0)
			{
				scrollBy(step);
				scrollCarry -= step;
			}
			room = scrollRoom();
			if(holdScroll > 0 && room[0] == 0 || holdScroll < 0 && room[1] == 0)
				holdScroll = 0;
		}
		int x = width - SCROLL_BUTTON - 4;
		int upY = SCROLL_TOP, downY = height - SCROLL_BOTTOM - SCROLL_BUTTON;
		if(room[0] > 0)
			scrollButton(c, x, upY, true, holdScroll > 0
				|| inside(mx, my, x, upY, SCROLL_BUTTON, SCROLL_BUTTON));
		if(room[1] > 0)
			scrollButton(c, x, downY, false, holdScroll < 0
				|| inside(mx, my, x, downY, SCROLL_BUTTON, SCROLL_BUTTON));
		if(room[0] > 0)
			rows.add(new Row(x, upY, x + SCROLL_BUTTON, upY + SCROLL_BUTTON,
				null, null, null, "scrollUp"));
		if(room[1] > 0)
			rows.add(new Row(x, downY, x + SCROLL_BUTTON,
				downY + SCROLL_BUTTON, null, null, null, "scrollDown"));
	}
	
	private void scrollButton(Canvas c, int x, int y, boolean up, boolean hot)
	{
		int s = SCROLL_BUTTON;
		c.roundRect(x, y, x + s, y + s, Theme.RADIUS,
			hot ? Theme.TRACK : Theme.PANEL);
		c.outline(x, y, x + s, y + s, Theme.BORDER);
		// a small triangle
		int cx = x + s / 2, cy = y + s / 2;
		int color = hot ? Theme.ACCENT_LIGHT : Theme.TEXT_MID;
		for(int i = 0; i < 4; i++)
		{
			int row = up ? cy - 2 + i : cy + 1 - i;
			c.fill(cx - i, row, cx + i + 1, row + 1, color);
		}
	}
	
	/** For tests: true while the down button is shown. */
	public boolean canScrollDown()
	{
		return scrollRoom()[1] > 0;
	}
	
	/** For tests: hold (or release, 0) a scroll button. */
	public void holdScroll(int direction)
	{
		holdScroll = direction;
	}
	
	/** Full height of a panel, settings counted when fully open. */
	private int panelHeight(List<Module> list)
	{
		int h = Theme.HEADER_HEIGHT + 3;
		for(Module m : list)
			h += Theme.ROW_HEIGHT
				+ (EXPANDED.contains(m) ? settingsHeight(m) : 0);
		return h;
	}
	
	/** A category panel's top-left corner (for tests), null if unseen. */
	public static int[] position(Category cat)
	{
		int[] pos = POSITIONS.get(cat);
		return pos == null ? null : pos.clone();
	}
	
	@Override
	public boolean keyPressed(KeyEvent e)
	{
		int key = e.key();
		boolean clear =
			key == InputConstants.KEY_ESCAPE
			|| key == InputConstants.KEY_BACKSPACE;
		if(editing != null)
		{
			String v = editing.get();
			if(key == InputConstants.KEY_BACKSPACE)
			{
				if(!v.isEmpty())
					editing.set(v.substring(0, v.offsetByCodePoints(v.length(),
						-1)));
			}else if(e.isPaste())
				editing.set(v + net.minecraft.client.Minecraft.getInstance()
					.keyboardHandler.getClipboard());
			else if(key == InputConstants.KEY_ESCAPE
				|| key == InputConstants.KEY_RETURN
				|| key == InputConstants.KEY_NUMPADENTER)
				editing = null;
			Baseline.config().markDirty();
			// typing never reaches other key handling (e.g. the GUI key)
			return true;
		}
		if(binding != null)
		{
			binding.setKey(clear ? Keys.NONE : key);
			binding = null;
			Baseline.config().markDirty();
			return true;
		}
		if(bindingGuiKey)
		{
			if(!clear)
				Baseline.options().guiKey = key;
			bindingGuiKey = false;
			Baseline.config().markDirty();
			return true;
		}
		if(key == Baseline.options().guiKey)
		{
			onClose();
			return true;
		}
		return super.keyPressed(e);
	}
	
	@Override
	public boolean charTyped(CharacterEvent e)
	{
		if(editing == null)
			return super.charTyped(e);
		editing.set(editing.get() + e.codepointAsString());
		Baseline.config().markDirty();
		return true;
	}
	
	/** The text setting being typed into (for tests). */
	public Text editing()
	{
		return editing;
	}
	
	@Override
	public void removed()
	{
		Baseline.config().save();
		super.removed();
	}
	
	private static boolean inside(int mx, int my, int x, int y, int w, int h)
	{
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}
}
