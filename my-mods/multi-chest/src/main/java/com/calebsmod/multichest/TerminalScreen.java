package com.calebsmod.multichest;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ItemLike;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid=MultiChest.ID, bus=Mod.EventBusSubscriber.Bus.MOD, value=Dist.CLIENT)
public class TerminalScreen extends AbstractContainerScreen<StorageMenu> {
    static final int WIDTH = 190;
    static final int TAB_W = 22, TAB_H = 18;
    static final int MODS_W = 120, MODS_ROW = 12, MODS_Y = 36;
    static final int BAR_X = 173, BAR_Y = StorageMenu.GRID_Y-1, THUMB = 18;
    static final int SEARCH_W = 126;
    private static final ItemLike[] ICONS = {Items.CHEST,Items.IRON_SWORD,Items.IRON_PICKAXE,Items.IRON_CHESTPLATE,
        Items.BREAD,Items.EXPERIENCE_BOTTLE,Items.OAK_LOG,Items.BRICKS,Items.RAW_GOLD,Items.OAK_SAPLING,Items.SLIME_BALL,null};
    private static boolean modsOpen;

    // EMI's search bar covers the bottom of the screen.
    private static final int BOTTOM_SPACE = 24;

    private record ModRow(String id,String name,int count) {}

    private EditBox search, modSearch;
    private Theme.FlatButton modButton;
    private Category group = Category.ALL;
    private String mod = "";
    private MultiChest.Stats stats;
    private List<ModRow> mods = List.of();
    private int row, modScroll, settle;
    private boolean draggingBar;
    private final int barH, tabY, fullY;

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> {
            MenuScreens.register(MultiChest.MENU.get(),TerminalScreen::new);
            MenuScreens.register(MultiChest.CRAFT.get(),CraftScreen::new);
        });
    }

    static int fittingRows() {
        return Minecraft.getInstance().getWindow().getGuiScaledHeight()<256 ? StorageMenu.ROWS-1 : StorageMenu.ROWS;
    }

    static void receive(MultiChest.Stats msg) {
        if (Minecraft.getInstance().screen instanceof TerminalScreen screen && screen.menu.containerId==msg.window()) {
            screen.stats=msg;
            screen.listMods();
        }
    }

    TerminalScreen(StorageMenu menu,Inventory inv,Component title) {
        super(menu,inv,title);
        imageWidth=WIDTH;
        barH=menu.rows*18;
        fullY=BAR_Y+barH+4;
        imageHeight=130+barH;
        tabY=(imageHeight-TAB_H*Category.VALUES.length)/2;
    }

    // ---- state

    private void send() {
        settle=10;
        MultiChest.CHANNEL.sendToServer(new MultiChest.Filter(menu.containerId,search.getValue(),mod,group.ordinal(),row,menu.rows));
    }

    private void choose(Category next) {
        group=next;
        row=0;
        send();
    }

    private void chooseMod(String next) {
        mod=next.equals(mod) ? "" : next;
        row=0;
        labelModButton();
        listMods();
        send();
    }

    private void scrollTo(int next) {
        next=Mth.clamp(next,0,menu.lastRow.get());
        if (next==row) return;
        row=next;
        send();
    }

    private void toggleMods() {
        modsOpen=!modsOpen;
        rebuildWidgets();
    }

    private void labelModButton() {
        modButton.setMessage(Component.literal(mod.isEmpty() ? "All mods" : MultiChest.modName(mod)));
        modButton.arrow=modsOpen ? "<" : ">";
        modButton.highlighted=!mod.isEmpty();
    }

    private void listMods() {
        String wanted = modSearch.getValue().toLowerCase(Locale.ROOT).strip();
        List<ModRow> next = new ArrayList<>();
        var counts = new HashMap<>(stats==null ? Map.<String,Integer>of() : stats.mods());
        // The chosen mod stays listed even when the other filters hide all of its items.
        if (!mod.isEmpty()) counts.putIfAbsent(mod,0);
        counts.forEach((id,count) -> {
            String name = MultiChest.modName(id);
            if (id.contains(wanted) || name.toLowerCase(Locale.ROOT).contains(wanted)) next.add(new ModRow(id,name,count));
        });
        next.sort(Comparator.comparing(ModRow::name,String.CASE_INSENSITIVE_ORDER));
        if (wanted.isEmpty()) next.add(0,new ModRow("","All mods",counts.values().stream().mapToInt(i -> i).sum()));
        mods=next;
        modScroll=Mth.clamp(modScroll,0,maxModScroll());
    }

    private int modRows() {
        return (imageHeight-MODS_Y-6)/MODS_ROW;
    }

    private int maxModScroll() {
        return Math.max(0,mods.size()-modRows());
    }

    private int count(Category category) {
        return stats==null ? 0 : stats.categories().get(category.ordinal());
    }

    // ---- layout

    private int modsX() {
        return Math.min(leftPos+WIDTH+2,width-MODS_W);
    }

    int[] tabArea() {
        return new int[]{leftPos-TAB_W,topPos,TAB_W,imageHeight};
    }

    int[] modArea() {
        return modsOpen ? new int[]{modsX(),topPos,MODS_W,imageHeight} : null;
    }

    private static boolean in(double x,double y,int left,int top,int w,int h) {
        return x>=left && y>=top && x<left+w && y<top+h;
    }

    private boolean overMods(double x,double y) {
        return modsOpen && in(x,y,modsX(),topPos,MODS_W,imageHeight);
    }

    private Category tabAt(double x,double y) {
        if (!in(x,y,leftPos-TAB_W,topPos+tabY,TAB_W,TAB_H*Category.VALUES.length)) return null;
        return Category.VALUES[(int)(y-topPos-tabY)/TAB_H];
    }

    private ModRow modAt(double x,double y) {
        if (!in(x,y,modsX()+4,topPos+MODS_Y,MODS_W-8,modRows()*MODS_ROW)) return null;
        int index = (int)(y-topPos-MODS_Y)/MODS_ROW+modScroll;
        return index<mods.size() ? mods.get(index) : null;
    }

    private EditBox box(int x,int y,int w,String hint,String value) {
        var box = new EditBox(font,x,y,w,10,Component.literal(hint));
        box.setBordered(false);
        box.setMaxLength(64);
        box.setTextColor(Theme.TEXT);
        box.setHint(Component.literal(hint).withStyle(style -> style.withColor(Theme.FAINT&0xffffff)));
        box.setValue(value);
        return box;
    }

    protected void init() {
        super.init();
        // Make room for the tabs, and for the mod list when it fits.
        if (modsOpen) leftPos=Math.min(leftPos,width-WIDTH-MODS_W-4);
        leftPos=Math.max(TAB_W+1,leftPos);
        topPos=Math.max(0,Math.min(topPos,height-BOTTOM_SPACE-(imageHeight-7)));

        search=addRenderableWidget(box(leftPos+12,topPos+10,SEARCH_W-18,"Search or @mod",search==null ? "" : search.getValue()));
        search.setResponder(value -> {
            row=0;
            send();
        });
        modSearch=addWidget(box(modsX()+10,topPos+22,MODS_W-24,"Find a mod",modSearch==null ? "" : modSearch.getValue()));
        modSearch.setVisible(modsOpen);
        modSearch.setResponder(value -> {
            modScroll=0;
            listMods();
        });
        addRenderableWidget(new Theme.FlatButton(leftPos+138,topPos+6,45,15,"Craft",
            () -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId,0)));
        modButton=addRenderableWidget(new Theme.FlatButton(leftPos+91,topPos+22,92,13,"",this::toggleMods));
        labelModButton();
        listMods();
        if (menu.rows!=StorageMenu.ROWS) send();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        search.tick();
        modSearch.tick();
        // Trust the server's row once our own scrolling has had time to reach it.
        if (settle>0) settle--;
        else if (!draggingBar) row=menu.row.get();
    }

    // ---- input

    @Override
    public boolean keyPressed(int key,int scan,int mods) {
        var box = search.isFocused() ? search : modsOpen && modSearch.isFocused() ? modSearch : null;
        if (key!=256 && box!=null) {
            box.keyPressed(key,scan,mods);
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    private boolean clickBox(EditBox box,double x,double y,int button,int left,int top,int w) {
        if (!in(x,y,left,top,w,15)) return false;
        if (button==1 || !box.getValue().isEmpty() && x>=left+w-13) box.setValue("");
        setFocused(box);
        box.mouseClicked(x,y,button);
        return true;
    }

    @Override
    public boolean mouseClicked(double x,double y,int button) {
        if (isQuickCrafting) return super.mouseClicked(x,y,button);
        if (overMods(x,y)) {
            if (clickBox(modSearch,x,y,button,modsX()+5,topPos+18,MODS_W-10)) return true;
            var chosen = modAt(x,y);
            if (chosen!=null) {
                click();
                chooseMod(chosen.id());
            }
            return true;
        }
        if (clickBox(search,x,y,button,leftPos+7,topPos+6,SEARCH_W)) return true;
        setFocused(null);
        var tab = tabAt(x,y);
        if (tab!=null) {
            click();
            choose(tab);
            return true;
        }
        if (in(x,y,leftPos+BAR_X,topPos+BAR_Y,10,barH)) {
            draggingBar=true;
            dragTo(y);
            return true;
        }
        if (button==1 && !mod.isEmpty() && modButton.isMouseOver(x,y)) {
            click();
            chooseMod("");
            return true;
        }
        boolean wasOpen = modsOpen;
        boolean used = super.mouseClicked(x,y,button);
        // Vanilla focuses the clicked button, so move focus to the new search box afterwards.
        if (modsOpen && !wasOpen) setFocused(modSearch);
        return used;
    }

    private void click() {
        minecraft.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
            net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK,1));
    }

    private void dragTo(double y) {
        double part = (y-topPos-BAR_Y-1-THUMB/2.0)/(barH-2-THUMB);
        scrollTo((int)Math.round(part*menu.lastRow.get()));
    }

    @Override
    public boolean mouseDragged(double x,double y,int button,double dx,double dy) {
        if (draggingBar) {
            dragTo(y);
            return true;
        }
        return super.mouseDragged(x,y,button,dx,dy);
    }

    @Override
    public boolean mouseReleased(double x,double y,int button) {
        if (draggingBar) {
            draggingBar=false;
            return true;
        }
        // Vanilla would treat a release over the tabs or mod list as throwing the held item.
        if (!isQuickCrafting && (overMods(x,y) || tabAt(x,y)!=null)) return true;
        return super.mouseReleased(x,y,button);
    }

    @Override
    public boolean mouseScrolled(double x,double y,double delta) {
        int step = delta>0 ? -1 : 1;
        if (overMods(x,y)) {
            modScroll=Mth.clamp(modScroll+step*3,0,maxModScroll());
            return true;
        }
        if (!isQuickCrafting && in(x,y,leftPos,topPos+BAR_Y,WIDTH,barH)) {
            scrollTo(row+step);
            return true;
        }
        return super.mouseScrolled(x,y,delta);
    }

    @Override
    protected boolean hasClickedOutside(double x,double y,int left,int top,int button) {
        return super.hasClickedOutside(x,y,left,top,button) && !overMods(x,y)
            && !in(x,y,leftPos-TAB_W,topPos,TAB_W,imageHeight);
    }

    @Override
    protected boolean isHovering(int x,int y,int w,int h,double mouseX,double mouseY) {
        return !overMods(mouseX,mouseY) && super.isHovering(x,y,w,h,mouseX,mouseY);
    }

    // ---- drawing

    @Override
    protected void renderBg(GuiGraphics g,float partial,int mouseX,int mouseY) {
        int x=leftPos, y=topPos;
        for (Category category : Category.VALUES) if (category!=group) drawTab(g,category,mouseX,mouseY);
        Theme.panel(g,x,y,WIDTH,imageHeight);
        drawTab(g,group,mouseX,mouseY);

        drawBox(g,search,x+7,y+6,SEARCH_W);
        for (Slot slot : menu.slots) Theme.slot(g,x,y,slot);

        Theme.well(g,x+BAR_X,y+BAR_Y,10,barH);
        int last = menu.lastRow.get();
        int thumb = y+BAR_Y+1+(last==0 ? 0 : Math.min(row,last)*(barH-2-THUMB)/last);
        g.fill(x+BAR_X+1,thumb,x+BAR_X+9,thumb+THUMB,last==0 ? Theme.SHADE : Theme.LIGHT);
        if (last>0) g.fill(x+BAR_X+3,thumb+THUMB/2-1,x+BAR_X+7,thumb+THUMB/2+1,Theme.CYAN);

        // How full the chests are.
        g.fill(x+7,y+fullY,x+183,y+fullY+3,Theme.WELL_EDGE);
        if (stats!=null && stats.total()>0) {
            boolean nearlyFull = stats.used()*10>=stats.total()*9;
            g.fill(x+7,y+fullY,x+7+(int)(176L*stats.used()/stats.total()),y+fullY+3,nearlyFull ? Theme.ORANGE : Theme.CYAN);
        }
    }

    private void drawBox(GuiGraphics g,EditBox box,int x,int y,int w) {
        Theme.well(g,x,y,w,15);
        if (box.isFocused()) g.fill(x+1,y+13,x+w-1,y+14,Theme.CYAN);
        if (!box.getValue().isEmpty()) g.drawString(font,"x",x+w-10,y+3,Theme.MUTED,false);
    }

    private void drawTab(GuiGraphics g,Category category,int mouseX,int mouseY) {
        boolean chosen = category==group;
        int x=leftPos-TAB_W, y=topPos+tabY+category.ordinal()*TAB_H;
        boolean empty = stats!=null && count(category)==0;
        g.fill(x,y,x+TAB_W+(chosen ? 2 : 0),y+TAB_H,Theme.EDGE);
        g.fill(x+1,y+1,x+TAB_W+(chosen ? 2 : 0),y+TAB_H-1,
            chosen ? Theme.FRAME : tabAt(mouseX,mouseY)==category ? Theme.HOVER : Theme.SHADE);
        if (chosen) g.fill(x+1,y+1,x+3,y+TAB_H-1,Theme.ORANGE);
        var icon = ICONS[category.ordinal()];
        if (icon==null) {
            Theme.well(g,x+6,y+3,12,12);
            g.fill(x+11,y+6,x+13,y+12,Theme.CYAN);
            g.fill(x+9,y+8,x+15,y+10,Theme.CYAN);
        } else g.renderItem(new ItemStack(icon),x+4,y+1);
        if (empty && !chosen) {
            g.pose().pushPose();
            g.pose().translate(0,0,200);
            g.fill(x+3,y+1,x+TAB_W-1,y+TAB_H-1,0xb01c2430);
            g.pose().popPose();
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g,int mouseX,int mouseY) {
        int amount = count(group);
        String name = group.label;
        g.drawString(font,name,8,25,Theme.TEXT,false);
        if (stats==null) return;
        String detail = amount==0 ? "none" : Theme.compact(amount);
        g.drawString(font,detail,8+font.width(name)+5,25,amount==0 ? Theme.ORANGE : Theme.MUTED,false);
    }

    private void drawMods(GuiGraphics g,int mouseX,int mouseY,float partial) {
        int x=modsX(), y=topPos;
        g.pose().pushPose();
        g.pose().translate(0,0,300);
        Theme.panel(g,x,y,MODS_W,imageHeight);
        g.drawString(font,"Filter by mod",x+6,y+6,Theme.TEXT,false);
        drawBox(g,modSearch,x+5,y+18,MODS_W-10);
        modSearch.render(g,mouseX,mouseY,partial);
        var hovered = modAt(mouseX,mouseY);
        if (mods.isEmpty()) g.drawString(font,"No mods found",x+8,y+MODS_Y+4,Theme.MUTED,false);
        for (int i=0; i<modRows() && i+modScroll<mods.size(); i++) {
            var entry = mods.get(i+modScroll);
            int top=y+MODS_Y+i*MODS_ROW;
            boolean chosen = entry.id().equals(mod);
            if (chosen || entry==hovered) g.fill(x+4,top,x+MODS_W-6,top+MODS_ROW,chosen ? Theme.WELL : Theme.HOVER);
            if (chosen) g.fill(x+4,top,x+6,top+MODS_ROW,Theme.ORANGE);
            String number = Theme.compact(entry.count());
            int right=x+MODS_W-9-font.width(number);
            g.drawString(font,number,right,top+2,Theme.MUTED,false);
            g.drawString(font,Theme.fit(font,entry.name(),right-x-13),x+9,top+2,chosen ? Theme.ORANGE : Theme.TEXT,false);
        }
        if (maxModScroll()>0) {
            int track=modRows()*MODS_ROW, size=Math.max(10,track*modRows()/mods.size());
            int top=y+MODS_Y+(track-size)*modScroll/maxModScroll();
            g.fill(x+MODS_W-5,y+MODS_Y,x+MODS_W-3,y+MODS_Y+track,Theme.WELL_EDGE);
            g.fill(x+MODS_W-5,top,x+MODS_W-3,top+size,Theme.CYAN);
        }
        g.pose().popPose();
    }

    private void tip(GuiGraphics g,int x,int y,String... lines) {
        List<Component> text = new ArrayList<>();
        for (int i=0; i<lines.length; i++) {
            int color = (i==0 ? Theme.TEXT : Theme.MUTED)&0xffffff;
            text.add(Component.literal(lines[i]).withStyle(style -> style.withColor(color)));
        }
        g.renderComponentTooltip(font,text,x,y);
    }

    @Override
    public void render(GuiGraphics g,int x,int y,float partial) {
        renderBackground(g);
        super.render(g,x,y,partial);
        if (modsOpen) drawMods(g,x,y,partial);
        renderTooltip(g,x,y);
        if (!menu.getCarried().isEmpty()) return;
        var tab = tabAt(x,y);
        if (tab!=null) {
            String unit = tab==Category.FREE ? " slots" : " items";
            tip(g,x,y,tab.label+(stats==null ? "" : " ("+String.format(Locale.ROOT,"%,d",count(tab))+unit+")"),tab.description);
        } else if (overMods(x,y)) {
            var entry = modAt(x,y);
            if (entry!=null && !entry.id().isEmpty()) tip(g,x,y,entry.name(),String.format(Locale.ROOT,"%,d items",entry.count()));
        } else if (modButton.isMouseOver(x,y)) {
            if (mod.isEmpty()) tip(g,x,y,"Filter by mod");
            else tip(g,x,y,MultiChest.modName(mod),"Right-click to clear");
        } else if (stats!=null && in(x,y,leftPos+7,topPos+fullY-1,176,5)) {
            tip(g,x,y,String.format(Locale.ROOT,"%,d of %,d slots used",stats.used(),stats.total()));
        }
    }
}
