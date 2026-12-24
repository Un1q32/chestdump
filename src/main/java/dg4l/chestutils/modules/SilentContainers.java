/*
 * This file is part of the Meteor Client distribution (https://github.com/MeteorDevelopment/meteor-client).
 * Copyright (c) Meteor Development.
 */

package dg4l.chestutils.modules;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.packets.PacketEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.mixininterface.IMultiPlayerGameMode;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.PreInit;
import meteordevelopment.meteorclient.utils.Utils;
import meteordevelopment.meteorclient.utils.world.BlockUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/**
 * Opens containers on the server without showing their screen, one at a time. Main thread only.
 * The handle* packet hooks are called from ClientPacketListenerMixin and return true to swallow the packet.
 */
public class SilentContainers {
    private static final int PLAYER_SLOTS = 36;
    private static final long REPLY_TIMEOUT = 3000;
    private static final long ACKED_TIMEOUT = 500;
    private static final long INTERACT_COOLDOWN = 750;

    public interface Handler {
        /** The container is open. Has to call {@link Session#close()}, now or later. */
        void onOpened(Session session);

        /** The server didn't open it, for example because it's blocked, locked or protected. */
        void onRefused(BlockPos key);
    }

    public static class Session {
        /** See {@link #getKey(BlockPos)} */
        public final BlockPos key;
        public Component title;
        public MenuType<?> type;
        /** Contents without the player inventory. Null until opened, keeps getting updated shortly after closing. */
        public List<ItemStack> items;

        private final Handler handler;
        private final long sentAt = System.currentTimeMillis();
        private int sequence = -1;
        private long ackedAt;
        private int id = -1;
        private int state;
        private boolean closed;

        private Session(BlockPos key, Handler handler) {
            this.key = key;
            this.handler = handler;
        }

        public boolean isOpen() {
            return current == this && items != null && !closed;
        }

        /** False for menus where taking items could mean clicking buttons, servers can open anything when you click a container. */
        public boolean isStorage() {
            return type == MenuType.GENERIC_9x3 || type == MenuType.GENERIC_9x6 || type == MenuType.SHULKER_BOX
                || type == MenuType.GENERIC_3x3 || type == MenuType.HOPPER;
        }

        public void click(int slot, int button, ContainerInput input) {
            if (!isOpen()) return;
            // No predicted changes, so the server sends back every slot that changed
            send(new ServerboundContainerClickPacket(id, state, (short) slot, (byte) button, input, new Int2ObjectOpenHashMap<>(), HashedStack.EMPTY));
        }

        public void close() {
            sendClose();
            if (current == this) current = null;
        }

        // Must only be sent once: the server closes whatever is open, ignoring the id
        private void sendClose() {
            if (closed) return;
            closed = true;
            send(new ServerboundContainerClosePacket(Math.max(id, 1)));
        }

        private boolean expired() {
            if (items != null) return false;
            long now = System.currentTimeMillis();
            if (now - sentAt > REPLY_TIMEOUT) return true;
            // The server acknowledges the click after opening the screen, so an ack without a screen means it refused.
            // Some plugins open it a little later though.
            return id == -1 && ackedAt != 0 && now - ackedAt > ACKED_TIMEOUT;
        }
    }

    private static ClientLevel level;
    private static Session current;
    // Last one the server opened. Late packets for it must not reach the vanilla handlers.
    private static Session last;
    private static boolean sending;

    private static long lastInteract;
    private static int lastInteractSequence = -1, lastAck = -1;

    // Containers whose opening is hidden, and until when
    private static final Map<BlockPos, Long> quiet = new HashMap<>();

    private SilentContainers() {
    }

    @PreInit
    public static void init() {
        MeteorClient.EVENT_BUS.subscribe(SilentContainers.class);
    }

    @EventHandler
    private static void onGameLeft(GameLeftEvent event) {
        reset(null);
    }

    private static void reset(ClientLevel newLevel) {
        level = newLevel;
        current = last = null;
        lastInteractSequence = lastAck = -1; // Sequences start over in every level
        quiet.clear();
    }

    @EventHandler
    private static void onTick(TickEvent.Post event) {
        if (!Utils.canUpdate()) return;
        if (level != mc.level) reset(mc.level);
        if (current == null || !current.expired()) return;

        Session session = current;
        current = null;
        if (session.id != -1) session.sendClose(); // Opened, but the contents never came
        session.handler.onRefused(session.key);
    }

    // Requesting

    public static boolean canRequest() {
        if (!Utils.canUpdate() || current != null || level != mc.level) return false;

        // A container you clicked yourself may still be on its way, and requesting another one would close it
        long sinceInteract = System.currentTimeMillis() - lastInteract;
        if (sinceInteract < INTERACT_COOLDOWN || (lastAck < lastInteractSequence && sinceInteract < REPLY_TIMEOUT)) return false;

        if (mc.gui.screen() != null || mc.player.containerMenu != mc.player.inventoryMenu) return false;
        if (mc.player.isSpectator() || !mc.player.isAlive() || mc.player.isUsingItem() || mc.gameMode.isDestroying() || mc.options.keyUse.isDown()) return false;

        // Sneaking with an item would use the item instead of opening the container
        return !mc.player.isShiftKeyDown() || (mc.player.getMainHandItem().isEmpty() && mc.player.getOffhandItem().isEmpty());
    }

    public static boolean isOpenable(BlockEntity be) {
        // Clicking things like decorated pots would put your item in them. Crafters have an extra slot after the inventory.
        if (!(be instanceof BaseContainerBlockEntity || be instanceof EnderChestBlockEntity) || be instanceof CrafterBlockEntity) return false;
        if (!mc.player.isWithinBlockInteractionRange(be.getBlockPos(), 0)) return false;

        // Chests with a block or cat on top of either half don't open
        if (!(be.getBlockState().getBlock() instanceof ChestBlock)) return true;
        BlockPos other = getOtherHalf(be.getBlockPos());
        return !ChestBlock.isChestBlockedAt(mc.level, be.getBlockPos()) && (other == null || !ChestBlock.isChestBlockedAt(mc.level, other));
    }

    public static void request(BlockPos pos, Handler handler) {
        Direction side = BlockUtils.getDirection(pos);
        request(new BlockHitResult(Vec3.atCenterOf(pos).relative(side, 0.5), side, pos, false), handler);
    }

    /** Only call this if {@link #canRequest()}. */
    public static void request(BlockHitResult hit, Handler handler) {
        BlockPos pos = hit.getBlockPos().immutable();
        Session session = current = new Session(getKey(pos), handler);

        BlockPos other = getOtherHalf(pos);
        quiet.values().removeIf(until -> until < session.sentAt);
        quiet.put(pos, session.sentAt + REPLY_TIMEOUT);
        if (other != null) quiet.put(other, session.sentAt + REPLY_TIMEOUT);

        sending = true;
        try {
            ((IMultiPlayerGameMode) mc.gameMode).meteor$syncSelected();
            mc.gameMode.startPrediction(mc.level, sequence -> {
                session.sequence = sequence;
                return new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, sequence);
            });
        } finally {
            sending = false;
        }
    }

    private static void send(Packet<?> packet) {
        if (mc.getConnection() == null) return;
        sending = true;
        try {
            mc.getConnection().send(packet);
        } finally {
            sending = false;
        }
    }

    @EventHandler
    private static void onSendPacket(PacketEvent.Send event) {
        if (sending || !mc.isSameThread()) return;
        Packet<?> packet = event.packet;

        boolean click = packet instanceof ServerboundContainerClickPacket;
        if (!click && !(packet instanceof ServerboundUseItemOnPacket || packet instanceof ServerboundUseItemPacket
            || packet instanceof ServerboundInteractPacket || packet instanceof ServerboundChatCommandPacket)) return;

        // You're doing something that needs the container to be closed, or that may open another screen. Closing it now
        // instead of when the reply arrives makes sure we don't close that other screen.
        if (current != null) {
            if (current.items != null) current.close();
            else if (current.id == -1 && current.ackedAt != 0) current = null; // Refused, so the next screen is yours
            else current.sendClose(); // The screen is still on its way and has to be swallowed
        }

        if (click) return;
        lastInteract = System.currentTimeMillis();

        if (packet instanceof ServerboundUseItemOnPacket use) {
            lastInteractSequence = use.sequence();
            if (mc.level == null) return;

            BlockPos pos = use.hitResult().getBlockPos();
            BlockPos other = getOtherHalf(pos);
            quiet.remove(pos);
            if (other != null) quiet.remove(other);
            Modules.get().get(ContainerPreview.class).forget(getKey(pos)); // You're probably about to change what's inside
        }
    }

    // Packet hooks

    public static boolean handleOpenScreen(ClientboundOpenScreenPacket packet) {
        if (current == null || current.id != -1 || current.expired()) {
            last = null; // Ids get reused
            return false;
        }

        last = current;
        current.id = packet.getContainerId();
        current.title = packet.getTitle();
        current.type = packet.getType();
        return true;
    }

    public static boolean handleContent(ClientboundContainerSetContentPacket packet) {
        if (!isLast(packet.containerId())) return false;

        Session session = last;
        session.state = packet.stateId();

        List<ItemStack> all = packet.items();
        int size = Math.max(all.size() - PLAYER_SLOTS, 0);

        // The server now assumes we know about these, so ignoring them would lose items picked up in the meantime
        if (all.size() >= PLAYER_SLOTS) {
            for (int i = size; i < all.size(); i++) setPlayerSlot(i - size, all.get(i));
        }

        boolean first = session.items == null;
        if (first) session.items = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ItemStack stack = all.get(i).copy();
            if (i < session.items.size()) session.items.set(i, stack);
            else session.items.add(stack);
        }

        if (!first) return true; // Sent again because the server thinks we're out of sync, happens after clicking

        Modules.get().get(ContainerPreview.class).remember(session);
        if (session.isOpen()) session.handler.onOpened(session);
        else if (current == session) current = null; // Closed early because you did something else
        return true;
    }

    public static boolean handleSlot(ClientboundContainerSetSlotPacket packet) {
        if (!isLast(packet.getContainerId())) return false;
        if (last.items == null) return true; // The contents will include this change

        last.state = packet.getStateId();
        int slot = packet.getSlot();
        if (slot >= last.items.size()) setPlayerSlot(slot - last.items.size(), packet.getItem());
        else if (slot >= 0) last.items.set(slot, packet.getItem().copy());
        return true;
    }

    public static boolean handleClose(ClientboundContainerClosePacket packet) {
        if (!isLast(packet.getContainerId())) return false;

        // The server closed it by itself, vanilla would close whatever screen you have open now
        last.closed = true;
        if (current == last) current = null;
        return true;
    }

    public static void handleAck(ClientboundBlockChangedAckPacket packet) {
        lastAck = Math.max(lastAck, packet.sequence());
        if (current == null || current.ackedAt != 0 || packet.sequence() < current.sequence) return;

        current.ackedAt = System.currentTimeMillis();
        if (current.id == -1 && current.closed) current = null; // Refused, and you clicked something else since
    }

    public static boolean handleBlockEvent(ClientboundBlockEventPacket packet) {
        // Event 1 is the amount of players that have it open, more than one means that someone else does too
        return packet.getB0() == 1 && packet.getB1() <= 1 && hideOpening()
            && quiet.getOrDefault(packet.getPos(), 0L) > System.currentTimeMillis();
    }

    public static boolean handleSound(ClientboundSoundPacket packet) {
        if (quiet.isEmpty() || !hideOpening()) return false;

        String sound = packet.getSound().value().location().getPath();
        if (!sound.startsWith("block.") || !(sound.endsWith("open") || sound.endsWith("close"))) return false;

        long now = System.currentTimeMillis();
        for (Map.Entry<BlockPos, Long> entry : quiet.entrySet()) {
            // Not exactly at the center: double chests play it in between both halves, barrels at their opening
            if (entry.getValue() > now && Vec3.atCenterOf(entry.getKey()).distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) < 0.6) return true;
        }
        return false;
    }

    private static boolean hideOpening() {
        return Modules.get().get(ContainerPreview.class).hideOpening.get();
    }

    private static boolean isLast(int containerId) {
        return last != null && last.id == containerId && mc.player != null;
    }

    /** @param slot index into the player part of a container menu: the 27 main slots, then the hotbar. */
    private static void setPlayerSlot(int slot, ItemStack stack) {
        if (slot < 0 || slot >= PLAYER_SLOTS) return;

        int index = slot < 27 ? slot + 9 : slot - 27;
        if (!ItemStack.matches(mc.player.getInventory().getItem(index), stack)) mc.player.getInventory().setItem(index, stack);
    }

    // Double chests

    private static BlockPos getOtherHalf(BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        if (!(state.getBlock() instanceof ChestBlock) || state.getValue(ChestBlock.TYPE) == ChestType.SINGLE) return null;
        return ChestBlock.getConnectedBlockPos(pos, state);
    }

    /** Same position for both halves of a double chest. */
    public static BlockPos getKey(BlockPos pos) {
        BlockPos other = getOtherHalf(pos);
        return (other != null && other.compareTo(pos) < 0 ? other : pos).immutable();
    }
}

