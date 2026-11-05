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
import com.baseline.client.setting.Toggle;
import com.mojang.blaze3d.platform.InputConstants;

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
	private String hover;
	
	public ClickGui(ModuleManager modules)
	{
		super("Baseline");
		this.modules = modules;
		int x = 10;
		for(Category c : Category.values())
		{
			int defaultX = x;
			POSITIONS.computeIfAbsent(c, k -> new int[]{defaultX, 18});
			x += Theme.PANEL_WIDTH + 8;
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
	
	@Override
	protected void paint(Canvas c, int mx, int my, float delta)
	{
		rows.clear();
		hover = null;
		int textY = (Theme.ROW_HEIGHT - c.lineHeight()) / 2 + 1;
		
		for(Category cat : Category.values())
		{
			List<Module> list = modules.in(cat);
			if(list.isEmpty())
				continue;
			int[] pos = POSITIONS.get(cat);
			int x = pos[0], y = pos[1], w = Theme.PANEL_WIDTH;
			
			c.fill(x, y, x + w, y + Theme.HEADER_HEIGHT, Theme.HEADER);
			c.fill(x, y + Theme.HEADER_HEIGHT - 1, x + w,
				y + Theme.HEADER_HEIGHT, Theme.ACCENT);
			c.text(cat.toString(), x + Theme.PAD,
				y + (Theme.HEADER_HEIGHT - c.lineHeight()) / 2 + 1, Theme.TEXT,
				false);
			rows.add(new Row(x, y, x + w, y + Theme.HEADER_HEIGHT, cat, null,
				null, null));
			y += Theme.HEADER_HEIGHT;
			
			for(Module m : list)
			{
				boolean over = inside(mx, my, x, y, w, Theme.ROW_HEIGHT);
				c.fill(x, y, x + w, y + Theme.ROW_HEIGHT, Theme.PANEL);
				if(over)
				{
					c.fill(x, y, x + w, y + Theme.ROW_HEIGHT, Theme.ROW_HOVER);
					hover = m.description();
				}
				if(m.isEnabled())
					c.fill(x, y, x + 2, y + Theme.ROW_HEIGHT, Theme.ACCENT);
				c.text(m.name(), x + Theme.PAD, y + textY,
					m.isEnabled() ? Theme.ACCENT : Theme.TEXT, false);
				String marker = EXPANDED.contains(m) ? "-" : "+";
				c.text(marker, x + w - Theme.PAD - c.textWidth(marker),
					y + textY, Theme.TEXT_DIM, false);
				rows.add(new Row(x, y, x + w, y + Theme.ROW_HEIGHT, null, m,
					null, null));
				y += Theme.ROW_HEIGHT;
				
				if(EXPANDED.contains(m))
					y = paintSettings(c, m, x, y, w, mx, my, textY);
			}
			c.fill(x, y, x + w, y + 2, Theme.HEADER);
		}
		
		paintFooter(c, textY);
	}
	
	private int paintSettings(Canvas c, Module m, int x, int y, int w, int mx,
		int my, int textY)
	{
		int ix = x + 6, iw = w - 6;
		for(Setting<?> s : m.settings())
		{
			if(!s.isVisible())
				continue;
			c.fill(x, y, x + w, y + Theme.ROW_HEIGHT, Theme.SETTINGS_BG);
			if(inside(mx, my, x, y, w, Theme.ROW_HEIGHT))
			{
				c.fill(x, y, x + w, y + Theme.ROW_HEIGHT, Theme.ROW_HOVER);
				hover = s.description();
			}
			
			if(s instanceof Slider sl)
			{
				int tx = ix, tw = iw - Theme.PAD;
				int fillW = (int)Math.round(sl.fraction() * tw);
				c.fill(tx, y + Theme.ROW_HEIGHT - 2, tx + tw,
					y + Theme.ROW_HEIGHT - 1, Theme.TRACK);
				c.fill(tx, y + Theme.ROW_HEIGHT - 2, tx + fillW,
					y + Theme.ROW_HEIGHT - 1, Theme.ACCENT);
			}
			if(s instanceof Toggle t)
			{
				int bx = x + w - Theme.PAD - 8;
				c.fill(bx, y + 3, bx + 8, y + 11,
					t.on() ? Theme.ACCENT : Theme.TRACK);
			}
			
			c.text(s.name(), ix, y + textY - 1, Theme.TEXT, false);
			if(!(s instanceof Toggle))
			{
				String v = s.display();
				c.text(v, x + w - Theme.PAD - c.textWidth(v), y + textY - 1,
					Theme.TEXT_DIM, false);
			}
			rows.add(new Row(ix, y, x + w, y + Theme.ROW_HEIGHT, null, m, s,
				null));
			y += Theme.ROW_HEIGHT;
		}
		
		c.fill(x, y, x + w, y + Theme.ROW_HEIGHT, Theme.SETTINGS_BG);
		String bind =
			binding == m ? "press a key..." : "Bind: " + Keys.name(m.key());
		c.text(bind, ix, y + textY - 1,
			binding == m ? Theme.ACCENT : Theme.TEXT_DIM, false);
		rows.add(new Row(ix, y, x + w, y + Theme.ROW_HEIGHT, null, m, null,
			"bind"));
		if(inside(mx, my, x, y, w, Theme.ROW_HEIGHT))
			hover = "Click, then press a key. Esc or Backspace clears it.";
		return y + Theme.ROW_HEIGHT;
	}
	
	private void paintFooter(Canvas c, int textY)
	{
		int y = height - Theme.ROW_HEIGHT - 4;
		if(hover != null)
			c.text(hover, 6, y - Theme.ROW_HEIGHT, Theme.TEXT, true);
		String gui = bindingGuiKey ? "GUI key: press a key..."
			: "GUI key: " + Keys.name(Baseline.options().guiKey);
		int gw = c.textWidth(gui);
		c.text(gui, width - gw - 6, y + textY, Theme.TEXT_DIM, true);
		rows.add(new Row(width - gw - 6, y, width - 6, y + Theme.ROW_HEIGHT,
			null, null, null, "guikey"));
		c.text("Baseline", 6, y + textY, Theme.ACCENT, true);
	}
	
	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick)
	{
		double mx = e.x(), my = e.y();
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
		return super.mouseReleased(e);
	}
	
	@Override
	public boolean mouseScrolled(double mx, double my, double sx, double sy)
	{
		int shift = (int)Math.round(sy * 12);
		for(int[] pos : POSITIONS.values())
			pos[1] += shift;
		return true;
	}
	
	@Override
	public boolean keyPressed(KeyEvent e)
	{
		int key = e.key();
		boolean clear =
			key == InputConstants.KEY_ESCAPE
			|| key == InputConstants.KEY_BACKSPACE;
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
