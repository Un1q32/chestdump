package dg4l.chestutils.mixin;

import dg4l.chestutils.modules.SilentContainers;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.network.protocol.game.ClientboundContainerClosePacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Packet hooks for {@link SilentContainers}, all right after the switch to the main thread. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    @Unique
    private static final String MAIN_THREAD = "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V";

    @Inject(method = "handleOpenScreen", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleOpenScreen(ClientboundOpenScreenPacket packet, CallbackInfo ci) {
        if (SilentContainers.handleOpenScreen(packet)) ci.cancel();
    }

    @Inject(method = "handleContainerContent", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleContainerContent(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
        if (SilentContainers.handleContent(packet)) ci.cancel();
    }

    @Inject(method = "handleContainerSetSlot", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleContainerSetSlot(ClientboundContainerSetSlotPacket packet, CallbackInfo ci) {
        if (SilentContainers.handleSlot(packet)) ci.cancel();
    }

    @Inject(method = "handleContainerClose", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleContainerClose(ClientboundContainerClosePacket packet, CallbackInfo ci) {
        if (SilentContainers.handleClose(packet)) ci.cancel();
    }

    @Inject(method = "handleBlockEvent", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleBlockEvent(ClientboundBlockEventPacket packet, CallbackInfo ci) {
        if (SilentContainers.handleBlockEvent(packet)) ci.cancel();
    }

    @Inject(method = "handleSoundEvent", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER), cancellable = true)
    private void chestutils$handleSoundEvent(ClientboundSoundPacket packet, CallbackInfo ci) {
        if (SilentContainers.handleSound(packet)) ci.cancel();
    }

    @Inject(method = "handleBlockChangedAck", at = @At(value = "INVOKE", target = MAIN_THREAD, shift = At.Shift.AFTER))
    private void chestutils$handleBlockChangedAck(ClientboundBlockChangedAckPacket packet, CallbackInfo ci) {
        SilentContainers.handleAck(packet);
    }
}

