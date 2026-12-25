package com.cursecycle.state;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ChallengeUtils;
import com.cursecycle.challenge.impl.BlockedDirectionChallenge;
import com.cursecycle.challenge.impl.NetheriteMobsChallenge;
import com.cursecycle.config.CurseCycleConfig;
import com.cursecycle.network.NetworkHandler;
import com.cursecycle.roulette.RouletteSelector;
import com.cursecycle.roulette.WheelTiming;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;
import java.util.ArrayList;
import java.util.Collections;
import java.util.function.Consumer;

public class CycleManager {

    /** Editing timing retains active effects, world time, history and an already announced winner. */
    public static void applyTimingChange(CurseCycleState state, com.cursecycle.config.TimingSettings old,
                                         com.cursecycle.config.TimingSettings next, long timeOfDay) {
        if (state.isInitialPreparationPending()) {
            if (state.getInitialWheelTicks() < 0 && old.preparationSeconds() != next.preparationSeconds())
                state.setInitialPreparationTicks(next.preparationSeconds() * 20L);
        } else if (old.intervalDays() != next.intervalDays()) {
            String promised = state.getNextChallengeId();
            state.restartCycleAt(timeOfDay);
            if (promised != null && !promised.isEmpty()) {
                state.setNextChallengeId(promised);
                state.setLastSpinCycle(1);
                state.setSpinTriggeredForCurrentCycle(true);
            }
        }
    }

    public static void onServerTick(MinecraftServer server, CurseCycleConfig config) {
        if (server.getOverworld() == null) return;

        CurseCycleState state = CurseCycleState.getServerState(server);
        updateSchedule(server, config);

        List<ServerPlayerEntity> players = server.getPlayerManager().getPlayerList();
        var globalIds = players.isEmpty() ? java.util.Set.<String>of()
                : new java.util.LinkedHashSet<>(state.getActiveChallengeIds());
        for (String id : globalIds) {
            Challenge challenge = ChallengeRegistry.get(id);
            if (challenge != null && challenge.isEnabled()) {
                for (ServerPlayerEntity player : players) challenge.onTick(server, player);
            }
        }
        for (ServerPlayerEntity player : players) {
            var personalIds = state.findPersonalActiveChallengeIds(player.getUuid());
            if (personalIds.isEmpty()) continue;
            for (String id : new java.util.LinkedHashSet<>(personalIds)) {
                if (globalIds.contains(id)) continue;
                Challenge challenge = ChallengeRegistry.get(id);
                if (challenge != null && challenge.isEnabled()) challenge.onTick(server, player);
            }
        }

        // Server ticks keep advancing even when the daylight cycle is disabled.
        if (server.getTicks() % 20 == 0) {
            syncState(server, state, config);
        }
    }

    public static void updateSchedule(MinecraftServer server, CurseCycleConfig config) {
        CurseCycleState state = CurseCycleState.getServerState(server);
        long timeOfDay = server.getOverworld().getTimeOfDay();
        if (state.isOverlayMode() != config.overlayMode) {
            stopAllChallenges(server, state);
            state.switchMode(config.overlayMode, timeOfDay);
        }
        Consumer<String> activate = id -> activateChallenge(server, state, id);
        Consumer<RouletteSelector.WheelResult> announce = result -> {
            List<String> candidateIds = result.wheelItems.stream().map(Challenge::getId).toList();
            NetworkHandler.triggerWheelForAll(server, candidateIds, result.getEncodedWinnerId());
        };
        cleanupDisabledChallenges(server, state);
        if (state.isOverlayMode()) {
            updateOverlaySchedule(server, state, config, timeOfDay, announce);
        } else if (!updateInitialCycle(state, config, timeOfDay, server.getTicks(),
                !server.getPlayerManager().getPlayerList().isEmpty(), activate, announce)) {
            updateCycle(state, config, timeOfDay, activate, announce);
        }
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
    }

    /** Preparation uses online server ticks, independent of sleep and commands changing the world day. */
    static boolean updateInitialCycle(CurseCycleState state, CurseCycleConfig config, long timeOfDay,
                                      int serverTick, boolean playersPresent, Consumer<String> activate,
                                      Consumer<RouletteSelector.WheelResult> announce) {
        if (!state.isInitialPreparationPending()) return false;
        timeOfDay = Math.max(0, timeOfDay);
        state.setCurrentDay(timeOfDay / 24000L + 1);
        state.setTotalInGameTicks(timeOfDay);
        if (!playersPresent || !state.claimPreparationTick(serverTick)) return true;

        boolean justStarted = state.getInitialPreparationTicks() < 0;
        if (justStarted) {
            state.setInitialPreparationTicks(Math.max(0, config.initialPreparationSeconds) * 20L);
        }
        if (state.getInitialPreparationTicks() > 0) {
            if (!justStarted) state.setInitialPreparationTicks(state.getInitialPreparationTicks() - 1);
            if (state.getInitialPreparationTicks() > 0) return true;
        }

        if (state.getInitialWheelTicks() < 0 || !isSelectable(state.getNextChallengeId())) {
            RouletteSelector.WheelResult result = selectUpcomingChallenge(state, config, timeOfDay);
            if (result != null) announce.accept(result);
            return true;
        }
        state.setInitialWheelTicks(Math.max(0, state.getInitialWheelTicks() - 1));
        if (state.getInitialWheelTicks() == 0) {
            String winner = state.getNextChallengeId();
            state.restartCycleAt(timeOfDay);
            activate.accept(winner);
        }
        return true;
    }

    // Keep scheduling separate from player effects and network I/O so time jumps can be tested.
    static void updateCycle(CurseCycleState state, CurseCycleConfig config, long timeOfDay,
                            Consumer<String> activate, Consumer<RouletteSelector.WheelResult> announce) {
        timeOfDay = Math.max(0, timeOfDay);
        state.setCurrentDay(timeOfDay / 24000L + 1);
        state.setTotalInGameTicks(timeOfDay);
        long intervalTicks = config.intervalTicks();
        long cycleTicks = cycleTicks(state, timeOfDay);
        long currentCycle = cycleTicks / intervalTicks;
        long ticksInCycle = cycleTicks % intervalTicks;

        // The server runs cleanupDisabledChallenges before entering this scheduling-only path.
        // Also sanitize standalone state used by schedule tests and legacy-save simulations.
        sanitizeDisabledChallenges(state);

        // Consume the existing announcement before preparing the following cycle's draw.
        // A started world must never wait out an empty interval, including after loading old state.
        if (currentCycle > state.getLastActivatedCycle() || state.getActiveChallengeIds().isEmpty()) {
            if (state.getLastActivatedCycle() != -1 || state.getActiveChallengeIds().isEmpty()) {
                String nextId = state.getNextChallengeId();
                if (!isSelectable(nextId)) {
                    RouletteSelector.WheelResult result = RouletteSelector.selectNextChallenge(config, state);
                    nextId = result == null ? null : result.getEncodedWinnerId();
                }
                // Activation immediately synchronizes the HUD: consume the preview before broadcasting.
                // Only a real replacement completes this transition. Retain the promise and retry
                // next tick if no challenge could be activated, instead of starting an empty interval.
                if (nextId == null) return;
                long previousActivation = state.getActivationSerial();
                long previousCycle = state.getLastActivatedCycle();
                var previousIds = List.copyOf(state.getActiveChallengeIds());
                state.setLastActivatedCycle(currentCycle);
                state.setNextChallengeId(null);
                activate.accept(nextId);
                if (state.getActiveChallengeIds().isEmpty()
                        || state.getActivationSerial() == previousActivation
                        && state.getActiveChallengeIds().equals(previousIds)) {
                    state.setNextChallengeId(nextId);
                    state.setLastActivatedCycle(previousCycle);
                    return;
                }
            }
            state.setLastActivatedCycle(currentCycle);
            state.setSpinTriggeredForCurrentCycle(false);
        }

        long spinTriggerTick = intervalTicks - config.noticeTicks();
        if (ticksInCycle >= spinTriggerTick && state.getLastSpinCycle() < currentCycle + 1) {
            RouletteSelector.WheelResult result = selectUpcomingChallenge(state, config, timeOfDay);
            if (result != null) announce.accept(result);
        }
    }

    private static boolean isEnabled(String id) {
        Challenge challenge = ChallengeRegistry.get(id);
        return challenge != null && challenge.isEnabled();
    }

    private static boolean isSelectable(String id) {
        if (id == null || !isEnabled(ChallengeUtils.getBaseChallengeId(id))) return false;
        if (!id.startsWith(ChallengeUtils.DOUBLE_CHALLENGE_PREFIX)) return true;
        List<String> subIds = ChallengeUtils.parseSubChallengeIds(id);
        return !subIds.isEmpty() && subIds.stream().noneMatch(ChallengeUtils::isDoubleChallenge)
                && subIds.stream().allMatch(CycleManager::isEnabled)
                && com.cursecycle.challenge.ChallengeCompatibility.areCompatible(subIds);
    }

    public static RouletteSelector.WheelResult selectUpcomingChallenge(CurseCycleState state,
                                                                       CurseCycleConfig config, long timeOfDay) {
        if (state.isOverlayMode()) return selectUpcomingOverlay(state, config, timeOfDay);
        RouletteSelector.WheelResult result = RouletteSelector.selectNextChallenge(config, state);
        if (result != null) {
            state.setNextChallengeId(result.getEncodedWinnerId());
            if (state.isInitialPreparationPending()) {
                state.setInitialPreparationTicks(0);
                state.setInitialWheelTicks(WheelTiming.DURATION_TICKS);
            }
            state.setLastSpinCycle(cycleTicks(state, timeOfDay) / config.intervalTicks() + 1);
            state.setSpinTriggeredForCurrentCycle(true);
        }
        return result;
    }

    public static void syncState(MinecraftServer server, CurseCycleState state, CurseCycleConfig config) {
        long timeOfDay = Math.max(0, server.getOverworld().getTimeOfDay());
        NetworkHandler.syncToAll(server, timeOfDay / 24000L + 1, ticksUntilNext(state, config, timeOfDay),
                state.getActiveChallengeIds(), state.getNextChallengeId(),
                state.getHistory().stream().map(h -> h.challengeId).toList());
    }

    private static long cycleTicks(CurseCycleState state, long timeOfDay) {
        return Math.max(0, Math.max(0, timeOfDay) - state.getCycleOriginTicks());
    }

    public static long ticksUntilNext(CurseCycleState state, CurseCycleConfig config, long timeOfDay) {
        if (state.isInitialPreparationPending()) {
            if (state.getInitialWheelTicks() >= 0) return state.getInitialWheelTicks();
            int preparationSeconds = state.isOverlayMode()
                    ? config.overlayPreparationSeconds : config.initialPreparationSeconds;
            return state.getInitialPreparationTicks() >= 0 ? state.getInitialPreparationTicks()
                    : Math.max(0, preparationSeconds) * 20L;
        }
        long intervalTicks = state.isOverlayMode()
                ? Math.max(1, com.cursecycle.config.TimingSettings.daysToTicks(config.overlayIntervalDays))
                : config.intervalTicks();
        // The countdown belongs to the active interval. Merely crossing a day boundary
        // must not advertise a fresh interval before its replacement has actually started.
        long elapsed = cycleTicks(state, timeOfDay);
        if (state.getLastActivatedCycle() < 0) return intervalTicks - elapsed % intervalTicks;
        return Math.max(0, (state.getLastActivatedCycle() + 1) * intervalTicks - elapsed);
    }

    /** Resolve and validate before stopping anything; failures leave the current cycle intact. */
    public static boolean activateManually(MinecraftServer server, CurseCycleState state, String challengeId) {
        if (state.isOverlayMode()) return activateOverlayManually(server, state, challengeId);
        if (!isSelectable(challengeId)) return false;
        String resolved = challengeId;
        if (ChallengeUtils.isDoubleChallenge(challengeId)
                && !challengeId.startsWith(ChallengeUtils.DOUBLE_CHALLENGE_PREFIX)) {
            List<String> children = ChallengeUtils.resolveToActiveIds(challengeId);
            if (children.isEmpty()) return false;
            resolved = ChallengeUtils.encodeDoubleChallenge(children);
        }
        if (!isSelectable(resolved)) return false;

        state.restartCycleAt(server.getOverworld().getTimeOfDay());
        // Direct activation also counts as a draw without emptying the remaining bag.
        String baseId = ChallengeUtils.getBaseChallengeId(resolved);
        state.getCurrentPool().removeIf(baseId::equals);
        state.setLastDrawnChallengeId(baseId);
        activateChallenge(server, state, resolved, true);
        return true;
    }

    private static boolean sanitizeDisabledChallenges(CurseCycleState state) {
        boolean changed = false;
        var removedIds = new java.util.HashSet<String>();
        for (String id : List.copyOf(state.getActiveChallengeIds())) {
            if (isEnabled(id)) continue;
            state.getActiveChallengeIds().remove(id);
            removedIds.add(id);
            changed = true;
        }
        for (var it = state.getPersonalActiveChallenges().entrySet().iterator(); it.hasNext();) {
            var personalIds = it.next().getValue();
            for (String id : List.copyOf(personalIds)) {
                if (isEnabled(id)) continue;
                personalIds.remove(id);
                removedIds.add(id);
                changed = true;
            }
            if (personalIds.isEmpty()) {
                it.remove();
                changed = true;
            }
        }
        if (changed) {
            for (String id : removedIds) {
                if (!state.getActiveChallengeIds().contains(id)
                        && state.getPersonalActiveChallenges().values().stream().noneMatch(ids -> ids.contains(id)))
                    state.endChallenge(id);
            }
            state.markDirty();
        }
        return changed;
    }

    public static void applyOverlayTimingChange(CurseCycleState state, com.cursecycle.config.TimingSettings old,
                                                com.cursecycle.config.TimingSettings next, long timeOfDay) {
        if (state.isInitialPreparationPending()) {
            if (state.getInitialWheelTicks() < 0 && old.preparationSeconds() != next.preparationSeconds())
                state.setInitialPreparationTicks(next.preparationSeconds() * 20L);
        } else if (old.intervalDays() != next.intervalDays()) {
            String promised = state.getNextChallengeId();
            state.restartCycleAt(timeOfDay);
            if (promised != null && !promised.isEmpty()) {
                state.setNextChallengeId(promised);
                state.setLastSpinCycle(1);
                state.setSpinTriggeredForCurrentCycle(true);
            }
        }
    }

    private static void cleanupDisabledChallenges(MinecraftServer server, CurseCycleState state) {
        var oldGlobalIds = new java.util.LinkedHashSet<>(state.getActiveChallengeIds());
        var oldPersonalIds = new java.util.LinkedHashMap<java.util.UUID, List<String>>();
        state.getPersonalActiveChallenges().forEach((uuid, ids) -> oldPersonalIds.put(uuid, List.copyOf(ids)));
        var oldIds = new java.util.LinkedHashSet<>(oldGlobalIds);
        oldPersonalIds.values().forEach(oldIds::addAll);
        for (String id : oldIds) {
            if (isEnabled(id)) continue;
            Challenge challenge = ChallengeRegistry.get(id);
            if (challenge == null) continue;
            if (oldGlobalIds.contains(id)) {
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList())
                    challenge.onStop(server, player);
            } else {
                for (var entry : oldPersonalIds.entrySet()) {
                    if (!entry.getValue().contains(id)) continue;
                    ServerPlayerEntity player = server.getPlayerManager().getPlayer(entry.getKey());
                    if (player != null) challenge.onStop(server, player);
                }
            }
            challenge.onStopWorld(server);
        }
        if (!sanitizeDisabledChallenges(state)) return;
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
    }

    /** Applies live server settings to active ownership without touching other challenge state. */
    public static void reconcileSettings(MinecraftServer server, CurseCycleState state, CurseCycleConfig config) {
        cleanupDisabledChallenges(server, state);
        if (!state.isOverlayMode()) return;
        int previousLimit = state.getOverlayLimitForSelection();
        state.setAppliedOverlayLimit(config.overlayMaxActiveChallenges);
        if (config.overlayMaxActiveChallenges < previousLimit) {
            while (state.getActiveChallengeIds().size() > config.overlayMaxActiveChallenges) {
                if (!stopChallenge(server, state, state.getActiveChallengeIds().get(0))) break;
            }
        }
    }

    private static void updateOverlaySchedule(MinecraftServer server, CurseCycleState state,
                                               CurseCycleConfig config, long timeOfDay,
                                               Consumer<RouletteSelector.WheelResult> announce) {
        reconcileSettings(server, state, config);
        if (state.isInitialPreparationPending()) {
            updateOverlayPreparation(server, state, config, timeOfDay, announce);
            return;
        }

        long intervalTicks = Math.max(1, com.cursecycle.config.TimingSettings.daysToTicks(config.overlayIntervalDays));
        long noticeTicks = com.cursecycle.config.TimingSettings.daysToTicks(config.overlayNoticeDays);
        long cycleTicks = Math.max(0, timeOfDay - state.getCycleOriginTicks());
        long currentCycle = cycleTicks / intervalTicks;
        long ticksInCycle = cycleTicks % intervalTicks;

        if (state.getInitialWheelTicks() >= 0) {
            // A wheel is a server-side transition. Keep the scheduler paused for its
            // whole duration, even if a stale save or a client replacement has already
            // cleared the promised ID.
            if (state.getNextChallengeId() == null) {
                state.setInitialWheelTicks(-1);
                return;
            }
            state.setInitialWheelTicks(Math.max(0, state.getInitialWheelTicks() - 1));
            if (state.getInitialWheelTicks() == 0
                    && activateOverlayChallenge(server, state, state.getNextChallengeId())) {
                completeOverlayCycle(state, timeOfDay);
                state.setNoOverlayCandidates(false);
                syncState(server, state, config);
            } else if (state.getInitialWheelTicks() == 0) {
                retryOverlaySelection(state);
            }
            return;
        }

        if (currentCycle > state.getLastActivatedCycle()) {
            String promised = state.getNextChallengeId();
            if (!isSelectableOverlay(promised, state)) {
                RouletteSelector.WheelResult result = selectUpcomingOverlay(state, config, timeOfDay);
                promised = result == null ? null : result.getEncodedWinnerId();
                if (result != null) {
                    state.setInitialWheelTicks(WheelTiming.DURATION_TICKS);
                    // A time jump can cross many intervals at once. Claim the current
                    // interval when its wheel starts so the scheduler cannot replay the
                    // missed intervals while that wheel is in progress.
                    state.setLastActivatedCycle(currentCycle);
                    announce.accept(result);
                    return;
                }
            }
            if (promised != null && activateOverlayChallenge(server, state, promised)) {
                completeOverlayCycle(state, timeOfDay);
                state.setNoOverlayCandidates(false);
                syncState(server, state, config);
            } else if (promised == null) {
                state.setNoOverlayCandidates(true);
            } else {
                retryOverlaySelection(state);
            }
            return;
        }

        long spinTriggerTick = Math.max(0, intervalTicks - noticeTicks);
        if (ticksInCycle >= spinTriggerTick && state.getLastSpinCycle() < currentCycle + 1) {
            RouletteSelector.WheelResult result = selectUpcomingOverlay(state, config, timeOfDay);
            if (result != null) {
                announce.accept(result);
                state.setNoOverlayCandidates(false);
            } else {
                state.setNoOverlayCandidates(true);
            }
        }
    }

    /** Rebase Overlay on the actual activation instant so missed intervals are never replayed. */
    static void completeOverlayCycle(CurseCycleState state, long timeOfDay) {
        state.restartCycleAt(timeOfDay);
        state.setLastActivatedCycle(0);
        // The wheel that just completed belongs to this freshly rebased cycle.
        // Keeping the marker prevents the notice window from starting another
        // wheel on the very next server tick.
        state.setLastSpinCycle(1);
    }

    private static void updateOverlayPreparation(MinecraftServer server, CurseCycleState state,
                                                 CurseCycleConfig config, long timeOfDay,
                                                 Consumer<RouletteSelector.WheelResult> announce) {
        timeOfDay = Math.max(0, timeOfDay);
        state.setCurrentDay(timeOfDay / 24000L + 1);
        state.setTotalInGameTicks(timeOfDay);
        if (server.getPlayerManager().getPlayerList().isEmpty()
                || !state.claimPreparationTick(server.getTicks())) return;
        boolean justStarted = state.getInitialPreparationTicks() < 0;
        if (justStarted) state.setInitialPreparationTicks(Math.max(0, config.overlayPreparationSeconds) * 20L);
        if (state.getInitialPreparationTicks() > 0) {
            if (!justStarted) state.setInitialPreparationTicks(state.getInitialPreparationTicks() - 1);
            if (state.getInitialPreparationTicks() > 0) return;
        }
        if (state.getInitialWheelTicks() < 0 || !isSelectableOverlay(state.getNextChallengeId(), state)) {
            RouletteSelector.WheelResult result = selectUpcomingOverlay(state, config, timeOfDay);
            if (result != null) announce.accept(result);
            else state.setNoOverlayCandidates(true);
            return;
        }
        state.setInitialWheelTicks(Math.max(0, state.getInitialWheelTicks() - 1));
        if (state.getInitialWheelTicks() == 0) {
            String winner = state.getNextChallengeId();
            if (activateOverlayChallenge(server, state, winner)) {
                state.setNextChallengeId(null);
                completeOverlayCycle(state, timeOfDay);
                state.setNoOverlayCandidates(false);
                syncState(server, state, config);
            } else {
                state.setNextChallengeId(null);
                state.setInitialWheelTicks(-1);
            }
        }
    }

    private static RouletteSelector.WheelResult selectUpcomingOverlay(CurseCycleState state,
                                                                      CurseCycleConfig config,
                                                                      long timeOfDay) {
        RouletteSelector.WheelResult result = RouletteSelector.selectNextChallenge(config, state);
        state.setNoOverlayCandidates(result == null);
        if (result != null) {
            state.setNextChallengeId(result.getEncodedWinnerId());
            if (state.isInitialPreparationPending()) {
                state.setInitialPreparationTicks(0);
                state.setInitialWheelTicks(WheelTiming.DURATION_TICKS);
            }
            long intervalTicks = Math.max(1, com.cursecycle.config.TimingSettings.daysToTicks(config.overlayIntervalDays));
            state.setLastSpinCycle(Math.max(0, timeOfDay - state.getCycleOriginTicks()) / intervalTicks + 1);
            state.setSpinTriggeredForCurrentCycle(true);
        }
        return result;
    }

    private static boolean isSelectableOverlay(String id, CurseCycleState state) {
        return id != null && !id.isEmpty() && !id.contains(":")
                && RouletteSelector.isEligibleOverlayCandidate(id, state);
    }

    /** Return a failed preview to the bag so a changed active set can draw it again. */
    private static void retryOverlaySelection(CurseCycleState state) {
        String failedId = state.getNextChallengeId();
        if (failedId != null && !failedId.isEmpty()
                && !state.getCurrentPool().contains(failedId)
                && !ChallengeUtils.isDoubleChallenge(failedId)) {
            state.getCurrentPool().add(failedId);
        }
        state.setNextChallengeId(null);
        state.setInitialWheelTicks(-1);
        state.setLastSpinCycle(-1);
    }

    private static boolean activateOverlayChallenge(MinecraftServer server, CurseCycleState state, String id) {
        if (!isSelectableOverlay(id, state)) return false;
        int limit = Math.max(1, state.getOverlayLimitForSelection());
        if (state.getActiveChallengeIds().size() >= limit && !state.getActiveChallengeIds().isEmpty()) {
            String oldest = state.getActiveChallengeIds().get(0);
            if (!stopChallenge(server, state, oldest)) return false;
        }
        activateChallengesIndependently(server, state, List.of(id));
        return state.getActiveChallengeIds().contains(id);
    }

    /** Starts resolved IDs independently while retaining their already-active neighbors. */
    public static void activateChallengesIndependently(MinecraftServer server, CurseCycleState state,
                                                       List<String> challengeIds) {
        List<String> toActivate = challengeIds.stream().filter(CycleManager::isEnabled)
                .filter(id -> !state.getActiveChallengeIds().contains(id)).distinct().toList();
        if (toActivate.isEmpty()) return;
        for (String id : toActivate) {
            if (state.getPersonalActiveChallenges().values().stream().noneMatch(ids -> ids.contains(id)))
                state.beginChallengeActivation(id);
        }
        state.getActiveChallengeIds().addAll(toActivate);
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
        for (String id : toActivate) {
            Challenge challenge = ChallengeRegistry.get(id);
            if (challenge != null)
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList())
                    if (!state.findPersonalActiveChallengeIds(player.getUuid()).contains(id))
                        challenge.onStart(server, player);
            state.addHistory(id, state.getCurrentDay());
        }
        String names = String.join(", ", toActivate.stream().map(ChallengeUtils::getFormattedDisplayName).toList());
        server.getPlayerManager().broadcast(Text.translatable("text.cursecycle.overlay.added", names,
                state.getActiveChallengeIds().size(), state.getOverlayLimitForSelection())
                .formatted(Formatting.GREEN), false);
        syncState(server, state, CurseCycleMod.getConfig());
    }

    /** Stops one global ID and invalidates only its own activation-scoped state. */
    public static boolean stopChallenge(MinecraftServer server, CurseCycleState state, String id) {
        if (!state.getActiveChallengeIds().contains(id)) return false;
        Challenge challenge = ChallengeRegistry.get(id);
        boolean remainsPersonal = state.getPersonalActiveChallenges().values().stream().anyMatch(ids -> ids.contains(id));
        if (challenge != null) {
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                if (!remainsPersonal || !state.findPersonalActiveChallengeIds(player.getUuid()).contains(id))
                    challenge.onStop(server, player);
            }
            // Ending GLOBAL ownership always clears its world consequences, even if a
            // PERSONAL assignment keeps the same ID active for one or more players.
            challenge.onStopWorld(server);
        }
        state.getActiveChallengeIds().removeIf(id::equals);
        if (!remainsPersonal) state.endChallenge(id);
        state.markDirty();
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
        syncState(server, state, CurseCycleMod.getConfig());
        return true;
    }

    /** Manual overlay activation deliberately bypasses compatibility and the active limit. */
    private static boolean activateOverlayManually(MinecraftServer server, CurseCycleState state,
                                                   String challengeId) {
        if (!isSelectable(challengeId)) return false;
        List<String> ids;
        if (challengeId.equals(ChallengeUtils.getBaseChallengeId(challengeId))
                && ChallengeUtils.isDoubleChallenge(challengeId)) {
            List<String> candidates = ChallengeRegistry.getAll().stream()
                    .filter(Challenge::isEnabled)
                    .map(Challenge::getId)
                    .filter(id -> !ChallengeUtils.isDoubleChallenge(id))
                    .filter(id -> !state.getActiveChallengeIds().contains(id))
                    .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
            Collections.shuffle(candidates);
            ids = candidates.stream().limit(2).toList();
        } else if (challengeId.startsWith(ChallengeUtils.DOUBLE_CHALLENGE_PREFIX)) {
            ids = ChallengeUtils.parseSubChallengeIds(challengeId);
        } else {
            ids = List.of(challengeId);
        }
        ids = ids.stream().filter(CycleManager::isEnabled)
                .filter(id -> !state.getActiveChallengeIds().contains(id))
                .distinct().toList();
        if (ids.isEmpty()) return false;
        var compatibilityIds = new ArrayList<>(state.getActiveChallengeIds());
        compatibilityIds.addAll(ids);
        if (!com.cursecycle.challenge.ChallengeCompatibility.areCompatible(compatibilityIds)) return false;
        activateChallengesIndependently(server, state, ids);
        if (state.isInitialPreparationPending()) {
            completeOverlayCycle(state, server.getOverworld().getTimeOfDay());
        }
        state.setNextChallengeId(null);
        state.setNoOverlayCandidates(false);
        state.setInitialWheelTicks(-1);
        state.setLastSpinCycle(-1);
        state.setSpinTriggeredForCurrentCycle(false);
        syncState(server, state, CurseCycleMod.getConfig());
        return true;
    }

    public static void stopAllChallenges(MinecraftServer server, CurseCycleState state) {
        var oldGlobalSet = new java.util.LinkedHashSet<>(state.getActiveChallengeIds());
        var personalAssignments = new java.util.LinkedHashMap<>(state.getPersonalActiveChallenges());
        var allIds = new java.util.LinkedHashSet<>(oldGlobalSet);
        personalAssignments.values().forEach(allIds::addAll);
        for (String id : allIds) {
            Challenge challenge = ChallengeRegistry.get(id);
            if (challenge != null) {
                for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                    if (oldGlobalSet.contains(id) || state.findPersonalActiveChallengeIds(player.getUuid()).contains(id))
                        challenge.onStop(server, player);
                }
                challenge.onStopWorld(server);
            }
            state.endChallenge(id);
        }
        state.getActiveChallengeIds().clear();
        state.getPersonalActiveChallenges().clear();
        state.markDirty();
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
    }

    public static void activateChallenge(MinecraftServer server, CurseCycleState state, String challengeId) {
        activateChallenge(server, state, challengeId, false);
    }

    private static void activateChallenge(MinecraftServer server, CurseCycleState state, String challengeId,
                                          boolean clearPersonal) {
        if (challengeId == null || challengeId.isEmpty()) return;

        List<String> toActivate = ChallengeUtils.resolveToActiveIds(challengeId).stream()
                .filter(CycleManager::isEnabled).distinct().toList();
        if (toActivate.isEmpty()) return;

        List<ServerPlayerEntity> players = server.getPlayerManager().getPlayerList();

        // Stop the effective union before removing assignments. Manual Classic replacement
        // also removes PERSONAL ownership; scheduled replacement retains its old contract.
        var stoppingIds = new java.util.LinkedHashSet<>(state.getActiveChallengeIds());
        var promotedPersonalIds = new java.util.LinkedHashSet<String>();
        if (!clearPersonal) {
            for (String id : toActivate) {
                if (state.getPersonalActiveChallenges().values().stream().anyMatch(ids -> ids.contains(id))) {
                    stoppingIds.add(id);
                    promotedPersonalIds.add(id);
                }
            }
        }
        if (clearPersonal) state.getPersonalActiveChallenges().values().forEach(stoppingIds::addAll);
        for (String id : stoppingIds) {
            Challenge challenge = ChallengeRegistry.get(id);
            if (challenge != null) {
                for (ServerPlayerEntity player : players) {
                    if (state.getActiveChallengeIds().contains(id)
                            || state.findPersonalActiveChallengeIds(player.getUuid()).contains(id))
                        challenge.onStop(server, player);
                }
                challenge.onStopWorld(server);
            }
            if (!state.getActiveChallengeIds().contains(id)) state.endChallenge(id);
        }
        if (!promotedPersonalIds.isEmpty()) {
            state.getPersonalActiveChallenges().values().forEach(ids -> ids.removeAll(promotedPersonalIds));
            state.getPersonalActiveChallenges().entrySet().removeIf(entry -> entry.getValue().isEmpty());
        }
        if (clearPersonal) state.getPersonalActiveChallenges().clear();
        state.beginActivation(toActivate);
        state.getActiveChallengeIds().clear();

        String historyEntryId = challengeId;

        if (ChallengeUtils.isDoubleChallenge(challengeId) && !challengeId.startsWith(ChallengeUtils.DOUBLE_CHALLENGE_PREFIX)) {
            historyEntryId = ChallengeUtils.encodeDoubleChallenge(toActivate);
        }

        state.getActiveChallengeIds().addAll(toActivate);
        BlockedDirectionChallenge.reconcile(server);
        NetheriteMobsChallenge.reconcile(server);
        state.addHistory(historyEntryId, state.getCurrentDay());

        for (String id : toActivate) {
            Challenge c = ChallengeRegistry.get(id);
            if (c != null) {
                for (ServerPlayerEntity p : players) {
                    c.onStart(server, p);
                }
            }
        }

        // Broadcast activation message
        if (toActivate.size() > 1) {
            String names = toActivate.stream().map(id -> {
                Challenge c = ChallengeRegistry.get(id);
                return c != null ? c.getName() : id;
            }).reduce((a, b) -> a + " & " + b).orElse("");

            server.getPlayerManager().broadcast(
                Text.literal("🔥 [Curse-Cycle] Активировано специальное испытание: Два испытания одновременно (" + names + ")!").formatted(Formatting.AQUA, Formatting.BOLD),
                false
            );
        } else if (!toActivate.isEmpty()) {
            Challenge challenge = ChallengeRegistry.get(toActivate.get(0));
            if (challenge != null) {
                Formatting color = challenge.getDifficulty().getColor();
                server.getPlayerManager().broadcast(
                    Text.literal("🔥 [Curse-Cycle] Новое испытание активировано: " + challenge.getName() + " — ")
                            .append(challenge.getDifficulty().getText()).append(Text.literal("!")).formatted(color, Formatting.BOLD),
                    false
                );
            }
        }
        // Camera restrictions must reach clients immediately, including scheduled activations.
        syncState(server, state, CurseCycleMod.getConfig());
    }
}
