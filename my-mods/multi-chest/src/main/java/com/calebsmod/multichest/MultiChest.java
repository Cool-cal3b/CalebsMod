package com.calebsmod.multichest;

import net.minecraft.core.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.extensions.IForgeMenuType;

import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.network.*;
import net.minecraftforge.registries.*;

@Mod(MultiChest.ID)
public class MultiChest {
    static final String ID = "multichest";
    static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, ID);
    static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, ID);
    static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, ID);
    static final RegistryObject<Block> TERMINAL = BLOCKS.register("terminal", Terminal::new);
    static final RegistryObject<Item> ITEM = ITEMS.register("terminal", () -> new BlockItem(TERMINAL.get(), new Item.Properties()));
    static final RegistryObject<MenuType<StorageMenu>> MENU = MENUS.register("terminal",
        () -> IForgeMenuType.create((id, inv, buf) -> new StorageMenu(id, inv, buf.readBlockPos(), TerminalScreen.fittingRows())));
    static final RegistryObject<MenuType<Workbench>> CRAFT = MENUS.register("workbench",
        () -> IForgeMenuType.create((id, inv, buf) -> new Workbench(id,inv,buf.readBlockPos(),java.util.List.of())));
    record Fill(int window, ResourceLocation recipe, int amount) {}
    record Contents(int window, java.util.Map<Integer,ItemStack> items) {}

    static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        new ResourceLocation(ID, "filter"), () -> "3", "3"::equals, "3"::equals);

    record Filter(int window, String text, String mod, int category, int row, int rows) {}
    record Stats(int window, java.util.List<Integer> categories, java.util.Map<String,Integer> mods, int used, int total) {}

    static String modName(String id) {
        return net.minecraftforge.fml.ModList.get().getModContainerById(id)
            .map(mod -> mod.getModInfo().getDisplayName()).orElse(id);
    }

    public MultiChest() {
        var bus = FMLJavaModLoadingContext.get().getModEventBus();
        BLOCKS.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
        CHANNEL.messageBuilder(Fill.class, 1, NetworkDirection.PLAY_TO_SERVER)
            .encoder((msg, buf) -> {
                buf.writeInt(msg.window());
                buf.writeResourceLocation(msg.recipe());
                buf.writeInt(msg.amount());
            })
            .decoder(buf -> new Fill(buf.readInt(),buf.readResourceLocation(),buf.readInt()))
            .consumerMainThread((msg, ctx) -> {
                var player = ctx.get().getSender();
                if (player != null && player.containerMenu instanceof Workbench menu
                    && menu.containerId == msg.window() && menu.stillValid(player)) menu.fill(player,msg);
            }).add();
        CHANNEL.messageBuilder(Contents.class, 2, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((msg, buf) -> {
                buf.writeInt(msg.window());
                buf.writeMap(msg.items(), (b,i) -> b.writeInt(i), (b,item) -> b.writeItem(item));
            })
            .decoder(buf -> new Contents(buf.readInt(),buf.readMap(b -> b.readInt(),b -> b.readItem())))
            .consumerMainThread((msg,ctx) -> CraftScreen.receive(msg)).add();
        CHANNEL.messageBuilder(Stats.class, 3, NetworkDirection.PLAY_TO_CLIENT)
            .encoder((msg, buf) -> {
                buf.writeInt(msg.window());
                buf.writeCollection(msg.categories(), (b,i) -> b.writeVarInt(i));
                buf.writeMap(msg.mods(), (b,id) -> b.writeUtf(id), (b,i) -> b.writeVarInt(i));
                buf.writeVarInt(msg.used());
                buf.writeVarInt(msg.total());
            })
            .decoder(buf -> new Stats(buf.readInt(),buf.readList(b -> b.readVarInt()),
                buf.readMap(b -> b.readUtf(),b -> b.readVarInt()),buf.readVarInt(),buf.readVarInt()))
            .consumerMainThread((msg,ctx) -> TerminalScreen.receive(msg)).add();
        CHANNEL.messageBuilder(Filter.class, 0, NetworkDirection.PLAY_TO_SERVER)
            .encoder((msg, buf) -> { buf.writeInt(msg.window()); buf.writeUtf(msg.text(),64); buf.writeUtf(msg.mod(),64); buf.writeInt(msg.category()); buf.writeInt(msg.row()); buf.writeInt(msg.rows()); })
            .decoder(buf -> new Filter(buf.readInt(), buf.readUtf(64), buf.readUtf(64), buf.readInt(), buf.readInt(), buf.readInt()))
            .consumerMainThread((msg, ctx) -> {
                var player = ctx.get().getSender();
                if (player != null && player.containerMenu instanceof StorageMenu menu
                    && menu.containerId == msg.window() && menu.stillValid(player))
                    menu.filter(msg);
            }).add();
    }

    static boolean chest(BlockState state) {
        var key = ForgeRegistries.BLOCKS.getKey(state.getBlock());
        return state.getBlock() instanceof ChestBlock ||
            (key != null && key.getNamespace().equals("ironchest") && key.getPath().endsWith("_chest"));
    }

    static class Terminal extends HorizontalDirectionalBlock {
        static final BooleanProperty ON = BlockStateProperties.LIT;

        Terminal() {
            super(Properties.of().strength(3,6).sound(SoundType.METAL));
            registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(ON,false));
        }

        protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder) {
            builder.add(FACING, ON);
        }

        public BlockState getStateForPlacement(BlockPlaceContext context) {
            var state = defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());
            for (Direction dir : Direction.values())
                if (chest(context.getLevel().getBlockState(context.getClickedPos().relative(dir))))
                    return state.setValue(ON,true);
            return state;
        }

        public BlockState updateShape(BlockState state, Direction dir, BlockState other, LevelAccessor level, BlockPos pos, BlockPos neighbor) {
            for (Direction side : Direction.values())
                if (chest(level.getBlockState(pos.relative(side)))) return state.setValue(ON,true);
            return state.setValue(ON,false);
        }

        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            if (player instanceof ServerPlayer server) {
                var network = StorageMenu.scan(server,pos);
                if (network.isEmpty()) player.displayClientMessage(Component.literal("No accessible chests connected"),true);
                else NetworkHooks.openScreen(server,new SimpleMenuProvider(
                    (id,inv,p) -> new StorageMenu(id,inv,pos,network), getName()),pos);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
