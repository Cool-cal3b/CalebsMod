package com.calebsmod.multichest;

import com.mojang.logging.LogUtils;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.registries.ForgeRegistries;

final class TransferAudit {
    private static final Path FILE = Path.of("logs", "multichest.log");
    private static final long LIMIT = 5L * 1024 * 1024;
    private static long retryAt;

    private static String describe(ItemStack stack) {
        if (stack.isEmpty()) return "-";
        String tag = stack.hasTag() ? "#" + Integer.toHexString(stack.getTag().hashCode()) : "";
        return ForgeRegistries.ITEMS.getKey(stack.getItem()) + tag + "x" + stack.getCount();
    }

    private static void capture(Map<String,String> state, String prefix, Container inventory) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack stack = inventory.getItem(i);
            if (!stack.isEmpty()) state.put(prefix + "[" + i + "]", describe(stack));
        }
    }

    private static Map<String,String> snapshot(net.minecraft.world.inventory.AbstractContainerMenu menu, ServerPlayer player) {
        Map<String,String> state = new LinkedHashMap<>();
        var network = menu instanceof StorageMenu storage ? storage.network : ((Workbench)menu).network;
        if (menu instanceof Workbench) capture(state,"grid",menu.getSlot(1).container);
        for (Container chest : network) {
            String pos = ((BlockEntity) chest).getBlockPos().toShortString().replace(" ", "");
            capture(state, pos, chest);
        }
        capture(state, "player", player.getInventory());
        state.put("cursor", describe(menu.getCarried()));
        return state;
    }

    // Compare within one server action so other players and hoppers aren't attributed to this player.
    static void track(net.minecraft.world.inventory.AbstractContainerMenu menu, ServerPlayer player, String action, Runnable change) {
        if (System.currentTimeMillis() < retryAt) {
            change.run();
            return;
        }
        Map<String,String> before;
        try {
            before = snapshot(menu, player);
        } catch (RuntimeException error) {
            failed(error);
            change.run();
            return;
        }
        boolean completed = false;
        try {
            change.run();
            completed = true;
        } finally {
            try {
                var after = snapshot(menu, player);
                var delta = new StringBuilder();
                after.forEach((slot, value) -> {
                    String old = before.remove(slot);
                    if (!value.equals(old)) delta.append(" ").append(slot).append("=")
                        .append(old == null ? "-" : old).append("->").append(value);
                });
                before.forEach((slot, old) -> delta.append(" ").append(slot).append("=").append(old).append("->-"));
                if (!completed || !delta.isEmpty()) {
                    append(Instant.now() + " " + player.getGameProfile().getName() + "/" + player.getUUID()
                        + " " + player.level().dimension().location() + " terminal=" + (menu instanceof StorageMenu storage ? storage.origin : ((Workbench)menu).origin).toShortString()
                        + " " + action + (completed ? "" : " FAILED") + delta + "\n");
                }
            } catch (Exception error) {
                failed(error);
            }
        }
    }

    private static void failed(Exception error) {
        retryAt = System.currentTimeMillis() + 60000;
        LogUtils.getLogger().warn("Multi-Chest audit unavailable, retrying in one minute", error);
    }

    private static void append(String line) throws java.io.IOException {
        Files.createDirectories(FILE.getParent());
        if (Files.exists(FILE) && Files.size(FILE) + line.length() >= LIMIT) {
            for (int i = 3; i >= 1; i--) {
                Path source = i == 1 ? FILE : Path.of(FILE + "." + (i-1));
                if (Files.exists(source)) Files.move(source, Path.of(FILE + "." + i), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.writeString(FILE, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
