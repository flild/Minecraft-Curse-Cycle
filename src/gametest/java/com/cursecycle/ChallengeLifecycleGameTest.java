package com.cursecycle;

import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.FloorIsLavaPlacements;
import com.cursecycle.challenge.effect.EffectLedger;
import com.cursecycle.challenge.impl.BlackHoleChallenge;
import com.cursecycle.challenge.impl.FireTrailChallenge;
import com.cursecycle.challenge.impl.HeavyBodyChallenge;
import com.cursecycle.challenge.impl.MeteorShowerChallenge;
import com.cursecycle.challenge.impl.MovementMemoryChallenge;
import com.cursecycle.network.HeavyBodyPayload;
import com.cursecycle.network.HeavyBodyStatePayload;
import com.cursecycle.network.MovementMemoryPayload;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.block.Blocks;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.util.math.BlockPos;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Cross-ID regressions for independent activation; individual mechanics have their own suites. */
public class ChallengeLifecycleGameTest implements FabricGameTest {
    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "challenge_lifecycle")
    public void neighborsRetainDataGenerationsAndEffectContributions(TestContext c) {
        try (var s = new ChallengeScenario(c)) {
            var player = s.player();
            var server = player.getServer();
            s.activate("no_block_breaking");
            long generation = s.state.getChallengeGeneration("no_block_breaking");
            long classicSerial = s.state.getActivationSerial();
            var progress = new NbtCompound();
            progress.putInt("progress", 37);
            s.state.getChallengeData().put("no_block_breaking", progress);
            player.addStatusEffect(new StatusEffectInstance(StatusEffects.MINING_FATIGUE, 1200, 0));
            var ledger = EffectLedger.of(player);

            CycleManager.activateChallengesIndependently(server, s.state, List.of("all_debuffs", "all_debuffs"));
            ledger.reconcile();
            c.assertTrue(ledger.owns("no_block_breaking", StatusEffects.MINING_FATIGUE), "Old effect contribution retained");
            c.assertTrue(ledger.owns("all_debuffs", StatusEffects.MINING_FATIGUE), "New owner coexists");
            long debuffGeneration = s.state.getChallengeGeneration("all_debuffs");
            CycleManager.stopChallenge(server, s.state, "all_debuffs");
            ledger.reconcile();
            c.assertEquals(9, player.getStatusEffect(StatusEffects.MINING_FATIGUE).getAmplifier(), "Remaining fatigue X survives");
            c.assertEquals(generation, s.state.getChallengeGeneration("no_block_breaking"), "Neighbor generation unchanged");
            c.assertEquals(progress, s.state.getChallengeData().getCompound("no_block_breaking"), "Neighbor progress unchanged");
            c.assertEquals(classicSerial, s.state.getActivationSerial(), "Independent operations keep Classic serial");
            c.assertFalse(CycleManager.stopChallenge(server, s.state, "all_debuffs"), "Repeated stop is a no-op");
            CycleManager.activateChallengesIndependently(server, s.state, List.of("all_debuffs"));
            c.assertTrue(s.state.getChallengeGeneration("all_debuffs") > debuffGeneration, "Reactivation has fresh identity");
            CycleManager.stopChallenge(server, s.state, "all_debuffs");
            CycleManager.stopChallenge(server, s.state, "no_block_breaking");
            c.assertEquals(0, player.getStatusEffect(StatusEffects.MINING_FATIGUE).getAmplifier(), "External fatigue restored");
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "challenge_lifecycle")
    public void inputSessionsAndPacketsUseTheirOwnGeneration(TestContext c) throws Exception {
        var server = c.getWorld().getServer();
        try (var s = new ChallengeScenario(c)) {
            var player = s.player();
            s.activate("double_challenge:heavy_body,movement_memory");
            long heavyGeneration = s.state.getChallengeGeneration(HeavyBodyChallenge.ID);
            long memoryGeneration = s.state.getChallengeGeneration(MovementMemoryChallenge.ID);
            HeavyBodyChallenge.receive(player, new HeavyBodyPayload(heavyGeneration, true));
            MovementMemoryChallenge.receive(player, new MovementMemoryPayload(memoryGeneration, 1, true));
            var heavy = sessions(HeavyBodyChallenge.class, "SESSIONS", server).get(player.getUuid());
            var memory = sessions(MovementMemoryChallenge.class, "SESSIONS", server).get(player.getUuid());
            // Seed exhaustion through the real state machine; gameplay cadence is tested in HeavyBodyGameTest.
            var breathingField = heavy.getClass().getDeclaredField("breathing");
            breathingField.setAccessible(true);
            var breathing = (HeavyBodyChallenge.Breathing) breathingField.get(heavy);
            for (int i = 0; i < HeavyBodyChallenge.MAX_STAMINA; i++) breathing.tick(true);
            payloads(s, player);

            CycleManager.activateChallengesIndependently(server, s.state, List.of("test_medium"));
            CycleManager.stopChallenge(server, s.state, "test_medium");
            HeavyBodyChallenge.tick(server);
            MovementMemoryChallenge.tick(server);
            c.assertTrue(heavy == sessions(HeavyBodyChallenge.class, "SESSIONS", server).get(player.getUuid()), "Breathing session identity retained");
            c.assertTrue(memory == sessions(MovementMemoryChallenge.class, "SESSIONS", server).get(player.getUuid()), "Input sequence/deadline session retained");
            c.assertTrue(HeavyBodyChallenge.cannotSprint(player), "Neighbor changes retain exhaustion");
            var updates = payloads(s, player);
            c.assertTrue(updates.contains(new HeavyBodyPayload(heavyGeneration, false)), "Context carries heavy generation");
            c.assertTrue(updates.contains(new HeavyBodyStatePayload(heavyGeneration, 0, HeavyBodyChallenge.RECOVERY_TICKS)), "Sync retains recovery state");
            c.assertTrue(updates.contains(new MovementMemoryPayload(memoryGeneration, -1, false)), "Context carries memory generation");
            MovementMemoryChallenge.receive(player, new MovementMemoryPayload(memoryGeneration, 1, false));
            c.assertTrue(payloads(s, player).isEmpty(), "Duplicate sequence still rejected after neighbor changes");
            MovementMemoryChallenge.receive(player, new MovementMemoryPayload(memoryGeneration, 2, false));
            c.assertTrue(payloads(s, player).contains(new MovementMemoryPayload(memoryGeneration, 2, false)), "Current-generation packet accepted");

            CycleManager.stopChallenge(server, s.state, MovementMemoryChallenge.ID);
            CycleManager.activateChallengesIndependently(server, s.state, List.of(MovementMemoryChallenge.ID));
            payloads(s, player);
            MovementMemoryChallenge.receive(player, new MovementMemoryPayload(memoryGeneration, 99, true));
            c.assertTrue(payloads(s, player).isEmpty(), "Previous activation packet rejected");
            c.assertTrue(HeavyBodyChallenge.cannotSprint(player), "Memory reactivation retains heavy recovery");
            CycleManager.stopChallenge(server, s.state, HeavyBodyChallenge.ID);
            CycleManager.activateChallengesIndependently(server, s.state, List.of(HeavyBodyChallenge.ID));
            HeavyBodyChallenge.receive(player, new HeavyBodyPayload(heavyGeneration, true));
            c.assertFalse(sessions(HeavyBodyChallenge.class, "SESSIONS", server).containsKey(player.getUuid()), "Stale heavy input cannot create a session");
            HeavyBodyChallenge.receive(player, new HeavyBodyPayload(s.state.getChallengeGeneration(HeavyBodyChallenge.ID), true));
            c.assertTrue(sessions(HeavyBodyChallenge.class, "SESSIONS", server).containsKey(player.getUuid()), "New heavy input accepted");
        } finally {
            HeavyBodyChallenge.clear(server);
            MovementMemoryChallenge.clear(server);
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "challenge_lifecycle")
    public void worldSessionsAndPlacementMarksSurviveNeighborChangesAndStopWithoutPlayers(TestContext c) throws Exception {
        var server = c.getWorld().getServer();
        var pos = c.getAbsolutePos(new BlockPos(2, 3, 2));
        var original = c.getWorld().getBlockState(pos);
        try (var s = new ChallengeScenario(c)) {
            var player = s.player();
            s.activate("double_challenge:meteor_shower,fire_trail,black_hole,the_floor_is_lava");
            MeteorShowerChallenge.tick(server);
            FireTrailChallenge.tick(server);
            BlackHoleChallenge.tick(server);
            Object storm = sessions(MeteorShowerChallenge.class, "STORMS", server);
            Object trail = sessions(FireTrailChallenge.class, "TRAILS", server);
            Object holes = sessions(BlackHoleChallenge.class, "FIELDS", server);
            c.getWorld().setBlockState(pos, Blocks.STONE.getDefaultState());
            FloorIsLavaPlacements.placed(c.getWorld(), pos, Blocks.STONE.getDefaultState(), player);
            c.assertTrue(FloorIsLavaPlacements.isSafe(c.getWorld(), pos), "Placement fixture is marked");

            CycleManager.activateChallengesIndependently(server, s.state, List.of("test_medium"));
            CycleManager.stopChallenge(server, s.state, "test_medium");
            MeteorShowerChallenge.tick(server);
            FireTrailChallenge.tick(server);
            BlackHoleChallenge.tick(server);
            c.assertTrue(storm == sessions(MeteorShowerChallenge.class, "STORMS", server), "Meteor wave/deadline container retained");
            c.assertTrue(trail == sessions(FireTrailChallenge.class, "TRAILS", server), "Fire queue container retained");
            c.assertTrue(holes == sessions(BlackHoleChallenge.class, "FIELDS", server), "Black-hole cooldown container retained");
            c.assertTrue(FloorIsLavaPlacements.isSafe(c.getWorld(), pos), "Neighbor changes retain placement marks");

            server.getPlayerManager().remove(player);
            for (String id : List.of("meteor_shower", "fire_trail", "black_hole", "the_floor_is_lava"))
                CycleManager.stopChallenge(server, s.state, id);
            c.assertTrue(sessions(MeteorShowerChallenge.class, "STORMS", server).isEmpty(), "Empty-server stop clears storm");
            c.assertTrue(sessions(FireTrailChallenge.class, "TRAILS", server).isEmpty(), "Empty-server stop clears trail");
            c.assertTrue(sessions(BlackHoleChallenge.class, "FIELDS", server).isEmpty(), "Empty-server stop clears black holes");
            CycleManager.activateChallengesIndependently(server, s.state, List.of("the_floor_is_lava"));
            c.assertFalse(FloorIsLavaPlacements.isSafe(c.getWorld(), pos), "Reactivation never reuses old marks");
        } finally {
            MeteorShowerChallenge.clear(server);
            FireTrailChallenge.clear(server);
            BlackHoleChallenge.clear(server);
            FloorIsLavaPlacements.clear(server);
            c.getWorld().setBlockState(pos, original);
        }
        c.complete();
    }

    private static List<Object> payloads(ChallengeScenario s, net.minecraft.server.network.ServerPlayerEntity player) {
        var channel = s.channel(player);
        channel.runPendingTasks();
        channel.flush();
        var found = new ArrayList<Object>();
        Object packet;
        while ((packet = channel.readOutbound()) != null) {
            if (packet instanceof CustomPayloadS2CPacket custom) found.add(custom.payload());
        }
        return found;
    }

    // Read-only identity inspection: catches resets of unexpired queues even within the same tick.
    private static Map<?, ?> sessions(Class<?> type, String name, MinecraftServer server) throws Exception {
        var field = type.getDeclaredField(name);
        field.setAccessible(true);
        var servers = (Map<?, ?>) field.get(null);
        Object state = servers.get(server);
        if (state == null) return Map.of();
        if (state instanceof Map<?, ?> map) return map;
        // World queue containers are inspected by identity via their player-session map.
        var sessionField = state.getClass().getDeclaredField("sessions");
        sessionField.setAccessible(true);
        return (Map<?, ?>) sessionField.get(state);
    }
}
