package com.baseline.client.setting;

import java.util.function.BooleanSupplier;

import com.google.gson.JsonElement;

/** A named, persisted, user-editable value. */
public abstract class Setting<T>
{
	private final String name;
	private final String description;
	private final T defaultValue;
	private T value;
	private BooleanSupplier visibleWhen = () -> true;
	
	protected Setting(String name, String description, T defaultValue)
	{
		this.name = name;
		this.description = description;
		this.defaultValue = defaultValue;
		this.value = defaultValue;
	}
	
	public final String name()
	{
		return name;
	}
	
	public final String description()
	{
		return description;
	}
	
	public T get()
	{
		return value;
	}
	
	public void set(T value)
	{
		this.value = sanitize(value);
	}
	
	public final void reset()
	{
		set(defaultValue);
	}
	
	protected T sanitize(T value)
	{
		return value;
	}
	
	/** Only shows the setting in the GUI while the condition holds. */
	@SuppressWarnings("unchecked")
	public <S extends Setting<T>> S visibleWhen(BooleanSupplier condition)
	{
		visibleWhen = condition;
		return (S)this;
	}
	
	public final boolean isVisible()
	{
		return visibleWhen.getAsBoolean();
	}
	
	public abstract JsonElement toJson();
	
	/** Reads a stored value; malformed input keeps the current value. */
	public abstract void fromJson(JsonElement json);
	
	/** Text shown next to the name in the GUI. */
	public abstract String display();
}
