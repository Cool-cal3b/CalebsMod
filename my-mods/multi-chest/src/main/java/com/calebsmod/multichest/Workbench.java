package com.calebsmod.multichest;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.network.PacketDistributor;

class Workbench extends CraftingMenu {
    final BlockPos origin;
    final List<Container> network;
    final List<Slot> sources = new ArrayList<>();
    final List<ItemStack> previous = new ArrayList<>();
    final Map<Integer,Slot> hints = new TreeMap<>();
    final Player owner;
    long lastSync = -1;

    Workbench(int id, Inventory inv, BlockPos pos, List<Container> chests) {
        super(id, inv, ContainerLevelAccess.create(inv.player.level(), pos));
        origin = pos;
        owner = inv.player;
        network = chests;
        for (Container chest : chests) {
            for (int i=0; i<chest.getContainerSize(); i++) {
                sources.add(new Slot(chest,i,0,0));
                previous.add(ItemStack.EMPTY);
            }
        }
    }

    @Override
    public boolean clickMenuButton(Player player,int button) {
        if (button!=0 || !(player instanceof ServerPlayer server) || !stillValid(player) || !getCarried().isEmpty()) return false;
        net.minecraftforge.network.NetworkHooks.openScreen(server,new SimpleMenuProvider(
            (id,inv,p) -> new StorageMenu(id,inv,origin,network),MultiChest.TERMINAL.get().getName()),origin);
        return true;
    }

    @Override
    public MenuType<?> getType() {
        return MultiChest.CRAFT.get();
    }

    @Override
    public boolean stillValid(Player player) {
        return player.level().getBlockState(origin).is(MultiChest.TERMINAL.get())
            && player.distanceToSqr(origin.getX()+.5,origin.getY()+.5,origin.getZ()+.5)<=64
            && (!(player instanceof ServerPlayer server) || network.equals(StorageMenu.scan(server,origin)));
    }

    // Send only changed chest stacks. These are EMI hints, never clickable menu slots.
    @Override
    public void broadcastChanges() {
        super.broadcastChanges();
        if (!(owner instanceof ServerPlayer server) || server.containerMenu != this) return;
        long tick = owner.level().getGameTime();
        if (lastSync >= 0 && tick-lastSync < 10) return;
        lastSync = tick;
        var updates = new LinkedHashMap<Integer,ItemStack>();
        for (int i=0; i<sources.size(); i++) {
            var stack = sources.get(i).getItem();
            if (ItemStack.matches(previous.get(i),stack)) continue;
            previous.set(i,stack.copy());
            updates.put(i,stack.copy());
            if (updates.size()==32) {
                send(server,updates);
                updates = new LinkedHashMap<>();
            }
        }
        if (!updates.isEmpty()) send(server,updates);
    }

    private void send(ServerPlayer server, Map<Integer,ItemStack> updates) {
        MultiChest.CHANNEL.send(PacketDistributor.PLAYER.with(() -> server),
            new MultiChest.Contents(containerId,updates));
    }

    @Override
    public void clicked(int index,int button,ClickType type,Player player) {
        if (!stillValid(player)) return;
        if (player instanceof ServerPlayer server && (type!=ClickType.QUICK_CRAFT || (button&3)==2))
            TransferAudit.track(this,server,type+" slot="+index+" button="+button,
                () -> super.clicked(index,button,type,player));
        else super.clicked(index,button,type,player);
    }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer server)
            TransferAudit.track(this,server,"CRAFT_CLOSE",() -> super.removed(player));
        else super.removed(player);
    }

    void fill(ServerPlayer player, MultiChest.Fill request) {
        var recipe = player.level().getRecipeManager().byKey(request.recipe()).orElse(null);
        if (!(recipe instanceof CraftingRecipe craft) || !getCarried().isEmpty()) return;
        for (int i=1;i<=9;i++) {
            if (getSlot(i).hasItem()) {
                player.displayClientMessage(Component.literal("Clear the crafting grid first"),true);
                return;
            }
        }
        var inputs = craft.getIngredients();
        if (inputs.isEmpty() || inputs.size()>9) return;
        int width = craft instanceof IShapedRecipe<?> shaped ? shaped.getRecipeWidth() : 3;
        if (width<1 || width>3 || inputs.size()>width*3) return;
        List<Slot> available = new ArrayList<>(sources);
        available.addAll(slots.subList(10,46));
        available.removeIf(slot -> !slot.hasItem() || !slot.mayPickup(player));
        Slot[] plan = new Slot[inputs.size()];
        for (int i=0;i<inputs.size();i++) {
            if (!inputs.get(i).isEmpty() && !assign(i,inputs,available,plan,new boolean[plan.length])) {
                player.displayClientMessage(Component.literal("Missing ingredients"),true);
                return;
            }
        }
        var preview = new TransientCraftingContainer(this,3,3);
        int count = Math.max(1,Math.min(64,request.amount()));
        for (int i=0;i<plan.length;i++) {
            Slot slot = plan[i];
            if (slot==null) continue;
            int uses = Collections.frequency(Arrays.asList(plan),slot);
            count = Math.min(count,Math.min(slot.getItem().getMaxStackSize(),slot.getItem().getCount()/uses));
            preview.setItem(i/width*3+i%width,slot.getItem().copyWithCount(1));
        }
        if (!craft.matches(preview,player.level())) return;
        int amount = count;
        TransferAudit.track(this,player,"EMI_FILL "+request.recipe(),() -> {
            for (int i=0;i<plan.length;i++) {
                if (plan[i]==null) continue;
                getSlot(1+i/width*3+i%width).set(plan[i].remove(amount));
                plan[i].setChanged();
            }
        });
        lastSync=-1;
        broadcastChanges();
    }

    // Reassign flexible ingredients when a later ingredient needs a specific variant.
    private static boolean assign(int index, List<Ingredient> inputs, List<Slot> available,
                                  Slot[] plan, boolean[] visited) {
        if (visited[index]) return false;
        visited[index]=true;
        for (Slot candidate : available) {
            if (!inputs.get(index).test(candidate.getItem())) continue;
            if (Collections.frequency(Arrays.asList(plan),candidate)<candidate.getItem().getCount()) {
                plan[index]=candidate;
                return true;
            }
            for (int j=0;j<plan.length;j++) {
                if (plan[j]==candidate && assign(j,inputs,available,plan,visited)) {
                    plan[index]=candidate;
                    return true;
                }
            }
        }
        return false;
    }
}
