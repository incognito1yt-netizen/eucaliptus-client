package com.eucaliptus.client.module.modules.misc.builder;

import com.eucaliptus.client.util.LitematicSchematic;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;

/**
 * What the inventory can build with, and the "Give Materials" button that hands over the rest of the
 * order when the server allows it.
 */
public class BuilderMaterials {
    private final BuilderContext ctx;

    public BuilderMaterials(BuilderContext ctx) {
        this.ctx = ctx;
    }

    /** Which block types the inventory can place right now; recomputed once per tick. */
    public void refreshCarried() {
        ctx.carried.clear();
        ctx.selectable.clear();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = ctx.mc.player.getInventory().getStack(i);
            if (stack.isEmpty() || stack.getItem() == Items.AIR) continue;
            ctx.carried.add(stack.getItem());
            if (i < 9) ctx.selectable.add(stack.getItem());
        }
    }

    /**
     * Whether the hotbar can put this type in the hand straight away. Owning it in slot twenty is not
     * enough for that: no client selects past the ninth slot, so a stack parked in the main inventory
     * needs {@link BuilderPlacer#swapIntoBar} first, and treating it as directly selectable is what froze the
     * module on a slot it could never pick up.
     */
    public boolean canHold(Item item) {
        return item != null && item != Items.AIR && ctx.selectable.contains(item);
    }

    /**
     * True only when the block is actually in the hand right now. A hotbar change is instant, a
     * swap with the main inventory is confirmed by the server a tick later, so the caller simply
     * retries and never places the wrong block with the item that was held before.
     */
    public boolean handHolds(Item item) {
        if (ctx.mc.player.getMainHandStack().getItem() == item) return true;

        int slot = ctx.findSlot(item);
        if (slot == -1) return false;

        ctx.selectSlot(slot);
        return ctx.mc.player.getMainHandStack().getItem() == item;
    }

    /**
     * One line naming what the inventory cannot place yet. The item list is built from the whole
     * plan, not from the current batch, because the batch rotates through block types every tick
     * and reporting per batch turns into spam.
     */
    public void reportMissingMaterial() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        LinkedHashSet<String> offBar = new LinkedHashSet<>();
        int extra = 0;
        for (LitematicSchematic.Entry entry : ctx.plan) {
            BlockPos pos = entry.pos();
            if (ctx.done.contains(pos) || ctx.givenUp.contains(pos)) continue;
            Item item = entry.state().getBlock().asItem();
            if (item == Items.AIR || canHold(item)) continue;

            if (ctx.carried.contains(item)) {
                offBar.add(ctx.itemName(item));
            } else if (names.size() < 5) {
                names.add(ctx.itemName(item));
            } else {
                extra++;
            }
        }
        if (names.isEmpty() && offBar.isEmpty()) return;

        StringBuilder message = new StringBuilder();
        if (!names.isEmpty()) {
            message.append("Brakuje materialu: ").append(String.join(", ", names));
            if (extra > 0) message.append(" +").append(extra).append(" innych");
        }
        // A different complaint, a different fix: the copy has these blocks, they are simply parked
        // past the ninth slot. The batch swaps them down by itself now, so this line is a notice
        // about what is moving rather than a request for the player to do it.
        if (!offBar.isEmpty()) {
            if (message.length() > 0) message.append(" | ");
            message.append("poza paskiem, zamieniam na niego: ").append(String.join(", ", offBar));
        }
        ctx.diagnostics.reportStall("material", message.toString());
    }

    /**
     * Whether the player may receive items at all. Singleplayer always can, because the give runs
     * inside the integrated server; a multiplayer server filters the command tree it syncs by the
     * player's permission level, so the /give node being absent means the player is not op.
     */
    public boolean canGiveMaterials() {
        if (ctx.mc.player == null || ctx.mc.world == null) return false;
        if (ctx.mc.isInSingleplayer()) return true;
        try {
            return ctx.mc.player.networkHandler.getCommandDispatcher().getRoot().getChild("give") != null;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Puts the whole remaining order on the player: every pending block of the plan the inventory
     * does not already hold, counted per block type. Runs on the client thread (the GUI calls it),
     * so the singleplayer branch only hands the work to the server thread.
     */
    public void giveMaterials() {
        if (ctx.mc.player == null || ctx.mc.world == null) return;
        if (ctx.plan.isEmpty() && !(ctx.planner.prepareSchematic() && ctx.planner.preparePlan())) {
            ctx.info("Najpierw wczytaj schemat");
            return;
        }

        Map<Item, Integer> have = new HashMap<>();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = ctx.mc.player.getInventory().getStack(i);
            if (!stack.isEmpty()) have.merge(stack.getItem(), stack.getCount(), Integer::sum);
        }

        Map<Item, Integer> wanted = new LinkedHashMap<>();
        for (LitematicSchematic.Entry entry : ctx.plan) {
            BlockPos pos = entry.pos();
            if (ctx.done.contains(pos) || ctx.givenUp.contains(pos)) continue;
            Item item = entry.state().getBlock().asItem();
            if (item == Items.AIR) continue;
            wanted.merge(item, 1, Integer::sum);
        }

        Map<Item, Integer> needed = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> entry : wanted.entrySet()) {
            int shortBy = entry.getValue() - have.getOrDefault(entry.getKey(), 0);
            if (shortBy > 0) needed.put(entry.getKey(), shortBy);
        }

        if (needed.isEmpty()) {
            ctx.info("Wszystkie materialy sa w ekwipunku");
            return;
        }

        int pieces = 0;
        for (int count : needed.values()) pieces += count;

        IntegratedServer server = ctx.mc.isInSingleplayer() ? ctx.mc.getServer() : null;
        if (server != null) {
            UUID uuid = ctx.mc.player.getUuid();
            // Non-blocking on purpose: executeSync parks the client thread until the server thread
            // picks the job up, and a busy server thread is exactly the freeze being guarded here.
            server.execute(() -> {
                ServerPlayerEntity target = server.getPlayerManager().getPlayer(uuid);
                if (target == null) return;

                int bar = 0;
                for (Map.Entry<Item, Integer> entry : needed.entrySet()) {
                    int left = entry.getValue();
                    int stackSize = Math.max(1, entry.getKey().getMaxCount());

                    // The first stack of every type goes into the hotbar, into a slot that is already
                    // empty - the builder can only select slots nought through eight, so a pile of
                    // materials parked in the main inventory is a pile it cannot build with.
                    while (bar < 9 && !target.getInventory().getStack(bar).isEmpty()) bar++;
                    if (bar < 9 && left > 0) {
                        int size = Math.min(stackSize, left);
                        target.getInventory().setStack(bar, new ItemStack(entry.getKey(), size));
                        left -= size;
                        bar++;
                    }

                    // One full stack at a time: giveOrDropStack refuses more than the stack size and
                    // a farm order is usually far above it. Anything that does not fit is dropped.
                    while (left > 0) {
                        int size = Math.min(stackSize, left);
                        target.giveOrDropStack(new ItemStack(entry.getKey(), size));
                        left -= size;
                    }
                }
                target.playerScreenHandler.sendContentUpdates();
            });
        } else {
            for (Map.Entry<Item, Integer> entry : needed.entrySet()) {
                ctx.mc.player.networkHandler.sendChatCommand(
                        "give @s " + Registries.ITEM.getId(entry.getKey()) + " " + entry.getValue());
            }
        }

        refreshCarried();
        ctx.info("Dano " + needed.size() + " materialow (" + pieces + " blokow)");
    }
}
