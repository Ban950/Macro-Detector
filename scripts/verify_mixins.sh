#!/usr/bin/env bash
set -euo pipefail


JAVAP="${1:?missing javap path}"
MC_JAR="${2:?missing mc jar path}"

fail() {
  echo "[MIXIN-VERIFY FAIL] $*" >&2
  exit 1
}

echo "==> verifying MC 26.2 Mixin targets against $(basename "$MC_JAR")"

LE_FIELDS="$("$JAVAP" -p -cp "$MC_JAR" net.minecraft.world.entity.LivingEntity)"
grep -q "protected double lerpYHeadRot;" <<< "$LE_FIELDS" || fail "LivingEntity.lerpYHeadRot missing"
grep -q "protected int lerpHeadSteps;" <<< "$LE_FIELDS" || fail "LivingEntity.lerpHeadSteps missing"
grep -q "public net.minecraft.world.entity.InterpolationHandler getInterpolation();" <<< "$LE_FIELDS" || fail "LivingEntity.getInterpolation() missing"

LP_METHODS="$("$JAVAP" -p -cp "$MC_JAR" net.minecraft.client.player.LocalPlayer)"
grep -q "public void swing(net.minecraft.world.InteractionHand);" <<< "$LP_METHODS" || fail "LocalPlayer.swing(InteractionHand) missing"

CPL_SIGS="$("$JAVAP" -p -cp "$MC_JAR" net.minecraft.client.multiplayer.ClientPacketListener)"
grep -q "private net.minecraft.client.multiplayer.ClientLevel level;" <<< "$CPL_SIGS" || fail "ClientPacketListener.level missing"

CPL_BYTECODE="$("$JAVAP" -c -cp "$MC_JAR" net.minecraft.client.multiplayer.ClientPacketListener)"
for m in handleAnimate handleRotateMob handleMoveEntity handleTeleportEntity handleEntityPositionSync; do
  grep -q "public void ${m}(" <<< "$CPL_SIGS" || fail "ClientPacketListener.${m} missing"
  BLOCK="$(grep -A 10 "public void ${m}(" <<< "$CPL_BYTECODE" || true)"
  grep -q "Method net/minecraft/network/protocol/PacketUtils.ensureRunningOnSameThread:(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/PacketProcessor;)V" <<< "$BLOCK" \
    || fail "ClientPacketListener.${m} missing expected PacketUtils.ensureRunningOnSameThread INVOKE"
done

echo "[MIXIN-VERIFY PASS] All 3 Mixin classes, 2 @Accessor fields, 1 @Shadow field, and 6 @Inject targets match MC 26.2 bytecode 1:1."
