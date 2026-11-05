package com.baseline.client.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Version bridge: routes this version's render call to {@link #paint}. */
public abstract class UiScreen extends Screen
{
	protected UiScreen(String title)
	{
		super(Component.literal(title));
	}
	
	@Override
	public void render(GuiGraphics g, int mouseX, int mouseY, float delta)
	{
		paint(new GraphicsCanvas(g, font), mouseX, mouseY, delta);
	}
	
	@Override
	public void renderBackground(GuiGraphics g, int mouseX, int mouseY,
		float delta)
	{
		// the screen paints its own backdrop (no blur, same on every version)
	}
	
	protected abstract void paint(Canvas canvas, int mouseX, int mouseY,
		float delta);
}
