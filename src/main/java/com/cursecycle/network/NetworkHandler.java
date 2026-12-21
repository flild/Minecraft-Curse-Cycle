package com.cursecycle.network;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.impl.BlockedDirectionChallenge;
import com.cursecycle.state.CurseCycleState;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

import java.util.LinkedHashSet;
import java.util.List;

public class NetworkHandler {

    public static void registerPayloads() {
        PayloadTypeRegistry.playS2C().register(BloodTributeStatePayload.ID, BloodTributeStatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(SimonSaysStatePayload.ID, SimonSaysStatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(MeteorShowerStatePayload.ID, MeteorShowerStatePayload.CODEC);
        PayloadTypeRegistry.playS2C().register(BlackHoleStatePayload.ID, BlackHoleStatePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(TimingSettingsRequestPayload.ID, TimingSettingsRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(TimingSettingsPayload.ID, TimingSettingsPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(CurseCycleSettingsRequestPayload.ID, CurseCycleSettingsRequestPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CurseCycleSettingsPayload.ID, CurseCycleSettingsPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(CurseCycleSettingsRequestPayload.ID, (payload, context) -> {
            int result = com.cursecycle.config.CurseCycleSettingsService.handle(context.player(), payload);
            ServerPlayNetworking.send(context.player(),
                    com.cursecycle.config.CurseCycleSettingsService.snapshot(context.player(), result));
            if (payload.save() && result == CurseCycleSettingsPayload.SAVED) {
                for (var other : context.server().getPlayerManager().getPlayerList()) {
                    if (other != context.player() && ServerPlayNetworking.canSend(other, CurseCycleSettingsPayload.ID))
                        ServerPlayNetworking.send(other,
                                com.cursecycle.config.CurseCycleSettingsService.snapshot(other, CurseCycleSettingsPayload.SNAPSHOT));
                }
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(TimingSettingsRequestPayload.ID, (payload, context) -> {
            int result = com.cursecycle.config.TimingSettingsService.handle(context.player(), payload);
            ServerPlayNetworking.send(context.player(), com.cursecycle.config.TimingSettingsService.snapshot(context.player(), result));
            if (payload.save() && result == TimingSettingsPayload.SAVED) {
                for (var other : context.server().getPlayerManager().getPlayerList()) {
                    if (other != context.player() && ServerPlayNetworking.canSend(other, TimingSettingsPayload.ID))
                        ServerPlayNetworking.send(other, com.cursecycle.config.TimingSettingsService.snapshot(other, TimingSettingsPayload.SNAPSHOT));
                }
            }
        });
        PayloadTypeRegistry.playS2C().register(HeartbeatStatePayload.ID, HeartbeatStatePayload.CODEC);
        PayloadTypeRegistry.playC2S().register(HeartbeatPressPayload.ID, HeartbeatPressPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(HeartbeatPressPayload.ID, (payload, context) ->
                com.cursecycle.challenge.impl.HeartbeatChallenge.receive(context.player(), payload));
        PayloadTypeRegistry.playS2C().register(AutoJumpPayload.ID, AutoJumpPayload.CODEC);
        PayloadTypeRegistry.playC2S().register(HeavyBodyPayload.ID, HeavyBodyPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(HeavyBodyPayload.ID, HeavyBodyPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(HeavyBodyStatePayload.ID, HeavyBodyStatePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(HeavyBodyPayload.ID, (payload, context) ->
                com.cursecycle.challenge.impl.HeavyBodyChallenge.receive(context.player(), payload));
        PayloadTypeRegistry.playC2S().register(MovementMemoryPayload.ID, MovementMemoryPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(MovementMemoryPayload.ID, MovementMemoryPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(MovementMemoryPayload.ID, (payload, context) ->
                com.cursecycle.challenge.impl.MovementMemoryChallenge.receive(context.player(), payload));
        PayloadTypeRegistry.playS2C().register(FoodHistoryPayload.ID, FoodHistoryPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CurseCycleSyncPayload.ID, CurseCycleSyncPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(TriggerWheelPayload.ID, TriggerWheelPayload.CODEC);
    }

    public static void syncToAll(MinecraftServer server, long currentDay, long ticksUntilNext, List<String> activeChallengeIds, String nextChallengeId, List<String> historyIds) {
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            syncToPlayer(player, currentDay, ticksUntilNext, activeChallengeIds, nextChallengeId, historyIds);
        }
    }

    public static void syncToPlayer(ServerPlayerEntity player, long currentDay, long ticksUntilNext, List<String> activeChallengeIds, String nextChallengeId, List<String> historyIds) {
        List<String> effectiveIds = getEffectiveActiveIds(activeChallengeIds,
                CurseCycleState.getServerState(player.getServer()).findPersonalActiveChallengeIds(player.getUuid()));
        var direction = BlockedDirectionChallenge.reconcile(player.getServer());
        String choice = direction != null && effectiveIds.contains(BlockedDirectionChallenge.ID) ? direction.id() : "";
        var state = CurseCycleState.getServerState(player.getServer());
        var status = new CurseCycleSyncPayload.CycleStatus(state.isOverlayMode(),
                activeChallengeIds.size(), CurseCycleMod.getConfig().overlayMaxActiveChallenges,
                state.isInitialPreparationPending(), state.hasNoOverlayCandidates());
        CurseCycleSyncPayload payload = new CurseCycleSyncPayload(currentDay, ticksUntilNext, effectiveIds,
                nextChallengeId, historyIds, choice, status);
        ServerPlayNetworking.send(player, payload);
        com.cursecycle.challenge.impl.BloodTributeChallenge.sync(player);
        com.cursecycle.challenge.impl.HeartbeatChallenge.sync(player);
        com.cursecycle.challenge.impl.SimonSaysChallenge.sync(player);
        if (effectiveIds.contains(com.cursecycle.challenge.impl.HeavyBodyChallenge.ID)) {
            ServerPlayNetworking.send(player, new HeavyBodyPayload(
                    CurseCycleState.getServerState(player.getServer()).getChallengeGeneration(
                            com.cursecycle.challenge.impl.HeavyBodyChallenge.ID), false));
            com.cursecycle.challenge.impl.HeavyBodyChallenge.sync(player);
        }
        if (effectiveIds.contains(com.cursecycle.challenge.impl.MovementMemoryChallenge.ID))
            ServerPlayNetworking.send(player, new MovementMemoryPayload(
                    CurseCycleState.getServerState(player.getServer()).getChallengeGeneration(
                            com.cursecycle.challenge.impl.MovementMemoryChallenge.ID), -1, false));
    }

    static List<String> getEffectiveActiveIds(List<String> globalIds, List<String> personalIds) {
        // Client input and prediction must follow the server's enabled IDs in both scopes.
        var effectiveIds = new LinkedHashSet<String>();
        for (String id : globalIds) {
            var challenge = ChallengeRegistry.get(id);
            if (challenge != null && challenge.isEnabled()) effectiveIds.add(id);
        }
        for (String id : personalIds) {
            var challenge = ChallengeRegistry.get(id);
            if (challenge != null && challenge.isEnabled()) effectiveIds.add(id);
        }
        return List.copyOf(effectiveIds);
    }

    public static void triggerWheelForPlayer(ServerPlayerEntity player, List<String> candidateIds, String winnerId) {
        ServerPlayNetworking.send(player, new TriggerWheelPayload(candidateIds, winnerId,
                CurseCycleState.getServerState(player.getServer()).isOverlayMode()));
    }

    public static void triggerWheelForAll(MinecraftServer server, List<String> candidateIds, String winnerId) {
        TriggerWheelPayload payload = new TriggerWheelPayload(candidateIds, winnerId,
                CurseCycleState.getServerState(server).isOverlayMode());
        for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
            ServerPlayNetworking.send(player, payload);
        }
    }
}
