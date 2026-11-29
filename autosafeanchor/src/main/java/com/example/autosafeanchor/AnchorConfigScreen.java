package com.example.autosafeanchor;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/** Меню настроек (клавиша B): вкладки «Якорь» и «Тотем». */
public class AnchorConfigScreen extends Screen {
    private static int lastPage = 0;

    private final Screen parent;
    private int page = lastPage;

    public AnchorConfigScreen(Screen parent) {
        super(Text.literal("Auto Safe Anchor — настройки"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        lastPage = page;
        AutoAnchorConfig c = AutoAnchorConfig.get();
        final int w = 150, h = 20, row = 24;
        int left = this.width / 2 - 155;
        int right = this.width / 2 + 5;
        int top = Math.max(38, this.height / 2 - 82);

        // --- вкладки + единицы ---
        ButtonWidget tabAnchor = ButtonWidget.builder(Text.literal("Якорь"), b -> { page = 0; this.clearAndInit(); })
                .dimensions(left, top, 100, h).build();
        tabAnchor.active = page != 0;
        addDrawableChild(tabAnchor);

        ButtonWidget tabTotem = ButtonWidget.builder(Text.literal("Тотем"), b -> { page = 1; this.clearAndInit(); })
                .dimensions(left + 105, top, 100, h).build();
        tabTotem.active = page != 1;
        addDrawableChild(tabTotem);

        addDrawableChild(ButtonWidget.builder(Text.literal(c.useTicks ? "Единицы: тики" : "Единицы: мс"), b -> {
            c.useTicks = !c.useTicks;
            this.clearAndInit();
        }).dimensions(left + 210, top, 100, h).build());

        int y = top + row + 4;

        if (page == 0) {
            addDrawableChild(ButtonWidget.builder(onOff("Якорь", c.anchorEnabled), b -> {
                c.anchorEnabled = !c.anchorEnabled;
                b.setMessage(onOff("Якорь", c.anchorEnabled));
                AutoAnchorConfig.save();
            }).dimensions(left, y, w, h).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("Ждать заряд: " + (c.waitChargeConfirm ? "ДА" : "НЕТ")), b -> {
                c.waitChargeConfirm = !c.waitChargeConfirm;
                b.setMessage(Text.literal("Ждать заряд: " + (c.waitChargeConfirm ? "ДА" : "НЕТ")));
            }).dimensions(right, y, w, h).build());

            addDrawableChild(delaySlider(left, y + row, w, h, "Смена слота", c.switchDelayMs, v -> c.switchDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(right, y + row, w, h, "После заряда", c.chargeDelayMs, v -> c.chargeDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(left, y + row * 2, w, h, "После светокамня", c.placeDelayMs, v -> c.placeDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(right, y + row * 2, w, h, "Перед взрывом", c.explodeDelayMs, v -> c.explodeDelayMs = (int) Math.round(v), c));

            addDrawableChild(new ValueSlider(left, y + row * 3, w, h, "Скорость камеры", 5, 180, 1, c.rotateSpeed,
                    v -> c.rotateSpeed = (float) v, v -> (int) v + "°/тик"));
            addDrawableChild(new ValueSlider(right, y + row * 3, w, h, "Плавность", 0, 100, 1, c.smoothing * 100.0,
                    v -> c.smoothing = (float) (v / 100.0), v -> (int) v + "%"));
        } else {
            addDrawableChild(ButtonWidget.builder(onOff("Авто-тотем", c.totemEnabled), b -> {
                c.totemEnabled = !c.totemEnabled;
                b.setMessage(onOff("Авто-тотем", c.totemEnabled));
                AutoAnchorConfig.save();
            }).dimensions(left, y, w, h).build());
            addDrawableChild(ButtonWidget.builder(modeText(c), b -> {
                c.totemAlways = !c.totemAlways;
                b.setMessage(modeText(c));
            }).dimensions(right, y, w, h).build());

            addDrawableChild(delaySlider(left, y + row, w, h, "Реакция", c.totemReactDelayMs, v -> c.totemReactDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(right, y + row, w, h, "После открытия", c.totemOpenDelayMs, v -> c.totemOpenDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(left, y + row * 2, w, h, "Перед нажатием F", c.totemSwapDelayMs, v -> c.totemSwapDelayMs = (int) Math.round(v), c));
            addDrawableChild(delaySlider(right, y + row * 2, w, h, "Перед закрытием", c.totemCloseDelayMs, v -> c.totemCloseDelayMs = (int) Math.round(v), c));

            addDrawableChild(new ValueSlider(left, y + row * 3, w, h, "Скорость курсора", 5, 400, 5, c.cursorSpeed,
                    v -> c.cursorSpeed = (float) v, v -> v >= 400 ? "мгновенно" : (int) v + " px/тик"));
            addDrawableChild(ButtonWidget.builder(Text.literal("Открывать инвентарь: " + (c.totemOpenInventory ? "ДА" : "НЕТ")), b -> {
                c.totemOpenInventory = !c.totemOpenInventory;
                b.setMessage(Text.literal("Открывать инвентарь: " + (c.totemOpenInventory ? "ДА" : "НЕТ")));
            }).dimensions(right, y + row * 3, w, h).build());
        }

        int footer = y + row * 4 + 6;
        addDrawableChild(ButtonWidget.builder(Text.literal("Сбросить"), b -> {
            AutoAnchorConfig.resetToDefaults();
            AutoAnchorConfig.save();
            this.clearAndInit();
        }).dimensions(left, footer, w, h).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> this.close())
                .dimensions(right, footer, w, h).build());
    }

    private static Text onOff(String name, boolean on) {
        return Text.literal(name + ": " + (on ? "ВКЛ" : "ВЫКЛ"));
    }

    private static Text modeText(AutoAnchorConfig c) {
        return Text.literal("Режим: " + (c.totemAlways ? "всегда" : "после попа"));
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
                Text.literal("1 тик = 50 мс, 0 = в тот же тик. Настройки сохраняются автоматически"),
                this.width / 2, 25, 0xFFAAAAAA);
    }

    @Override
    public void close() {
        AutoAnchorConfig.save();
        if (this.client != null) this.client.setScreen(parent);
    }

    @Override
    public void removed() {
        AutoAnchorConfig.save(); // на случай любого другого способа закрыть экран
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
