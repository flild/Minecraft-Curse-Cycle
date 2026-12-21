package com.cursecycle.client;

import com.cursecycle.challenge.impl.BlockedDirectionChallenge;
import com.cursecycle.challenge.impl.BlockedDirectionChallenge.Direction;
import java.util.ArrayList;
import java.util.List;

public class ClientDataHolder {
    private static long currentDay = 1;
    private static long ticksUntilNext = 0;
    private static final List<String> activeChallengeIds = new ArrayList<>();
    private static String nextChallengeId = "";
    private static long wheelSequence;
    private static long spinningWheel;
    private static final List<String> historyChallengeIds = new ArrayList<>();
    private static boolean synced = false;
    private static com.cursecycle.network.CurseCycleSyncPayload.CycleStatus cycleStatus;
    private static Direction blockedDirection;
    private static java.util.Set<String> eatenFood = java.util.Set.of();
    public static void updateFoodHistory(List<String> ids) { eatenFood = java.util.Set.copyOf(ids); }
    public static boolean hasEatenFood(String id) { return eatenFood.contains(id); }

    public static synchronized void reset() {
        BloodTributeVisuals.reset();
        SimonSaysVisuals.reset();
        HeartbeatInput.disconnect();
        HeavyBodyInput.reset();
        MovementMemoryInput.reset();
        currentDay = 1;
        ticksUntilNext = 0;
        activeChallengeIds.clear();
        nextChallengeId = "";
        wheelSequence++;
        spinningWheel = 0;
        historyChallengeIds.clear();
        synced = false;
        cycleStatus = null;
        blockedDirection = null;
        eatenFood = java.util.Set.of();
    }

    public static synchronized void updateState(long day, long ticks, List<String> activeIds, String nextId, List<String> history) {
        updateState(day, ticks, activeIds, nextId, history, "");
    }

    public static synchronized void updateState(long day, long ticks, List<String> activeIds, String nextId, List<String> history, String directionId) {
        updateState(day, ticks, activeIds, nextId, history, directionId,
                new com.cursecycle.network.CurseCycleSyncPayload.CycleStatus(false, activeIds.size(), 0,
                        activeIds.isEmpty() && history.isEmpty(), false));
    }

    public static synchronized void updateState(long day, long ticks, List<String> activeIds, String nextId,
                                                List<String> history, String directionId,
                                                com.cursecycle.network.CurseCycleSyncPayload.CycleStatus status) {
        cycleStatus = status;
        currentDay = day;
        ticksUntilNext = ticks;
        activeChallengeIds.clear();
        activeChallengeIds.addAll(activeIds);
        if (!activeIds.contains(com.cursecycle.challenge.impl.BloodTributeChallenge.ID)) BloodTributeVisuals.reset();
        if (!activeIds.contains(com.cursecycle.challenge.impl.SimonSaysChallenge.ID)) SimonSaysVisuals.reset();
        if (!activeIds.contains(com.cursecycle.challenge.impl.HeartbeatChallenge.ID)) HeartbeatInput.reset();
        if (!activeIds.contains(com.cursecycle.challenge.impl.HeavyBodyChallenge.ID)) HeavyBodyInput.reset();
        if (!activeIds.contains(com.cursecycle.challenge.impl.MovementMemoryChallenge.ID)) MovementMemoryInput.reset();
        nextChallengeId = nextId;
        historyChallengeIds.clear();
        historyChallengeIds.addAll(history);
        if (!activeChallengeIds.contains("one_time_menu")) eatenFood = java.util.Set.of();
        blockedDirection = activeChallengeIds.contains(BlockedDirectionChallenge.ID) ? Direction.fromId(directionId) : null;
        synced = true;
    }

    public static boolean isSynced() { return synced; }
    public static boolean isPreparingInitialChallenge() {
        return synced && cycleStatus.preparing();
    }
    public static boolean isOverlayMode() { return synced && cycleStatus.overlayMode(); }
    public static boolean hasNoCandidates() { return isOverlayMode() && cycleStatus.noCandidates(); }
    public static int getGlobalActiveCount() { return synced ? cycleStatus.activeCount() : 0; }
    public static int getOverlayLimit() { return synced ? cycleStatus.limit() : 0; }
    public static Direction getBlockedDirection() { return blockedDirection; }
    public static long getCurrentDay() { return currentDay; }
    public static long getTicksUntilNext() { return ticksUntilNext; }
    public static List<String> getActiveChallengeIds() { return activeChallengeIds; }
    /** State sync may contain the winner before the local wheel has stopped. */
    public static String getNextChallengeId() { return spinningWheel != 0 ? "" : nextChallengeId; }
    public static boolean isWaitingForFirstActivation() {
        return isPreparingInitialChallenge() && !nextChallengeId.isEmpty();
    }
    public static long beginWheel() { return spinningWheel = ++wheelSequence; }
    public static void finishWheel(long wheel) {
        // Removing a replaced screen must not reveal the replacement wheel's result.
        if (spinningWheel == wheel) spinningWheel = 0;
    }
    public static List<String> getHistoryChallengeIds() { return historyChallengeIds; }
}
