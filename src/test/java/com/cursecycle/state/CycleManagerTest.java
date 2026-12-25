package com.cursecycle.state;

import com.cursecycle.challenge.*;
import com.cursecycle.config.CurseCycleConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class CycleManagerTest {
    private CurseCycleState state;
    private CurseCycleConfig config;
    private final List<String> events = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ChallengeRegistry.clear();
        ModChallenges.registerAll();
        state = new CurseCycleState();
        config = new CurseCycleConfig();
    }

    private void advance(long time) {
        CycleManager.updateCycle(state, config, time, id -> {
            events.add("activate:" + id);
            state.beginActivation();
            state.getActiveChallengeIds().clear();
            state.getActiveChallengeIds().addAll(ChallengeUtils.resolveToActiveIds(id));
            state.addHistory(id, state.getCurrentDay());
        }, result -> events.add("announce:" + result.getEncodedWinnerId()));
    }

    @Test
    void emptyAndDisabledPersonalAssignmentsAreRemovedFromTheSavedIndex() {
        var empty = UUID.randomUUID();
        var disabled = UUID.randomUUID();
        state.getPersonalActiveChallengeIds(empty);
        state.getPersonalActiveChallengeIds(disabled).add("no_sprint");
        ChallengeRegistry.get("no_sprint").setEnabled(false);
        advance(0);
        assertTrue(state.getPersonalActiveChallenges().isEmpty());
        assertTrue(state.findPersonalActiveChallengeIds(empty).isEmpty());
        assertTrue(state.getPersonalActiveChallenges().isEmpty());
    }

    @Test
    void fractionalDaysAnnounceAndActivateAtExactTickBoundariesAcrossCycles() {
        for (double duration : new double[]{2.5, 0.5}) {
            config.challengeIntervalDays = duration;
            config.noticeLeadTimeDays = duration == 2.5 ? 0.5 : 0.25;
            state = new CurseCycleState();
            state.getActiveChallengeIds().add("no_sprint");
            long origin = 1234;
            state.restartCycleAt(origin);
            long interval = Math.round(duration * 24_000);
            long notice = Math.round(config.noticeLeadTimeDays * 24_000);
            for (int cycle = 0; cycle < 3; cycle++) {
                long start = origin + cycle * interval;
                events.clear();
                advance(start + interval - notice - 1);
                assertTrue(events.isEmpty());
                assertEquals(notice + 1, CycleManager.ticksUntilNext(state, config, start + interval - notice - 1));
                advance(start + interval - notice);
                String promised = state.getNextChallengeId();
                assertNotNull(promised);
                assertEquals(List.of("announce:" + promised), events);
                events.clear();
                advance(start + interval - 1);
                assertTrue(events.isEmpty());
                advance(start + interval);
                assertEquals(List.of("activate:" + promised), events);
                assertEquals(cycle + 1, state.getLastActivatedCycle());
                assertEquals(interval, CycleManager.ticksUntilNext(state, config, start + interval));
            }
        }
    }

    @Test
    void timeJumpActivatesThePromisedChallengeBeforeAnnouncingTheNextOne() {
        advance(0);
        advance(96000);
        String promised = state.getNextChallengeId();
        events.clear();
        advance(216000);
        assertEquals(2, events.size());
        assertEquals("activate:" + promised, events.get(0));
        String following = state.getNextChallengeId();
        assertNotNull(following);
        assertEquals("announce:" + following, events.get(1));
        assertEquals(1, state.getLastActivatedCycle());
        assertEquals(2, state.getLastSpinCycle());
        events.clear();
        advance(240000);
        assertEquals(List.of("activate:" + following), events);
        assertNull(state.getNextChallengeId());
    }

    @Test
    void manualSpinSuppressesTheAutomaticDrawForTheSameCycle() {
        advance(0);
        var forced = CycleManager.selectUpcomingChallenge(state, config, 48000);
        assertNotNull(forced);
        assertEquals(1, state.getLastSpinCycle());
        events.clear();
        advance(96000);
        advance(100000);
        assertTrue(events.isEmpty());
        assertEquals(forced.getEncodedWinnerId(), state.getNextChallengeId());
        advance(120000);
        assertEquals(List.of("activate:" + forced.getEncodedWinnerId()), events);
    }

    @Test
    void resetClearsMarkersAndPersonalStateAndStartsANewFirstCycle() {
        advance(456000);
        state.getPersonalActiveChallengeIds(UUID.randomUUID()).add("no_sprint");
        state.reset();
        assertEquals(-1, state.getLastActivatedCycle());
        assertEquals(-1, state.getLastSpinCycle());
        assertEquals(1, state.getCurrentDay());
        assertEquals(0, state.getTotalInGameTicks());
        assertTrue(state.getPersonalActiveChallenges().isEmpty());
        assertTrue(state.getCurrentPool().isEmpty());
        assertTrue(state.getHistory().isEmpty());
        assertNull(state.getNextChallengeId());
        assertNull(state.getLastDrawnChallengeId());
        events.clear();
        advance(0);
        assertEquals(1, events.size());
        assertEquals(1, state.getHistory().size());
        assertFalse(state.getActiveChallengeIds().isEmpty());
        assertEquals(0, state.getLastActivatedCycle());
    }

    @Test
    void frozenClockAndReloadDoNotRepeatAnnouncementsOrActivations() {
        advance(96000);
        var nbt = state.writeNbt(new net.minecraft.nbt.NbtCompound(), null);
        state = CurseCycleState.createFromNbt(nbt, null);
        events.clear();
        for (int i = 0; i < 100; i++) advance(96000);
        assertTrue(events.isEmpty());
        assertNotNull(state.getNextChallengeId());
    }

    @Test
    void disabledSavedChallengesAreReplacedWithoutWaitingForTheNextCycle() {
        state.getActiveChallengeIds().add("no_sprint");
        state.setLastActivatedCycle(0);
        ChallengeRegistry.get("no_sprint").setEnabled(false);
        advance(1000);
        assertFalse(state.getActiveChallengeIds().contains("no_sprint"));
        assertFalse(state.getActiveChallengeIds().isEmpty());
        assertEquals(1, events.size());
    }

    @Test
    void disabledPendingChallengeIsNotActivatedAfterRestart() {
        state.setLastActivatedCycle(0);
        state.setLastSpinCycle(1);
        state.setNextChallengeId("no_jumping");
        ChallengeRegistry.get("no_jumping").setEnabled(false);
        advance(120000);
        assertFalse(state.getActiveChallengeIds().contains("no_jumping"));
        assertFalse(state.getActiveChallengeIds().isEmpty());
        assertNull(state.getNextChallengeId());
    }

    @Test
    void overlayTimingIsIndependentOfClassicTimingAndRoundTripsInNbt() {
        config.challengeIntervalDays = 9;
        config.overlayIntervalDays = 2.5;
        config.overlayNoticeDays = 0.5;
        state.switchMode(true, 7_000);
        state.setAppliedOverlayLimit(4);
        assertEquals(1_200, CycleManager.ticksUntilNext(state, config, 7_000));

        state.setInitialPreparationTicks(0);
        state.setInitialWheelTicks(-1);
        state.setInitialPreparationComplete();
        assertEquals(60_000, CycleManager.ticksUntilNext(state, config, 7_000));

        var loaded = CurseCycleState.createFromNbt(state.writeNbt(new net.minecraft.nbt.NbtCompound(), null), null);
        assertTrue(loaded.isOverlayMode());
        assertEquals(4, loaded.getOverlayLimitForSelection());
    }

    @Test
    void playableDefaultsReplaceSavedTestAssignmentsWithoutResettingTheWorldClock() {
        config.applyChallengeToggles();
        state.getActiveChallengeIds().add("test_easy");
        state.getPersonalActiveChallengeIds(UUID.randomUUID()).add("test_medium");
        state.setNextChallengeId("test_hard");
        state.setLastActivatedCycle(0);
        advance(1000);
        assertFalse(state.getActiveChallengeIds().isEmpty());
        assertTrue(state.getActiveChallengeIds().stream().allMatch(id -> !id.startsWith("test_")));
        assertTrue(state.getPersonalActiveChallenges().isEmpty());
        assertNull(state.getNextChallengeId());
        assertEquals(1000, state.getTotalInGameTicks());
        assertEquals(1, events.size());
    }

    @Test
    void manualCycleGetsAFullIntervalAcrossTheOldWorldBoundaryAndNbtReload() {
        long start = 119_999;
        state.getActiveChallengeIds().add("no_sprint");
        state.setNextChallengeId("no_jumping");
        state.restartCycleAt(start);
        assertEquals(120_000, CycleManager.ticksUntilNext(state, config, start));
        assertEquals(119_999, CycleManager.ticksUntilNext(state, config, 120_000));
        advance(120_000);
        assertTrue(events.isEmpty(), "Old global boundary must not replace the manual activation");
        state = CurseCycleState.createFromNbt(state.writeNbt(new net.minecraft.nbt.NbtCompound(), null), null);
        advance(start + 95_999);
        assertTrue(events.isEmpty());
        advance(start + 96_000);
        String promised = state.getNextChallengeId();
        assertEquals(List.of("announce:" + promised), events);
        assertEquals(1, state.getLastSpinCycle());
        events.clear();
        advance(start + 120_000);
        assertEquals(List.of("activate:" + promised), events);
        assertNull(state.getNextChallengeId());
        assertEquals(120_000, CycleManager.ticksUntilNext(state, config, start + 120_000));
    }

    @Test
    void manualWheelAndRepeatedManualStartsUseTheRebasedSchedule() {
        state.getActiveChallengeIds().add("no_sprint");
        state.restartCycleAt(119_999);
        var draw = CycleManager.selectUpcomingChallenge(state, config, 120_001);
        assertNotNull(draw);
        assertEquals(1, state.getLastSpinCycle(), "Origin, not absolute world day, determines the target cycle");
        advance(215_999);
        assertTrue(events.isEmpty(), "A manual wheel suppresses the matching automatic draw");
        assertEquals(draw.getEncodedWinnerId(), state.getNextChallengeId());

        state.restartCycleAt(216_001);
        assertNull(state.getNextChallengeId());
        assertEquals(120_000, CycleManager.ticksUntilNext(state, config, 216_001));
        advance(239_999);
        assertTrue(events.isEmpty());
        advance(312_001);
        assertEquals(1, events.size(), "A new manual start permits the next automatic announcement");
    }

    @Test
    void resetReturnsToTheOriginalWorldScheduleAfterAManualStart() {
        state.restartCycleAt(119_999);
        state.reset();
        assertEquals(0, state.getCycleOriginTicks());
        advance(0);
        events.clear();
        advance(96_000);
        assertEquals(1, events.size());
        assertNotNull(state.getNextChallengeId());
    }

    @Test
    void gameDayCountdownRepeatsConfiguredDurationAndAnnouncesOneDayBeforeEachChange() {
        for (int duration : new int[]{1, 3, 5, 7}) {
            state = new CurseCycleState();
            config.challengeIntervalDays = duration;
            config.noticeLeadTimeDays = 1;
            state.getActiveChallengeIds().add("no_sprint");
            long start = 1234;
            state.restartCycleAt(start);
            events.clear();
            for (int cycle = 0; cycle < 3; cycle++) {
                for (int elapsed = 0; elapsed < duration; elapsed++) {
                    long now = start + (cycle * duration + elapsed) * 24_000L;
                    advance(now);
                    assertEquals(duration - elapsed,
                            com.cursecycle.client.gui.ChallengeCountdown.daysRemaining(
                                    CycleManager.ticksUntilNext(state, config, now)));
                    assertEquals(cycle, state.getHistory().size(), "No activation before the countdown finishes");
                    assertEquals(elapsed == duration - 1, state.getNextChallengeId() != null,
                            "Only the final day has an upcoming challenge for duration=" + duration);
                }
                String promised = state.getNextChallengeId();
                long boundary = start + (cycle + 1L) * duration * 24_000L;
                advance(boundary);
                assertEquals(com.cursecycle.challenge.ChallengeUtils.resolveToActiveIds(promised),
                        state.getActiveChallengeIds(), "Replace the current challenge with the promised one");
                assertEquals(duration, com.cursecycle.client.gui.ChallengeCountdown.daysRemaining(
                        CycleManager.ticksUntilNext(state, config, boundary)), "Refresh the counter, never add duration");
                assertEquals(cycle + 1, state.getHistory().size());
                if (duration > 1) assertNull(state.getNextChallengeId(), "Consumed preview removed");
            }
        }
    }

    @Test
    void emptyStartedCycleImmediatelyActivatesThePromisedChallengeAfterReload() {
        config.challengeIntervalDays = 2;
        config.noticeLeadTimeDays = 1;
        state.restartCycleAt(1234);
        state.addHistory("no_sprint", 1);
        state.setLastActivatedCycle(1);
        state.setLastSpinCycle(2);
        state.setNextChallengeId("no_jumping");
        state = CurseCycleState.createFromNbt(state.writeNbt(new net.minecraft.nbt.NbtCompound(), null), null);

        advance(1234 + 48_001);
        assertEquals(List.of("activate:no_jumping"), events);
        assertEquals(List.of("no_jumping"), state.getActiveChallengeIds());
        assertNull(state.getNextChallengeId());
        events.clear();
        advance(1234 + 48_002);
        assertTrue(events.isEmpty(), "Recovery must not activate the same challenge again");
    }

    @Test
    void failedReplacementKeepsThePreviewAndRetriesInsteadOfCountingAnEmptyCycle() {
        config.challengeIntervalDays = 2;
        state.restartCycleAt(0);
        state.getActiveChallengeIds().add("slippery_hands");
        state.setNextChallengeId("no_jumping");
        state.setLastSpinCycle(1);
        CycleManager.updateCycle(state, config, 48_000, id -> {}, result -> fail("Already announced"));
        assertEquals("no_jumping", state.getNextChallengeId());
        assertEquals(0, state.getLastActivatedCycle());
        assertEquals(List.of("slippery_hands"), state.getActiveChallengeIds());
        assertEquals(0, CycleManager.ticksUntilNext(state, config, 48_000),
                "A failed replacement must not advertise another two-day wait");
        advance(48_001);
        assertEquals(List.of("no_jumping"), state.getActiveChallengeIds());
        assertEquals(47_999, CycleManager.ticksUntilNext(state, config, 48_001));
        advance(48_001);
        assertEquals(List.of("activate:no_jumping"), events);
        assertFalse(state.getActiveChallengeIds().isEmpty());
    }

    @Test
    void twoDayChallengesRemainContinuousThroughSleepWithAnyNoticeSetting() {
        for (int notice : new int[]{0, 1, 2}) {
            config.challengeIntervalDays = 2;
            config.noticeLeadTimeDays = notice;
            state = new CurseCycleState();
            state.getActiveChallengeIds().add("no_sprint");
            long origin = 1400;
            state.restartCycleAt(origin);
            events.clear();
            for (int cycle = 0; cycle < 4; cycle++) {
                long start = origin + cycle * 48_000L;
                advance(start);
                advance(start + 24_000);
                if (notice > 0) assertNotNull(state.getNextChallengeId());
                String promised = state.getNextChallengeId();
                // Bed skips from night to morning, crossing the replacement deadline.
                advance(start + 46_000);
                assertEquals(cycle, state.getHistory().size());
                advance(start + 46_000);
                advance(start + 48_100);
                assertFalse(state.getActiveChallengeIds().isEmpty());
                if (promised != null) assertEquals(ChallengeUtils.resolveToActiveIds(promised), state.getActiveChallengeIds());
                assertEquals(cycle + 1, state.getHistory().size());
                assertEquals(47_900, CycleManager.ticksUntilNext(state, config, start + 48_100));
                state = CurseCycleState.createFromNbt(state.writeNbt(new net.minecraft.nbt.NbtCompound(), null), null);
            }
        }
    }

    @Test
    void overlayScheduleRebasesAfterEachActivationAndWheelCannotReplayIntervals() {
        state.switchMode(true, 100);
        state.setInitialPreparationComplete();
        state.getActiveChallengeIds().add("no_sprint");
        state.setLastActivatedCycle(0);
        config.overlayIntervalDays = 0.05; // one real minute at 20 TPS
        config.overlayNoticeDays = config.overlayIntervalDays / 2;

        long firstSpin = 100 + 600;
        long boundary = 100 + 1200;
        var announced = CycleManager.selectUpcomingChallenge(state, config, firstSpin);
        assertNotNull(announced);
        state.setInitialWheelTicks(com.cursecycle.roulette.WheelTiming.DURATION_TICKS);

        // Even if the world clock has moved far beyond many nominal periods, a running
        // wheel remains the only pending transition and its completion starts a fresh interval.
        CycleManager.completeOverlayCycle(state, boundary + 500_000);
        assertEquals(boundary + 500_000, state.getCycleOriginTicks());
        assertEquals(0, state.getLastActivatedCycle());
        assertEquals(1, state.getLastSpinCycle());
        assertNull(state.getNextChallengeId());
        assertEquals(1200, CycleManager.ticksUntilNext(state, config, boundary + 500_000));
    }

}
