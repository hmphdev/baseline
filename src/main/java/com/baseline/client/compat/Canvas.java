package com.baseline.client.compat;

/**
 * Minimal 2D drawing surface. Each Minecraft version family provides its own
 * implementation, so UI code never touches the version-specific graphics API.
 */
public interface Canvas
{
	void fill(int x1, int y1, int x2, int y2, int argb);
	
	/** Vertical gradient, {@code top} color at y1 to {@code bottom} at y2. */
	void gradient(int x1, int y1, int x2, int y2, int top, int bottom);
	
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
	
	/**
	 * Filled rectangle with pixel-rounded corners. Rows never overlap, so
	 * translucent colors blend evenly.
	 */
	default void roundRect(int x1, int y1, int x2, int y2, int r, int argb)
	{
		r = Math.min(r, Math.min((x2 - x1) / 2, (y2 - y1) / 2));
		if(r <= 0)
		{
			fill(x1, y1, x2, y2, argb);
			return;
		}
		fill(x1, y1 + r, x2, y2 - r, argb);
		for(int i = 0; i < r; i++)
		{
			double dy = r - i - 0.5;
			int inset = (int)Math.round(r - Math.sqrt(r * r - dy * dy));
			fill(x1 + inset, y1 + i, x2 - inset, y1 + i + 1, argb);
			fill(x1 + inset, y2 - 1 - i, x2 - inset, y2 - i, argb);
		}
	}

	/**
	 * Straight, continuous line from (x1, y1) to (x2, y2), {@code width}
	 * GUI pixels thick (fractions allowed: 1 / GUI scale is one screen
	 * pixel). Drawn as one rotated quad, so it has no stair steps.
	 */
	void line(float x1, float y1, float x2, float y2, float width, int argb);

	/**
	 * Saves the transform, then moves the origin to (x, y) and scales
	 * everything drawn after it by {@code scale}. Undo with {@link #pop()}.
	 */
	void push(float x, float y, float scale);
	
	void pop();
}
