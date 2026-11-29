package com.example.autosafeanchor;

import net.fabricmc.api.ClientModInitializer;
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
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.lwjgl.glfw.GLFW;

/**
 * Client-only. После установки якоря возрождения:
 * светокамень -> зарядка (1 раз) -> камера на пустую клетку рядом с якорем -> светокамень туда
 * -> тотем в руку -> камера на якорь -> ПКМ (взрыв).
 * Работает только если включён клавишей (по умолчанию V).
 */
public class AutoSafeAnchorClient implements ClientModInitializer {
    public static final String MOD_ID = "autosafeanchor";

    // --- Настройки ---
    private static final float ROTATE_SPEED = 30.0f; // градусов за тик (меньше = плавнее/медленнее)
    private static final int STEP_DELAY = 1;         // пауза между шагами в тиках
    private static final int TIMEOUT = 120;          // общий таймаут макроса в тиках

    private enum Stage {
        IDLE, WAIT_ANCHOR, PICK_GLOWSTONE, CHARGE, LOOK_CELL, PLACE_GLOWSTONE, PICK_TOTEM, LOOK_ANCHOR, EXPLODE
    }

    private static KeyBinding toggleKey;
    private static boolean enabled = false;
    private static Stage stage = Stage.IDLE;
    private static BlockPos anchorPos;
    private static BlockHitResult cellPlacement;
    private static boolean chargeClicked;
    private static int delay;
    private static int age;

    @Override
    public void onInitializeClient() {
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_V, category));

        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            if (world.isClient() && enabled && stage == Stage.IDLE && hand == Hand.MAIN_HAND
                    && world.getRegistryKey() != World.NETHER
                    && player.getStackInHand(hand).isOf(Items.RESPAWN_ANCHOR)) {
                BlockPos clicked = hit.getBlockPos();
                anchorPos = world.getBlockState(clicked).isReplaceable() ? clicked : clicked.offset(hit.getSide());
                cellPlacement = null;
                chargeClicked = false;
                age = 0;
                delay = 0;
                stage = Stage.WAIT_ANCHOR;
            }
            return ActionResult.PASS; // обычная установка блока идёт как обычно
        });

        ClientTickEvents.END_CLIENT_TICK.register(AutoSafeAnchorClient::tick);
    }

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;
        ClientWorld world = client.world;

        while (toggleKey.wasPressed()) {
            enabled = !enabled;
            stage = Stage.IDLE;
            if (player != null) {
                player.sendMessage(Text.translatable(enabled ? "message.autosafeanchor.on" : "message.autosafeanchor.off"), true);
            }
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
        if (delay > 0) {
            delay--;
            return;
        }

        BlockState anchorState = world.getBlockState(anchorPos);

        switch (stage) {
            case WAIT_ANCHOR -> {
                if (anchorState.isOf(Blocks.RESPAWN_ANCHOR)) next(Stage.PICK_GLOWSTONE);
            }
            case PICK_GLOWSTONE -> {
                if (!anchorState.isOf(Blocks.RESPAWN_ANCHOR)) { stage = Stage.IDLE; return; }
                int slot = findHotbar(player, Items.GLOWSTONE);
                if (slot < 0) { abort(player, "message.autosafeanchor.no_glowstone"); return; }
                player.getInventory().setSelectedSlot(slot);
                next(Stage.CHARGE);
            }
            case CHARGE -> {
                if (!anchorState.isOf(Blocks.RESPAWN_ANCHOR)) { stage = Stage.IDLE; return; }
                if (!chargeClicked) {
                    click(client, player, anchorHit(player, anchorPos)); // ровно один заряд
                    chargeClicked = true;
                } else if (anchorState.get(RespawnAnchorBlock.CHARGES) >= 1) {
                    cellPlacement = findPlacement(world, player, anchorPos);
                    next(cellPlacement != null ? Stage.LOOK_CELL : Stage.PICK_TOTEM);
                }
            }
            case LOOK_CELL -> {
                if (rotateTo(player, cellPlacement.getPos())) next(Stage.PLACE_GLOWSTONE);
            }
            case PLACE_GLOWSTONE -> {
                if (!player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    int slot = findHotbar(player, Items.GLOWSTONE);
                    if (slot >= 0) player.getInventory().setSelectedSlot(slot);
                }
                if (player.getMainHandStack().isOf(Items.GLOWSTONE)) {
                    click(client, player, cellPlacement);
                }
                next(Stage.PICK_TOTEM);
            }
            case PICK_TOTEM -> {
                int slot = findHotbar(player, Items.TOTEM_OF_UNDYING);
                if (slot < 0) { abort(player, "message.autosafeanchor.no_totem"); return; }
                player.getInventory().setSelectedSlot(slot);
                next(Stage.LOOK_ANCHOR);
            }
            case LOOK_ANCHOR -> {
                if (rotateTo(player, Vec3d.ofCenter(anchorPos))) next(Stage.EXPLODE);
            }
            case EXPLODE -> {
                if (anchorState.isOf(Blocks.RESPAWN_ANCHOR) && anchorState.get(RespawnAnchorBlock.CHARGES) > 0) {
                    click(client, player, anchorHit(player, anchorPos)); // тотем в руке -> взрыв
                }
                stage = Stage.IDLE;
                player.sendMessage(Text.translatable("message.autosafeanchor.done"), true);
            }
            default -> stage = Stage.IDLE;
        }
    }

    private static void next(Stage s) {
        stage = s;
        delay = STEP_DELAY;
    }

    private static void abort(ClientPlayerEntity player, String key) {
        stage = Stage.IDLE;
        player.sendMessage(Text.translatable(key), true);
    }

    private static int findHotbar(ClientPlayerEntity player, Item item) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(item)) return i;
        }
        return -1;
    }

    private static void click(MinecraftClient client, ClientPlayerEntity player, BlockHitResult hit) {
        ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
        if (result.isAccepted()) player.swingHand(Hand.MAIN_HAND);
    }

    /** Клик по грани якоря, обращённой к игроку. */
    private static BlockHitResult anchorHit(ClientPlayerEntity player, BlockPos pos) {
        Vec3d center = Vec3d.ofCenter(pos);
        Vec3d d = player.getEyePos().subtract(center);
        Direction side = Direction.getFacing(d.x, d.y, d.z);
        Vec3d hit = center.add(side.getOffsetX() * 0.5, side.getOffsetY() * 0.5, side.getOffsetZ() * 0.5);
        return new BlockHitResult(hit, side, pos, false);
    }

    /**
     * Ищет пустую клетку, соседнюю с якорем и ближайшую к игроку, и опорный блок,
     * по грани которого можно поставить светокамень (сам якорь не трогаем, чтобы не зарядить его ещё раз).
     */
    private static BlockHitResult findPlacement(ClientWorld world, ClientPlayerEntity player, BlockPos anchor) {
        Vec3d eye = player.getEyePos();
        BlockHitResult best = null;
        double bestDist = Double.MAX_VALUE;

        for (Direction n : Direction.values()) {
            BlockPos cell = anchor.offset(n);
            if (!world.getBlockState(cell).isReplaceable()) continue;
            if (player.getBoundingBox().intersects(new Box(cell))) continue;

            double cellDist = Vec3d.ofCenter(cell).squaredDistanceTo(eye);
            if (cellDist >= bestDist) continue;

            for (Direction d : Direction.values()) {
                BlockPos support = cell.offset(d);
                if (support.equals(anchor)) continue;
                BlockState s = world.getBlockState(support);
                if (s.isAir() || s.isReplaceable() || !s.isSolidBlock(world, support)) continue;

                Direction face = d.getOpposite(); // грань опоры, смотрящая в клетку
                Vec3d hit = Vec3d.ofCenter(support).add(face.getOffsetX() * 0.5, face.getOffsetY() * 0.5, face.getOffsetZ() * 0.5);
                best = new BlockHitResult(hit, face, support, false);
                bestDist = cellDist;
                break;
            }
        }
        return best;
    }

    /** Плавный поворот камеры. true — когда этот шаг дошёл до цели. */
    private static boolean rotateTo(ClientPlayerEntity player, Vec3d target) {
        Vec3d eye = player.getEyePos();
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float targetPitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(dy, horizontal)), -90.0f, 90.0f);

        float dYaw = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float dPitch = targetPitch - player.getPitch();

        player.setYaw(player.getYaw() + MathHelper.clamp(dYaw, -ROTATE_SPEED, ROTATE_SPEED));
        player.setPitch(player.getPitch() + MathHelper.clamp(dPitch, -ROTATE_SPEED, ROTATE_SPEED));

        return Math.abs(dYaw) <= ROTATE_SPEED && Math.abs(dPitch) <= ROTATE_SPEED;
    }
}
