/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.settings.*;
import dg4l.chestutils.ChestUtils;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityTypes;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

public class ChestStealer extends ContainerModule {
    private static final int PLAYER_SLOTS = 36;

    private final Setting<List<Item>> stealItems = sgGeneral.add(new ItemListSetting.Builder()
        .name("items")
        .description("Items you need.")
        .build()
    );

    private final Setting<Integer> stealAmount = sgGeneral.add(new IntSetting.Builder()
        .name("amount")
        .description("Stop taking an item once you carry at least this many. Only whole stacks are taken. 0 takes everything.")
        .defaultValue(0)
        .min(0)
        .sliderMax(576)
        .build()
    );

    private final Setting<Integer> delay = sgGeneral.add(new IntSetting.Builder()
        .name("delay")
        .description("Delay between taking each stack, in ticks. 0 takes everything at once.")
        .defaultValue(0)
        .min(0)
        .sliderMax(10)
        .build()
    );

    private final Setting<Boolean> notify = sgGeneral.add(new BoolSetting.Builder()
        .name("notify")
        .description("Tells you in chat when it takes something.")
        .defaultValue(true)
        .build()
    );

    // Slots left to take from the open container
    private final Deque<Integer> toSteal = new ArrayDeque<>();
    private int timer;

    public ChestStealer() {
        super(ChestUtils.CATEGORY, "chest-stealer", "Takes the items you need from all containers in reach, without opening their screens.",
            60, BlockEntityTypes.CHEST, BlockEntityTypes.BARREL, BlockEntityTypes.SHULKER_BOX);
    }

    /** Whether this module is on and wants the item. */
    public boolean steals(Item item) {
        return isActive() && stealItems.get().contains(item);
    }

    @Override
    protected boolean hasWork(List<ItemStack> contents) {
        return !findWanted(contents).isEmpty();
    }

    @Override
    protected void process(SilentContainers.Session session) {
        toSteal.clear();
        toSteal.addAll(findWanted(session.items));
        if (notify.get()) info("Taking (highlight)%d(default) stack%s from %s.", toSteal.size(), toSteal.size() == 1 ? "" : "s", session.key.toShortString());

        timer = 0;
        tickSession(session);
    }

    @Override
    protected void tickSession(SilentContainers.Session session) {
        if (timer-- > 0) return;

        Integer slot;
        while ((slot = toSteal.poll()) != null) {
            session.click(slot, 0, ContainerInput.QUICK_MOVE);
            if (delay.get() > 0) break;
        }

        timer = delay.get() - 1;
        if (toSteal.isEmpty()) finish(session);
    }

    /** Slots with items you need, limited to what fits in your inventory. */
    private List<Integer> findWanted(List<ItemStack> items) {
        List<Integer> slots = new ArrayList<>();
        List<ItemStack> inventory = new ArrayList<>(PLAYER_SLOTS);
        for (int i = 0; i < PLAYER_SLOTS; i++) inventory.add(mc.player.getInventory().getItem(i).copy());

        for (int slot = 0; slot < items.size(); slot++) {
            ItemStack stack = items.get(slot);
            if (stack.isEmpty() || !stealItems.get().contains(stack.getItem())) continue;

            if (stealAmount.get() > 0) {
                int have = 0;
                for (ItemStack s : inventory) if (s.is(stack.getItem())) have += s.getCount();
                if (have >= stealAmount.get()) continue;
            }

            if (insert(inventory, stack.copy())) slots.add(slot);
        }

        return slots;
    }

    /** Simulates shift clicking, returns whether anything fit. */
    private boolean insert(List<ItemStack> inventory, ItemStack stack) {
        int before = stack.getCount();

        for (ItemStack s : inventory) {
            if (stack.isEmpty()) return true;
            if (s.isEmpty() || !ItemStack.isSameItemSameComponents(s, stack)) continue;
            int moved = Math.min(stack.getCount(), s.getMaxStackSize() - s.getCount());
            if (moved <= 0) continue;
            s.grow(moved);
            stack.shrink(moved);
        }
        if (stack.isEmpty()) return true;

        for (int i = 0; i < inventory.size(); i++) {
            if (!inventory.get(i).isEmpty()) continue;
            inventory.set(i, stack);
            return true;
        }
        return stack.getCount() < before;
    }
}

