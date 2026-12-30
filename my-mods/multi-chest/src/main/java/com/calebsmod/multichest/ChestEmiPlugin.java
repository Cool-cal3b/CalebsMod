package com.calebsmod.multichest;

import dev.emi.emi.api.*;
import dev.emi.emi.api.recipe.*;
import dev.emi.emi.api.recipe.handler.*;
import dev.emi.emi.api.widget.Bounds;
import java.util.*;
import net.minecraft.world.inventory.Slot;

@EmiEntrypoint
public class ChestEmiPlugin implements EmiPlugin {
    public void register(EmiRegistry registry) {
        registry.addRecipeHandler(MultiChest.CRAFT.get(),new Handler());
        // Keep EMI's item list clear of the category tabs and the mod list.
        registry.addExclusionArea(TerminalScreen.class,(screen,consumer) -> {
            for (int[] area : new int[][]{screen.tabArea(),screen.modArea()})
                if (area!=null) consumer.accept(new Bounds(area[0],area[1],area[2],area[3]));
        });
    }

    private static class Handler implements StandardRecipeHandler<Workbench> {
        public List<Slot> getInputSources(Workbench menu) {
            var inputs = new ArrayList<>(menu.slots.subList(10,46));
            inputs.addAll(menu.hints.values());
            return inputs;
        }

        public List<Slot> getCraftingSlots(Workbench menu) {
            return menu.slots.subList(1,10);
        }

        public Slot getOutputSlot(Workbench menu) {
            return menu.getSlot(0);
        }

        public boolean supportsRecipe(EmiRecipe recipe) {
            return recipe.getCategory()==VanillaEmiRecipeCategories.CRAFTING
                && recipe.supportsRecipeTree() && recipe.getBackingRecipe()!=null;
        }

        @Override
        public boolean craft(EmiRecipe recipe,EmiCraftContext<Workbench> context) {
            if (!supportsRecipe(recipe)) return false;
            var menu=context.getScreenHandler();
            MultiChest.CHANNEL.sendToServer(new MultiChest.Fill(menu.containerId,
                recipe.getBackingRecipe().getId(),context.getAmount()));
            return true;
        }
    }
}
