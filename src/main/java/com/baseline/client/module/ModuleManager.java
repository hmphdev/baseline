package com.baseline.client.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class ModuleManager
{
	private final Map<Class<? extends Module>, Module> byType =
		new LinkedHashMap<>();
	
	public void register(Module module)
	{
		byType.put(module.getClass(), module);
	}
	
	public <M extends Module> M get(Class<M> type)
	{
		return type.cast(byType.get(type));
	}
	
	public List<Module> all()
	{
		return Collections.unmodifiableList(new ArrayList<>(byType.values()));
	}
	
	public List<Module> in(Category category)
	{
		List<Module> list = new ArrayList<>();
		for(Module m : byType.values())
			if(m.category() == category)
				list.add(m);
		return list;
	}
	
	public Module byName(String name)
	{
		for(Module m : byType.values())
			if(m.name().equalsIgnoreCase(name))
				return m;
		return null;
	}
}
