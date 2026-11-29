package com.example.autosafeanchor;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/** Меню настроек (клавиша B по умолчанию). */
public class AnchorConfigScreen extends Screen {
    private final Screen parent;

    public AnchorConfigScreen(Screen parent) {
        super(Text.literal("Auto Safe Anchor — настройки"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        AutoAnchorConfig c = AutoAnchorConfig.get();
        final int w = 150, h = 20, gap = 10, row = 24;
        int left = this.width / 2 - w - gap / 2;
        int right = this.width / 2 + gap / 2;
        int top = Math.max(40, this.height / 2 - 75);

        // Ряд 0: единицы + подтверждение заряда
        addDrawableChild(ButtonWidget.builder(unitsText(c), b -> {
            c.useTicks = !c.useTicks;
            this.clearAndInit();
        }).dimensions(left, top, w, h).build());

        addDrawableChild(ButtonWidget.builder(confirmText(c), b -> {
            c.waitChargeConfirm = !c.waitChargeConfirm;
            b.setMessage(confirmText(c));
        }).dimensions(right, top, w, h).build());

        // Ряд 1-2: задержки
        addDrawableChild(delaySlider(left, top + row, w, h, "Смена слота", c.switchDelayMs, v -> c.switchDelayMs = (int) Math.round(v), c));
        addDrawableChild(delaySlider(right, top + row, w, h, "После заряда", c.chargeDelayMs, v -> c.chargeDelayMs = (int) Math.round(v), c));
        addDrawableChild(delaySlider(left, top + row * 2, w, h, "После светокамня", c.placeDelayMs, v -> c.placeDelayMs = (int) Math.round(v), c));
        addDrawableChild(delaySlider(right, top + row * 2, w, h, "Перед взрывом", c.explodeDelayMs, v -> c.explodeDelayMs = (int) Math.round(v), c));

        // Ряд 3: камера
        addDrawableChild(new ValueSlider(left, top + row * 3, w, h, "Скорость камеры", 5, 180, 1, c.rotateSpeed,
                v -> c.rotateSpeed = (float) v, v -> (int) v + "°/тик"));
        addDrawableChild(new ValueSlider(right, top + row * 3, w, h, "Плавность", 0, 100, 1, c.smoothing * 100.0,
                v -> c.smoothing = (float) (v / 100.0), v -> (int) v + "%"));

        // Ряд 4: сброс / готово
        addDrawableChild(ButtonWidget.builder(Text.literal("Сбросить"), b -> {
            AutoAnchorConfig.resetToDefaults();
            this.clearAndInit();
        }).dimensions(left, top + row * 4 + 6, w, h).build());

        addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> this.close())
                .dimensions(right, top + row * 4 + 6, w, h).build());
    }

    private static Text unitsText(AutoAnchorConfig c) {
        return Text.literal("Единицы: " + (c.useTicks ? "тики" : "миллисекунды"));
    }

    private static Text confirmText(AutoAnchorConfig c) {
        return Text.literal("Ждать заряд: " + (c.waitChargeConfirm ? "ДА" : "НЕТ"));
    }

    private static ValueSlider delaySlider(int x, int y, int w, int h, String label, int currentMs,
                                           DoubleConsumer setter, AutoAnchorConfig c) {
        double step = c.useTicks ? AutoAnchorConfig.MS_PER_TICK : 1;
        DoubleFunction<String> fmt = v -> c.useTicks
                ? Math.round(v / AutoAnchorConfig.MS_PER_TICK) + " т."
                : (int) Math.round(v) + " мс";
        return new ValueSlider(x, y, w, h, label, 0, 500, step, currentMs, setter, fmt);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 0xFFFFFFFF);
        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("Игра обрабатывает действия по тикам: 1 тик = 50 мс, 0 = в тот же тик"),
                this.width / 2, 25, 0xFFAAAAAA);
    }

    @Override
    public void close() {
        AutoAnchorConfig.save();
        if (this.client != null) this.client.setScreen(parent);
    }

    /** Слайдер с произвольным диапазоном, шагом и форматом текста. */
    private static class ValueSlider extends SliderWidget {
        private final String label;
        private final double min, max, step;
        private final DoubleConsumer setter;
        private final DoubleFunction<String> fmt;

        ValueSlider(int x, int y, int w, int h, String label, double min, double max, double step,
                    double current, DoubleConsumer setter, DoubleFunction<String> fmt) {
            super(x, y, w, h, Text.empty(), Math.max(0.0, Math.min(1.0, (current - min) / (max - min))));
            this.label = label;
            this.min = min;
            this.max = max;
            this.step = step;
            this.setter = setter;
            this.fmt = fmt;
            updateMessage();
        }

        private double actual() {
            double v = min + (max - min) * this.value;
            v = Math.round(v / step) * step;
            return Math.max(min, Math.min(max, v));
        }

        @Override
        protected void updateMessage() {
            if (fmt == null) return;
            setMessage(Text.literal(label + ": " + fmt.apply(actual())));
        }

        @Override
        protected void applyValue() {
            if (setter != null) setter.accept(actual());
        }
    }
}
