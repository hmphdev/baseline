package com.baseline.client.modules;

import com.baseline.client.Baseline;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Toggle;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Hides name tags on your screen: only your own, or every player's (and
 * optionally named mobs'). Purely visual and client-side: nothing is sent,
 * and other players still see your name.
 */
public final class Nametags extends Module
{
	public enum Who
	{
		SELF("Only you"),
		EVERYONE("Everyone");
		
		private final String label;
		
		Who(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	public final Choice<Who> hide = add(new Choice<>("Hide",
		"Whose name tags to hide: only your own (seen in third person or"
			+ " from another camera) or every player's.",
		Who.EVERYONE));
	
	public final Toggle mobs = add(new Toggle("Named mobs",
		"With Everyone, also hide name tags on named mobs and other entities.",
		false));
	
	public Nametags()
	{
		super("Nametags", "Hides name tags.", Category.RENDER);
	}
	
	@Override
	public String suffix()
	{
		return hide.get().toString();
	}
	
	/** True if this entity's name tag should not be drawn. */
	public static boolean hides(Entity e)
	{
		Nametags m = Baseline.modules().get(Nametags.class);
		if(m == null || !m.isEnabled())
			return false;
		if(m.hide.is(Who.SELF))
			return e == Minecraft.getInstance().player;
		return e instanceof Player || m.mobs.on();
	}
}
