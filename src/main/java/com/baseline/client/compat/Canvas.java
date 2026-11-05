package com.baseline.client.compat;

/**
 * Minimal 2D drawing surface. Each Minecraft version family provides its own
 * implementation, so UI code never touches the version-specific graphics API.
 */
public interface Canvas
{
	void fill(int x1, int y1, int x2, int y2, int argb);
	
	void text(String text, int x, int y, int argb, boolean shadow);
	
	int textWidth(String text);
	
	int lineHeight();
	
	void clip(int x1, int y1, int x2, int y2);
	
	void unclip();
	
	default void outline(int x1, int y1, int x2, int y2, int argb)
	{
		fill(x1, y1, x2, y1 + 1, argb);
		fill(x1, y2 - 1, x2, y2, argb);
		fill(x1, y1, x1 + 1, y2, argb);
		fill(x2 - 1, y1, x2, y2, argb);
	}
}
