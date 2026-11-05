package com.baseline.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Version bridge: routes 26.x render-state extraction to {@link #paint}. */
public abstract class UiScreen extends Screen
{
	protected UiScreen(String title)
	{
		super(Component.literal(title));
	}
	
	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX,
		int mouseY, float delta)
	{
		paint(new ExtractorCanvas(g, font), mouseX, mouseY, delta);
	}
	
	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX,
		int mouseY, float delta)
	{
		// the screen paints its own backdrop (no blur, same on every version)
	}
	
	protected abstract void paint(Canvas canvas, int mouseX, int mouseY,
		float delta);
}
