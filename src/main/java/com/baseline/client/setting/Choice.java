package com.baseline.client.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** One option out of an enum. The enum's toString() is the label. */
public final class Choice<E extends Enum<E>> extends Setting<E>
{
	private final E[] options;
	
	public Choice(String name, String description, E defaultValue)
	{
		super(name, description, defaultValue);
		this.options = defaultValue.getDeclaringClass().getEnumConstants();
	}
	
	public boolean is(E option)
	{
		return get() == option;
	}
	
	public void cycle(int direction)
	{
		int i = get().ordinal() + direction;
		set(options[Math.floorMod(i, options.length)]);
	}
	
	@Override
	public JsonElement toJson()
	{
		return new JsonPrimitive(get().name());
	}
	
	@Override
	public void fromJson(JsonElement json)
	{
		if(!json.isJsonPrimitive())
			return;
		String stored = json.getAsString();
		for(E option : options)
			if(option.name().equals(stored))
				set(option);
	}
	
	@Override
	public String display()
	{
		return get().toString();
	}
}
