package com.example.autosafeanchor;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.text.Text;

import java.util.Locale;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/** Меню настроек (клавиша B): вкладки «Якорь», «Тотем», «Кристалл», «Щит». */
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
        int top = Math.max(32, this.height / 2 - 92);

        // --- вкладки ---
        String[] tabs = {"Якорь", "Тотем", "Кристалл", "Щит"};
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            ButtonWidget tab = ButtonWidget.builder(Text.literal(tabs[i]), b -> { page = idx; this.clearAndInit(); })
                    .dimensions(left + i * 78, top, 74, h).build();
            tab.active = page != i;
            addDrawableChild(tab);
        }

        int y = top + row + 4;

        switch (page) {
            case 0 -> {
                addDrawableChild(ButtonWidget.builder(onOff("Якорь", c.anchorEnabled), b -> {
                    c.anchorEnabled = !c.anchorEnabled;
                    b.setMessage(onOff("Якорь", c.anchorEnabled));
                    AutoAnchorConfig.save();
                }).dimensions(left, y, w, h).build());
                addDrawableChild(yesNo(right, y, w, h, "Ждать заряд", c.waitChargeConfirm, v -> c.waitChargeConfirm = v));

                addDrawableChild(delaySlider(left, y + row, w, h, "Смена слота", c.switchDelayMs, v -> c.switchDelayMs = (int) Math.round(v), c));
                addDrawableChild(delaySlider(right, y + row, w, h, "После заряда", c.chargeDelayMs, v -> c.chargeDelayMs = (int) Math.round(v), c));
                addDrawableChild(delaySlider(left, y + row * 2, w, h, "После светокамня", c.placeDelayMs, v -> c.placeDelayMs = (int) Math.round(v), c));
                addDrawableChild(delaySlider(right, y + row * 2, w, h, "Перед взрывом", c.explodeDelayMs, v -> c.explodeDelayMs = (int) Math.round(v), c));

                addDrawableChild(new ValueSlider(left, y + row * 3, w, h, "Скорость камеры", 5, 180, 1, c.rotateSpeed,
                        v -> c.rotateSpeed = (float) v, v -> (int) v + "°/тик"));
                addDrawableChild(new ValueSlider(right, y + row * 3, w, h, "Плавность", 0, 100, 1, c.smoothing * 100.0,
                        v -> c.smoothing = (float) (v / 100.0), v -> (int) v + "%"));

                addDrawableChild(new ValueSlider(left, y + row * 4, w, h, "Блоков щита", 1, 3, 1, c.glowstoneBlocks,
                        v -> c.glowstoneBlocks = (int) Math.round(v), v -> String.valueOf((int) Math.round(v))));
                addDrawableChild(yesNo(right, y + row * 4, w, h, "Показ урона", c.showDamage, v -> c.showDamage = v));
            }
            case 1 -> {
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
                addDrawableChild(yesNo(right, y + row * 3, w, h, "Открывать инвентарь", c.totemOpenInventory, v -> c.totemOpenInventory = v));
            }
            case 2 -> {
                addDrawableChild(ButtonWidget.builder(onOff("Кристалл", c.crystalEnabled), b -> {
                    c.crystalEnabled = !c.crystalEnabled;
                    b.setMessage(onOff("Кристалл", c.crystalEnabled));
                    AutoAnchorConfig.save();
                }).dimensions(left, y, w, h).build());
                addDrawableChild(new ValueSlider(right, y, w, h, "Скорость камеры", 5, 180, 1, c.crystalRotateSpeed,
                        v -> c.crystalRotateSpeed = (float) v, v -> (int) v + "°/тик"));

                addDrawableChild(new ValueSlider(left, y + row, w, h, "Макс. урон себе", 0, 20, 0.5, c.crystalMaxSelfDamage,
                        v -> c.crystalMaxSelfDamage = (float) v, v -> String.format(Locale.ROOT, "%.1f♥", v)));
                addDrawableChild(new ValueSlider(right, y + row, w, h, "Мин. урон цели", 0, 20, 0.5, c.crystalMinTargetDamage,
                        v -> c.crystalMinTargetDamage = (float) v, v -> String.format(Locale.ROOT, "%.1f♥", v)));

                addDrawableChild(delaySlider(left, y + row * 2, w, h, "После обсидиана", c.crystalPlaceDelayMs, v -> c.crystalPlaceDelayMs = (int) Math.round(v), c));
                addDrawableChild(delaySlider(right, y + row * 2, w, h, "Перед взрывом", c.crystalExplodeDelayMs, v -> c.crystalExplodeDelayMs = (int) Math.round(v), c));

                addDrawableChild(delaySlider(left, y + row * 3, w, h, "Пауза между комбо", c.crystalCooldownMs, v -> c.crystalCooldownMs = (int) Math.round(v), c));
                addDrawableChild(new ValueSlider(right, y + row * 3, w, h, "Радиус поиска", 2, 6, 1, c.crystalRadius,
                        v -> c.crystalRadius = (int) Math.round(v), v -> (int) Math.round(v) + " бл."));
            }
            default -> {
                addDrawableChild(ButtonWidget.builder(onOff("Слом щита", c.shieldBreakEnabled), b -> {
                    c.shieldBreakEnabled = !c.shieldBreakEnabled;
                    b.setMessage(onOff("Слом щита", c.shieldBreakEnabled));
                    AutoAnchorConfig.save();
                }).dimensions(left, y, w, h).build());
                addDrawableChild(delaySlider(right, y, w, h, "Вернуть оружие", c.shieldBreakRestoreMs, v -> c.shieldBreakRestoreMs = (int) Math.round(v), c));
            }
        }

        // --- нижний ряд ---
        int footer = y + row * 5 + 6;
        addDrawableChild(ButtonWidget.builder(Text.literal("Сбросить"), b -> {
            AutoAnchorConfig.resetToDefaults();
            AutoAnchorConfig.save();
            this.clearAndInit();
        }).dimensions(left, footer, 100, h).build());
        addDrawableChild(ButtonWidget.builder(Text.literal(c.useTicks ? "Единицы: тики" : "Единицы: мс"), b -> {
            c.useTicks = !c.useTicks;
            this.clearAndInit();
        }).dimensions(left + 105, footer, 100, h).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Готово"), b -> this.close())
                .dimensions(left + 210, footer, 100, h).build());
    }

    private static Text onOff(String name, boolean on) {
        return Text.literal(name + ": " + (on ? "ВКЛ" : "ВЫКЛ"));
    }

    private static Text modeText(AutoAnchorConfig c) {
        return Text.literal("Режим: " + (c.totemAlways ? "всегда" : "после попа"));
    }

    private interface BoolSetter {
        void set(boolean v);
    }

    private static ButtonWidget yesNo(int x, int y, int w, int h, String label, boolean current, BoolSetter setter) {
        final boolean[] state = {current};
        return ButtonWidget.builder(Text.literal(label + ": " + (state[0] ? "ДА" : "НЕТ")), b -> {
            state[0] = !state[0];
            setter.set(state[0]);
            b.setMessage(Text.literal(label + ": " + (state[0] ? "ДА" : "НЕТ")));
        }).dimensions(x, y, w, h).build();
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
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 8, 0xFFFFFFFF);
        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("1 тик = 50 мс, 0 = в тот же тик. Настройки сохраняются автоматически"),
                this.width / 2, 19, 0xFFAAAAAA);
    }

    @Override
    public void close() {
        AutoAnchorConfig.save();
        if (this.client != null) this.client.setScreen(parent);
    }

    @Override
    public void removed() {
        AutoAnchorConfig.save();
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
