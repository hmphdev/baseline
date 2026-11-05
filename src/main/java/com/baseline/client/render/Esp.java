package com.baseline.client.render;

import java.util.ArrayList;
import java.util.List;

import com.baseline.client.Baseline;
import com.baseline.client.module.Module;

import net.minecraft.world.entity.Entity;

/** Lookup for the glow mixins: which enabled ESP wants an entity outlined. */
public final class Esp
{
	private static List<EspModule> modules;
	private static boolean bypass;
	
	private Esp()
	{}
	
	static List<EspModule> modules()
	{
		if(modules == null)
		{
			List<EspModule> list = new ArrayList<>();
			for(Module m : Baseline.modules().all())
				if(m instanceof EspModule esp)
					list.add(esp);
			modules = List.copyOf(list);
		}
		return modules;
	}
	
	/** RGB outline color for {@code e}, or -1 when no ESP glows it. */
	public static int glowColor(Entity e)
	{
		if(bypass || Baseline.modules() == null)
			return -1;
		for(EspModule m : modules())
		{
			if(!m.isEnabled())
				continue;
			int color = m.glowColor(e);
			if(color >= 0)
				return color;
		}
		return -1;
	}

	/** The entity's own team color, without any ESP override. */
	public static int vanillaTeamColor(Entity e)
	{
		bypass = true;
		try
		{
			return e.getTeamColor();
		}finally
		{
			bypass = false;
		}
	}
}
