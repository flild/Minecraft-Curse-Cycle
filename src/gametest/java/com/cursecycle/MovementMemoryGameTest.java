package com.cursecycle;

import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.impl.MovementMemoryChallenge;
import com.cursecycle.network.MovementMemoryPayload;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.packet.s2c.common.CustomPayloadS2CPacket;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;
import java.util.ArrayList;
import java.util.List;

public class MovementMemoryGameTest implements FabricGameTest {
    private static final String ID = MovementMemoryChallenge.ID;
    private static void request(ChallengeScenario s, ServerPlayerEntity p, long seq, boolean hold) {
        request(s, p, seq, MovementMemoryPayload.FORWARD, hold);
    }
    private static void request(ChallengeScenario s, ServerPlayerEntity p, long seq, int direction, boolean hold) {
        var packet = new MovementMemoryPayload(s.state.getChallengeGeneration(ID), seq, direction, hold);
        var buffer = new RegistryByteBuf(Unpooled.buffer(), p.getRegistryManager());
        try {
            MovementMemoryPayload.CODEC.encode(buffer, packet);
            MovementMemoryChallenge.receive(p, MovementMemoryPayload.CODEC.decode(buffer));
            s.context.assertEquals(0, buffer.readableBytes(), "C2S request codec consumed");
        } finally { buffer.release(); }
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_keys", tickLimit = 70)
    public void separateKeyDeadlinesAndRepressRefresh(TestContext c) {
        var s = new ChallengeScenario(c); var server = c.getWorld().getServer();
        var player = s.player(); s.activate(ID); var channel = s.channel(player); packets(channel);
        request(s, player, 1, MovementMemoryPayload.RIGHT, true);
        c.assertEquals(MovementMemoryPayload.RIGHT, packets(channel).getLast().direction(), "D reply identifies its key");
        int start = server.getTicks();
        c.waitAndRun(5, () -> {
            try {
                request(s, player, 2, MovementMemoryPayload.FORWARD, true); last(c, channel, 2, true);
                request(s, player, 3, MovementMemoryPayload.LEFT, true); last(c, channel, 3, true);
                request(s, player, 4, MovementMemoryPayload.BACK, true); last(c, channel, 4, true);
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(10, () -> {
            try {
                request(s, player, 5, MovementMemoryPayload.RIGHT, false); last(c, channel, 5, false);
                request(s, player, 6, MovementMemoryPayload.RIGHT, true); last(c, channel, 6, true);
                request(s, player, 7, -1, true); request(s, player, 8, 4, true);
                c.assertTrue(packets(channel).isEmpty(), "Invalid directions ignored");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(20, () -> {
            try {
                MovementMemoryChallenge.tick(server);
                c.assertTrue(packets(channel).stream().noneMatch(p -> p.sequence() >= 0), "Repressed D survives original deadline");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(25, () -> {
            try {
                c.assertEquals(25, server.getTicks() - start, "Separate W/A/S deadline");
                MovementMemoryChallenge.tick(server); var ended = packets(channel).stream().filter(p -> p.sequence() >= 0).toList();
                c.assertEquals(3, ended.size(), "W/A/S expire independently of refreshed D");
                c.assertTrue(ended.stream().allMatch(p -> !p.holding() && p.direction() != MovementMemoryPayload.RIGHT), "Only W/A/S ended");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(30, () -> {
            try {
                MovementMemoryChallenge.tick(server); var ended = packets(channel).getLast();
                c.assertEquals(6L, ended.sequence(), "Fresh D interval expires once");
                c.assertEquals(MovementMemoryPayload.RIGHT, ended.direction(), "D has its own deadline");
                c.assertFalse(ended.holding(), "D ended");
                for (int direction = 0; direction < MovementMemoryPayload.DIRECTION_COUNT; direction++)
                    request(s, player, 10 + direction, direction, true);
                packets(channel); MovementMemoryChallenge.forget(player);
                var cancelled = packets(channel);
                c.assertEquals(4, cancelled.size(), "Cleanup cancels all four intervals");
                c.assertTrue(cancelled.stream().noneMatch(MovementMemoryPayload::holding), "Cleanup leaves no held keys");
            } finally { s.close(); }
            c.complete();
        });
    }
    private static List<MovementMemoryPayload> packets(EmbeddedChannel channel) {
        channel.runPendingTasks(); channel.flush();
        var found = new ArrayList<MovementMemoryPayload>(); Object packet;
        while ((packet = channel.readOutbound()) != null)
            if (packet instanceof CustomPayloadS2CPacket custom && custom.payload() instanceof MovementMemoryPayload memory) found.add(memory);
        return found;
    }
    private static void last(TestContext c, EmbeddedChannel channel, long seq, boolean hold) {
        var packets = packets(channel);
        c.assertFalse(packets.isEmpty(), "Real S2C response");
        c.assertEquals(seq, packets.getLast().sequence(), "Sequence");
        c.assertEquals(hold, packets.getLast().holding(), "Authoritative interval state");
        var buffer = new RegistryByteBuf(Unpooled.buffer(), c.getWorld().getRegistryManager());
        try {
            MovementMemoryPayload.CODEC.encode(buffer, packets.getLast());
            c.assertEquals(packets.getLast(), MovementMemoryPayload.CODEC.decode(buffer), "S2C codec round trip");
        } finally { buffer.release(); }
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_repeated", tickLimit = 60)
    public void newerRepeatedHoldCannotExtendDeadlineOrSpamReplies(TestContext c) {
        var s = new ChallengeScenario(c); var server = c.getWorld().getServer();
        var player = s.player(); s.activate(ID); var channel = s.channel(player); packets(channel);
        request(s, player, 1, true); last(c, channel, 1, true);
        int start = server.getTicks();
        c.waitAndRun(10, () -> {
            try {
                for (int sequence = 2; sequence <= 33; sequence++) request(s, player, sequence, true);
                c.assertTrue(packets(channel).stream().noneMatch(p -> p.sequence() >= 0),
                        "Already holding: no repeat acknowledgement or restart (periodic context sync allowed)");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(20, () -> {
            try {
                c.assertEquals(20, server.getTicks() - start, "Original deadline");
                MovementMemoryChallenge.tick(server); last(c, channel, 33, false);
                request(s, player, 34, true); last(c, channel, 34, true);
                request(s, player, 35, false); last(c, channel, 35, false);
                request(s, player, 36, true); last(c, channel, 36, true);
            } finally { s.close(); }
            c.complete();
        });
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_timing", tickLimit = 80)
    public void exactServerIntervalAndIndependentPlayers(TestContext c) {
        var s = new ChallengeScenario(c); var server = c.getWorld().getServer();
        var first = s.player(); var second = s.player(); s.activate(ID);
        var one = s.channel(first); var two = s.channel(second);
        last(c, one, -1, false); last(c, two, -1, false);
        c.assertTrue(MovementMemoryChallenge.eligible(first), "Survival is eligible in normal air");
        request(s, first, 1, true); last(c, one, 1, true);
        int start = server.getTicks();
        c.waitAndRun(10, () -> {
            try {
                c.assertEquals(10, server.getTicks() - start, "Ten real server ticks");
                request(s, first, 1, true); // Duplicate cannot move the deadline.
                request(s, second, 1, true); last(c, two, 1, true);
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(19, () -> {
            try {
                c.assertEquals(19, server.getTicks() - start, "Nineteenth server tick");
                c.assertTrue(packets(one).stream().noneMatch(p -> p.sequence() == 1), "No early expiry or duplicate acknowledgement");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        // Callbacks run before END_SERVER_TICK; run the same idempotent handler at tick 20.
        c.waitAndRun(20, () -> {
            try {
                c.assertEquals(20, server.getTicks() - start, "Twentieth server tick");
                MovementMemoryChallenge.tick(server); last(c, one, 1, false);
                c.assertTrue(packets(two).stream().noneMatch(p -> p.sequence() == 1 && !p.holding()), "Other player still holds");
            } catch (Throwable failure) { s.close(); throw failure; }
        });
        c.waitAndRun(21, () -> {
            try {
                MovementMemoryChallenge.tick(server);
                c.assertTrue(packets(one).stream().noneMatch(p -> p.sequence() == 1), "Expiry sent exactly once");
                request(s, second, 2, false); last(c, two, 2, false);
                request(s, first, 2, true); last(c, one, 2, true);
                s.activate("double_challenge:movement_memory,no_sprint");
                first.setSprinting(true); c.assertFalse(first.isSprinting(), "no_sprint remains effective");
                packets(one);
                MovementMemoryChallenge.receive(first, new MovementMemoryPayload(s.state.getChallengeGeneration(ID) - 1, 100, true));
                c.assertTrue(packets(one).isEmpty(), "Old activation rejected");
            } finally { s.close(); }
            c.complete();
        });
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_lifecycle")
    public void lifecyclePersonalAndPersistence(TestContext c) throws Exception {
        try (var s = new ChallengeScenario(c)) {
            var server = c.getWorld().getServer(); var first = s.player(); var channel = s.channel(first);
            var other = s.player(); s.activate("no_sprint");
            s.state.getPersonalActiveChallenges().put(first.getUuid(), new ArrayList<>(List.of(ID, ID)));
            CycleManager.syncState(server, s.state, CurseCycleMod.getConfig()); last(c, channel, -1, false);
            c.assertTrue(packets(s.channel(other)).isEmpty(), "Personal context only reaches its owner");
            request(s, first, 1, true); last(c, channel, 1, true);
            request(s, other, 1, true); last(c, s.channel(other), 1, false);
            long sequence = 2;
            for (var mode : List.of(GameMode.CREATIVE, GameMode.SPECTATOR, GameMode.ADVENTURE, GameMode.SURVIVAL)) {
                first.changeGameMode(mode); request(s, first, sequence, true);
                last(c, channel, sequence++, mode == GameMode.ADVENTURE || mode == GameMode.SURVIVAL);
            }
            request(s, first, 29, false); last(c, channel, 29, false);
            request(s, first, 30, true); last(c, channel, 30, true);
            first.teleport(server.getWorld(World.NETHER), .5, 80, .5, 0, 0); first.onTeleportationDone();
            MovementMemoryChallenge.tick(server); last(c, channel, 30, false);
            first.teleport(c.getWorld(), .5, 80, .5, 0, 0); first.onTeleportationDone();
            request(s, first, 31, true); last(c, channel, 31, true);
            first.setHealth(0); MovementMemoryChallenge.tick(server); last(c, channel, 31, false);
            first = s.respawn(first, false);
            request(s, first, 32, true); last(c, channel, 32, true);
            var challenge = ChallengeRegistry.get(ID);
            try { challenge.setEnabled(false); MovementMemoryChallenge.tick(server); last(c, channel, 32, false); }
            finally { challenge.setEnabled(true); }
            var saved = s.state.writeNbt(new NbtCompound(), c.getWorld().getRegistryManager());
            var restored = CurseCycleState.createFromNbt(saved, c.getWorld().getRegistryManager());
            c.assertTrue(restored.getPersonalActiveChallengeIds(first.getUuid()).contains(ID), "Activity saved");
            c.assertFalse(restored.getChallengeData().contains(ID), "Direction/interval not saved");
            var uuid = first.getUuid(); server.getPlayerManager().remove(first);
            s.state.getPersonalActiveChallenges().clear(); s.activate("no_sprint");
            first = s.player(uuid); c.assertTrue(packets(s.channel(first)).isEmpty(), "Ended offline does not restore memory");
            var source = server.getCommandSource().withLevel(4);
            for (var command : List.of("fdc list", "fdc activate movement_memory", "fdc active"))
                c.assertTrue(server.getCommandManager().getDispatcher().execute(command, source) > 0, command);
            last(c, s.channel(first), -1, false);
        }
        c.waitAndRun(5, c::complete);
    }

    @SuppressWarnings("unchecked")
    private static java.util.Map<Object, java.util.Map<Object, Object>> sessions() throws Exception {
        var field = MovementMemoryChallenge.class.getDeclaredField("SESSIONS"); field.setAccessible(true);
        return (java.util.Map<Object, java.util.Map<Object, Object>>) field.get(null);
    }
    private static void disconnect(ServerPlayerEntity player) {
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.invoker()
                .onPlayDisconnect(player.networkHandler, player.getServer());
        player.getServer().getPlayerManager().remove(player);
    }
    private static CurseCycleState reload(TestContext c) throws Exception {
        var server = c.getWorld().getServer(); var manager = server.getOverworld().getPersistentStateManager();
        CurseCycleState.getServerState(server).markDirty(); manager.save();
        var disk = manager.readNbt(CurseCycleState.STATE_KEY, null,
                net.minecraft.SharedConstants.getGameVersion().getSaveVersion().getId());
        var loaded = CurseCycleState.createFromNbt(disk.getCompound("data"), c.getWorld().getRegistryManager());
        manager.set(CurseCycleState.STATE_KEY, loaded); return loaded;
    }
    private static void foreign(TestContext c, ServerPlayerEntity p, net.minecraft.item.ItemStack cargo) {
        c.assertTrue(net.minecraft.item.ItemStack.areEqual(cargo, p.getInventory().getStack(8)), "Foreign named items");
        c.assertEquals(7, p.experienceLevel, "Foreign XP"); c.assertEquals(.625F, p.experienceProgress, "Foreign XP progress");
        c.assertEquals(17F, p.getHealth(), "Foreign HP");
        c.assertTrue(p.hasStatusEffect(net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE), "Foreign effect");
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_disk")
    public void repeatedSessionsDisconnectAndActualDiskWithoutInputReplay(TestContext c) throws Exception {
        try (var s = new ChallengeScenario(c)) {
            var server = c.getWorld().getServer(); var p = s.player(); var uuid = p.getUuid();
            var channel = s.channel(p); var challenge = ChallengeRegistry.get(ID);
            var cargo = new net.minecraft.item.ItemStack(net.minecraft.item.Items.DIAMOND, 17);
            cargo.set(net.minecraft.component.DataComponentTypes.CUSTOM_NAME, net.minecraft.text.Text.literal("foreign-memory-review"));
            p.getInventory().clear(); p.getInventory().setStack(8, cargo.copy());
            p.experienceLevel = 7; p.experienceProgress = .625F; p.setHealth(17);
            p.addStatusEffect(new net.minecraft.entity.effect.StatusEffectInstance(net.minecraft.entity.effect.StatusEffects.FIRE_RESISTANCE, 1200, 0));
            for (int cycle = 0; cycle < 32; cycle++) {
                long serial = s.state.getActivationSerial();
                long previousGeneration = s.state.getChallengeGeneration(ID);
                s.activate("double_challenge:movement_memory,movement_memory");
                c.assertEquals(serial + 1, s.state.getActivationSerial(), "One serial for duplicate IDs"); packets(channel);
                long generation = s.state.getChallengeGeneration(ID);
                request(s, p, 1, true); last(c, channel, 1, true);
                request(s, p, 1, true); request(s, p, 0, false);
                MovementMemoryChallenge.receive(p, new MovementMemoryPayload(previousGeneration, 100, true));
                MovementMemoryChallenge.receive(p, new MovementMemoryPayload(generation, -1, true));
                c.assertTrue(packets(channel).isEmpty(), "Duplicate/stale/negative requests have no replies");
                c.assertEquals(1, sessions().get(server).size(), "One session per online UUID");
                challenge.onStart(server, p); challenge.onPlayerJoin(server, p);
                c.assertEquals(1, sessions().get(server).size(), "Idempotent start/join");
                challenge.setEnabled(false); MovementMemoryChallenge.tick(server); last(c, channel, 1, false);
                c.assertFalse(sessions().containsKey(server), "Disabled tick releases player and empty server bucket");
                challenge.setEnabled(true); request(s, p, 2, true); last(c, channel, 2, true);
                s.activate("double_challenge:movement_memory,no_sprint"); packets(channel);
                request(s, p, 3, true); last(c, channel, 3, true);
                p.setSprinting(true); c.assertFalse(p.isSprinting(), "Companion active");
                s.activate("no_sprint"); packets(channel); MovementMemoryChallenge.tick(server);
                c.assertFalse(sessions().containsKey(server), "End clears own references");
                p.setSprinting(true); c.assertFalse(p.isSprinting(), "End retains companion"); foreign(c, p, cargo);
            }
            s.activate("double_challenge:movement_memory,no_sprint"); packets(channel);
            request(s, p, 1, true); last(c, channel, 1, true);
            s.state.getChallengeData().putString("foreign-memory", "preserve");
            disconnect(p); c.assertFalse(sessions().containsKey(server), "Fabric disconnect releases session");
            var loaded = reload(c); c.assertFalse(loaded.getChallengeData().contains(ID), "Disk stores no direction/deadline");
            c.assertEquals("preserve", loaded.getChallengeData().getString("foreign-memory"), "Foreign world data");
            p = s.player(uuid); foreign(c, p, cargo); last(c, s.channel(p), -1, false);
            c.assertFalse(sessions().containsKey(server), "Active disk rejoin has no replay session");
            CycleManager.activateChallenge(server, loaded, "no_sprint"); disconnect(p); reload(c);
            p = s.player(uuid); foreign(c, p, cargo); c.assertTrue(packets(s.channel(p)).isEmpty(), "Ended disk rejoin has no context");
            CycleManager.activateChallenge(server, CurseCycleState.getServerState(server), ID); disconnect(p); loaded = reload(c);
            c.assertFalse(server.getPlayerManager().getPlayerList().contains(p), "Disconnected player is absent before offline activation");
            CycleManager.activateChallenge(server, loaded, "no_sprint"); reload(c);
            p = s.player(uuid); foreign(c, p, cargo); c.assertTrue(packets(s.channel(p)).isEmpty(), "Offline end never restores context");
            p.setSprinting(true); c.assertFalse(p.isSprinting(), "Offline end preserves no_sprint"); disconnect(p);
            c.assertFalse(sessions().containsKey(server), "No retained player/world/server session");
        } finally { ChallengeRegistry.get(ID).setEnabled(true); }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "movement_memory_pairs")
    public void intervalNeverReplacesVelocityOrHeavyJumpPhysics(TestContext c) {
        try (var s = new ChallengeScenario(c)) {
            var p = s.player(); var server = c.getWorld().getServer(); var channel = s.channel(p);
            p.setSprinting(false); p.setOnGround(true); p.setVelocity(0, 0, 0); p.jump(); double control = p.getVelocity().y;
            s.activate("double_challenge:movement_memory,heavy_body"); packets(channel);
            request(s, p, 1, true); last(c, channel, 1, true);
            p.setOnGround(true); p.setVelocity(0, 0, 0); p.jump();
            c.assertTrue(Math.abs(p.getVelocity().y - control * .6) < .000001,
                    "Real heavy jump with memory active: control=" + control + ", actual=" + p.getVelocity().y);
            var velocity = new net.minecraft.util.math.Vec3d(.23, .31, -.47); p.setVelocity(velocity);
            request(s, p, 2, false); last(c, channel, 2, false);
            c.assertEquals(velocity, p.getVelocity(), "Cancel never cancels external inertia");
            s.activate("heavy_body"); c.assertEquals(velocity, p.getVelocity(), "End leaves external velocity");
            p.setOnGround(true); p.setVelocity(0, 0, 0); p.jump();
            c.assertTrue(Math.abs(p.getVelocity().y - control * .6) < .000001, "End retains actual heavy jump");
        }
        c.complete();
    }
}
