package com.baseline.client.modules;

import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Slider;
import com.baseline.client.setting.Toggle;

public final class HudModule extends Module
{
	public enum Corner
	{
		TOP_RIGHT("Top right"),
		TOP_LEFT("Top left"),
		BOTTOM_RIGHT("Bottom right"),
		BOTTOM_LEFT("Bottom left");

		private final String label;

		Corner(String label)
		{
			this.label = label;
		}

		public boolean right()
		{
			return this == TOP_RIGHT || this == BOTTOM_RIGHT;
		}

		public boolean bottom()
		{
			return this == BOTTOM_RIGHT || this == BOTTOM_LEFT;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	public final Slider scale = add(new Slider("Scale",
		"Size of the HUD, relative to the game's GUI scale.", 1, 0.5, 2, 0.05)
			.format(v -> Math.round(v * 100) + "%"));

	public final Toggle autoFit = add(new Toggle("Auto fit",
		"Shrinks the module list when it would run off the screen.", true));

	public final Toggle crisp = add(new Toggle("Crisp text",
		"Rounds the size to whole screen pixels so text stays sharp.", true));

	public final Choice<Corner> corner = add(new Choice<>("Position",
		"Screen corner for the module list.", Corner.TOP_RIGHT));

	public final Toggle watermark =
		add(new Toggle("Watermark", "Show the client name.", true));

	public final Toggle info = add(new Toggle("FPS & ping",
		"Show FPS and ping next to the client name.", true));

	public final Toggle suffixes = add(new Toggle("Details",
		"Show each module's mode or value next to its name.", true));

	public HudModule()
	{
		super("HUD", "Shows enabled modules on screen.", Category.CLIENT);
		setEnabled(true);
	}
}
