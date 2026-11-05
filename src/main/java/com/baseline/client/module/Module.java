package com.baseline.client.module;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import com.baseline.client.Baseline;
import com.baseline.client.gui.Keys;
import com.baseline.client.setting.Setting;

import net.minecraft.client.Minecraft;

/**
 * A toggleable feature. Event listeners registered through {@link #listen}
 * live exactly as long as the module is enabled.
 */
public abstract class Module
{
	protected static final Minecraft mc = Minecraft.getInstance();
	
	private final String name;
	private final String description;
	private final Category category;
	private final List<Setting<?>> settings = new ArrayList<>();
	private final List<Runnable> subscriptions = new ArrayList<>();
	private boolean enabled;
	private int key = Keys.NONE;
	
	protected Module(String name, String description, Category category)
	{
		this.name = name;
		this.description = description;
		this.category = category;
	}
	
	protected final <S extends Setting<?>> S add(S setting)
	{
		settings.add(setting);
		return setting;
	}
	
	protected final <E> void listen(Class<E> type, Consumer<? super E> l)
	{
		subscriptions.add(Baseline.events().subscribe(type, l));
	}
	
	public final void setEnabled(boolean enabled)
	{
		if(this.enabled == enabled)
			return;
		this.enabled = enabled;
		if(enabled)
			onEnable();
		else
		{
			subscriptions.forEach(Runnable::run);
			subscriptions.clear();
			onDisable();
		}
	}
	
	public final void toggle()
	{
		setEnabled(!enabled);
	}
	
	protected void onEnable()
	{}
	
	protected void onDisable()
	{}
	
	public final boolean isEnabled()
	{
		return enabled;
	}
	
	public final String name()
	{
		return name;
	}
	
	public final String description()
	{
		return description;
	}
	
	public final Category category()
	{
		return category;
	}
	
	public final List<Setting<?>> settings()
	{
		return Collections.unmodifiableList(settings);
	}
	
	public final int key()
	{
		return key;
	}
	
	public final void setKey(int key)
	{
		this.key = key;
	}
	
	/** Short status shown next to the name in the HUD list, or null. */
	public String suffix()
	{
		return null;
	}
}
