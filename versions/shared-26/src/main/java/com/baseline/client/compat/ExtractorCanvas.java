package com.baseline.client.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class ExtractorCanvas implements Canvas
{
	private final GuiGraphicsExtractor g;
	private final Font font;
	
	ExtractorCanvas(GuiGraphicsExtractor g, Font font)
	{
		this.g = g;
		this.font = font;
	}
	
	@Override
	public void fill(int x1, int y1, int x2, int y2, int argb)
	{
		g.fill(x1, y1, x2, y2, argb);
	}
	
	@Override
	public void gradient(int x1, int y1, int x2, int y2, int top, int bottom)
	{
		g.fillGradient(x1, y1, x2, y2, top, bottom);
	}
	
	@Override
	public void text(String text, int x, int y, int argb, boolean shadow)
	{
		g.text(font, text, x, y, argb, shadow);
	}
	
	@Override
	public int textWidth(String text)
	{
		return font.width(text);
	}
	
	@Override
	public int lineHeight()
	{
		return font.lineHeight;
	}
	
	@Override
	public void clip(int x1, int y1, int x2, int y2)
	{
		g.enableScissor(x1, y1, x2, y2);
	}
	
	@Override
	public void unclip()
	{
		g.disableScissor();
	}

	@Override
	public void line(float x1, float y1, float x2, float y2, float width,
		int argb)
	{
		float dx = x2 - x1, dy = y2 - y1;
		float len = (float)Math.sqrt(dx * dx + dy * dy);
		if(len < 0.01f)
			return;
		var pose = g.pose();
		pose.pushMatrix();
		pose.translate(x1, y1);
		pose.rotate((float)Math.atan2(dy, dx));
		pose.translate(0, -width / 2);
		pose.scale(len, width);
		g.fill(0, 0, 1, 1, argb);
		pose.popMatrix();
	}

	@Override
	public void push(float x, float y, float scale)
	{
		var pose = g.pose();
		pose.pushMatrix();
		pose.translate(x, y);
		pose.scale(scale, scale);
	}
	
	@Override
	public void pop()
	{
		g.pose().popMatrix();
	}
}
