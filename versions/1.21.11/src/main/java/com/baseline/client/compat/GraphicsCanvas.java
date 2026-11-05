package com.baseline.client.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

final class GraphicsCanvas implements Canvas
{
	private final GuiGraphics g;
	private final Font font;
	
	GraphicsCanvas(GuiGraphics g, Font font)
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
		g.drawString(font, text, x, y, argb, shadow);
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
}
