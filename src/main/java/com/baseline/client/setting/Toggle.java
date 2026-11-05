package com.baseline.client.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

public final class Toggle extends Setting<Boolean>
{
	public Toggle(String name, String description, boolean defaultValue)
	{
		super(name, description, defaultValue);
	}
	
	public boolean on()
	{
		return get();
	}
	
	public void flip()
	{
		set(!get());
	}
	
	@Override
	public JsonElement toJson()
	{
		return new JsonPrimitive(get());
	}
	
	@Override
	public void fromJson(JsonElement json)
	{
		if(json.isJsonPrimitive() && json.getAsJsonPrimitive().isBoolean())
			set(json.getAsBoolean());
	}
	
	@Override
	public String display()
	{
		return on() ? "on" : "off";
	}
}
