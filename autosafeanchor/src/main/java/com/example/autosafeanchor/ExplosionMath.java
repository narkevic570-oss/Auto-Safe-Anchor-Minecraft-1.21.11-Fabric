package com.example.autosafeanchor;

import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Расчёт урона от взрыва по формулам ванили:
 *  - «экспозиция» = доля точек сетки внутри хитбокса, от которых к центру взрыва нет преград (блоки с коллизией);
 *  - impact = (1 - расстояние / (2*мощность)) * экспозиция;
 *  - урон = (impact^2 + impact) / 2 * 7 * (2*мощность) + 1, затем броня и сложность.
 * Броня учитывается упрощённо (без прочности брони и чар), поэтому оценка слегка завышена, то есть с запасом.
 */
public final class ExplosionMath {
    public static final float ANCHOR_POWER = 5.0f;
    public static final float CRYSTAL_POWER = 6.0f;

    private ExplosionMath() {
    }

    /** Сетка точек хитбокса, как в ванили (Explosion.getExposure). */
    public static Vec3d[] samplePoints(Box box) {
        double d = 1.0 / ((box.maxX - box.minX) * 2.0 + 1.0);
        double e = 1.0 / ((box.maxY - box.minY) * 2.0 + 1.0);
        double f = 1.0 / ((box.maxZ - box.minZ) * 2.0 + 1.0);
        double g = (1.0 - Math.floor(1.0 / d) * d) / 2.0;
        double h = (1.0 - Math.floor(1.0 / f) * f) / 2.0;
        List<Vec3d> pts = new ArrayList<>();
        for (double k = 0.0; k <= 1.0; k += d) {
            for (double l = 0.0; l <= 1.0; l += e) {
                for (double m = 0.0; m <= 1.0; m += f) {
                    pts.add(new Vec3d(
                            MathHelper.lerp(k, box.minX, box.maxX) + g,
                            MathHelper.lerp(l, box.minY, box.maxY),
                            MathHelper.lerp(m, box.minZ, box.maxZ) + h));
                }
            }
        }
        return pts.toArray(new Vec3d[0]);
    }

    /** Конец луча: если центр взрыва внутри блока (якорь), луч обрывается на его границе (якорь исчезает до взрыва). */
    private static Vec3d clipEnd(Vec3d from, Vec3d source, Box ignoreBox) {
        if (ignoreBox == null) return source;
        Optional<Vec3d> in = ignoreBox.raycast(from, source);
        if (in.isEmpty()) return source;
        Vec3d p = in.get();
        Vec3d back = from.subtract(p);
        double len = back.length();
        return len < 0.05 ? p : p.add(back.multiply(0.02 / len));
    }

    /** Точки, у которых путь до источника свободен, плюс общее число точек. */
    public static final class Visible {
        private final List<Vec3d[]> rays = new ArrayList<>();
        private int total;

        /** Экспозиция 0..1; extraSolid — гипотетический блок-преграда (полный куб) или null. */
        public float exposure(Box extraSolid) {
            if (total == 0) return 0.0f;
            int clear = 0;
            for (Vec3d[] r : rays) {
                if (extraSolid == null || extraSolid.raycast(r[0], r[1]).isEmpty()) clear++;
            }
            return (float) clear / total;
        }
    }

    public static Visible visible(ClientWorld world, Entity entity, Vec3d source, Box ignoreBox) {
        Visible v = new Visible();
        Vec3d[] pts = samplePoints(entity.getBoundingBox());
        v.total = pts.length;
        for (Vec3d p : pts) {
            Vec3d end = clipEnd(p, source, ignoreBox);
            BlockHitResult r = world.raycast(new RaycastContext(p, end,
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, entity));
            if (r.getType() == HitResult.Type.MISS) v.rays.add(new Vec3d[]{p, end});
        }
        return v;
    }

    /** Экспозиция сущности с набором гипотетических блоков-преград. */
    public static float exposure(ClientWorld world, Entity entity, Vec3d source, Box ignoreBox, List<Box> extra) {
        Vec3d[] pts = samplePoints(entity.getBoundingBox());
        if (pts.length == 0) return 0.0f;
        int clear = 0;
        for (Vec3d p : pts) {
            Vec3d end = clipEnd(p, source, ignoreBox);
            boolean blocked = false;
            if (extra != null) {
                for (Box b : extra) {
                    if (b.raycast(p, end).isPresent()) { blocked = true; break; }
                }
            }
            if (blocked) continue;
            BlockHitResult r = world.raycast(new RaycastContext(p, end,
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, entity));
            if (r.getType() == HitResult.Type.MISS) clear++;
        }
        return (float) clear / pts.length;
    }

    /** Оценка урона (в половинках сердец) для сущности при заданной экспозиции. */
    public static float estimateDamage(ClientWorld world, LivingEntity entity, Vec3d source, float power, float exposure) {
        if (exposure <= 0.0f) return 0.0f;
        double q = power * 2.0;
        double dist = Math.sqrt(entity.squaredDistanceTo(source)) / q;
        if (dist > 1.0) return 0.0f;
        double impact = (1.0 - dist) * exposure;
        float dmg = (float) ((impact * impact + impact) / 2.0 * 7.0 * q + 1.0);

        if (entity instanceof PlayerEntity) {
            switch (world.getDifficulty()) {
                case PEACEFUL -> dmg = 0.0f;
                case EASY -> dmg = Math.min(dmg / 2.0f + 1.0f, dmg);
                case HARD -> dmg = dmg * 1.5f;
                default -> { }
            }
        }
        // упрощённая броня без прочности и чар
        float armor = entity.getArmor();
        float g = MathHelper.clamp(armor - dmg / 2.0f, armor * 0.2f, 20.0f);
        dmg = dmg * (1.0f - g / 25.0f);
        return Math.max(0.0f, dmg);
    }
}
