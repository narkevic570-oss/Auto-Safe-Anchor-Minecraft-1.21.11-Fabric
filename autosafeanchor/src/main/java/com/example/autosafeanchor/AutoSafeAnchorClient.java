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
import net.minecraft.item.Item;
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
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Client-only. После установки якоря возрождения:
 * светокамень -> один заряд -> камера на пустую клетку рядом с якорем -> светокамень туда
 * -> тотем в руку -> камера на ВИДИМУЮ точку якоря (луч не упирается в светокамень) -> ПКМ (взрыв).
 *
 * V — вкл/выкл якорь, G — вкл/выкл авто-тотем, B — меню настроек.
 */
public class AutoSafeAnchorClient implements ClientModInitializer {
    public static final String MOD_ID = "autosafeanchor";

    private static final int TIMEOUT = 200;          // тиков на весь макрос
    private static final double REACH = 4.4;         // безопасная дальность клика по блоку
    private static final float MIN_STEP = 2.5f;      // минимальный шаг камеры, чтобы не "ползти" вечно
    private static final double[] SAMPLES = {0.0, -0.3, 0.3};
    private static final int MAX_STEPS_PER_TICK = 24;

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
        ClientLifecycleEvents.CLIENT_STOPPING.register(c -> AutoAnchorConfig.save());

        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient() && AutoAnchorConfig.get().anchorEnabled && stage == Stage.IDLE && hand == Hand.MAIN_HAND
                    && world.getRegistryKey() != World.NETHER
                    && player.getStackInHand(hand).isOf(Items.RESPAWN_ANCHOR)) {
                BlockPos clicked = hit.getBlockPos();
                anchorPos = world.getBlockState(clicked).isReplaceable() ? clicked : clicked.offset(hit.getSide());
                cellPlacement = null;
                aim = null;
                age = 0;
                waitTicks = 0;
                stage = Stage.WAIT_ANCHOR;
            }
            return ActionResult.PASS; // обычная установка блока идёт как обычно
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

        // Если задержки 0 и камера мгновенная, весь макрос выполняется в один тик.
        for (int i = 0; i < MAX_STEPS_PER_TICK && stage != Stage.IDLE; i++) {
            if (!step(client, player, world)) break;
            if (waitTicks > 0) break;
        }
    }

    /** @return true, если шаг выполнен и можно сразу идти дальше (без ожидания следующего тика). */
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
                if (age > 10) stage = Stage.IDLE; // якорь так и не поставился
                return false;
            }
            case PICK_GLOWSTONE: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                int slot = findHotbar(player, Items.GLOWSTONE);
                if (slot < 0) { abort(player, "message.autosafeanchor.no_glowstone"); return false; }
                selectSlot(player, slot);
                next(Stage.CHARGE, cfg.switchDelayMs);
                return true;
            }
            case CHARGE: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                BlockHitResult hit = findVisibleHit(world, player, anchorPos, null, null);
                if (hit == null) hit = facingHit(player, anchorPos);
                click(client, player, hit); // ровно один заряд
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
                cellPlacement = findPlacement(world, player, anchorPos);
                next(cellPlacement != null ? Stage.LOOK_CELL : Stage.PICK_TOTEM, 0);
                return true;
            }
            case LOOK_CELL: {
                if (rotateTo(player, cellPlacement.getPos())) {
                    next(Stage.PLACE_GLOWSTONE, 0);
                    return true;
                }
                return false;
            }
            case PLACE_GLOWSTONE: {
                if (!player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    int slot = findHotbar(player, Items.GLOWSTONE);
                    if (slot >= 0) selectSlot(player, slot);
                }
                if (player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    click(client, player, cellPlacement);
                }
                next(Stage.PICK_TOTEM, cfg.placeDelayMs);
                return true;
            }
            case PICK_TOTEM: {
                int slot = findHotbar(player, Items.TOTEM_OF_UNDYING);
                if (slot < 0 && player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                    slot = findHotbarNot(player, Items.GLOWSTONE); // тотем в левой руке, в правой что угодно, но не светокамень
                }
                if (slot < 0) { abort(player, "message.autosafeanchor.no_totem"); return false; }
                selectSlot(player, slot);
                next(Stage.LOOK_ANCHOR, cfg.switchDelayMs);
                return true;
            }
            case LOOK_ANCHOR: {
                if (!anchorOk) { stage = Stage.IDLE; return false; }
                if (aim == null) {
                    // светокамень уже стоит в мире клиента, поэтому луч сам обходит его
                    aim = findVisibleHit(world, player, anchorPos, null, null);
                    if (aim == null) aim = facingHit(player, anchorPos);
                }
                if (rotateTo(player, aim.getPos())) {
                    next(Stage.EXPLODE, cfg.explodeDelayMs);
                    return true;
                }
                return false;
            }
            case EXPLODE: {
                if (anchorOk && (!cfg.waitChargeConfirm || anchorState.get(RespawnAnchorBlock.CHARGES) > 0)) {
                    BlockHitResult look = lookRaycast(world, player);
                    BlockHitResult use = (look != null && look.getType() == HitResult.Type.BLOCK
                            && look.getBlockPos().equals(anchorPos)) ? look : aim;
                    click(client, player, use);
                }
                stage = Stage.IDLE;
                player.sendMessage(Text.translatable("message.autosafeanchor.done"), true);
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

    // ------------------------------------------------------------------ инвентарь и клики

    private static int findHotbar(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static int findHotbarNot(ClientPlayerEntity player, Item item) {
        int cur = player.getInventory().getSelectedSlot();
        if (!player.getInventory().getStack(cur).isOf(item)) return cur;
        for (int i = 0; i < 9; i++) {
            if (!player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static void selectSlot(ClientPlayerEntity player, int slot) {
        if (player.getInventory().getSelectedSlot() != slot) {
            player.getInventory().setSelectedSlot(slot);
        }
    }

    private static void click(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        if (result.isAccepted()) player.swingHand(Hand.MAIN_HAND);
    }

    // ------------------------------------------------------------------ математика

    /** Запасной вариант: грань блока, обращённая к игроку. */
    private static BlockHitResult facingHit(ClientPlayerEntity player, BlockPos pos) {
        Vec3d center = Vec3d.ofCenter(pos);
        Vec3d d = player.getEyePos().subtract(center);
        Direction side = Direction.getFacing(d.x, d.y, d.z);
        Vec3d hit = center.add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5);
        return new BlockHitResult(hit, side, pos, false);
    }

    /** Реальный луч из глаз по направлению взгляда. */
    private static BlockHitResult lookRaycast(ClientWorld world, ClientPlayerEntity player) {
        Vec3d eye = player.getEyePos();
        Vec3d end = eye.add(player.getRotationVec(1.0f).multiply(5.0));
        return world.raycast(new RaycastContext(eye, end,
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
    }

    /**
     * Ищет точку на блоке, которую игрок реально видит: из глаз пускается луч на сетку точек по граням,
     * луч обязан попасть именно в этот блок (не в светокамень или другую преграду).
     * Из подходящих выбирается та, до которой камере поворачивать меньше всего.
     *
     * @param onlySide если не null, нужна только эта грань
     * @param shield   гипотетический блок-преграда (клетка будущего светокамня) или null
     */
    private static BlockHitResult findVisibleHit(ClientWorld world, ClientPlayerEntity player, BlockPos block,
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

                    Vec3d end = eye.add(dir.multiply((len + 0.6) / len)); // чуть дальше точки, чтобы луч точно вошёл в блок
                    BlockHitResult hit = world.raycast(new RaycastContext(eye, end,
                            RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));

                    if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(block)) continue;
                    if (onlySide != null && hit.getSide() != onlySide) continue;
                    if (eye.distanceTo(hit.getPos()) > REACH) continue;
                    if (shieldBox != null && shieldBox.raycast(eye, hit.getPos()).isPresent()) continue;

                    Vec3d hd = hit.getPos().subtract(eye).normalize();
                    double score = 1.0 - hd.dotProduct(look); // 0 = ровно туда, куда уже смотрим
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
     * Выбирает клетку для светокамня: пустая, рядом с якорем, ближайшая к игроку.
     * Предпочитаются клетки, после заполнения которых якорь всё ещё виден (взрыв можно навести аккуратно).
     * Опорный блок не может быть самим якорем (иначе светокамень зарядит его второй раз).
     */
    private static BlockHitResult findPlacement(ClientWorld world, ClientPlayerEntity player, BlockPos anchor) {
        Vec3d eye = player.getEyePos();
        List<BlockHitResult> candidates = new ArrayList<>();

        for (Direction n : Direction.values()) {
            BlockPos cell = anchor.offset(n);
            if (!world.getBlockState(cell).isReplaceable()) continue;
            if (player.getBoundingBox().intersects(new Box(cell))) continue;

            for (Direction d : Direction.values()) {
                BlockPos support = cell.offset(d);
                if (support.equals(anchor)) continue;
                BlockState s = world.getBlockState(support);
                if (s.isAir() || s.isReplaceable() || !s.isSolidBlock(world, support)) continue;

                BlockHitResult hit = findVisibleHit(world, player, support, d.getOpposite(), null);
                if (hit != null) candidates.add(hit);
            }
        }
        if (candidates.isEmpty()) return null;

        candidates.sort(Comparator.comparingDouble(h ->
                Vec3d.ofCenter(h.getBlockPos().offset(h.getSide())).squaredDistanceTo(eye)));

        for (BlockHitResult c : candidates) {
            BlockPos cell = c.getBlockPos().offset(c.getSide());
            if (findVisibleHit(world, player, anchor, null, new Box(cell)) != null) return c;
        }
        return candidates.get(0);
    }

    /**
     * Поворот камеры по прямой в пространстве углов (yaw/pitch меняются пропорционально).
     * Шаг = min(скорость, max(MIN_STEP, расстояние * k)), где k зависит от плавности.
     *
     * @return true, когда камера дошла до цели
     */
    private static boolean rotateTo(ClientPlayerEntity player, Vec3d target) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();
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

        float k = 1.0f - 0.65f * cfg.smoothing;
        float step = Math.min(cfg.rotateSpeed, Math.max(MIN_STEP, dist * k));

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
