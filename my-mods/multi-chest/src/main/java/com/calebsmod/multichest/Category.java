package com.calebsmod.multichest;

import java.util.*;
import java.util.stream.Collectors;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraftforge.common.ToolActions;

/** Categories overlap on purpose: a wooden door is both Wood and Blocks. */
enum Category {
    ALL("All","Everything in the connected chests"),
    WEAPONS("Weapons","Swords, bows, arrows and other weapons"),
    TOOLS("Tools","Pickaxes, axes, shovels, rods and buckets"),
    ARMOR("Armor","Armor, shields and trinkets"),
    FOOD("Food","Anything you can eat"),
    POTIONS("Potions","Potions, enchanted books and XP bottles"),
    WOOD("Wood","Logs, planks and wooden items"),
    BLOCKS("Blocks","Building and placeable blocks"),
    ORES("Ores","Ores, ingots, gems and dusts"),
    NATURE("Nature","Trees, saplings, seeds and plants"),
    MISC("Misc","Everything that fits nowhere else"),
    FREE("Free space","Empty slots in the connected chests");

    static final Category[] VALUES = values();
    private static final Set<SoundType> WOODEN = Set.of(SoundType.WOOD,SoundType.CHERRY_WOOD,
        SoundType.NETHER_WOOD,SoundType.BAMBOO_WOOD);

    final String label;
    final String description;

    Category(String label,String description) {
        this.label=label;
        this.description=description;
    }

    static Category byId(int id) {
        return VALUES[Math.max(0,Math.min(VALUES.length-1,id))];
    }

    private static boolean tagged(Set<String> tags,String... roots) {
        for (String root : roots)
            for (String tag : tags)
                if (tag.equals(root) || tag.startsWith(root+"/")) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    static EnumSet<Category> of(Item item) {
        var found = EnumSet.of(ALL);
        var stack = item.getDefaultInstance();
        var tags = item.builtInRegistryHolder().tags().map(tag -> tag.location().toString()).collect(Collectors.toSet());
        Block block = item instanceof BlockItem placed ? placed.getBlock() : null;

        boolean tool = item instanceof DiggerItem || item instanceof ShearsItem || item instanceof FishingRodItem
            || item instanceof FlintAndSteelItem || item instanceof BrushItem || item instanceof BucketItem
            || stack.canPerformAction(ToolActions.PICKAXE_DIG) || stack.canPerformAction(ToolActions.AXE_DIG)
            || stack.canPerformAction(ToolActions.SHOVEL_DIG) || stack.canPerformAction(ToolActions.HOE_DIG)
            || tagged(tags,"minecraft:pickaxes","minecraft:axes","minecraft:shovels","minecraft:hoes",
                "forge:shears","forge:tools/fishing_rods","forge:tools/shears","forge:tools/wrench",
                "forge:tools/hammer","tconstruct:modifiable/harvest/primary");
        boolean armor = item instanceof ArmorItem || item instanceof ShieldItem || item instanceof HorseArmorItem
            || block==null && item instanceof Equipable
            || tagged(tags,"forge:armors","forge:tools/shields","tconstruct:modifiable/armor/worn","tconstruct:modifiable/shields")
            || block==null && tags.stream().anyMatch(tag -> tag.startsWith("curios:"));
        boolean weapon = item instanceof SwordItem || item instanceof ProjectileWeaponItem
            || item instanceof TridentItem || item instanceof ArrowItem
            || tagged(tags,"minecraft:swords","minecraft:arrows","forge:tools/swords","forge:tools/bows",
                "forge:tools/crossbows","forge:tools/tridents","forge:tools/knives","forge:tools/scythe",
                "tconstruct:modifiable/ranged/bows")
            || !tool && tagged(tags,"tconstruct:modifiable/melee/weapon")
            // Modded weapons often skip both the vanilla classes and the tags.
            || !tool && !armor && item.getDefaultAttributeModifiers(EquipmentSlot.MAINHAND)
                .get(Attributes.ATTACK_DAMAGE).stream().anyMatch(modifier -> modifier.getAmount()>0);
        boolean nature = block instanceof BushBlock || block instanceof LeavesBlock || block instanceof VineBlock
            || block instanceof GrowingPlantBlock || block instanceof CactusBlock || block instanceof SugarCaneBlock
            || block instanceof BambooStalkBlock
            || tagged(tags,"minecraft:saplings","minecraft:leaves","minecraft:flowers","minecraft:small_flowers",
                "minecraft:tall_flowers","minecraft:villager_plantable_seeds","forge:seeds","forge:crops","forge:mushrooms");
        boolean wood = tags.stream().anyMatch(tag -> tag.startsWith("minecraft:wooden_"))
            || tagged(tags,"minecraft:logs","minecraft:planks","minecraft:signs","minecraft:hanging_signs",
                "minecraft:boats","minecraft:chest_boats","minecraft:bamboo_blocks","forge:rods/wooden",
                "forge:fences/wooden","forge:fence_gates/wooden","forge:chests/wooden","forge:barrels/wooden",
                "forge:stripped_logs","forge:stripped_wood")
            // Many modded wooden blocks are untagged. Banners, melons and the like only sound wooden.
            || block!=null && !nature && !(block instanceof AbstractBannerBlock) && !(block instanceof StemGrownBlock)
                && block.defaultBlockState().is(BlockTags.MINEABLE_WITH_AXE)
                && WOODEN.contains(block.defaultBlockState().getSoundType());

        if (weapon) found.add(WEAPONS);
        if (tool) found.add(TOOLS);
        if (armor) found.add(ARMOR);
        if (item.isEdible() || block instanceof CakeBlock) found.add(FOOD);
        if (item instanceof PotionItem || item instanceof EnchantedBookItem
            || item instanceof ExperienceBottleItem || item instanceof TippedArrowItem) found.add(POTIONS);
        if (wood) found.add(WOOD);
        if (block!=null && !nature && !(item instanceof ItemNameBlockItem)) found.add(BLOCKS);
        if (tagged(tags,"forge:ores","forge:ingots","forge:nuggets","forge:gems","forge:raw_materials",
            "forge:storage_blocks","forge:dusts","minecraft:coals")) found.add(ORES);
        if (nature) found.add(NATURE);
        if (found.size()==1) found.add(MISC);
        return found;
    }
}
