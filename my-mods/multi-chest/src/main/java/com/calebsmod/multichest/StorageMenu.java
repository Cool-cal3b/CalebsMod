package com.calebsmod.multichest;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.*;
import net.minecraftforge.registries.ForgeRegistries;

class StorageMenu extends AbstractContainerMenu {
    final BlockPos origin;
    final List<Container> network;
    final List<Slot> storage = new ArrayList<>();
    static final int COLS = 9, ROWS = 6, VISIBLE = COLS*ROWS;
    static final int GRID_Y = 37;
    // Rows the player's screen has space for. The menu always holds ROWS rows of slots.
    int rows;
    final DataSlot row = DataSlot.standalone();
    final DataSlot lastRow = DataSlot.standalone();
    final Player owner;
    private final Map<Item,EnumSet<Category>> kinds = new HashMap<>();
    String query = "";
    String mod = "";
    Category category = Category.ALL;
    boolean dirty;
    MultiChest.Stats stats;
    long counted = -1;
    long checked = -1;

    static List<Container> scan(ServerPlayer player, BlockPos origin) {
        var level = player.serverLevel();
        List<Container> found = new ArrayList<>();
        var queue = new ArrayDeque<BlockPos>();
        var visited = new HashSet<BlockPos>();
        queue.add(origin);
        visited.add(origin);
        while (!queue.isEmpty() && found.size() < 128) {
            var current = queue.remove();
            for (var side : Direction.values()) {
                var pos = current.relative(side);
                if (!visited.add(pos) || !level.hasChunkAt(pos)) continue;
                var state = level.getBlockState(pos);
                if (!MultiChest.chest(state) || !level.mayInteract(player,pos)) continue;
                var entity = level.getBlockEntity(pos);
                if (!(entity instanceof Container inventory)) continue;
                if (entity instanceof BaseContainerBlockEntity lock && !lock.canOpen(player)) continue;
                if (state.getBlock() instanceof ChestBlock chest &&
                    ChestBlock.getContainer(chest,state,level,pos,false) == null) continue;
                found.add(inventory);
                if (found.size() == 128) return found;
                queue.add(pos);
            }
        }
        return found;
    }

    StorageMenu(int id, Inventory inv, BlockPos pos, int rows) {
        this(id, inv, pos, List.of(), rows);
    }

    StorageMenu(int id, Inventory inv, BlockPos pos, List<Container> containers) {
        this(id, inv, pos, containers, ROWS);
    }

    private StorageMenu(int id, Inventory inv, BlockPos pos, List<Container> containers, int rows) {
        super(MultiChest.MENU.get(),id);
        origin = pos;
        owner = inv.player;
        network = containers;
        this.rows = rows;
        for (Container chest : network)
            for (int i=0; i<chest.getContainerSize(); i++) storage.add(new Slot(chest,i,0,0));
        addDataSlot(row);
        addDataSlot(lastRow);
        var display = new SimpleContainer(VISIBLE);
        for (int i=0; i<VISIBLE; i++) {
            boolean fits = i/COLS<rows;
            addSlot(new Slot(display,i,8+i%COLS*18,fits ? GRID_Y+i/COLS*18 : -10000) {
                public boolean isActive() { return fits; }
            });
        }
        for (int i=0; i<36; i++)
            addSlot(new Slot(inv,(i+9)%36,8+i%9*18,GRID_Y+rows*18+10+i/9*18+(i>=27?4:0)));
        if (!network.isEmpty()) refresh();
    }

    private static String namespace(ItemStack stack) {
        return ForgeRegistries.ITEMS.getKey(stack.getItem()).getNamespace();
    }

    private boolean inCategory(ItemStack stack) {
        return kinds.computeIfAbsent(stack.getItem(),Category::of).contains(category);
    }

    private boolean inMod(ItemStack stack) {
        return mod.isEmpty() || namespace(stack).equals(mod);
    }

    // Every word must match. "@word" looks at the mod instead of the item.
    private boolean inSearch(ItemStack stack) {
        if (query.isBlank()) return true;
        var key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String name = stack.getHoverName().getString().toLowerCase(Locale.ROOT);
        for (String word : query.strip().split("\\s+")) {
            if (word.startsWith("@")) {
                String wanted = word.substring(1);
                if (!key.getNamespace().contains(wanted) && !MultiChest.modName(key.getNamespace())
                    .toLowerCase(Locale.ROOT).replace(" ","").contains(wanted)) return false;
            } else if (!name.contains(word) && !key.toString().contains(word)) return false;
        }
        return true;
    }

    void filter(MultiChest.Filter request) {
        query = request.text().toLowerCase(Locale.ROOT);
        mod = request.mod();
        category = Category.byId(request.category());
        rows = Math.max(1,Math.min(ROWS,request.rows()));
        row.set(Math.max(0,request.row()));
        refresh();
    }

    void refresh() {
        List<Slot> visible = new ArrayList<>();
        List<Slot> free = new ArrayList<>();
        for (Slot slot : storage) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) free.add(slot);
            else if (category!=Category.FREE && inCategory(stack) && inMod(stack) && inSearch(stack)) visible.add(slot);
        }
        // Filtered views still end in some free slots, so items can be put away from any of them.
        boolean everything = category==Category.FREE || category==Category.ALL && mod.isEmpty() && query.isBlank();
        int padding = everything ? free.size() : Math.max(VISIBLE-visible.size(),Math.floorMod(-visible.size(),COLS));
        visible.addAll(free.subList(0,Math.min(padding,free.size())));

        lastRow.set(Math.max(0,(visible.size()+COLS-1)/COLS-rows));
        row.set(Math.min(row.get(),lastRow.get()));
        for (int i=0; i<VISIBLE; i++) {
            int n = row.get()*COLS+i;
            int x=8+i%COLS*18, y=GRID_Y+i/COLS*18;
            Slot slot;
            if (n < visible.size()) {
                Slot source = visible.get(n);
                slot = new Slot(source.container,source.getContainerSlot(),x,y);
            } else {
                slot = new Slot(new SimpleContainer(1),0,x,y) {
                    public boolean mayPlace(ItemStack stack) { return false; }
                };
            }
            slot.index=i;
            slots.set(i,slot);
        }
        dirty=false;
        counted=-1;
    }

    // Each count ignores its own filter, so the tabs and mod list show what choosing them would give.
    private MultiChest.Stats count() {
        int[] categories = new int[Category.VALUES.length];
        Map<String,Integer> mods = new TreeMap<>();
        int free = 0;
        for (Slot slot : storage) {
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) {
                free++;
                continue;
            }
            if (!inSearch(stack)) continue;
            if (inMod(stack))
                for (Category kind : kinds.computeIfAbsent(stack.getItem(),Category::of)) categories[kind.ordinal()]+=stack.getCount();
            if (category==Category.FREE || inCategory(stack)) mods.merge(namespace(stack),stack.getCount(),Integer::sum);
        }
        categories[Category.FREE.ordinal()]=free;
        return new MultiChest.Stats(containerId,Arrays.stream(categories).boxed().toList(),mods,storage.size()-free,storage.size());
    }

    public void broadcastChanges() {
        if (dirty && getCarried().isEmpty()) refresh();
        super.broadcastChanges();
        if (!(owner instanceof ServerPlayer server) || server.containerMenu!=this) return;
        long tick = owner.level().getGameTime();
        if (counted>=0 && tick-counted<20) return;
        counted = tick;
        var next = count();
        if (next.equals(stats)) return;
        stats = next;
        MultiChest.CHANNEL.send(net.minecraftforge.network.PacketDistributor.PLAYER.with(() -> server),next);
    }

    public boolean stillValid(Player player) {
        if (!player.level().getBlockState(origin).is(MultiChest.TERMINAL.get())
            || player.distanceToSqr(origin.getX()+.5,origin.getY()+.5,origin.getZ()+.5)>64) return false;
        if (player instanceof ServerPlayer server && checked!=player.level().getGameTime()) {
            checked=player.level().getGameTime();
            return network.equals(scan(server,origin));
        }
        return true;
    }

    @Override
    public boolean clickMenuButton(Player player,int button) {
        if (button!=0 || !(player instanceof ServerPlayer server) || !stillValid(player) || !getCarried().isEmpty()) return false;
        net.minecraftforge.network.NetworkHooks.openScreen(server,new SimpleMenuProvider(
            (id,inv,p) -> new Workbench(id,inv,origin,network),
            net.minecraft.network.chat.Component.literal("Multi-Chest Crafting")),origin);
        return true;
    }

    public void clicked(int index,int button,ClickType type,Player player) {
        if (!stillValid(player)) return;
        if (player instanceof ServerPlayer server && (type != ClickType.QUICK_CRAFT || (button & 3) == 2)) {
            TransferAudit.track(this, server, type + " slot=" + index + " button=" + button,
                () -> super.clicked(index,button,type,player));
        } else {
            super.clicked(index,button,type,player);
        }
    }

    @Override
    public void removed(Player player) {
        if (player instanceof ServerPlayer server && !getCarried().isEmpty()) {
            TransferAudit.track(this, server, "CLOSE", () -> super.removed(player));
        } else {
            super.removed(player);
        }
    }

    public ItemStack quickMoveStack(Player player,int index) {
        Slot source=slots.get(index);
        ItemStack stack=source.getItem();
        ItemStack before=stack.copy();
        if (index<VISIBLE) {
            if (!moveItemStackTo(stack,VISIBLE,VISIBLE+36,true)) return ItemStack.EMPTY;
        } else {
            for (boolean empty : new boolean[]{false,true}) {
                for (Slot target : storage) {
                    if (stack.isEmpty()) break;
                    if (target.getItem().isEmpty()==empty) target.safeInsert(stack);
                }
            }
            if (stack.getCount()==before.getCount()) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) source.set(ItemStack.EMPTY);
        else source.setChanged();
        source.onTake(player,stack);
        // Taking items leaves a gap, so the grid never shifts under the cursor between clicks.
        if (index>=VISIBLE) dirty=true;
        return before;
    }
}
