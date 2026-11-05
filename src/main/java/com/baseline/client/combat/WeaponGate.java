package com.baseline.client.combat;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.baseline.client.combat.Weapons.Kind;
import com.baseline.client.setting.Setting;
import com.baseline.client.setting.Toggle;

import net.minecraft.world.item.ItemStack;

/**
 * Reusable "only while holding ..." setting group: a master switch plus one
 * checkbox per weapon type. With the master off, or no type checked,
 * anything in hand is allowed, so an empty selection never silently
 * disables a module.
 */
public final class WeaponGate
{
	public final Toggle enabled;
	private final Map<Kind, Toggle> kinds = new EnumMap<>(Kind.class);
	
	public WeaponGate(String description)
	{
		enabled = new Toggle("Only with weapon", description, false);
		for(Kind k : Kind.values())
			if(k != Kind.OTHER)
				kinds.put(k, new Toggle("On " + k.toString().toLowerCase(),
					"Counts holding a " + k.toString().toLowerCase() + ".",
					true));
	}
	
	/** Settings in display order; the checkboxes only show when enabled. */
	public List<Setting<?>> settings()
	{
		List<Setting<?>> list = new ArrayList<>();
		list.add(enabled);
		for(Toggle t : kinds.values())
			list.add(t.visibleWhen(enabled::on));
		return list;
	}
	
	public boolean allows(ItemStack stack)
	{
		if(!enabled.on())
			return true;
		if(kinds.values().stream().noneMatch(Toggle::on))
			return true;
		Toggle t = kinds.get(Weapons.kind(stack));
		return t != null && t.on();
	}
}
