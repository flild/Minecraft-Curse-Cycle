package com.cursecycle.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.ChallengeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.Identifier;

import java.io.File;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class CurseCycleConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Set<String> TEST_CHALLENGES = Set.of(
            "test_easy", "test_easy_2", "test_easy_3",
            "test_medium", "test_medium_2", "test_hard");
    private static File configFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("cursecycle.json").toFile();
    }

    public double challengeIntervalDays = 5;
    public double noticeLeadTimeDays = 1;
    public int initialPreparationSeconds = 60;
    public int maxActiveChallenges = 1;
    public boolean overlayMode = false;
    public int overlayMaxActiveChallenges = 5;
    public double overlayIntervalDays = 5;
    public double overlayNoticeDays = 1;
    public int overlayPreparationSeconds = 60;
    public int overlayEasyChance = 50;
    public int overlayMediumChance = 30;
    public int overlayHardChance = 10;
    public Integer overlayCatastropheChance = 10;
    public boolean allowDuplicatesInHistory = true;
    public boolean enableWheelAnimation = true;
    public boolean enableHudOverlay = true;
    public int hudScalePercent = 100;
    public int hudPositionX = 10;
    public int hudPositionY = 10;
    public String wheelSoundPath = "minecraft:block.amethyst_block.hit";
    public String wheelFinishSoundPath = "minecraft:block.respawn_anchor.charge";

    // Difficulty progression stages: key = min day, value = weights [easy, medium, hard, catastrophe]
    public Map<String, List<Integer>> difficultyWeightsByDay = new LinkedHashMap<>();

    // Toggles for individual challenges: key = challenge ID, value = enabled
    public Map<String, Boolean> challengeToggles = new HashMap<>();

    public CurseCycleConfig() {
        TEST_CHALLENGES.forEach(id -> challengeToggles.put(id, false));
        // Default stages:
        // Day 1+: 3 Easy, 2 Medium, 1 Hard, 0 Catastrophes
        difficultyWeightsByDay.put("1", List.of(3, 2, 1, 0));
        // Day 20+: 2 Easy, 3 Medium, 2 Hard, 1 Catastrophe
        difficultyWeightsByDay.put("20", List.of(2, 3, 2, 1));
        // Day 50+: 1 Easy, 2 Medium, 3 Hard, 3 Catastrophes
        difficultyWeightsByDay.put("50", List.of(1, 2, 3, 3));
    }

    public static CurseCycleConfig load() {
        File file = configFile();
        if (file.exists()) {
            try (FileReader reader = new FileReader(file, StandardCharsets.UTF_8)) {
                JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
                CurseCycleConfig config = GSON.fromJson(json, CurseCycleConfig.class);
                if (config != null) {
                    // The field did not exist before R003. Preserve old Overlay behavior
                    // when loading an existing file; new files keep the constructor default.
                    if (!json.has("overlayCatastropheChance")) config.overlayCatastropheChance = 0;
                    config.validate();
                    return config;
                }
            } catch (Exception e) {
                CurseCycleMod.LOGGER.error("Failed to load CurseCycle config, using defaults", e);
            }
        }
        CurseCycleConfig defaultConfig = new CurseCycleConfig();
        defaultConfig.save();
        return defaultConfig;
    }

    public void save() {
        try {
            saveOrThrow();
        } catch (Exception e) {
            CurseCycleMod.LOGGER.error("Failed to save CurseCycle config", e);
        }
    }

    public void saveOrThrow() throws java.io.IOException {
        var target = configFile().toPath();
        java.nio.file.Files.createDirectories(target.getParent());
        var temp = java.nio.file.Files.createTempFile(target.getParent(), "cursecycle-", ".tmp");
        try {
            java.nio.file.Files.writeString(temp, GSON.toJson(this), StandardCharsets.UTF_8);
            try {
                java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                java.nio.file.Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    public void validate() {
        if (!TimingSettings.isValidInterval(challengeIntervalDays)) challengeIntervalDays = 5;
        initialPreparationSeconds = Math.max(0, initialPreparationSeconds);
        if (!Double.isFinite(noticeLeadTimeDays)) noticeLeadTimeDays = 1;
        noticeLeadTimeDays = Math.clamp(noticeLeadTimeDays, 0, challengeIntervalDays);
        maxActiveChallenges = Math.max(1, maxActiveChallenges);
        overlayMaxActiveChallenges = Math.max(1, overlayMaxActiveChallenges);
        if (!TimingSettings.isValidInterval(overlayIntervalDays)) overlayIntervalDays = 5;
        if (!Double.isFinite(overlayNoticeDays)) overlayNoticeDays = 1;
        overlayNoticeDays = Math.clamp(overlayNoticeDays, 0, overlayIntervalDays);
        overlayPreparationSeconds = Math.max(0, overlayPreparationSeconds);
        overlayEasyChance = Math.clamp(overlayEasyChance, 0, 100);
        overlayMediumChance = Math.clamp(overlayMediumChance, 0, 100 - overlayEasyChance);
        overlayCatastropheChance = overlayCatastropheChance == null ? 0
                : Math.clamp(overlayCatastropheChance, 0, 100 - overlayEasyChance - overlayMediumChance);
        // Hard is the remainder so old two/three-share configs retain their meaning.
        overlayHardChance = 100 - overlayEasyChance - overlayMediumChance - overlayCatastropheChance;
        hudScalePercent = Math.clamp(hudScalePercent, 50, 100);
        hudPositionX = Math.max(0, hudPositionX);
        hudPositionY = Math.max(0, hudPositionY);
        if (challengeToggles == null) challengeToggles = new HashMap<>();
        // Older configs contain an empty map: placeholder challenges must remain opt-in.
        TEST_CHALLENGES.forEach(id -> challengeToggles.putIfAbsent(id, false));
        Map<String, List<Integer>> validStages = new LinkedHashMap<>();
        if (difficultyWeightsByDay != null) {
            difficultyWeightsByDay.forEach((day, weights) -> {
                try {
                    if (Long.parseLong(day) >= 1 && validWeights(weights)) {
                        validStages.put(day, weights.size() == 3
                                ? List.of(weights.get(0), weights.get(1), weights.get(2), 0)
                                : List.copyOf(weights));
                    }
                } catch (NumberFormatException ignored) {}
            });
        }
        difficultyWeightsByDay = validStages.isEmpty()
                ? new CurseCycleConfig().difficultyWeightsByDay : validStages;
        if (wheelSoundPath == null || Identifier.tryParse(wheelSoundPath) == null) {
            wheelSoundPath = "minecraft:block.amethyst_block.hit";
        }
        if (wheelFinishSoundPath == null || Identifier.tryParse(wheelFinishSoundPath) == null) {
            wheelFinishSoundPath = "minecraft:block.respawn_anchor.charge";
        }
    }

    public long intervalTicks() {
        return TimingSettings.daysToTicks(challengeIntervalDays);
    }

    public long noticeTicks() {
        return TimingSettings.daysToTicks(noticeLeadTimeDays);
    }

    public TimingSettings overlayTiming() {
        return new TimingSettings(overlayIntervalDays, overlayNoticeDays, overlayPreparationSeconds);
    }

    private static boolean validWeights(List<Integer> weights) {
        return weights != null && (weights.size() == 3 || weights.size() == 4)
                && weights.stream().allMatch(weight -> weight != null && weight >= 0)
                && weights.stream().anyMatch(weight -> weight > 0);
    }

    public void applyChallengeToggles() {
        ChallengeRegistry.getAll().forEach(challenge -> {
            Boolean enabled = challengeToggles == null ? null : challengeToggles.get(challenge.getId());
            challenge.setEnabled(enabled != null ? enabled : !TEST_CHALLENGES.contains(challenge.getId()));
        });
    }

    public List<Integer> getWeightsForDay(long currentDay) {
        List<Integer> bestWeights = List.of(3, 2, 1, 0);
        long maxMatchedDay = -1;

        if (difficultyWeightsByDay == null) return bestWeights;
        for (Map.Entry<String, List<Integer>> entry : difficultyWeightsByDay.entrySet()) {
            try {
                long minDay = Long.parseLong(entry.getKey());
                if (minDay >= 1 && currentDay >= minDay && minDay > maxMatchedDay && validWeights(entry.getValue())) {
                    maxMatchedDay = minDay;
                    bestWeights = entry.getValue().size() == 3
                            ? List.of(entry.getValue().get(0), entry.getValue().get(1), entry.getValue().get(2), 0)
                            : entry.getValue();
                }
            } catch (NumberFormatException ignored) {}
        }
        return bestWeights;
    }
}
