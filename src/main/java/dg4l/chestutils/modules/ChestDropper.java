/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.settings.*;
import dg4l.chestutils.ChestUtils;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.misc.InventoryTweaks;
import meteordevelopment.meteorclient.utils.misc.ListMode;
import meteordevelopment.meteorclient.utils.player.Rotations;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntityTypes;

import java.util.List;

public class ChestDropper extends ContainerModule {
    private static final int AIM_TIMEOUT = 20;

    private final Setting<ListMode> filter = sgGeneral.add(new EnumSetting.Builder<ListMode>()
        .name("filter")
        .description("Whitelist only drops the items below, Blacklist drops everything else.")
        .defaultValue(ListMode.Blacklist)
        .build()
    );

    private final Setting<List<Item>> items = sgGeneral.add(new ItemListSetting.Builder()
        .name("items")
        .description("Items for the filter. The protected items of Inventory Tweaks and the items of an active Chest Stealer are never dropped either.")
        .build()
    );

    private final Setting<Boolean> requireTarget = sgGeneral.add(new BoolSetting.Builder()
        .name("require-target")
        .description("Only drops items when a fire, lava or cactus block is in range that they can be thrown into.")
        .defaultValue(false)
        .build()
    );

    private final Setting<Boolean> dropIntoFire = sgGeneral.add(new BoolSetting.Builder()
        .name("drop-into-fire")
        .description("Aims dropped items at the closest fire, lava or cactus block, if one is in range. Cactus is preferred.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> fireRange = sgGeneral.add(new IntSetting.Builder()
        .name("fire-range")
        .description("How far away to look for fire, lava or cactus blocks.")
        .defaultValue(4)
        .range(1, 6)
        .sliderRange(1, 6)
        .visible(() -> dropIntoFire.get() || requireTarget.get())
        .build()
    );

    private final Setting<Boolean> dropBackwards = sgGeneral.add(new BoolSetting.Builder()
        .name("drop-backwards")
        .description("Drop items behind you.")
        .defaultValue(false)
        .build()
    );

    private final FireAim fireAim = new FireAim();
    private int aimTicks;

    public ChestDropper() {
        super(ChestUtils.CATEGORY, "chest-dropper", "Instantly throws the contents of all containers in reach on the ground, without opening their screens.",
            0, BlockEntityTypes.CHEST, BlockEntityTypes.TRAPPED_CHEST, BlockEntityTypes.BARREL, BlockEntityTypes.SHULKER_BOX);
    }

    @Override
    protected boolean hasWork(List<ItemStack> contents) {
        return contents.stream().anyMatch(this::shouldDrop);
    }

    private boolean shouldDrop(ItemStack stack) {
        return !stack.isEmpty()
            && filter.get().allows(items.get().contains(stack.getItem()))
            && !isProtected(stack.getItem())
            && !Modules.get().get(ChestStealer.class).steals(stack.getItem());
    }

    /** Whether Inventory Tweaks protects the item. Looked up by name because regular Meteor doesn't have the drop whitelist. */
    private boolean isProtected(Item item) {
        InventoryTweaks tweaks = Modules.get().get(InventoryTweaks.class);
        return contains(tweaks, "drop-whitelist", item) || (tweaks.isActive() && contains(tweaks, "anti-drop-items", item));
    }

    private static boolean contains(InventoryTweaks tweaks, String setting, Item item) {
        Setting<?> s = tweaks.settings.get(setting);
        return s != null && s.get() instanceof List<?> list && list.contains(item);
    }

    @Override
    public void onActivate() {
        super.onActivate();
        fireAim.reset();
    }

    @Override
    public void onDeactivate() {
        super.onDeactivate();
        fireAim.reset();
    }

    @Override
    protected boolean canRun() {
        return !requireTarget.get() || fireAim.aim(fireRange.get());
    }

    @Override
    protected void process(SilentContainers.Session session) {
        aimTicks = 0;

        boolean hasTarget = (requireTarget.get() || dropIntoFire.get()) && fireAim.aim(fireRange.get());
        if (requireTarget.get() && !hasTarget) {
            // The target disappeared between opening the container and now.
            finish(session);
            return;
        }

        // Runs right away unless it has to rotate.
        Runnable drop = () -> {
            if (!session.isOpen()) return;

            for (int i = 0; i < session.items.size(); i++) {
                if (shouldDrop(session.items.get(i))) session.click(i, 1, ContainerInput.THROW);
            }
            finish(session);
        };

        if (dropIntoFire.get() && hasTarget) Rotations.rotate(fireAim.yaw, fireAim.pitch, drop);
        else if (dropBackwards.get()) Rotations.rotate(mc.player.getYRot() - 180, mc.player.getXRot(), drop);
        else drop.run();
    }

    @Override
    protected void tickSession(SilentContainers.Session session) {
        // The rotation may never run if something else clears it
        if (++aimTicks > AIM_TIMEOUT) finish(session);
    }
}

