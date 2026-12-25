package com.cursecycle.config;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.network.CurseCycleSettingsPayload;
import com.cursecycle.network.CurseCycleSettingsRequestPayload;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Server-authoritative validation, persistence and live application for the H menu. */
public final class CurseCycleSettingsService {
    private CurseCycleSettingsService() {}

    public static boolean canEdit(ServerPlayerEntity player) {
        var server = player.getServer();
        return player.hasPermissionLevel(2) || server.isSingleplayer() && server.isHost(player.getGameProfile());
    }

    public static CurseCycleSettingsPayload snapshot(ServerPlayerEntity player, int result) {
        var config = CurseCycleMod.getConfig();
        return new CurseCycleSettingsPayload(config.overlayMode, config.overlayMaxActiveChallenges,
                config.challengeIntervalDays, config.noticeLeadTimeDays, config.initialPreparationSeconds,
                config.overlayIntervalDays, config.overlayNoticeDays, config.overlayPreparationSeconds,
                config.overlayEasyChance, config.overlayMediumChance,
                config.overlayHardChance, config.overlayCatastropheChance,
                enabledIds(), canEdit(player), result);
    }

    public static int handle(ServerPlayerEntity player, CurseCycleSettingsRequestPayload request) {
        if (!request.save()) return CurseCycleSettingsPayload.SNAPSHOT;
        if (!canEdit(player)) return CurseCycleSettingsPayload.DENIED;
        if (!valid(request)) return CurseCycleSettingsPayload.INVALID;

        var config = CurseCycleMod.getConfig();
        var old = Values.capture(config);
        var server = player.getServer();
        var state = CurseCycleState.getServerState(server);
        var timeOfDay = server.getOverworld().getTimeOfDay();
        try {
            Values.apply(config, request);
            config.applyChallengeToggles();
            config.saveOrThrow();
        } catch (Exception failure) {
            old.restore(config);
            config.applyChallengeToggles();
            CurseCycleMod.LOGGER.error("Could not save Curse-Cycle settings requested by {}",
                    player.getGameProfile().getName(), failure);
            return CurseCycleSettingsPayload.SAVE_FAILED;
        }

        if (old.overlayMode != config.overlayMode) {
            CycleManager.stopAllChallenges(server, state);
            state.switchMode(config.overlayMode, timeOfDay);
        } else if (config.overlayMode) {
            CycleManager.applyOverlayTimingChange(state, old.overlayTiming(), config.overlayTiming(), timeOfDay);
        } else {
            CycleManager.applyTimingChange(state, old.classicTiming(), TimingSettings.from(config), timeOfDay);
        }
        CycleManager.reconcileSettings(server, state, config);
        CycleManager.syncState(server, state, config);
        CurseCycleMod.LOGGER.info("{} changed Curse-Cycle server settings", player.getGameProfile().getName());
        return CurseCycleSettingsPayload.SAVED;
    }

    private static boolean valid(CurseCycleSettingsRequestPayload request) {
        if (request.maxActiveChallenges() < 1 || request.overlayEasyChance() < 0
                || request.overlayMediumChance() < 0 || request.overlayHardChance() < 0
                || request.overlayCatastropheChance() < 0
                || request.overlayEasyChance() + request.overlayMediumChance()
                + request.overlayHardChance() + request.overlayCatastropheChance() != 100) return false;
        var classic = new TimingSettings(request.classicIntervalDays(), request.classicNoticeDays(),
                request.classicPreparationSeconds());
        var overlay = new TimingSettings(request.overlayIntervalDays(), request.overlayNoticeDays(),
                request.overlayPreparationSeconds());
        if (!classic.isValid() || !overlay.isValid()) return false;
        var known = ChallengeRegistry.getAll().stream().map(Challenge::getId).collect(java.util.stream.Collectors.toSet());
        return request.enabledChallengeIds().stream().allMatch(known::contains)
                && request.enabledChallengeIds().size() == new LinkedHashSet<>(request.enabledChallengeIds()).size();
    }

    private static List<String> enabledIds() {
        return ChallengeRegistry.getAll().stream().filter(Challenge::isEnabled).map(Challenge::getId).toList();
    }

    private record Values(boolean overlayMode, int overlayMaxActiveChallenges,
                          TimingSettings classicTiming, TimingSettings overlayTiming,
                          int overlayEasyChance, int overlayMediumChance, int overlayHardChance,
                          int overlayCatastropheChance,
                          Map<String, Boolean> toggles) {
        static Values capture(CurseCycleConfig config) {
            return new Values(config.overlayMode, config.overlayMaxActiveChallenges,
                    TimingSettings.from(config), config.overlayTiming(), config.overlayEasyChance, config.overlayMediumChance,
                    config.overlayHardChance, config.overlayCatastropheChance,
                    new HashMap<>(config.challengeToggles));
        }

        static void apply(CurseCycleConfig config, CurseCycleSettingsRequestPayload request) {
            config.overlayMode = request.overlayMode();
            config.overlayMaxActiveChallenges = request.maxActiveChallenges();
            config.challengeIntervalDays = request.classicIntervalDays();
            config.noticeLeadTimeDays = request.classicNoticeDays();
            config.initialPreparationSeconds = request.classicPreparationSeconds();
            config.overlayIntervalDays = request.overlayIntervalDays();
            config.overlayNoticeDays = request.overlayNoticeDays();
            config.overlayPreparationSeconds = request.overlayPreparationSeconds();
            config.overlayEasyChance = request.overlayEasyChance();
            config.overlayMediumChance = request.overlayMediumChance();
            config.overlayHardChance = request.overlayHardChance();
            config.overlayCatastropheChance = request.overlayCatastropheChance();
            var enabled = new LinkedHashSet<>(request.enabledChallengeIds());
            for (Challenge challenge : ChallengeRegistry.getAll())
                config.challengeToggles.put(challenge.getId(), enabled.contains(challenge.getId()));
        }

        void restore(CurseCycleConfig config) {
            config.overlayMode = overlayMode;
            config.overlayMaxActiveChallenges = overlayMaxActiveChallenges;
            classicTiming.applyTo(config);
            config.overlayIntervalDays = overlayTiming.intervalDays();
            config.overlayNoticeDays = overlayTiming.noticeDays();
            config.overlayPreparationSeconds = overlayTiming.preparationSeconds();
            config.overlayEasyChance = overlayEasyChance;
            config.overlayMediumChance = overlayMediumChance;
            config.overlayHardChance = overlayHardChance;
            config.overlayCatastropheChance = overlayCatastropheChance;
            config.challengeToggles = new HashMap<>(toggles);
        }
    }
}
