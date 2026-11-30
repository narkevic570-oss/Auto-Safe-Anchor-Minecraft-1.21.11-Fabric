package com.example.autosafeanchor;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.RespawnAnchorBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Модуль «Якорь» (клиент). После установки якоря возрождения:
 * светокамень -> один заряд -> расчёт щита (где светокамень сильнее всего снижает урон по тебе,
 * включая диагональные клетки) -> светокамень туда -> тотем -> наведение на ВИДИМУЮ точку якоря -> взрыв.
 * Если подходящего места под щит нет, расчёт пропускается и якорь просто взрывается.
 *
 * V — вкл/выкл якорь, G — авто-тотем, H — кристалл, J — слом щита, B — меню.
 */
public class AutoSafeAnchorClient implements ClientModInitializer {
    public static final String MOD_ID = "autosafeanchor";

    private static final int TIMEOUT = 200;
    private static final int MAX_STEPS_PER_TICK = 24;
    private static final float MIN_GAIN = 0.04f; // щит должен снижать экспозицию минимум на 4%

    private enum Stage {
        IDLE, WAIT_ANCHOR, PICK_GLOWSTONE, CHARGE, WAIT_CHARGE, PLAN,
        LOOK_CELL, PLACE_GLOWSTONE, PICK_TOTEM, LOOK_ANCHOR, EXPLODE
    }

    private static KeyBinding toggleKey;
    private static KeyBinding configKey;

    private static Stage stage = Stage.IDLE;
    private static BlockPos anchorPos;
    private static BlockHitResult cellPlacement;
    private static BlockHitResult aim;
    private static int placedBlocks;
    private static float startExposure;
    private static int waitTicks;
    private static int age;

    @Override
    public void onInitializeClient() {
        AutoAnchorConfig.load();

        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V, category));
        configKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.config", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_B, category));

        AutoTotem.register(category);
        CrystalAura.register(category);
        ShieldBreaker.register(category);
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> AutoAnchorConfig.save());

        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient() && AutoAnchorConfig.get().anchorEnabled && stage == Stage.IDLE && hand == Hand.MAIN_HAND
                    && world.getRegistryKey() != World.NETHER
                    && !CrystalAura.isRunning() && !AutoTotem.isRunning()
                    && player.getStackInHand(hand).isOf(Items.RESPAWN_ANCHOR)) {
                BlockPos clicked = hit.getBlockPos();
                anchorPos = world.getBlockState(clicked).isReplaceable() ? clicked : clicked.offset(hit.getSide());
                cellPlacement = null;
                aim = null;
                placedBlocks = 0;
                startExposure = -1.0f;
                age = 0;
                waitTicks = 0;
                stage = Stage.WAIT_ANCHOR;
            }
            return ActionResult.PASS;
        });

        ClientTickEvents.END_CLIENT_TICK.register(AutoSafeAnchorClient::tick);
    }

    public static boolean isRunning() {
        return stage != Stage.IDLE;
    }

    // ------------------------------------------------------------------ тик

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        ClientWorld world = client.world;

        while (toggleKey.wasPressed()) {
            AutoAnchorConfig cfg = AutoAnchorConfig.get();
            cfg.anchorEnabled = !cfg.anchorEnabled;
            AutoAnchorConfig.save();
            stage = Stage.IDLE;
            if (player != null) {
                player.sendMessage(Text.translatable(cfg.anchorEnabled ? "message.autosafeanchor.on" : "message.autosafeanchor.off"), true);
            }
        }
        while (configKey.wasPressed()) {
            if (client.currentScreen == null) client.setScreen(new AnchorConfigScreen(null));
        }

        if (stage == Stage.IDLE) return;
        if (player == null || world == null || client.interactionManager == null || !player.isAlive()) {
            stage = Stage.IDLE;
            return;
        }
        if (++age > TIMEOUT) {
            abort(player, "message.autosafeanchor.timeout");
            return;
        }
        if (waitTicks > 0) {
            waitTicks--;
            return;
        }

        for (int i = 0; i < MAX_STEPS_PER_TICK && stage != Stage.IDLE; i++) {
            if (!step(client, player, world)) break;
            if (waitTicks > 0) break;
        }
    }

    /** @return true, если шаг выполнен и можно сразу идти дальше. */
    private static boolean step(MinecraftClient client, ClientPlayerEntity player, ClientWorld world) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();
        BlockState anchorState = world.getBlockState(anchorPos);
        boolean anchorOk = anchorState.isOf(Blocks.RESPAWN_ANCHOR);

        switch (stage) {
            case WAIT_ANCHOR: {
                if (anchorOk) {
                    next(Stage.PICK_GLOWSTONE, 0);
                    return true;
                }
                if (age > 10) stage = Stage.IDLE;
                return false;
            }
            case PICK_GLOWSTONE: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                int slot = AimUtil.findHotbar(player, Items.GLOWSTONE);
                if (slot < 0) { abort(player, "message.autosafeanchor.no_glowstone"); return false; }
                AimUtil.selectSlot(player, slot);
                next(Stage.CHARGE, cfg.switchDelayMs);
                return true;
            }
            case CHARGE: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                BlockHitResult hit = AimUtil.findVisibleHit(world, player, anchorPos, null, null);
                if (hit == null) hit = AimUtil.facingHit(player, anchorPos);
                AimUtil.click(client, player, hit); // ровно один заряд
                next(cfg.waitChargeConfirm ? Stage.WAIT_CHARGE : Stage.PLAN, cfg.chargeDelayMs);
                return true;
            }
            case WAIT_CHARGE: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                if (anchorState.get(RespawnAnchorBlock.CHARGES) >= 1) {
                    next(Stage.PLAN, 0);
                    return true;
                }
                return false;
            }
            case PLAN: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                if (startExposure < 0.0f) startExposure = currentExposure(world, player, anchorPos);
                if (placedBlocks >= cfg.glowstoneBlocks) { next(Stage.PICK_TOTEM, 0); return true; }
                cellPlacement = planShield(world, player, anchorPos);
                // нет места под щит: ничего не считаем, сразу к взрыву
                next(cellPlacement != null ? Stage.LOOK_CELL : Stage.PICK_TOTEM, 0);
                return true;
            }
            case LOOK_CELL: {
                if (AimUtil.rotateTo(player, cellPlacement.getPos(), cfg.rotateSpeed, cfg.smoothing)) {
                    next(Stage.PLACE_GLOWSTONE, 0);
                    return true;
                }
                return false;
            }
            case PLACE_GLOWSTONE: {
                if (!player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    int slot = AimUtil.findHotbar(player, Items.GLOWSTONE);
                    if (slot >= 0) AimUtil.selectSlot(player, slot);
                }
                if (player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    AimUtil.click(client, player, cellPlacement);
                    placedBlocks++;
                    next(placedBlocks < cfg.glowstoneBlocks ? Stage.PLAN : Stage.PICK_TOTEM, cfg.placeDelayMs);
                } else {
                    next(Stage.PICK_TOTEM, 0); // светокамень закончился
                }
                return true;
            }
            case PICK_TOTEM: {
                int slot = AimUtil.findHotbar(player, Items.TOTEM_OF_UNDYING);
                if (slot < 0 && player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                    slot = AimUtil.findHotbarNot(player, Items.GLOWSTONE);
                }
                if (slot < 0) { abort(player, "message.autosafeanchor.no_totem"); return false; }
                AimUtil.selectSlot(player, slot);
                next(Stage.LOOK_ANCHOR, cfg.switchDelayMs);
                return true;
            }
            case LOOK_ANCHOR: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                if (aim == null) {
                    // щит уже стоит в мире клиента, поэтому луч сам обходит его
                    aim = AimUtil.findVisibleHit(world, player, anchorPos, null, null);
                    if (aim == null) aim = AimUtil.facingHit(player, anchorPos);
                }
                if (AimUtil.rotateTo(player, aim.getPos(), cfg.rotateSpeed, cfg.smoothing)) {
                    next(Stage.EXPLODE, cfg.explodeDelayMs);
                    return true;
                }
                return false;
            }
            case EXPLODE: {
                if (anchorOk && (!cfg.waitChargeConfirm || anchorState.get(RespawnAnchorBlock.CHARGES) > 0)) {
                    BlockHitResult look = AimUtil.lookRaycast(world, player);
                    BlockHitResult use = (look != null && look.getType() == HitResult.Type.BLOCK
                            && look.getBlockPos().equals(anchorPos)) ? look : aim;
                    String summary = damageSummary(world, player);
                    AimUtil.click(client, player, use);
                    player.sendMessage(summary != null ? Text.literal(summary) : Text.translatable("message.autosafeanchor.done"), true);
                }
                stage = Stage.IDLE;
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
        waitTicks = AutoAnchorConfig.toTicks(delayMs);
    }

    private static void abort(ClientPlayerEntity player, String key) {
        stage = Stage.IDLE;
        player.sendMessage(Text.translatable(key), true);
    }

    // ------------------------------------------------------------------ математика щита

    private static float currentExposure(ClientWorld world, ClientPlayerEntity player, BlockPos anchor) {
        return ExplosionMath.visible(world, player, Vec3d.ofCenter(anchor), new Box(anchor)).exposure(null);
    }

    private static String damageSummary(ClientWorld world, ClientPlayerEntity player) {
        if (!AutoAnchorConfig.get().showDamage || startExposure < 0.0f) return null;
        Vec3d src = Vec3d.ofCenter(anchorPos);
        float before = ExplosionMath.estimateDamage(world, player, src, ExplosionMath.ANCHOR_POWER, startExposure);
        float after = ExplosionMath.estimateDamage(world, player, src, ExplosionMath.ANCHOR_POWER, currentExposure(world, player, anchorPos));
        return String.format(Locale.ROOT, "Auto Safe Anchor: урон ≈ %.1f♥ → %.1f♥", before / 2.0f, after / 2.0f);
    }

    private record Candidate(BlockPos cell, float exposure, double dist) {
    }

    /**
     * Ищет клетку для светокамня, которая сильнее всего снижает урон по игроку.
     * Перебираются все клетки вокруг якоря в кубе 5x5x5 (включая диагональные), для каждой считается экспозиция по формуле
     * взрыва. Берётся клетка с наименьшей экспозицией, для которой есть видимая опора (не сам якорь, иначе он зарядится ещё раз).
     *
     * @return клик для установки или null, если ни одна клетка не даёт заметного выигрыша
     */
    private static BlockHitResult planShield(ClientWorld world, ClientPlayerEntity player, BlockPos anchor) {
        Vec3d source = Vec3d.ofCenter(anchor);
        ExplosionMath.Visible vis = ExplosionMath.visible(world, player, source, new Box(anchor));
        float base = vis.exposure(null);
        if (base <= 0.02f) return null; // уже и так защищены

        Vec3d eye = player.getEyePos();
        Box playerBox = player.getBoundingBox();
        List<Candidate> candidates = new ArrayList<>();

        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos cell = anchor.add(dx, dy, dz);
                    if (cell.equals(anchor)) continue;
                    if (!world.getBlockState(cell).isReplaceable()) continue;
                    Box cb = new Box(cell);
                    if (playerBox.intersects(cb)) continue;
                    double dist = Vec3d.ofCenter(cell).distanceTo(eye);
                    if (dist > 6.0) continue;
                    float e = vis.exposure(cb);
                    if (e <= base - MIN_GAIN) candidates.add(new Candidate(cell, e, dist));
                }
            }
        }
        if (candidates.isEmpty()) return null;

        candidates.sort(Comparator.<Candidate>comparingDouble(c -> c.exposure()).thenComparingDouble(c -> c.dist()));

        int limit = Math.min(candidates.size(), 16);
        for (int i = 0; i < limit; i++) {
            BlockPos cell = candidates.get(i).cell();
            for (Direction d : Direction.values()) {
                BlockPos support = cell.offset(d);
                if (support.equals(anchor)) continue;
                BlockState s = world.getBlockState(support);
                if (s.isAir() || s.isReplaceable() || !s.isSolidBlock(world, support)) continue;
                BlockHitResult hit = AimUtil.findVisibleHit(world, player, support, d.getOpposite(), null);
                if (hit != null) return hit;
            }
        }
        return null;
    }
}
