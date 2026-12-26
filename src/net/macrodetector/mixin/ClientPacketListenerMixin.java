package net.macrodetector.mixin;

import net.macrodetector.telemetry.PacketTelemetryTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRotateHeadPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures raw server-sent entity swing, rotation, and teleport packets on the main thread
 * before Minecraft's 3-tick interpolation and LivingEntity.swing() duration/2 throttle
 * smear or drop telemetry.
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
    private static final String ENSURE_MAIN_THREAD =
        "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
            + "Lnet/minecraft/network/protocol/Packet;"
            + "Lnet/minecraft/network/PacketListener;"
            + "Lnet/minecraft/network/PacketProcessor;)V";

    @Shadow
    private ClientLevel level;

    @Inject(
        method = "handleAnimate",
        at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER)
    )
    private void md$onHandleAnimate(ClientboundAnimatePacket packet, CallbackInfo ci) {
        int action = packet.getAction();
        if (action == ClientboundAnimatePacket.SWING_MAIN_HAND
            || action == ClientboundAnimatePacket.SWING_OFF_HAND) {
            PacketTelemetryTracker.recordSwing(packet.getId());
        }
    }

    @Inject(
        method = "handleRotateMob",
        at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER)
    )
    private void md$onHandleRotateMob(ClientboundRotateHeadPacket packet, CallbackInfo ci) {
        if (this.level == null) {
            return;
        }
        Entity entity = packet.getEntity(this.level);
        if (entity != null) {
            PacketTelemetryTracker.recordHeadYaw(entity.getId(), packet.getYHeadRot());
        }
    }

    @Inject(
        method = "handleMoveEntity",
        at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER)
    )
    private void md$onHandleMoveEntity(ClientboundMoveEntityPacket packet, CallbackInfo ci) {
        if (this.level == null || !packet.hasRotation()) {
            return;
        }
        Entity entity = packet.getEntity(this.level);
        if (entity != null) {
            PacketTelemetryTracker.recordMoveRotation(entity.getId(), packet.getXRot());
        }
    }

    @Inject(
        method = "handleTeleportEntity",
        at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER)
    )
    private void md$onHandleTeleportEntity(ClientboundTeleportEntityPacket packet, CallbackInfo ci) {
        var change = packet.change();
        PacketTelemetryTracker.recordTeleport(packet.id(), change.yRot(), change.xRot());
    }

    @Inject(
        method = "handleEntityPositionSync",
        at = @At(value = "INVOKE", target = ENSURE_MAIN_THREAD, shift = At.Shift.AFTER)
    )
    private void md$onHandleEntityPositionSync(ClientboundEntityPositionSyncPacket packet, CallbackInfo ci) {
        var values = packet.values();
        PacketTelemetryTracker.recordTeleport(packet.id(), values.yRot(), values.xRot());
    }
}
