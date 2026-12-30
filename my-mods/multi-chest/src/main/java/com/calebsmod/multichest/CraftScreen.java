package com.calebsmod.multichest;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

class CraftScreen extends AbstractContainerScreen<Workbench> {


    CraftScreen(Workbench menu,Inventory inventory,Component title) {
        super(menu,inventory,title);
    }

    static void receive(MultiChest.Contents msg) {
        var player = Minecraft.getInstance().player;
        if (player == null || !(player.containerMenu instanceof Workbench menu)
            || menu.containerId!=msg.window()) return;
        msg.items().forEach((i,stack) -> {
            if (stack.isEmpty()) menu.hints.remove(i);
            else {
                var inventory = new SimpleContainer(stack);
                menu.hints.put(i,new Slot(inventory,0,-10000,-10000));
            }
        });
    }

    protected void init() {
        super.init();
        addRenderableWidget(new Theme.FlatButton(leftPos+110,topPos+61,58,15,"< Storage",
            () -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId,0)));
    }

    protected void renderBg(GuiGraphics graphics,float partial,int mouseX,int mouseY) {
        int x=leftPos,y=topPos;
        Theme.panel(graphics,x,y,imageWidth,imageHeight);
        for (var slot : menu.slots) Theme.slot(graphics,x,y,slot);
        var result = menu.getSlot(0);
        graphics.renderOutline(x+result.x-3,y+result.y-3,22,22,Theme.ORANGE);
        // Arrow from the grid to the result.
        graphics.fill(x+92,y+42,x+106,y+44,Theme.CYAN);
        for (int i=0; i<5; i++) graphics.fill(x+106+i,y+38+i,x+107+i,y+48-i,Theme.CYAN);
    }

    protected void renderLabels(GuiGraphics graphics,int x,int y) {
        graphics.drawString(font,"Crafting",29,6,Theme.TEXT,false);
        graphics.drawString(font,playerInventoryTitle,8,72,Theme.MUTED,false);
    }

    public void render(GuiGraphics graphics,int x,int y,float partial) {
        renderBackground(graphics);
        super.render(graphics,x,y,partial);
        renderTooltip(graphics,x,y);
    }
}
