package com.baseline.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.OptionInstance;

/**
 * Writes an option's value without its range check: the gamma slider only
 * accepts 0 to 1, fullbright needs more.
 */
@Mixin(OptionInstance.class)
public interface OptionInstanceAccessor<T>
{
	@Accessor("value")
	void baseline$setValue(T value);
}
