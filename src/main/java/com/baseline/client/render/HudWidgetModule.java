package com.baseline.client.render;

import com.baseline.client.compat.Canvas;
import com.baseline.client.compat.Compat;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Slider;

/**
 * Base for modules that draw a free-standing widget on the HUD. Position is
 * a percentage of the screen so it survives window and GUI-scale changes.
 * {@link com.baseline.client.Baseline} paints every enabled one each frame.
 */
public abstract class HudWidgetModule extends Module
{
	protected final Slider x;
	protected final Slider y;
	protected final Slider scale;
	
	protected HudWidgetModule(String name, String description, double defX,
		double defY)
	{
		super(name, description, Category.CLIENT);
		x = add(new Slider("X", "Distance from the left edge of the screen.",
			defX, 0, 100, 0.5).unit("%"));
		y = add(new Slider("Y", "Distance from the top edge of the screen.",
			defY, 0, 100, 0.5).unit("%"));
		scale = add(new Slider("Scale", "Size of the widget.", 1, 0.5, 3,
			0.05).format(v -> Math.round(v * 100) + "%"));
	}
	
	/** Draws the widget with its top-left corner at (0, 0). */
	protected abstract void draw(Canvas c);
	
	public final void paint(Canvas c)
	{
		if(!isEnabled() || mc.player == null || mc.level == null
			|| Compat.hudHidden())
			return;
		var window = mc.getWindow();
		float px = (float)(window.getGuiScaledWidth() * x.value() / 100);
		float py = (float)(window.getGuiScaledHeight() * y.value() / 100);
		c.push(px, py, (float)scale.value());
		draw(c);
		c.pop();
	}
}
