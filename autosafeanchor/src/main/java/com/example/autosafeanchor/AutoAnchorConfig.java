package com.example.autosafeanchor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Настройки мода. Задержки хранятся в миллисекундах (1 тик = 50 мс).
 * Файл: .minecraft/config/autosafeanchor.json. Сохраняется при любом закрытии меню,
 * при включении/выключении модулей и при выходе из игры.
 */
public class AutoAnchorConfig {
    public static final int MS_PER_TICK = 50;
    private static final Logger LOGGER = LoggerFactory.getLogger("autosafeanchor");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static AutoAnchorConfig instance = new AutoAnchorConfig();

    // ---------- общее ----------
    /** Как показывать задержки в меню: true = тики, false = миллисекунды. */
    public boolean useTicks = false;

    // ---------- модуль «Якорь» ----------
    public boolean anchorEnabled = false;
    public int switchDelayMs = 0;
    public int chargeDelayMs = 0;
    public int placeDelayMs = 0;
    public int explodeDelayMs = 0;
    /** Максимальная скорость камеры, градусов за тик (180 = мгновенно). */
    public float rotateSpeed = 90.0f;
    /** Плавность камеры 0..1. */
    public float smoothing = 0.4f;
    /** Ждать подтверждения заряда от сервера. */
    public boolean waitChargeConfirm = false;

    // ---------- модуль «Авто-тотем» ----------
    public boolean totemEnabled = false;
    /** true = всегда держать тотем в левой руке, false = только после срабатывания тотема. */
    public boolean totemAlways = true;
    /** Открывать инвентарь и наводить курсор (false = обмен без открытия окна). */
    public boolean totemOpenInventory = true;
    /** Пауза между срабатыванием/пропажей тотема и началом действий. */
    public int totemReactDelayMs = 0;
    /** Пауза после открытия инвентаря, до движения курсора. */
    public int totemOpenDelayMs = 0;
    /** Пауза между наведением на тотем и нажатием F. */
    public int totemSwapDelayMs = 0;
    /** Пауза между нажатием F и закрытием инвентаря. */
    public int totemCloseDelayMs = 0;
    /** Скорость курсора в пикселях GUI за тик (400 = мгновенно). */
    public float cursorSpeed = 120.0f;

    public static AutoAnchorConfig get() {
        return instance;
    }

    public static int toTicks(int ms) {
        return Math.max(0, Math.round(ms / (float) MS_PER_TICK));
    }

    /** Сброс настроек; включённость модулей не меняется. */
    public static void resetToDefaults() {
        AutoAnchorConfig old = instance;
        instance = new AutoAnchorConfig();
        instance.anchorEnabled = old.anchorEnabled;
        instance.totemEnabled = old.totemEnabled;
        instance.useTicks = old.useTicks;
    }

    private void sanitize() {
        switchDelayMs = clamp(switchDelayMs, 0, 2000);
        chargeDelayMs = clamp(chargeDelayMs, 0, 2000);
        placeDelayMs = clamp(placeDelayMs, 0, 2000);
        explodeDelayMs = clamp(explodeDelayMs, 0, 2000);
        totemReactDelayMs = clamp(totemReactDelayMs, 0, 2000);
        totemOpenDelayMs = clamp(totemOpenDelayMs, 0, 2000);
        totemSwapDelayMs = clamp(totemSwapDelayMs, 0, 2000);
        totemCloseDelayMs = clamp(totemCloseDelayMs, 0, 2000);
        rotateSpeed = Math.max(1.0f, Math.min(180.0f, rotateSpeed));
        smoothing = Math.max(0.0f, Math.min(1.0f, smoothing));
        cursorSpeed = Math.max(5.0f, Math.min(400.0f, cursorSpeed));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("autosafeanchor.json");
    }

    public static void load() {
        Path p = path();
        try {
            if (Files.exists(p)) {
                try (Reader r = Files.newBufferedReader(p)) {
                    AutoAnchorConfig c = GSON.fromJson(r, AutoAnchorConfig.class);
                    if (c != null) instance = c;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Конфиг повреждён, сохраняю копию .bak и беру значения по умолчанию", e);
            try {
                Files.move(p, p.resolveSibling("autosafeanchor.json.bak"), StandardCopyOption.REPLACE_EXISTING);
            } catch (Exception ignored) {
            }
            instance = new AutoAnchorConfig();
        }
        instance.sanitize();
        save(); // сразу создаём файл, чтобы он был виден в папке config
    }

    public static void save() {
        try {
            instance.sanitize();
            Path p = path();
            Files.createDirectories(p.getParent());
            Path tmp = p.resolveSibling("autosafeanchor.json.tmp");
            try (Writer w = Files.newBufferedWriter(tmp)) {
                GSON.toJson(instance, w);
            }
            try {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.warn("Не удалось сохранить конфиг", e);
        }
    }
}
