package com.cursecycle;

import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.impl.SilentWorldChallenge;
import com.cursecycle.network.CurseCycleSyncPayload;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.SharedConstants;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;
import java.util.ArrayList;
import java.util.List;

/** Dedicated-server coverage of activation, saved IDs and S2C eligibility; audio output is client-only. */
public class SilentWorldGameTest implements FabricGameTest {
    private static final String ID = SilentWorldChallenge.ID;

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "silent_world")
    public void activationRecipientsPersistenceAndLifecycle(TestContext context) throws Exception {
        try (var s = new ChallengeScenario(context)) {
            var server = context.getWorld().getServer();
            var first = s.player();
            var second = s.player();
            var firstChannel = s.channel(first);
            s.activate(ID);
            assertIds(context, firstChannel, List.of(ID));
            assertIds(context, s.channel(second), List.of(ID));
            var late = s.player();
            assertIds(context, s.channel(late), List.of(ID));
            // The client's current mode gates the audio filter; the active ID survives mode changes.
            for (var mode : GameMode.values()) {
                first.changeGameMode(mode);
                CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
                assertIds(context, firstChannel, List.of(ID));
            }
            first.changeGameMode(GameMode.SURVIVAL);
            first.setHealth(0);
            first = s.respawn(first, false);
            CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
            assertIds(context, firstChannel, List.of(ID));
            for (var dimension : List.of(World.NETHER, World.END, World.OVERWORLD)) {
                first.teleport(server.getWorld(dimension), .5, 80, .5, 0, 0);
                first.onTeleportationDone();
                CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
                assertIds(context, firstChannel, List.of(ID));
            }
            s.activate("double_challenge:silent_world,no_sprint");
            var both = List.of(ID, "no_sprint");
            assertIds(context, firstChannel, both);
            first.setSprinting(true);
            context.assertFalse(first.isSprinting(), "Companion sprint restriction remains authoritative");
            var persistence = server.getOverworld().getPersistentStateManager();
            persistence.save();
            var saved = persistence.readNbt(CurseCycleState.STATE_KEY, null,
                    SharedConstants.getGameVersion().getSaveVersion().getId());
            var restored = CurseCycleState.createFromNbt(saved.getCompound("data"), context.getWorld().getRegistryManager());
            context.assertEquals(both, restored.getActiveChallengeIds(), "Active IDs are actually saved to disk");
            persistence.set(CurseCycleState.STATE_KEY, restored);
            CycleManager.syncState(server, restored, CurseCycleMod.getConfig());
            assertIds(context, firstChannel, both);
            var uuid = second.getUuid();
            server.getPlayerManager().remove(second);
            second = s.player(uuid);
            assertIds(context, s.channel(second), both);
            server.getPlayerManager().remove(second);
            CycleManager.activateChallenge(server, restored, "no_sprint");
            assertIds(context, firstChannel, List.of("no_sprint"));
            persistence.save();
            var endedNbt = persistence.readNbt(CurseCycleState.STATE_KEY, null,
                    SharedConstants.getGameVersion().getSaveVersion().getId());
            var ended = CurseCycleState.createFromNbt(endedNbt.getCompound("data"), context.getWorld().getRegistryManager());
            context.assertEquals(List.of("no_sprint"), ended.getActiveChallengeIds(),
                    "Ending while a player is offline is saved to disk");
            persistence.set(CurseCycleState.STATE_KEY, ended);
            second = s.player(uuid);
            assertIds(context, s.channel(second), List.of("no_sprint"));
            second.setSprinting(true);
            context.assertFalse(second.isSprinting(), "Stopping audio filtering does not remove no_sprint");
            var source = server.getCommandSource().withLevel(2);
            for (var command : List.of("fdc list", "fdc activate silent_world", "fdc active"))
                context.assertTrue(server.getCommandManager().getDispatcher().execute(command, source) > 0,
                        "Command succeeds: " + command);
            assertIds(context, s.channel(second), List.of(ID));
            context.assertEquals(1L, ChallengeRegistry.getAll().stream().filter(c -> c.getId().equals(ID)).count(),
                    "Exactly one registered challenge");
        }
        context.waitAndRun(5, context::complete);
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "silent_world")
    public void personalIdsDeduplicateAndDisabledServerGateReachesClients(TestContext context) {
        try (var s = new ChallengeScenario(context)) {
            var server = context.getWorld().getServer();
            var owner = s.player();
            var other = s.player();
            s.activate("no_sprint");
            s.state.getPersonalActiveChallenges().put(owner.getUuid(), new ArrayList<>(List.of(ID, ID)));
            CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
            assertIds(context, s.channel(owner), List.of("no_sprint", ID));
            assertIds(context, s.channel(other), List.of("no_sprint"));
            s.state.getActiveChallengeIds().add(ID);
            CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
            assertIds(context, s.channel(owner), List.of("no_sprint", ID));
            assertIds(context, s.channel(other), List.of("no_sprint", ID));
            var challenge = ChallengeRegistry.get(ID);
            try {
                challenge.setEnabled(false);
                CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
                assertIds(context, s.channel(owner), List.of("no_sprint"));
                assertIds(context, s.channel(other), List.of("no_sprint"));
            } finally {
                challenge.setEnabled(true);
            }
            CycleManager.syncState(server, s.state, CurseCycleMod.getConfig());
            assertIds(context, s.channel(owner), List.of("no_sprint", ID));
        }
        context.complete();
    }

    private static void assertIds(TestContext context, EmbeddedChannel channel, List<String> expected) {
        channel.runPendingTasks();
        channel.flush();
        CurseCycleSyncPayload last = null;
        Object packet;
        while ((packet = channel.readOutbound()) != null) {
            if (packet instanceof CustomPayloadS2CPacket custom && custom.payload() instanceof CurseCycleSyncPayload sync)
                last = sync;
        }
        context.assertTrue(last != null, "A real S2C state packet reaches the recipient");
        context.assertEquals(expected, last.activeChallengeIds(), "Client receives only current effective enabled IDs");
        var buffer = new net.minecraft.network.RegistryByteBuf(io.netty.buffer.Unpooled.buffer(), context.getWorld().getRegistryManager());
        try {
            CurseCycleSyncPayload.CODEC.encode(buffer, last);
            var decoded = CurseCycleSyncPayload.CODEC.decode(buffer);
            context.assertEquals(expected, decoded.activeChallengeIds(), "Wire codec retains effective IDs");
            context.assertEquals(last.currentDay(), decoded.currentDay(), "Wire codec retains day");
            context.assertEquals(last.ticksUntilNext(), decoded.ticksUntilNext(), "Wire codec retains deadline");
            context.assertEquals(last.nextChallengeId(), decoded.nextChallengeId(), "Wire codec retains next ID");
            context.assertEquals(last.historyChallengeIds(), decoded.historyChallengeIds(), "Wire codec retains history");
            context.assertEquals(0, buffer.readableBytes(), "Exact packet consumed");
        } finally { buffer.release(); }
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "silent_world_empty_lifecycle")
    public void repeatedActivationAndEmptyServerPreserveForeignState(TestContext context) {
        try (var s = new ChallengeScenario(context)) {
            var server = context.getWorld().getServer();
            var player = s.player();
            player.getInventory().setStack(8, new net.minecraft.item.ItemStack(net.minecraft.item.Items.DIAMOND, 17));
            player.setHealth(17);
            player.experienceLevel = 7;
            player.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(
                    net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE, 1000));
            long serial = s.state.getActivationSerial();
            for (int cycle = 0; cycle < 32; cycle++) {
                s.activate("double_challenge:silent_world,silent_world");
                context.assertTrue(s.state.getActivationSerial() > serial, "Same ID starts a new activation");
                serial = s.state.getActivationSerial();
                assertIds(context, s.channel(player), List.of(ID));
                s.activate("double_challenge:silent_world,no_sprint");
                assertIds(context, s.channel(player), List.of(ID, "no_sprint"));
                player.setSprinting(true);
                context.assertFalse(player.isSprinting(), "Companion works while muted");
                s.activate(ID);
                player.setSprinting(true);
                context.assertTrue(player.isSprinting(), "Ending companion leaves mute independent");
                s.activate("no_sprint");
                assertIds(context, s.channel(player), List.of("no_sprint"));
                player.setSprinting(true);
                context.assertFalse(player.isSprinting(), "Companion survives mute end");
                context.assertEquals(17, player.getInventory().getStack(8).getCount(), "Foreign inventory unchanged");
                context.assertEquals(17F, player.getHealth(), "Health unchanged");
                context.assertEquals(7, player.experienceLevel, "XP unchanged");
                context.assertTrue(player.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE), "Foreign effect retained");
                context.assertFalse(s.state.getChallengeData().contains(ID), "No persisted volume snapshot");
            }
            var uuid = player.getUuid();
            net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.invoker()
                    .onPlayDisconnect(player.networkHandler, server);
            server.getPlayerManager().remove(player);
            context.assertFalse(server.getPlayerManager().getPlayerList().contains(player), "Disconnected player is absent before lifecycle transition");
            s.activate(ID);
            player = s.player(uuid);
            assertIds(context, s.channel(player), List.of(ID));
            net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.invoker()
                    .onPlayDisconnect(player.networkHandler, server);
            server.getPlayerManager().remove(player);
            s.activate("no_sprint");
            player = s.player(uuid);
            assertIds(context, s.channel(player), List.of("no_sprint"));
            context.assertEquals(17, player.getInventory().getStack(8).getCount(), "Actual playerdata preserves inventory");
            context.assertEquals(7, player.experienceLevel, "Actual playerdata preserves XP");
        }
        context.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "silent_world")
    public void heavyBodyJumpRemainsIndependentAcrossBothEndings(TestContext context) {
        try (var s = new ChallengeScenario(context)) {
            var player = s.player();
            player.setOnGround(true);
            player.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
            player.jump();
            double normal = player.getVelocity().y;
            context.assertTrue(normal > 0, "Positive vanilla jump control");
            for (var id : List.of("double_challenge:silent_world,heavy_body", "heavy_body")) {
                s.activate(id);
                player.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
                player.jump();
                context.assertTrue(Math.abs(player.getVelocity().y - normal * .6) < .00001,
                        "Real transformed jump remains heavy with or without mute");
            }
            s.activate("double_challenge:silent_world,heavy_body");
            s.activate(ID);
            player.setVelocity(net.minecraft.util.math.Vec3d.ZERO);
            player.jump();
            context.assertTrue(Math.abs(player.getVelocity().y - normal) < .00001,
                    "Ending heavy_body leaves audio-only activation and vanilla jump");
            assertIds(context, s.channel(player), List.of(ID));
        }
        context.complete();
    }
}
