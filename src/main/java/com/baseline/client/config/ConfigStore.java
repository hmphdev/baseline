package com.baseline.client.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import com.baseline.client.gui.Keys;
import com.baseline.client.module.Module;
import com.baseline.client.module.ModuleManager;
import com.baseline.client.setting.Setting;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Persists module state, keybinds and settings as one JSON file. Unknown keys
 * are ignored and missing ones keep their defaults, so adding or removing
 * modules/settings never breaks an existing config.
 */
public final class ConfigStore
{
	private static final Gson GSON =
		new GsonBuilder().setPrettyPrinting().create();
	
	private final Path file;
	private final ModuleManager modules;
	private final ClientOptions options;
	private boolean dirty;
	
	public ConfigStore(Path file, ModuleManager modules, ClientOptions options)
	{
		this.file = file;
		this.modules = modules;
		this.options = options;
	}
	
	public void markDirty()
	{
		dirty = true;
	}
	
	public void saveIfDirty()
	{
		if(dirty)
			save();
	}
	
	public void load()
	{
		if(!Files.isRegularFile(file))
			return;
		try
		{
			JsonObject root = JsonParser
				.parseString(Files.readString(file, StandardCharsets.UTF_8))
				.getAsJsonObject();
			if(root.has("client"))
				options.fromJson(root.getAsJsonObject("client"));
			JsonObject mods = root.has("modules")
				? root.getAsJsonObject("modules") : new JsonObject();
			for(Module m : modules.all())
			{
				if(!mods.has(m.name()))
					continue;
				JsonObject o = mods.getAsJsonObject(m.name());
				if(o.has("key"))
					m.setKey(Keys.fromId(o.get("key").getAsString()));
				if(o.has("settings"))
				{
					JsonObject s = o.getAsJsonObject("settings");
					for(Setting<?> setting : m.settings())
						if(s.has(setting.name()))
							setting.fromJson(s.get(setting.name()));
				}
				if(o.has("enabled"))
					m.setEnabled(o.get("enabled").getAsBoolean());
			}
		}catch(RuntimeException | IOException e)
		{
			System.err.println("[Baseline] Could not read " + file + ": " + e);
		}
		dirty = false;
	}
	
	public void save()
	{
		JsonObject root = new JsonObject();
		root.add("client", options.toJson());
		JsonObject mods = new JsonObject();
		for(Module m : modules.all())
		{
			JsonObject o = new JsonObject();
			o.addProperty("enabled", m.isEnabled());
			o.addProperty("key", Keys.toId(m.key()));
			JsonObject s = new JsonObject();
			for(Setting<?> setting : m.settings())
			{
				JsonElement value = setting.toJson();
				s.add(setting.name(), value);
			}
			o.add("settings", s);
			mods.add(m.name(), o);
		}
		root.add("modules", mods);
		try
		{
			Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING,
				StandardCopyOption.ATOMIC_MOVE);
			dirty = false;
		}catch(IOException e)
		{
			System.err.println("[Baseline] Could not write " + file + ": " + e);
		}
	}
}
