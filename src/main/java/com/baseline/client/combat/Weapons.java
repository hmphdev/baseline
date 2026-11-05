package com.baseline.client.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.AttackRange;
import net.minecraft.world.item.component.Weapon;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

/**
 * Item classification by data components and tags rather than item classes,
 * so modded and future items with the same components behave the same.
 */
public final class Weapons
{
	private Weapons()
	{}
	
	public static final TagKey<Item> SPEARS = TagKey.create(Registries.ITEM,
		Identifier.fromNamespaceAndPath("minecraft", "spears"));
	
	public enum Kind
	{
		SWORD("Sword"),
		AXE("Axe"),
		MACE("Mace"),
		SPEAR("Spear"),
		TRIDENT("Trident"),
		PICKAXE("Pickaxe"),
		SHOVEL("Shovel"),
		HOE("Hoe"),
		OTHER("Other");
		
		private final String label;
		
		Kind(String label)
		{
			this.label = label;
		}
		
		@Override
		public String toString()
		{
			return label;
		}
	}
	
	public static Kind kind(ItemStack stack)
	{
		if(stack.isEmpty())
			return Kind.OTHER;
		if(stack.is(ItemTags.SWORDS))
			return Kind.SWORD;
		if(stack.is(ItemTags.AXES))
			return Kind.AXE;
		if(stack.is(Items.MACE))
			return Kind.MACE;
		if(stack.is(SPEARS))
			return Kind.SPEAR;
		if(stack.is(Items.TRIDENT))
			return Kind.TRIDENT;
		if(stack.is(ItemTags.PICKAXES))
			return Kind.PICKAXE;
		if(stack.is(ItemTags.SHOVELS))
			return Kind.SHOVEL;
		if(stack.is(ItemTags.HOES))
			return Kind.HOE;
		return Kind.OTHER;
	}
	
	/** True for items whose hit disables a raised shield (axes in vanilla). */
	public static boolean breaksShields(ItemStack stack)
	{
		Weapon weapon = stack.get(DataComponents.WEAPON);
		return weapon != null && weapon.disableBlockingForSeconds() > 0;
	}
	
	/** True for items that can block attacks (shields). */
	public static boolean canBlock(ItemStack stack)
	{
		return stack.get(DataComponents.BLOCKS_ATTACKS) != null;
	}
	
	public static boolean isCombatItem(ItemStack stack)
	{
		return stack.get(DataComponents.WEAPON) != null
			|| stack.get(DataComponents.TOOL) != null;
	}
	
	/** Maximum melee reach while holding {@code stack}. */
	public static double reachWith(Player player, ItemStack stack)
	{
		AttackRange range = stack.get(DataComponents.ATTACK_RANGE);
		if(range != null)
			return range.effectiveMaxRange(player);
		return Reach.base(player);
	}
	
	/**
	 * Reach of a hit where {@code swapped} is selected in the same tick as
	 * the attack, while {@code held} was in hand when the tick started.
	 * The 1.21.11+ client aims with the start-of-tick item's attack range;
	 * if both items have a range, the shorter one counts (what anti-cheats
	 * like Grim model too). Without a range on the held item, it is the
	 * normal reach whatever gets swapped in.
	 */
	public static double swapReach(Player player, ItemStack held,
		ItemStack swapped)
	{
		AttackRange from = held.get(DataComponents.ATTACK_RANGE);
		if(from == null)
			return Reach.base(player);
		AttackRange to = swapped.get(DataComponents.ATTACK_RANGE);
		double reach = from.effectiveMaxRange(player);
		return to == null ? reach
			: Math.min(reach, to.effectiveMaxRange(player));
	}

	public static int level(ItemStack stack, ResourceKey<Enchantment> key)
	{
		Minecraft mc = Minecraft.getInstance();
		if(mc.level == null || stack.isEmpty())
			return 0;
		return mc.level.registryAccess().lookup(Registries.ENCHANTMENT)
			.flatMap(reg -> reg.get(key))
			.map(holder -> EnchantmentHelper.getItemEnchantmentLevel(holder,
				stack))
			.orElse(0);
	}
	
	public static ResourceKey<Enchantment> enchant(String path)
	{
		return ResourceKey.create(Registries.ENCHANTMENT,
			Identifier.fromNamespaceAndPath("minecraft", path));
	}
}
