package com.example.autosafeanchor;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Item;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Общие помощники: поиск предметов, клики, видимые точки блоков и плавный поворот камеры. */
final class AimUtil {
    static final double REACH = 4.4;
    static final float MIN_STEP = 2.5f;
    private static final double[] SAMPLES = {0.0, -0.3, 0.3};

    private AimUtil() {
    }

    static int findHotbar(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    static int findHotbarNot(ClientPlayerEntity player, Item item) {
        int cur = player.getInventory().getSelectedSlot();
        if (!player.getInventory().getStack(cur).isOf(item)) return cur;
        for (int i = 0; i < 9; i++) {
            if (!player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    static void selectSlot(ClientPlayerEntity player, int slot) {
        if (player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    static void click(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        if (result.isAccepted()) player.swingHand(Hand.MAIN_HAND);
    }

    /** Запасной вариант: грань блока, обращённая к игроку. */
    static BlockHitResult facingHit(ClientPlayerEntity player, BlockPos pos) {
        Vec3d center = Vec3d.ofCenter(pos);
        Vec3d d = player.getEyePos().subtract(center);
        Direction side = Direction.getFacing(d.x, d.y, d.z);
        Vec3d hit = center.add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5);
        return new BlockHitResult(hit, side, pos, false);
    }

    /** Реальный луч из глаз по направлению взгляда. */
    static BlockHitResult lookRaycast(ClientWorld world, ClientPlayerEntity player) {
        Vec3d eye = player.getEyePos();
        Vec3d end = eye.add(player.getRotationVec(1.0f).multiply(5.0));
        return world.raycast(new RaycastContext(eye, end,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
    }

    /**
     * Ищет точку на блоке, которую игрок реально видит: из глаз пускается луч на сетку точек по граням,
     * луч обязан попасть именно в этот блок. Из подходящих выбирается та, до которой камере поворачивать меньше всего.
     *
     * @param onlySide если не null, нужна только эта грань
     * @param shield   гипотетический блок-преграда или null
     */
    static BlockHitResult findVisibleHit(ClientWorld world, ClientPlayerEntity player, BlockPos block,
                                         Direction onlySide, Box shield) {
        Vec3d eye = player.getEyePos();
        Vec3d look = player.getRotationVec(1.0f);
        Vec3d center = Vec3d.ofCenter(block);
        Box shieldBox = shield == null ? null : shield.contract(0.002, 0.002, 0.002);

        BlockHitResult best = null;
        double bestScore = Double.MAX_VALUE;

        for (Direction face : Direction.values()) {
            if (onlySide != null && face != onlySide) continue;
            for (double u : SAMPLES) {
                for (double v : SAMPLES) {
                    double ox = 0, oy = 0, oz = 0;
                    switch (face.getAxis()) {
                        case X -> { ox = face.getOffsetX() * 0.5; oy = u; oz = v; }
                        case Y -> { oy = face.getOffsetY() * 0.5; ox = u; oz = v; }
                        case Z -> { oz = face.getOffsetZ() * 0.5; ox = u; oy = v; }
                    }
                    Vec3d point = center.add(ox, oy, oz);
                    Vec3d dir = point.subtract(eye);
                    double len = dir.length();
                    if (len < 1.0E-4 || len > REACH) continue;

                    Vec3d end = eye.add(dir.multiply((len + 0.6) / len));
                    BlockHitResult hit = world.raycast(new RaycastContext(eye, end,
                            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));

                    if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(block)) continue;
                    if (onlySide != null && hit.getSide() != onlySide) continue;
                    if (eye.distanceTo(hit.getPos()) > REACH) continue;
                    if (shieldBox != null && shieldBox.raycast(eye, hit.getPos()).isPresent()) continue;

                    Vec3d hd = hit.getPos().subtract(eye).normalize();
                    double score = 1.0 - hd.dotProduct(look);
                    if (score < bestScore) {
                        bestScore = score;
                        best = hit;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Поворот камеры по прямой в пространстве углов. Шаг = min(скорость, max(MIN_STEP, расстояние * k)).
     *
     * @return true, когда камера дошла до цели
     */
    static boolean rotateTo(ClientPlayerEntity player, Vec3d target, float speed, float smoothing) {
        Vec3d eye = player.getEyePos();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float targetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horizontal)), -90.0f, 90.0f);

        float dYaw = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float dPitch = targetPitch - player.getPitch();
        float dist = (float) Math.sqrt(dYaw * dYaw + dPitch * dPitch);

        if (dist < 0.05f) return true;

        float k = 1.0f - 0.65f * smoothing;
        float step = Math.min(speed, Math.max(MIN_STEP, dist * k));

        if (step >= dist) {
            player.setYaw(player.getYaw() + dYaw);
            player.setPitch(targetPitch);
            return true;
        }
        float f = step / dist;
        player.setYaw(player.getYaw() + dYaw * f);
        player.setPitch(player.getPitch() + dPitch * f);
        return false;
    }
}
