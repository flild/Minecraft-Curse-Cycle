package com.cursecycle.challenge;

import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

public enum ChallengeDifficulty {
    EASY("text.cursecycle.difficulty.easy", "Лёгкий", Formatting.GREEN, 1),
    MEDIUM("text.cursecycle.difficulty.medium", "Средний", Formatting.YELLOW, 2),
    HARD("text.cursecycle.difficulty.hard", "Сложный", Formatting.RED, 3),
    CATASTROPHE("text.cursecycle.difficulty.catastrophe", "Катаклизм", Formatting.DARK_PURPLE, 4);

    private final String translationKey;
    private final String displayName;
    private final Formatting color;
    private final int level;

    ChallengeDifficulty(String translationKey, String displayName, Formatting color, int level) {
        this.translationKey = translationKey;
        this.displayName = displayName;
        this.color = color;
        this.level = level;
    }

    public String getTranslationKey() {
        return translationKey;
    }

    public Text getText() {
        return Text.translatable(translationKey);
    }

    public String getDisplayName() {
        return displayName;
    }

    public Formatting getColor() {
        return color;
    }

    public int getLevel() {
        return level;
    }
}
