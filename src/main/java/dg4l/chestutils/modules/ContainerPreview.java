/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import dg4l.chestutils.ChestUtils;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.BlockEntityTypes;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ContainerPreview extends Module implements SilentContainers.Handler {
    private static final long MIN_REQUEST_INTERVAL = 250;

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgRender = settings.createGroup("Render");

    // General

    private final Setting<List<BlockEntityType<?>>> containers = sgGeneral.add(new StorageBlockListSetting.Builder()
        .name("containers")
        .description("Which containers to preview. Previewing a trapped chest triggers its redstone. Blocks without a storage screen are ignored.")
        .defaultValue(BlockEntityTypes.CHEST, BlockEntityTypes.BARREL, BlockEntityTypes.SHULKER_BOX, BlockEntityTypes.ENDER_CHEST)
        .build()
    );

    private final Setting<Keybind> key = sgGeneral.add(new KeybindSetting.Builder()
        .name("hold-key")
        .description("Only preview while this is held. Leave unbound to always preview.")
        .defaultValue(Keybind.none())
        .build()
    );

    private final Setting<Integer> hoverDelay = sgGeneral.add(new IntSetting.Builder()
        .name("hover-delay")
        .description("How long you have to look at a container before it is requested, in ticks.")
        .defaultValue(4)
        .min(0)
        .sliderMax(20)
        .build()
    );

    private final Setting<Integer> refresh = sgGeneral.add(new IntSetting.Builder()
        .name("refresh")
        .description("Request the contents again when they are older than this many seconds. 0 never refreshes.")
        .defaultValue(10)
        .min(0)
        .sliderMax(60)
        .build()
    );

    public final Setting<Boolean> hideOpening = sgGeneral.add(new BoolSetting.Builder()
        .name("hide-opening")
        .description("Hides the lid animation and sound of previews, Chest Stealer and Chest Dropper on your side. Other players still see and hear them.")
        .defaultValue(true)
        .build()
    );

    // Render

    private final Setting<Double> scale = sgRender.add(new DoubleSetting.Builder()
        .name("scale")
        .description("Scale of the preview.")
        .defaultValue(1)
        .min(0.25)
        .sliderRange(0.25, 2)
        .build()
    );

    private final Setting<Integer> offsetX = sgRender.add(new IntSetting.Builder()
        .name("x-offset")
        .description("Distance from the crosshair to the left edge of the preview.")
        .defaultValue(16)
        .sliderRange(-300, 300)
        .build()
    );

    private final Setting<Integer> offsetY = sgRender.add(new IntSetting.Builder()
        .name("y-offset")
        .description("Vertical distance from the crosshair to the center of the preview.")
        .defaultValue(0)
        .sliderRange(-200, 200)
        .build()
    );

    private final Setting<SettingColor> background = sgRender.add(new ColorSetting.Builder()
        .name("background")
        .description("Background color.")
        .defaultValue(new SettingColor(16, 16, 20, 200))
        .build()
    );

    private final Setting<SettingColor> slotColor = sgRender.add(new ColorSetting.Builder()
        .name("slots")
        .description("Color of the slots.")
        .defaultValue(new SettingColor(255, 255, 255, 25))
        .build()
    );

    /** items is null if the server didn't open it (blocked, locked, protected). */
    private record Preview(Component title, int columns, List<ItemStack> items, long time) {
    }

    private final Map<BlockPos, Preview> previews = new HashMap<>();
    private ClientLevel level;
    private long lastRequest;

    private BlockPos hovered;
    private int hoveredTicks;

    public ContainerPreview() {
        super(ChestUtils.CATEGORY, "container-preview", "Shows what's inside the container you're looking at without opening its screen.");
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        reset();
    }

    private void reset() {
        previews.clear();
        hovered = null;
    }

    /** Called for every silently opened container. The list keeps getting updated by the server's replies. */
    public void remember(SilentContainers.Session session) {
        if (!isActive()) return;
        int size = session.items.size();
        int columns = session.type == MenuType.GENERIC_3x3 ? 3 : Math.clamp(size, 1, 9);
        previews.put(session.key, new Preview(session.title, columns, size > 0 ? session.items : null, System.currentTimeMillis()));
    }

    public void forget(BlockPos key) {
        previews.remove(key);
    }

    // Requesting

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (!Utils.canUpdate()) return;
        if (level != mc.level) {
            level = mc.level;
            reset();
        }

        BlockHitResult hit = getTarget();
        BlockPos target = hit == null ? null : SilentContainers.getKey(hit.getBlockPos());

        if (target == null || !target.equals(hovered)) {
            hovered = target;
            hoveredTicks = 0;
        } else hoveredTicks++;

        if (target == null || hoveredTicks < hoverDelay.get() || !canRequest()) return;

        // Containers that wouldn't open are always retried eventually
        if (isOutdated(target, refresh.get(), 10)) {
            lastRequest = System.currentTimeMillis();
            SilentContainers.request(hit, this);
        }
    }

    private boolean canRequest() {
        return System.currentTimeMillis() - lastRequest >= MIN_REQUEST_INTERVAL && SilentContainers.canRequest();
    }

    private boolean isOutdated(BlockPos key, int maxAge, int refusedMaxAge) {
        Preview preview = previews.get(key);
        if (preview == null) return true;
        if (maxAge == 0) maxAge = preview.items == null ? refusedMaxAge : 0;
        return maxAge != 0 && System.currentTimeMillis() - preview.time >= maxAge * 1000L;
    }

    private BlockHitResult getTarget() {
        if (key.get().isSet() && !key.get().isPressed()) return null;
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return null;

        BlockEntity be = mc.level.getBlockEntity(hit.getBlockPos());
        return be != null && isPreviewable(be) ? hit : null;
    }

    private boolean isPreviewable(BlockEntity be) {
        return containers.get().contains(be.getType()) && SilentContainers.isOpenable(be);
    }

    @Override
    public void onRefused(BlockPos key) {
        if (isActive()) previews.put(key, new Preview(null, 0, null, System.currentTimeMillis()));
    }

    @Override
    public void onOpened(SilentContainers.Session session) {
        session.close(); // Already remembered
    }

    // Rendering

    @EventHandler
    private void onRender2D(Render2DEvent event) {
        if (!Utils.canUpdate() || hovered == null || mc.gui.screen() != null) return;
        if (mc.gameRenderer.gameRenderState().guiRenderState.isHudHidden) return;

        Preview preview = previews.get(hovered);
        if (preview == null || preview.items == null) return;

        int rows = (preview.items.size() + preview.columns - 1) / preview.columns;
        int width = Math.max(preview.columns * 18, mc.font.width(preview.title)) + 8;
        int height = rows * 18 + 19;

        float s = scale.get().floatValue();
        double x = event.screenWidth / 2.0 + offsetX.get();
        double y = event.screenHeight / 2.0 + offsetY.get() - height * s / 2;
        x = Math.max(0, Math.min(x, event.screenWidth - width * s));
        y = Math.max(0, Math.min(y, event.screenHeight - height * s));

        GuiGraphicsExtractor graphics = event.graphics;
        graphics.pose().pushMatrix();
        graphics.pose().translate((int) x, (int) y);
        graphics.pose().scale(s, s);

        graphics.fill(0, 0, width, height, background.get().getPacked());
        graphics.text(mc.font, preview.title, 4, 4, 0xFFFFFFFF, true);

        for (int i = 0; i < preview.items.size(); i++) {
            int slotX = 4 + i % preview.columns * 18, slotY = 15 + i / preview.columns * 18;
            graphics.fill(slotX, slotY, slotX + 17, slotY + 17, slotColor.get().getPacked());

            ItemStack stack = preview.items.get(i);
            if (stack.isEmpty()) continue;
            graphics.item(stack, slotX, slotY);
            graphics.itemDecorations(mc.font, stack, slotX, slotY);
        }

        graphics.pose().popMatrix();
    }
}

