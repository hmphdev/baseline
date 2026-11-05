package com.baseline.client.setting;

import java.util.function.DoubleFunction;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** A number snapped to {@code step} within [min, max]. */
public final class Slider extends Setting<Double>
{
	private final double min, max, step;
	private DoubleFunction<String> format = v -> trim(v);
	
	public Slider(String name, String description, double defaultValue,
		double min, double max, double step)
	{
		super(name, description, defaultValue);
		this.min = min;
		this.max = max;
		this.step = step;
		set(defaultValue);
	}
	
	public Slider format(DoubleFunction<String> format)
	{
		this.format = format;
		return this;
	}
	
	public Slider unit(String unit)
	{
		return format(v -> trim(v) + unit);
	}
	
	public double min()
	{
		return min;
	}
	
	public double max()
	{
		return max;
	}
	
	public double value()
	{
		return get();
	}
	
	public int intValue()
	{
		return (int)Math.round(get());
	}
	
	/** Position in [0, 1] for drawing. */
	public double fraction()
	{
		return max == min ? 0 : (get() - min) / (max - min);
	}
	
	public void setFraction(double f)
	{
		set(min + Math.max(0, Math.min(1, f)) * (max - min));
	}
	
	@Override
	protected Double sanitize(Double v)
	{
		if(v == null || v.isNaN())
			return min;
		double snapped = min + Math.round((v - min) / step) * step;
		// keep binary noise out of the stored value
		snapped = Math.round(snapped * 1e6) / 1e6;
		return Math.max(min, Math.min(max, snapped));
	}
	
	@Override
	public JsonElement toJson()
	{
		return new JsonPrimitive(get());
	}
	
	@Override
	public void fromJson(JsonElement json)
	{
		if(json.isJsonPrimitive() && json.getAsJsonPrimitive().isNumber())
			set(json.getAsDouble());
	}
	
	@Override
	public String display()
	{
		return format.apply(get());
	}
	
	private static String trim(double v)
	{
		if(v == Math.rint(v))
			return Long.toString((long)v);
		String s = String.format(java.util.Locale.ROOT, "%.2f", v);
		return s.replaceAll("0+$", "").replaceAll("\\.$", "");
	}
}
