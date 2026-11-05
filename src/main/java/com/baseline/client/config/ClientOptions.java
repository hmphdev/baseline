package com.baseline.client.config;

import com.baseline.client.gui.Keys;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;

/** Client-wide options that don't belong to a module. */
public final class ClientOptions
{
	public int guiKey = InputConstants.KEY_RSHIFT;
	
	JsonObject toJson()
	{
		JsonObject o = new JsonObject();
		o.addProperty("guiKey", Keys.toId(guiKey));
		return o;
	}
	
	void fromJson(JsonObject o)
	{
		if(o.has("guiKey"))
			guiKey = Keys.fromId(o.get("guiKey").getAsString());
	}
}
