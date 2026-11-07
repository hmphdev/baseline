package com.baseline.client.modules;

import java.util.ArrayDeque;

import com.baseline.client.compat.Canvas;
import com.baseline.client.gui.Theme;
import com.baseline.client.render.HudWidgetModule;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.KeyMapping;

/** WASD, jump and mouse buttons on screen, with clicks per second. */
public final class KeyStrokes extends HudWidgetModule
{
	private static final int KEY = 18, GAP = 2;
	
	private final Toggle mouse = add(new Toggle("Mouse buttons",
		"Show the attack and use buttons with clicks per second.", true));
	private final Toggle space = add(new Toggle("Jump bar",
		"Show the jump key.", true));
	
	private final ArrayDeque<Long> leftClicks = new ArrayDeque<>();
	private final ArrayDeque<Long> rightClicks = new ArrayDeque<>();
	private boolean leftWas, rightWas;
	
	public KeyStrokes()
	{
		super("KeyStrokes", "Shows the keys and mouse buttons you press.", 2,
			55);
	}
	
	@Override
	protected void onDisable()
	{
		leftClicks.clear();
		rightClicks.clear();
		leftWas = rightWas = false;
	}
	
	@Override
	protected void draw(Canvas c)
	{
		var o = mc.options;
		long now = System.currentTimeMillis();
		leftWas = sample(o.keyAttack, leftWas, leftClicks, now);
		rightWas = sample(o.keyUse, rightWas, rightClicks, now);
		
		int step = KEY + GAP;
		key(c, "W", step, 0, KEY, o.keyUp.isDown());
		key(c, "A", 0, step, KEY, o.keyLeft.isDown());
		key(c, "S", step, step, KEY, o.keyDown.isDown());
		key(c, "D", step * 2, step, KEY, o.keyRight.isDown());
		int y = step * 2;
		int total = KEY * 3 + GAP * 2;
		if(mouse.on())
		{
			int half = (total - GAP) / 2;
			button(c, "LMB", 0, y, half, o.keyAttack.isDown(),
				cps(leftClicks, now));
			button(c, "RMB", half + GAP, y, total - half - GAP,
				o.keyUse.isDown(), cps(rightClicks, now));
			y += KEY + GAP + 4;
		}
		if(space.on())
		{
			boolean down = o.keyJump.isDown();
			c.roundRect(0, y, total, y + 12, 2, back(down));
			int w = 14;
			c.fill((total - w) / 2, y + 5, (total + w) / 2, y + 7,
				down ? Theme.TEXT : Theme.TEXT_DIM);
		}
	}
	
	/** Counts a click on each press and returns the new key state. */
	private static boolean sample(KeyMapping k, boolean was,
		ArrayDeque<Long> clicks, long now)
	{
		boolean down = k.isDown();
		if(down && !was)
			clicks.addLast(now);
		while(!clicks.isEmpty() && now - clicks.peekFirst() > 1000)
			clicks.removeFirst();
		return down;
	}
	
	private static int cps(ArrayDeque<Long> clicks, long now)
	{
		while(!clicks.isEmpty() && now - clicks.peekFirst() > 1000)
			clicks.removeFirst();
		return clicks.size();
	}
	
	private static int back(boolean down)
	{
		return down ? Theme.alpha(Theme.ACCENT, 190) : Theme.HUD_BG;
	}
	
	private void key(Canvas c, String label, int x, int y, int size,
		boolean down)
	{
		c.roundRect(x, y, x + size, y + size, 2, back(down));
		c.text(label, x + (size - c.textWidth(label)) / 2,
			y + (size - c.lineHeight()) / 2 + 1, down ? Theme.TEXT : Theme.TEXT_MID,
			true);
	}
	
	private void button(Canvas c, String label, int x, int y, int w,
		boolean down, int cps)
	{
		c.roundRect(x, y, x + w, y + KEY + 2, 2, back(down));
		c.text(label, x + (w - c.textWidth(label)) / 2, y + 2,
			down ? Theme.TEXT : Theme.TEXT_MID, true);
		String s = cps + " CPS";
		c.text(s, x + (w - c.textWidth(s)) / 2, y + 2 + c.lineHeight(),
			Theme.TEXT_DIM, true);
	}
}
