package com.example.autosafeanchor;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

/**
 * Авто-слом щита (клиент): когда ты бьёшь игрока, который держит щит перед тобой, в момент удара
 * в руку берётся топор из хотбара, а через заданное время возвращается прежний предмет.
 * Клавиша J включает/выключает.
 */
public final class ShieldBreaker {
    private static KeyBinding toggleKey;
    private static int restoreSlot = -1;
    private static int restoreWait;

    private ShieldBreaker() {
    }

    public static void register(KeyBinding.Category category) {
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.shield", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
        ClientTickEvents.END_CLIENT_TICK.register(ShieldBreaker::tick);

        // Вызывается в начале attackEntity, до отправки пакета: смена слота успевает уйти на сервер раньше удара.
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> {
            AutoAnchorConfig cfg = AutoAnchorConfig.get();
            if (!world.isClient() || !cfg.shieldBreakEnabled) return ActionResult.PASS;
            if (!(entity instanceof PlayerEntity target) || target == player) return ActionResult.PASS;
            if (!target.isBlocking() || !shieldFacesAttacker(target, player)) return ActionResult.PASS;
            if (player.getMainHandStack().isIn(ItemTags.AXES)) return ActionResult.PASS;

            int axe = -1;
            for (int i = 0; i < 9; i++) {
                if (player.getInventory().getStack(i).isIn(ItemTags.AXES)) { axe = i; break; }
            }
            if (axe < 0) return ActionResult.PASS;

            if (restoreSlot < 0) restoreSlot = player.getInventory().getSelectedSlot();
            restoreWait = Math.max(1, AutoAnchorConfig.toTicks(cfg.shieldBreakRestoreMs));
            player.getInventory().setSelectedSlot(axe);
            return ActionResult.PASS;
        });
    }

    /** Щит блокирует только удары спереди: как в ванили, смотрим на скалярное произведение по горизонтали. */
    private static boolean shieldFacesAttacker(PlayerEntity target, PlayerEntity attacker) {
        Vec3d d = target.getPos().subtract(attacker.getPos());
        d = new Vec3d(d.x, 0.0, d.z);
        if (d.lengthSquared() < 1.0E-6) return true;
        return d.normalize().dotProduct(target.getRotationVec(1.0f)) < 0.0;
    }

    private static void tick(MinecraftClient client) {
        ClientPlayerEntity player = client.player;

        while (toggleKey.wasPressed()) {
            AutoAnchorConfig cfg = AutoAnchorConfig.get();
            cfg.shieldBreakEnabled = !cfg.shieldBreakEnabled;
            AutoAnchorConfig.save();
            if (player != null) {
                player.sendMessage(Text.translatable(cfg.shieldBreakEnabled
                        ? "message.autosafeanchor.shield_on" : "message.autosafeanchor.shield_off"), true);
            }
        }

        if (player == null) {
            restoreSlot = -1;
            return;
        }
        if (restoreSlot >= 0) {
            if (restoreWait > 0) {
                restoreWait--;
                return;
            }
            player.getInventory().setSelectedSlot(restoreSlot);
            restoreSlot = -1;
        }
    }
}
