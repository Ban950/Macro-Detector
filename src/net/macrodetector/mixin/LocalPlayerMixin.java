package net.macrodetector.mixin;

import net.macrodetector.telemetry.PacketTelemetryTracker;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures raw LocalPlayer.swing() invocations for /md self on before LivingEntity.swing()
 * throttles rapid 1-tick and 2-tick swings.
 */
@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
    @Inject(method = "swing", at = @At("HEAD"))
    private void md$onLocalSwing(InteractionHand hand, CallbackInfo ci) {
        PacketTelemetryTracker.recordSwing(((Entity) (Object) this).getId());
    }
}
