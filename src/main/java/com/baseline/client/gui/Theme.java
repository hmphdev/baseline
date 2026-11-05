package com.baseline.client.gui;

/** Colors and metrics shared by all Baseline UI (matches the logo set). */
public final class Theme
{
	private Theme()
	{}
	
	public static final int ACCENT = 0xFF8B7CFF;
	public static final int ACCENT_LIGHT = 0xFFBDB4FF;
	public static final int TEXT = 0xFFECEEF2;
	public static final int TEXT_MID = 0xFFB3BAC6;
	public static final int TEXT_DIM = 0xFF7C8594;
	public static final int WHITE = 0xFFFFFFFF;
	
	public static final int BACKDROP = 0x05070A;
	public static final int PANEL = 0xF2111419;
	public static final int BORDER = 0xFF262C37;
	public static final int DIVIDER = 0xFF20252E;
	public static final int SETTINGS_BG = 0xFF0D1014;
	public static final int TRACK = 0xFF2A303B;
	public static final int CHIP = 0xFF1D222B;
	public static final int SHADOW = 0x000000;
	public static final int HUD_BG = 0x9A0E1014;
	
	public static final int PANEL_WIDTH = 132;
	public static final int HEADER_HEIGHT = 20;
	public static final int ROW_HEIGHT = 16;
	public static final int SETTING_HEIGHT = 15;
	public static final int SLIDER_HEIGHT = 20;
	public static final int PAD = 6;
	public static final int RADIUS = 4;
	
	/** {@code rgb} with alpha 0-255. */
	public static int alpha(int rgb, int a)
	{
		return Math.max(0, Math.min(255, a)) << 24 | rgb & 0xFFFFFF;
	}
	
	/** Same color, its alpha scaled by {@code f} (0-1). */
	public static int fade(int argb, float f)
	{
		return alpha(argb, Math.round((argb >>> 24) * f));
	}
	
	/** Linear blend from {@code a} (t=0) to {@code b} (t=1), per channel. */
	public static int mix(int a, int b, float t)
	{
		t = Math.max(0, Math.min(1, t));
		int r = 0;
		for(int shift = 0; shift < 32; shift += 8)
		{
			int ca = a >>> shift & 0xFF, cb = b >>> shift & 0xFF;
			r |= Math.round(ca + (cb - ca) * t) << shift;
		}
		return r;
	}
}
