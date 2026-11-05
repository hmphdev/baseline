package com.baseline.client.render;

/** How an entity ESP marks its targets. */
public enum EspStyle
{
	BOX("Box", true, false, false),
	BOX_TRACERS("Box + tracers", true, false, true),
	GLOW("Glow", false, true, false),
	GLOW_TRACERS("Glow + tracers", false, true, true),
	BOX_GLOW("Box + glow", true, true, false),
	ALL("Box + glow + tracers", true, true, true);
	
	private final String label;
	private final boolean box, glow, tracers;
	
	EspStyle(String label, boolean box, boolean glow, boolean tracers)
	{
		this.label = label;
		this.box = box;
		this.glow = glow;
		this.tracers = tracers;
	}
	
	/** A frame drawn on screen around the target. */
	public boolean box()
	{
		return box;
	}
	
	/** The game's own outline, visible through walls. */
	public boolean glow()
	{
		return glow;
	}
	
	/** A line from the middle of the screen to the target. */
	public boolean tracers()
	{
		return tracers;
	}
	
	@Override
	public String toString()
	{
		return label;
	}
}
