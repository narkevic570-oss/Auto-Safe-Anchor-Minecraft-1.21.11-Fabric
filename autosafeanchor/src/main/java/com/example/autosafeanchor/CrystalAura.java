package com.example.autosafeanchor;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Модуль «Кристалл» (клиент, клавиша H). Запускается, когда ты бьёшь мечом другого игрока:
 * расчёт лучшей позиции -> обсидиан (если базы ещё нет) -> кристалл на обсидиан -> удар по кристаллу.
 * Позиция выбирается по формулам взрыва (мощность 6): максимум урона по цели и не больше заданного урона по тебе.
 * Позиции перебираются только в зоне, откуда можно и поставить блок, и ударить кристалл (3 блока),
 * поэтому против далёкой цели берётся ближайшее к тебе подходящее место.
 */
public final class CrystalAura {
    private enum Stage {
        IDLE, PLAN, PICK_OBSIDIAN, LOOK_BASE, PLACE_OBSIDIAN, PICK_CRYSTAL, LOOK_TOP, PLACE_CRYSTAL,
        WAIT_CRYSTAL, LOOK_CRYSTAL, EXPLODE
    }

    private static final int TIMEOUT = 100;
    private static final int MAX_STEPS_PER_TICK = 16;
    private static final double ATTACK_REACH = 2.85;

    private static KeyBinding toggleKey;
    private static Stage stage = Stage.IDLE;
    private static PlayerEntity target;
    private static int originalSlot;
    private static int wait;
    private static int age;
    private static int cooldown;
    private static int crystalWait;

    private static BlockPos base;
    private static boolean needObsidian;
    private static BlockHitResult obsidianHit;
    private static BlockHitResult topHit;
    private static EndCrystalEntity crystal;

    private CrystalAura() {
    }

    public static boolean isRunning() {
        return stage != Stage.IDLE;
    }

    public static void register(KeyBinding.Category category) {
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.crystal", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_H, category));
        ClientTickEvents.END_CLIENT_TICK.register(CrystalAura::tick);

        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            AutoAnchorConfig cfg = AutoAnchorConfig.get();
            if (!world.isClient() || !cfg.crystalEnabled || stage != Stage.IDLE || cooldown > 0) return ActionResult.PASS;
            if (!(entity instanceof PlayerEntity t) || t == player || !t.isAlive()) return ActionResult.PASS;
            if (!player.getMainHandStack().isIn(ItemTags.SWORDS)) return ActionResult.PASS;
            if (AutoSafeAnchorClient.isRunning() || AutoTotem.isRunning()) return ActionResult.PASS;

            target = t;
            originalSlot = player.getInventory().getSelectedSlot();
            stage = Stage.PLAN;
            age = 0;
            wait = 0;
            base = null;
            obsidianHit = null;
            topHit = null;
            crystal = null;
            return ActionResult.PASS; // обычный удар мечом проходит как обычно
        });
    }

    // ------------------------------------------------------------------ тик

    private static void tick(MinecraftClient client) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();
        ClientPlayerEntity player = client.player;
        ClientWorld world = client.world;

        while (toggleKey.wasPressed()) {
            cfg.crystalEnabled = !cfg.crystalEnabled;
            AutoAnchorConfig.save();
            stage = Stage.IDLE;
            if (player != null) {
                player.sendMessage(Text.translatable(cfg.crystalEnabled
                        ? "message.autosafeanchor.crystal_on" : "message.autosafeanchor.crystal_off"), true);
            }
        }

        if (cooldown > 0) cooldown--;
        if (stage == Stage.IDLE) return;
        if (player == null || world == null || client.interactionManager == null || !player.isAlive()) {
            stage = Stage.IDLE;
            return;
        }
        if (++age > TIMEOUT) {
            finish(player, "message.autosafeanchor.timeout");
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        for (int i = 0; i < MAX_STEPS_PER_TICK && stage != Stage.IDLE; i++) {
            if (!step(client, player, world)) break;
            if (wait > 0) break;
        }
    }

    private static boolean step(MinecraftClient client, ClientPlayerEntity player, ClientWorld world) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();

        switch (stage) {
            case PLAN: {
                if (target == null || !target.isAlive()) { finish(player, null); return false; }
                if (AimUtil.findHotbar(player, Items.END_CRYSTAL) < 0) { finish(player, "message.autosafeanchor.no_crystal"); return false; }
                if (!plan(world, player, target)) { finish(player, "message.autosafeanchor.no_position"); return false; }
                next(needObsidian ? Stage.PICK_OBSIDIAN : Stage.PICK_CRYSTAL, 0);
                return true;
            }
            case PICK_OBSIDIAN: {
                int slot = AimUtil.findHotbar(player, Items.OBSIDIAN);
                if (slot < 0) { finish(player, "message.autosafeanchor.no_obsidian"); return false; }
                AimUtil.selectSlot(player, slot);
                next(Stage.LOOK_BASE, 0);
                return true;
            }
            case LOOK_BASE: {
                if (AimUtil.rotateTo(player, obsidianHit.getPos(), cfg.crystalRotateSpeed, 0.0f)) {
                    next(Stage.PLACE_OBSIDIAN, 0);
                    return true;
                }
                return false;
            }
            case PLACE_OBSIDIAN: {
                AimUtil.click(client, player, obsidianHit);
                next(Stage.PICK_CRYSTAL, cfg.crystalPlaceDelayMs);
                return true;
            }
            case PICK_CRYSTAL: {
                int slot = AimUtil.findHotbar(player, Items.END_CRYSTAL);
                if (slot < 0) { finish(player, "message.autosafeanchor.no_crystal"); return false; }
                AimUtil.selectSlot(player, slot);
                next(Stage.LOOK_TOP, 0);
                return true;
            }
            case LOOK_TOP: {
                if (topHit == null) {
                    // обсидиан уже стоит в мире клиента (предсказание), берём реально видимую точку верхней грани
                    topHit = AimUtil.findVisibleHit(world, player, base, Direction.UP, null);
                    if (topHit == null) {
                        topHit = new BlockHitResult(new Vec3d(base.getX() + 0.5, base.getY() + 1.0, base.getZ() + 0.5),
                                Direction.UP, base, false);
                    }
                }
                if (AimUtil.rotateTo(player, topHit.getPos(), cfg.crystalRotateSpeed, 0.0f)) {
                    next(Stage.PLACE_CRYSTAL, 0);
                    return true;
                }
                return false;
            }
            case PLACE_CRYSTAL: {
                AimUtil.click(client, player, topHit);
                crystalWait = 0;
                next(Stage.WAIT_CRYSTAL, 0);
                return true;
            }
            case WAIT_CRYSTAL: {
                crystal = findCrystal(world, base);
                if (crystal != null) {
                    next(Stage.LOOK_CRYSTAL, 0);
                    return true;
                }
                if (++crystalWait > 20) { finish(player, "message.autosafeanchor.timeout"); }
                return false;
            }
            case LOOK_CRYSTAL: {
                if (crystal == null || crystal.isRemoved()) crystal = findCrystal(world, base);
                if (crystal == null) { finish(player, null); return false; }
                if (AimUtil.rotateTo(player, crystal.getBoundingBox().getCenter(), cfg.crystalRotateSpeed, 0.0f)) {
                    next(Stage.EXPLODE, cfg.crystalExplodeDelayMs);
                    return true;
                }
                return false;
            }
            case EXPLODE: {
                if (crystal == null || crystal.isRemoved()) crystal = findCrystal(world, base);
                if (crystal != null) {
                    client.interactionManager.attackEntity(player, crystal);
                    player.swingHand(Hand.MAIN_HAND);
                }
                finish(player, null);
                return false;
            }
            default: {
                stage = Stage.IDLE;
                return false;
            }
        }
    }

    private static void next(Stage s, int delayMs) {
        stage = s;
        wait = AutoAnchorConfig.toTicks(delayMs);
    }

    private static void finish(ClientPlayerEntity player, String messageKey) {
        stage = Stage.IDLE;
        cooldown = AutoAnchorConfig.toTicks(AutoAnchorConfig.get().crystalCooldownMs);
        if (player != null) {
            AimUtil.selectSlot(player, originalSlot); // вернуть меч
            if (messageKey != null) player.sendMessage(Text.translatable(messageKey), true);
        }
    }

    private static EndCrystalEntity findCrystal(ClientWorld world, BlockPos base) {
        Box area = new Box(base.getX(), base.getY() + 1.0, base.getZ(), base.getX() + 1.0, base.getY() + 2.0, base.getZ() + 1.0);
        List<EndCrystalEntity> list = world.getEntitiesByClass(EndCrystalEntity.class, area, e -> !e.isRemoved());
        return list.isEmpty() ? null : list.get(0);
    }

    // ------------------------------------------------------------------ математика

    private record Cand(BlockPos pos, boolean existing, float score) {
    }

    private static double distanceToBox(Vec3d p, Box b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0.0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0.0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0.0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * Перебирает позиции вокруг игрока. Для каждой считает урон кристалла по цели и по себе (экспозиция + формула),
     * отбрасывает слишком слабые и слишком опасные для тебя, лучшие проверяет на возможность поставить блок.
     */
    private static boolean plan(ClientWorld world, ClientPlayerEntity player, PlayerEntity target) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();
        Vec3d eye = player.getEyePos();
        BlockPos feet = player.getBlockPos();
        int radius = cfg.crystalRadius;
        float maxSelf = cfg.crystalMaxSelfDamage * 2.0f;
        float minTarget = cfg.crystalMinTargetDamage * 2.0f;
        float selfHp = player.getHealth() + player.getAbsorptionAmount();
        boolean hasTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)
                || AimUtil.findHotbar(player, Items.TOTEM_OF_UNDYING) >= 0;
        Box playerBox = player.getBoundingBox();
        Box targetBox = target.getBoundingBox();

        List<Cand> cands = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos p = feet.add(dx, dy, dz);
                    BlockState bs = world.getBlockState(p);
                    boolean existing = bs.isOf(Blocks.OBSIDIAN) || bs.isOf(Blocks.BEDROCK);
                    if (!existing && !bs.isReplaceable()) continue;
                    if (!world.getBlockState(p.up()).isAir()) continue;

                    Box baseBox = new Box(p);
                    if (!existing && (playerBox.intersects(baseBox) || targetBox.intersects(baseBox))) continue;

                    // кристалл стоит на высоте p.y + 1; центр взрыва = его позиция
                    Vec3d src = new Vec3d(p.getX() + 0.5, p.getY() + 1.0, p.getZ() + 0.5);
                    Box crystalBox = new Box(p.getX() - 0.5, p.getY() + 1.0, p.getZ() - 0.5,
                            p.getX() + 1.5, p.getY() + 3.0, p.getZ() + 1.5);
                    if (distanceToBox(eye, crystalBox) > ATTACK_REACH) continue; // иначе по кристаллу не ударить
                    if (src.distanceTo(new Vec3d(target.getX(), target.getY(), target.getZ())) > 11.5) continue;

                    List<Box> extra = existing ? null : List.of(baseBox);
                    float targetExposure = ExplosionMath.exposure(world, target, src, null, extra);
                    float targetDmg = ExplosionMath.estimateDamage(world, target, src, ExplosionMath.CRYSTAL_POWER, targetExposure);
                    if (targetDmg < minTarget) continue;

                    float selfExposure = ExplosionMath.exposure(world, player, src, null, extra);
                    float selfDmg = ExplosionMath.estimateDamage(world, player, src, ExplosionMath.CRYSTAL_POWER, selfExposure);
                    if (selfDmg > maxSelf) continue;
                    if (selfDmg >= selfHp && !hasTotem) continue;

                    cands.add(new Cand(p, existing, targetDmg - selfDmg + (existing ? 1.0f : 0.0f)));
                }
            }
        }
        if (cands.isEmpty()) return false;
        cands.sort(Comparator.comparingDouble((Cand c) -> -c.score()));

        int limit = Math.min(cands.size(), 10);
        for (int i = 0; i < limit; i++) {
            Cand c = cands.get(i);
            BlockPos p = c.pos();
            Box crystalSpace = new Box(p.getX(), p.getY() + 1.0, p.getZ(), p.getX() + 1.0, p.getY() + 3.0, p.getZ() + 1.0);
            if (!world.getOtherEntities(null, crystalSpace).isEmpty()) continue; // место занято сущностью

            if (c.existing()) {
                if (AimUtil.findVisibleHit(world, player, p, Direction.UP, null) == null) continue;
                base = p;
                needObsidian = false;
                obsidianHit = null;
                return true;
            }

            for (Direction d : Direction.values()) {
                BlockPos support = p.offset(d);
                BlockState s = world.getBlockState(support);
                if (s.isAir() || s.isReplaceable() || !s.isSolidBlock(world, support)) continue;
                BlockHitResult hit = AimUtil.findVisibleHit(world, player, support, d.getOpposite(), null);
                if (hit != null) {
                    base = p;
                    needObsidian = true;
                    obsidianHit = hit;
                    return true;
                }
            }
        }
        return false;
    }
}
