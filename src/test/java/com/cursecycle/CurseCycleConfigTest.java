package com.cursecycle;

import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ModChallenges;
import com.cursecycle.config.CurseCycleConfig;
import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CurseCycleConfigTest {
    @Test
    void fractionalDaysSurviveJsonRoundTripAndLegacyWholeDaysStillLoad() {
        var gson = new Gson();
        for (String json : List.of("{\"challengeIntervalDays\":2.5,\"noticeLeadTimeDays\":0.5}",
                "{\"challengeIntervalDays\":2,\"noticeLeadTimeDays\":1}")) {
            var config = gson.fromJson(json, CurseCycleConfig.class);
            config.validate();
            var reloaded = gson.fromJson(gson.toJson(config), CurseCycleConfig.class);
            reloaded.validate();
            assertEquals(config.challengeIntervalDays, reloaded.challengeIntervalDays);
            assertEquals(config.noticeLeadTimeDays, reloaded.noticeLeadTimeDays);
        }
        var config = gson.fromJson("{\"challengeIntervalDays\":0.5,\"noticeLeadTimeDays\":1}", CurseCycleConfig.class);
        config.validate();
        assertEquals(0.5, config.challengeIntervalDays);
        assertEquals(0.5, config.noticeLeadTimeDays);
        assertEquals(12_000, config.intervalTicks());
    }

    @Test
    void nonFiniteAndSubTickDaysRecoverToSafeDefaults() {
        for (double days : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.000001}) {
            var config = new CurseCycleConfig();
            config.challengeIntervalDays = days;
            config.noticeLeadTimeDays = Double.NaN;
            config.validate();
            assertEquals(5, config.challengeIntervalDays);
            assertEquals(1, config.noticeLeadTimeDays);
        }
    }

    @Test
    void preparationDefaultsApplyToOldConfigsAndNegativeValuesAreClamped() {
        var legacy = new Gson().fromJson("{}", CurseCycleConfig.class);
        legacy.validate();
        assertEquals(60, legacy.initialPreparationSeconds);
        legacy.initialPreparationSeconds = -10;
        legacy.validate();
        assertEquals(0, legacy.initialPreparationSeconds);
    }

    @Test
    void malformedValuesInValidJsonRecoverToSafeDefaults() {
        var config = new Gson().fromJson("""
                {"challengeIntervalDays":0,"noticeLeadTimeDays":999,
                 "difficultyWeightsByDay":null,"challengeToggles":null,
                 "wheelSoundPath":null,"wheelFinishSoundPath":"INVALID SOUND"}
                """, CurseCycleConfig.class);
        config.validate();
        assertEquals(5, config.challengeIntervalDays);
        assertEquals(5, config.noticeLeadTimeDays);
        assertEquals(List.of(3, 2, 1, 0), config.getWeightsForDay(1));
        assertNotNull(config.challengeToggles);
        assertEquals("minecraft:block.amethyst_block.hit", config.wheelSoundPath);
        assertEquals("minecraft:block.respawn_anchor.charge", config.wheelFinishSoundPath);
    }

    @Test
    void invalidWeightStagesDoNotOverrideValidStages() {
        var config = new CurseCycleConfig();
        config.difficultyWeightsByDay = new LinkedHashMap<>();
        config.difficultyWeightsByDay.put("1", List.of(1, 0, 0));
        config.difficultyWeightsByDay.put("2", List.of(1));
        config.difficultyWeightsByDay.put("3", List.of(0, 0, 0));
        config.difficultyWeightsByDay.put("4", List.of(-1, 2, 1));
        config.difficultyWeightsByDay.put("5", Arrays.asList(1, null, 1));
        config.difficultyWeightsByDay.put("not-a-day", List.of(1, 1, 1));
        assertEquals(List.of(1, 0, 0, 0), config.getWeightsForDay(100));
        config.validate();
        assertEquals(Map.of("1", List.of(1, 0, 0, 0)), config.difficultyWeightsByDay);
    }

    @Test
    void emptyStagesRestoreProgressionAndNegativeNoticeIsClamped() {
        var config = new CurseCycleConfig();
        config.difficultyWeightsByDay.clear();
        config.noticeLeadTimeDays = -1;
        config.validate();
        assertEquals(0, config.noticeLeadTimeDays);
        assertEquals(List.of(2, 3, 2, 1), config.getWeightsForDay(20));
        assertEquals(List.of(1, 2, 3, 3), config.getWeightsForDay(50));
    }

    @Test
    void togglesApplyToTheRegistryAndCanBeReenabled() {
        ChallengeRegistry.clear();
        ModChallenges.registerAll();
        var config = new CurseCycleConfig();
        config.challengeToggles.put("no_sprint", false);
        config.challengeToggles.put("no_jumping", false);
        config.applyChallengeToggles();
        assertFalse(ChallengeRegistry.get("no_sprint").isEnabled());
        assertFalse(ChallengeRegistry.get("no_jumping").isEnabled());
        assertFalse(ChallengeRegistry.get("test_easy").isEnabled());
        assertTrue(ChallengeRegistry.get("gills").isEnabled());
        config.challengeToggles.clear();
        config.applyChallengeToggles();
        assertTrue(ChallengeRegistry.get("no_sprint").isEnabled());
    }
    @Test
    void newAndLegacyConfigsDisableEveryPlaceholderButKeepGameplayChallengesEnabled() {
        for (String json : List.of("{}", "{\"challengeToggles\":{}}", "{\"challengeToggles\":null}")) {
            ChallengeRegistry.clear();
            ModChallenges.registerAll();
            var config = new Gson().fromJson(json, CurseCycleConfig.class);
            config.validate();
            config.applyChallengeToggles();
            int placeholders = 0;
            for (var challenge : ChallengeRegistry.getAll()) {
                boolean placeholder = challenge.getClass().getPackageName().equals("com.cursecycle.challenge.test");
                assertEquals(!placeholder, challenge.isEnabled(), challenge.getId() + " in " + json);
                if (placeholder) {
                    placeholders++;
                    assertEquals(Boolean.FALSE, config.challengeToggles.get(challenge.getId()));
                }
            }
            assertEquals(6, placeholders);
        }
    }

    @Test
    void explicitDebugOptInAndGameplayOptOutArePreserved() {
        ChallengeRegistry.clear();
        ModChallenges.registerAll();
        var config = new CurseCycleConfig();
        config.challengeToggles.put("test_easy", true);
        config.challengeToggles.put("no_sprint", false);
        config.validate();
        config.applyChallengeToggles();
        assertTrue(ChallengeRegistry.get("test_easy").isEnabled());
        assertFalse(ChallengeRegistry.get("test_easy_2").isEnabled());
        assertFalse(ChallengeRegistry.get("no_sprint").isEnabled());
        assertTrue(ChallengeRegistry.get("gills").isEnabled());
    }

    @Test
    void overlayDifficultyChancesStayWithinOneHundredPercent() {
        var config = new CurseCycleConfig();
        config.overlayEasyChance = 85;
        config.overlayMediumChance = 40;
        config.validate();
        assertEquals(85, config.overlayEasyChance);
        assertEquals(15, config.overlayMediumChance);
        assertEquals(0, config.overlayHardChance);
        assertEquals(0, config.overlayCatastropheChance);
        config.overlayEasyChance = -10;
        config.overlayMediumChance = 140;
        config.overlayHardChance = 10;
        config.overlayCatastropheChance = 10;
        config.validate();
        assertEquals(0, config.overlayEasyChance);
        assertEquals(100, config.overlayMediumChance);
        assertEquals(0, config.overlayHardChance);
        assertEquals(0, config.overlayCatastropheChance);
    }

    @Test
    void legacyOverlayConfigGetsZeroCatastropheChanceAndLegacyWeightsGainZeroSlot() {
        var legacy = new Gson().fromJson("""
                {"overlayEasyChance":50,"overlayMediumChance":30,
                 "difficultyWeightsByDay":{"1":[3,2,1],"20":[2,3,2]}}
                """, CurseCycleConfig.class);
        legacy.overlayCatastropheChance = null;
        legacy.validate();

        assertEquals(0, legacy.overlayCatastropheChance);
        assertEquals(20, legacy.overlayHardChance);
        assertEquals(List.of(3, 2, 1, 0), legacy.getWeightsForDay(1));
        assertEquals(List.of(2, 3, 2, 0), legacy.getWeightsForDay(20));
    }

    @Test
    void newOverlayDefaultsKeepTenPercentCatastropheShare() {
        var config = new CurseCycleConfig();
        config.validate();

        assertEquals(50, config.overlayEasyChance);
        assertEquals(30, config.overlayMediumChance);
        assertEquals(10, config.overlayHardChance);
        assertEquals(10, config.overlayCatastropheChance);
    }

    @Test
    void overlayLimitsAcceptSixtyAndOneThousandWithoutRegistryClamping() {
        var config = new CurseCycleConfig();
        for (int limit : new int[]{60, 1000}) {
            config.overlayMaxActiveChallenges = limit;
            config.validate();
            assertEquals(limit, config.overlayMaxActiveChallenges);
        }
    }

}
