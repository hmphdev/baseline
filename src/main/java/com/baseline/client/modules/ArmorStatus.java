package com.baseline.client.modules;

import com.baseline.client.compat.Canvas;
import com.baseline.client.gui.Theme;
import com.baseline.client.render.HudWidgetModule;
import com.baseline.client.setting.Choice;
import com.baseline.client.setting.Toggle;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/** Worn armor (and optionally the held items) with a durability bar. */
public final class ArmorStatus extends HudWidgetModule
{
	private enum Show
	{
		PERCENT("Percent"),
		LEFT("Uses left");
		
		private final String label;
		
		Show(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD,
		EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
	private static final int W = 96, BAR = 3;
	
	private final Choice<Show> show = add(new Choice<>("Durability",
		"Percent of durability, or the uses that are left.", Show.PERCENT));
	private final Toggle hands = add(new Toggle("Held items",
		"Also show the main hand and offhand.", false));
	private final Toggle empty = add(new Toggle("Empty slots",
		"Keep a row for slots with nothing in them.", false));
	
	public ArmorStatus()
	{
		super("ArmorStatus", "Shows your armor and its durability.", 2, 38);
	}
	
	@Override
	protected void draw(Canvas c)
	{
		int y = 0;
		for(EquipmentSlot slot : ARMOR)
			y = row(c, mc.player.getItemBySlot(slot), y);
		if(hands.on())
		{
			y = row(c, mc.player.getItemBySlot(EquipmentSlot.MAINHAND), y);
			row(c, mc.player.getItemBySlot(EquipmentSlot.OFFHAND), y);
		}
	}
	
	private int row(Canvas c, ItemStack s, int y)
	{
		if(s.isEmpty() && !empty.on())
			return y;
		int h = c.lineHeight() + BAR + 5;
		c.roundRect(0, y, W, y + h, 2, Theme.HUD_BG);
		if(s.isEmpty())
			return y + h + 1;
		String name = s.getHoverName().getString();
		String info = "";
		float frac = 1;
		if(s.isDamageableItem())
		{
			int max = s.getMaxDamage(), left = max - s.getDamageValue();
			frac = Mth.clamp(left / (float)Math.max(1, max), 0, 1);
			info = show.is(Show.PERCENT) ? Math.round(frac * 100) + "%"
				: Integer.toString(left);
		}else if(s.getCount() > 1)
			info = "x" + s.getCount();
		int infoW = c.textWidth(info);
		// keep the name from running into the number
		while(name.length() > 3 && c.textWidth(name) + infoW + 12 > W)
			name = name.substring(0, name.length() - 2) + "…";
		c.text(name, 4, y + 2, Theme.TEXT, true);
		c.text(info, W - 4 - infoW, y + 2, Theme.TEXT_MID, true);
		if(s.isDamageableItem())
		{
			int by = y + h - BAR - 2;
			c.fill(4, by, W - 4, by + BAR, Theme.alpha(Theme.TEXT_DIM, 90));
			int color = frac < 0.5f ? mix(0xFF4D4D, 0xFFD24D, frac * 2)
				: mix(0xFFD24D, 0x5BE37D, (frac - 0.5f) * 2);
			c.fill(4, by, 4 + Math.round((W - 8) * frac), by + BAR,
				color | 0xFF000000);
		}
		return y + h + 1;
	}
	
	private static int mix(int a, int b, float t)
	{
		int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
		int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
		int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
		return r << 16 | g << 8 | bl;
	}
}
