package com.example.autosafeanchor;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Модуль «Авто-тотем» (клиент): открывает инвентарь, ведёт курсор к тотему,
 * «нажимает F» (обмен слота с левой рукой, кнопка 40) и закрывает инвентарь.
 * Клавиша G включает/выключает, все задержки и скорость курсора настраиваются в меню (B).
 */
public final class AutoTotem {
    private enum Stage { IDLE, REACT, OPEN, MOVE, SWAP, CLOSE }

    private static final int TIMEOUT = 120;
    private static final int MAX_STEPS_PER_TICK = 12;

    private static KeyBinding toggleKey;
    private static Stage stage = Stage.IDLE;
    private static int wait;
    private static int age;
    private static int targetSlotId = -1;
    private static int prevTotemCount = -1;
    private static boolean popArmed;
    private static boolean screenOpened;
    private static boolean cursorInit;
    private static double cursorX, cursorY;

    private AutoTotem() {
    }

    public static void register(KeyBinding.Category category) {
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyBinding("key.autosafeanchor.totem", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, category));
        ClientTickEvents.END_CLIENT_TICK.register(AutoTotem::tick);
    }

    public static boolean isRunning() {
        return stage != Stage.IDLE;
    }

    // ------------------------------------------------------------------ тик

    private static void tick(MinecraftClient client) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();
        ClientPlayerEntity player = client.player;

        while (toggleKey.wasPressed()) {
            cfg.totemEnabled = !cfg.totemEnabled;
            AutoAnchorConfig.save();
            abort(client);
            if (player != null) {
                player.sendMessage(Text.translatable(cfg.totemEnabled
                        ? "message.autosafeanchor.totem_on" : "message.autosafeanchor.totem_off"), true);
            }
        }

        if (player == null || client.world == null || client.interactionManager == null) {
            stage = Stage.IDLE;
            screenOpened = false;
            prevTotemCount = -1;
            return;
        }

        // Срабатывание тотема = общее число тотемов у игрока уменьшилось
        int total = countTotems(player);
        if (prevTotemCount >= 0 && total < prevTotemCount) popArmed = true;
        prevTotemCount = total;
        boolean offhandTotem = player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);
        if (offhandTotem && stage == Stage.IDLE) popArmed = false;

        if (!cfg.totemEnabled || !player.isAlive()) {
            if (stage != Stage.IDLE) abort(client);
            return;
        }

        if (stage == Stage.IDLE) {
            if (client.currentScreen != null) return;
            if (AutoSafeAnchorClient.isRunning() || CrystalAura.isRunning()) return; // не мешаем другим макросам
            if (offhandTotem) return;
            if (findTotemSlot(player) < 0) return;
            if (!cfg.totemAlways && !popArmed) return;
            stage = Stage.REACT;
            wait = AutoAnchorConfig.toTicks(cfg.totemReactDelayMs);
            age = 0;
        }

        if (++age > TIMEOUT) {
            abort(client);
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }

        for (int i = 0; i < MAX_STEPS_PER_TICK && stage != Stage.IDLE; i++) {
            if (!step(client, player)) break;
            if (wait > 0) break;
        }
    }

    /** @return true, если можно сразу выполнять следующий шаг в этом же тике. */
    private static boolean step(MinecraftClient client, ClientPlayerEntity player) {
        AutoAnchorConfig cfg = AutoAnchorConfig.get();

        switch (stage) {
            case REACT: {
                targetSlotId = findTotemSlot(player);
                if (targetSlotId < 0) { abort(client); return false; }
                next(cfg.totemOpenInventory ? Stage.OPEN : Stage.SWAP, 0);
                return true;
            }
            case OPEN: {
                client.setScreen(new TotemInventoryScreen(player));
                screenOpened = true;
                cursorInit = false;
                next(Stage.MOVE, cfg.totemOpenDelayMs);
                return true;
            }
            case MOVE: {
                if (!(client.currentScreen instanceof TotemInventoryScreen screen)) { abort(client); return false; }
                if (!player.playerScreenHandler.getSlot(targetSlotId).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                    targetSlotId = findTotemSlot(player);
                    if (targetSlotId < 0) { abort(client); return false; }
                }
                Slot slot = player.playerScreenHandler.getSlot(targetSlotId);

                double scale = client.getWindow().getScaleFactor();
                double tx = screen.slotCenterX(slot) * scale;
                double ty = screen.slotCenterY(slot) * scale;
                if (!cursorInit) {
                    cursorX = client.mouse.getX();
                    cursorY = client.mouse.getY();
                    cursorInit = true;
                }
                double dx = tx - cursorX;
                double dy = ty - cursorY;
                double dist = Math.sqrt(dx * dx + dy * dy);
                double stepPx = cfg.cursorSpeed >= 400.0f ? Double.MAX_VALUE : cfg.cursorSpeed * scale;

                boolean arrived;
                if (dist <= stepPx) {
                    cursorX = tx;
                    cursorY = ty;
                    arrived = true;
                } else {
                    cursorX += dx / dist * stepPx;
                    cursorY += dy / dist * stepPx;
                    arrived = false;
                }
                GLFW.glfwSetCursorPos(client.getWindow().getHandle(), cursorX, cursorY);

                if (arrived) {
                    next(Stage.SWAP, cfg.totemSwapDelayMs);
                    return true;
                }
                return false;
            }
            case SWAP: {
                if (targetSlotId < 0 || !player.playerScreenHandler.getSlot(targetSlotId).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                    targetSlotId = findTotemSlot(player);
                    if (targetSlotId < 0) { abort(client); return false; }
                }
                // «Нажатие F» над слотом: обмен слота с левой рукой (кнопка 40)
                client.interactionManager.clickSlot(player.playerScreenHandler.syncId, targetSlotId, 40,
                        SlotActionType.SWAP, player);
                popArmed = false;
                if (screenOpened) {
                    next(Stage.CLOSE, cfg.totemCloseDelayMs);
                    return true;
                }
                stage = Stage.IDLE;
                return false;
            }
            case CLOSE: {
                if (client.currentScreen instanceof TotemInventoryScreen) {
                    client.currentScreen.close();
                }
                screenOpened = false;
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
        wait = AutoAnchorConfig.toTicks(delayMs);
    }

    private static void abort(MinecraftClient client) {
        if (screenOpened && client.currentScreen instanceof TotemInventoryScreen) {
            client.currentScreen.close();
        }
        screenOpened = false;
        stage = Stage.IDLE;
    }

    // ------------------------------------------------------------------ инвентарь

    /** Номер слота в playerScreenHandler: 9..35 основной инвентарь, 36..44 хотбар. Сначала ищем в инвентаре. */
    private static int findTotemSlot(ClientPlayerEntity player) {
        for (int i = 9; i < 36; i++) {
            if (player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return i;
        }
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) return 36 + i;
        }
        return -1;
    }

    private static int countTotems(ClientPlayerEntity player) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            if (player.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) n++;
        }
        if (player.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) n++;
        return n;
    }

    /** Обычный экран инвентаря, но умеет сказать, где на экране центр слота (учитывает книгу рецептов). */
    static final class TotemInventoryScreen extends InventoryScreen {
        TotemInventoryScreen(ClientPlayerEntity player) {
            super(player);
        }

        double slotCenterX(Slot slot) {
            return this.x + slot.x + 8;
        }

        double slotCenterY(Slot slot) {
            return this.y + slot.y + 8;
        }
    }
}
