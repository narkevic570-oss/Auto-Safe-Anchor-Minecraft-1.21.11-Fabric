package com.example.autosafeanchor;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

/** Настройки мода. Хранятся в миллисекундах; 1 тик = 50 мс. Файл: config/autosafeanchor.json */
public class AutoAnchorConfig {
    public static final int MS_PER_TICK = 50;
    private static final Logger LOGGER = LoggerFactory.getLogger("autosafeanchor");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static AutoAnchorConfig instance = new AutoAnchorConfig();

    /** Как показывать задержки в меню: true = тики, false = миллисекунды. */
    public boolean useTicks = false;

    /** Задержка после смены слота хотбара (светокамень/тотем), мс. */
    public int switchDelayMs = 0;
    /** Задержка после зарядки якоря, мс. */
    public int chargeDelayMs = 0;
    /** Задержка после установки светокамня, мс. */
    public int placeDelayMs = 0;
    /** Задержка между наведением на якорь и взрывом, мс. */
    public int explodeDelayMs = 0;

    /** Максимальная скорость камеры, градусов за тик (180 = мгновенно). */
    public float rotateSpeed = 90.0f;
    /** Плавность камеры 0..1 (0 = линейно, 1 = сильное замедление к цели). */
    public float smoothing = 0.4f;

    /** Ждать, пока сервер подтвердит заряд, прежде чем идти дальше (медленнее, но надёжнее). */
    public boolean waitChargeConfirm = false;

    public static AutoAnchorConfig get() {
        return instance;
    }

    public static int toTicks(int ms) {
        return Math.max(0, Math.round(ms / (float) MS_PER_TICK));
    }

    public static void resetToDefaults() {
        instance = new AutoAnchorConfig();
    }

    private void sanitize() {
        switchDelayMs = clamp(switchDelayMs, 0, 2000);
        chargeDelayMs = clamp(chargeDelayMs, 0, 2000);
        placeDelayMs = clamp(placeDelayMs, 0, 2000);
        explodeDelayMs = clamp(explodeDelayMs, 0, 2000);
        rotateSpeed = Math.max(1.0f, Math.min(180.0f, rotateSpeed));
        smoothing = Math.max(0.0f, Math.min(1.0f, smoothing));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("autosafeanchor.json");
    }

    public static void load() {
        try {
            Path p = path();
            if (Files.exists(p)) {
                try (Reader r = Files.newBufferedReader(p)) {
                    AutoAnchorConfig c = GSON.fromJson(r, AutoAnchorConfig.class);
                    if (c != null) instance = c;
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Не удалось прочитать конфиг, используются значения по умолчанию", e);
        }
        instance.sanitize();
    }

    public static void save() {
        try {
            instance.sanitize();
            try (Writer w = Files.newBufferedWriter(path())) {
                GSON.toJson(instance, w);
            }
        } catch (Exception e) {
            LOGGER.warn("Не удалось сохранить конфиг", e);
        }
    }
}
