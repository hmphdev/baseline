package com.baseline.client.gui;

import com.baseline.client.compat.Compat;
import com.mojang.blaze3d.platform.InputConstants;

/**
 * Key helpers built on Minecraft's own input layer, so they work with both the
 * GLFW (up to 26.2) and SDL (26.3+) backends. Keys are stored by name
 * ("key.keyboard.right.shift"), which is stable across versions.
 */
public final class Keys
{
	private Keys()
	{}
	
	public static final int NONE = InputConstants.UNKNOWN.getValue();
	
	public static boolean isNone(int key)
	{
		return key == NONE;
	}
	
	public static String name(int key)
	{
		return isNone(key) ? "none"
			: Compat.key(key).getDisplayName().getString();
	}
	
	public static String toId(int key)
	{
		return isNone(key) ? "" : Compat.key(key).getName();
	}
	
	public static int fromId(String id)
	{
		if(id == null || id.isEmpty())
			return NONE;
		try
		{
			return InputConstants.getKey(id).getValue();
		}catch(RuntimeException e)
		{
			return NONE;
		}
	}
}
