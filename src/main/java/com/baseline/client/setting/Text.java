package com.baseline.client.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** A short line of text, typed in the click GUI. */
public final class Text extends Setting<String>
{
	private final int maxLength;
	private String placeholder = "";
	
	public Text(String name, String description, String defaultValue,
		int maxLength)
	{
		super(name, description, defaultValue);
		this.maxLength = maxLength;
		set(defaultValue);
	}
	
	/** Shown dimmed while the value is empty. */
	public Text placeholder(String placeholder)
	{
		this.placeholder = placeholder;
		return this;
	}
	
	public String placeholder()
	{
		return placeholder;
	}
	
	public int maxLength()
	{
		return maxLength;
	}
	
	@Override
	protected String sanitize(String v)
	{
		if(v == null)
			return "";
		// printable characters only, no line breaks
		StringBuilder sb = new StringBuilder();
		v.codePoints().filter(cp -> cp >= 0x20 && cp != 0x7F)
			.forEach(sb::appendCodePoint);
		String s = sb.toString();
		return s.length() > maxLength ? s.substring(0, maxLength) : s;
	}
	
	@Override
	public JsonElement toJson()
	{
		return new JsonPrimitive(get());
	}
	
	@Override
	public void fromJson(JsonElement json)
	{
		if(json.isJsonPrimitive())
			set(json.getAsString());
	}
	
	@Override
	public String display()
	{
		return get().isEmpty() ? placeholder : get();
	}
}
