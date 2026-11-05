package com.baseline.client.compat;

import java.util.function.Consumer;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

final class Hud
{
	private Hud()
	{}
	
	static Canvas canvas(net.minecraft.client.gui.GuiGraphicsExtractor g)
	{
		return new ExtractorCanvas(g, Minecraft.getInstance().font);
	}
	
	static void register(String id, Consumer<Canvas> painter)
	{
		HudElementRegistry.addLast(
			Identifier.fromNamespaceAndPath("baseline", id),
			(g, tick) -> painter
				.accept(new ExtractorCanvas(g, Minecraft.getInstance().font)));
	}
}
