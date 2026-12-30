package com.calebsmod.multichest;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;

/** Colors and shapes shared by both screens, taken from the terminal block's own texture. */
final class Theme {
    static final int EDGE=0xff0b1018, FRAME=0xff2c3644, LIGHT=0xff4b596b, SHADE=0xff1c2430;
    static final int WELL=0xff101a28, WELL_EDGE=0xff0a111b, HOVER=0xff3a4759;
    static final int CYAN=0xff27e8ef, ORANGE=0xffe0692e, TEXT=0xffe6edf5, MUTED=0xff8fa0b3, FAINT=0xff5d6c7e;

    private Theme() {}

    static void panel(GuiGraphics g,int x,int y,int w,int h) {
        g.fill(x+1,y,x+w-1,y+h,EDGE);
        g.fill(x,y+1,x+w,y+h-1,EDGE);
        g.fill(x+1,y+1,x+w-1,y+h-1,LIGHT);
        g.fill(x+2,y+2,x+w-1,y+h-1,SHADE);
        g.fill(x+2,y+2,x+w-2,y+h-2,FRAME);
    }

    static void well(GuiGraphics g,int x,int y,int w,int h) {
        g.fill(x,y,x+w,y+h,LIGHT);
        g.fill(x,y,x+w-1,y+h-1,WELL_EDGE);
        g.fill(x+1,y+1,x+w-1,y+h-1,WELL);
    }

    static void slot(GuiGraphics g,int left,int top,Slot slot) {
        well(g,left+slot.x-1,top+slot.y-1,18,18);
    }

    static String fit(Font font,String text,int width) {
        return font.width(text)<=width ? text : font.plainSubstrByWidth(text,width-font.width("..."))+"...";
    }

    static String compact(int count) {
        if (count<1000) return Integer.toString(count);
        if (count<10000) return count/1000+"."+count%1000/100+"k";
        return count<1000000 ? count/1000+"k" : count/1000000+"m";
    }

    static class FlatButton extends Button {
        boolean highlighted;
        String arrow = "";

        FlatButton(int x,int y,int w,int h,String text,Runnable press) {
            super(x,y,w,h,Component.literal(text),button -> press.run(),DEFAULT_NARRATION);
        }

        @Override
        protected void renderWidget(GuiGraphics g,int mouseX,int mouseY,float partial) {
            int x=getX(), y=getY();
            var font = Minecraft.getInstance().font;
            boolean lit = isHoveredOrFocused();
            g.fill(x,y,x+width,y+height,EDGE);
            g.fill(x+1,y+1,x+width-1,y+height-1,LIGHT);
            g.fill(x+1,y+2,x+width-1,y+height-1,lit ? HOVER : SHADE);
            if (highlighted) g.fill(x+1,y+height-2,x+width-1,y+height-1,ORANGE);
            int space = arrow.isEmpty() ? width : width-9;
            String label = fit(font,getMessage().getString(),space-6);
            g.drawString(font,arrow,x+width-9,y+(height-7)/2,lit ? CYAN : MUTED,false);
            g.drawString(font,label,x+(space-font.width(label))/2,y+(height-7)/2,highlighted ? ORANGE : lit ? CYAN : TEXT,false);
        }
    }
}
