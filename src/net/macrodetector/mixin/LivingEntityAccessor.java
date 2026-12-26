package net.macrodetector.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes LivingEntity's raw un-lerped server head-yaw target and remaining lerp steps
 * on MC 26.2 RemotePlayer instances so multiplayer rotation telemetry is not smeared
 * across Minecraft's 3-tick client interpolation window.
 */
@Mixin(LivingEntity.class)
public interface LivingEntityAccessor {
    @Accessor("lerpYHeadRot")
    double md$getLerpYHeadRot();

    @Accessor("lerpHeadSteps")
    int md$getLerpHeadSteps();
}
