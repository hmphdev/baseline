package com.baseline.client.modules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.baseline.client.compat.Canvas;
import com.baseline.client.gui.Theme;
import com.baseline.client.render.HudWidgetModule;
import com.baseline.client.setting.Toggle;

import net.minecraft.world.effect.MobEffectInstance;

/** Active potion effects with level and time left, as a text list. */
public final class PotionEffects extends HudWidgetModule
{
	private static final int PAD = 3;
	private static final int GOOD = 0x5BE37D, BAD = 0xFF6B6B, LOW = 0xFFD24D;
	
	private final Toggle hidden = add(new Toggle("Hidden effects",
		"Also list effects the server marks as having no icon.", false));
	
	public PotionEffects()
	{
		super("PotionEffects", "Lists your active potion effects.", 2, 18);
	}
	
	@Override
	protected void draw(Canvas c)
	{
		List<MobEffectInstance> list = new ArrayList<>();
		for(MobEffectInstance e : mc.player.getActiveEffects())
			if(hidden.on() || e.showIcon())
				list.add(e);
		if(list.isEmpty())
			return;
		list.sort(Comparator.comparingInt(MobEffectInstance::getDuration)
			.reversed());
		
		int lh = c.lineHeight() + 2;
		int y = 0;
		for(MobEffectInstance e : list)
		{
			boolean good = e.getEffect().value().isBeneficial();
			String name = e.getEffect().value().getDisplayName().getString()
				+ " " + roman(e.getAmplifier() + 1);
			String time = time(e);
			int w = PAD * 2 + c.textWidth(name) + 6 + c.textWidth(time);
			c.roundRect(0, y, w, y + lh, 2, Theme.HUD_BG);
			c.fill(0, y + 1, 2, y + lh - 1, good ? GOOD | 0xFF000000
				: BAD | 0xFF000000);
			boolean low = !e.isInfiniteDuration() && e.getDuration() < 200;
			c.text(name, PAD + 1, y + 2, Theme.TEXT, true);
			c.text(time, PAD + 1 + c.textWidth(name) + 6, y + 2,
				low ? LOW | 0xFF000000 : Theme.TEXT_DIM, true);
			y += lh + 1;
		}
	}
	
	private static String time(MobEffectInstance e)
	{
		if(e.isInfiniteDuration())
			return "**:**";
		int s = (e.getDuration() + 19) / 20;
		return String.format("%d:%02d", s / 60, s % 60);
	}
	
	private static String roman(int n)
	{
		String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII",
			"IX", "X"};
		return n >= 1 && n < r.length ? r[n] : Integer.toString(n);
	}
}
