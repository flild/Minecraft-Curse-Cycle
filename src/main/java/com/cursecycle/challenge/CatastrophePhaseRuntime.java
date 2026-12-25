package com.cursecycle.challenge;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared server-side phase and ownership lifecycle for long-running catastrophes.
 * Concrete catastrophes provide effects through {@link Handler}; this class owns
 * timing, player sessions, bounded callbacks and cleanup.
 */
public final class CatastrophePhaseRuntime {
    public enum Phase { CALM, WARNING, ACTIVE }

    public record Durations(int minCalmTicks, int maxCalmTicks, int warningTicks, int activeTicks) {
        public Durations {
            if (minCalmTicks < 0 || maxCalmTicks < minCalmTicks || warningTicks <= 0 || activeTicks <= 0)
                throw new IllegalArgumentException("Invalid catastrophe phase durations");
        }
    }

    public record Profile(String challengeId, Durations durations) {
        public Profile {
            if (challengeId == null || challengeId.isBlank() || durations == null)
                throw new IllegalArgumentException("Invalid catastrophe runtime profile");
        }
    }

    /** Resources must be owned by one session and clear themselves idempotently. */
    public interface OwnedResource {
        void clear(MinecraftServer server);
    }

    public interface Handler {
        default void onSessionStart(MinecraftServer server, Session session) {}
        default void onSessionStop(MinecraftServer server, Session session) {}
        default void onPhaseChange(MinecraftServer server, Session session, Phase phase) {}
        default void onTick(MinecraftServer server, Session session, Phase phase, int phaseAge) {}
    }

    public static final class Session {
        private final UUID ownerId;
        private ServerPlayerEntity player;
        private Phase phase = Phase.CALM;
        private int phaseAge;
        private int phaseLength;
        private int lastCallbackTick = Integer.MIN_VALUE;
        private final List<OwnedResource> resources = new ArrayList<>();

        private Session(ServerPlayerEntity player, int calmLength) {
            ownerId = player.getUuid();
            this.player = player;
            phaseLength = calmLength;
        }

        public UUID ownerId() { return ownerId; }
        public ServerPlayerEntity player() { return player; }
        public Phase phase() { return phase; }
        public int phaseAge() { return phaseAge; }
        public int phaseLength() { return phaseLength; }
        public ServerWorld world() { return player.getServerWorld(); }
    }

    private final Profile profile;
    private final Handler handler;
    private final Map<UUID, Session> sessions = new HashMap<>();
    public CatastrophePhaseRuntime(Profile profile, Handler handler) {
        this.profile = profile;
        this.handler = handler;
    }

    /** Advances one player's session; callers may invoke this from Challenge.onTick. */
    public void tick(MinecraftServer server, ServerPlayerEntity player) {
        if (server == null || player == null || !player.isAlive() || player.isRemoved()) return;
        Session session = sessions.get(player.getUuid());
        if (session == null || session.player() != player) {
            if (session != null) stopSession(server, session);
            session = new Session(player, calmLength(player));
            sessions.put(player.getUuid(), session);
            handler.onSessionStart(server, session);
        } else if (session.world() != player.getServerWorld()) {
            stopSession(server, session);
            session = new Session(player, calmLength(player));
            sessions.put(player.getUuid(), session);
            handler.onSessionStart(server, session);
        }

        int currentTick = server.getTicks();
        if (session.lastCallbackTick == currentTick) return;
        session.lastCallbackTick = currentTick;

        handler.onTick(server, session, session.phase(), session.phaseAge());
        session.phaseAge++;
        if (session.phaseAge < session.phaseLength()) return;
        advancePhase(server, session, player);
    }

    public void forget(MinecraftServer server, ServerPlayerEntity player) {
        if (player == null) return;
        Session session = sessions.remove(player.getUuid());
        if (session != null) stopSession(server, session);
    }

    public void own(Session session, OwnedResource resource) {
        if (session == null || resource == null || !sessions.containsValue(session)) return;
        if (!session.resources.contains(resource)) session.resources.add(resource);
    }

    public void release(MinecraftServer server, Session session, OwnedResource resource) {
        if (session == null || resource == null || !session.resources.remove(resource)) return;
        resource.clear(server);
    }

    public void clear(MinecraftServer server) {
        for (Session session : List.copyOf(sessions.values())) stopSession(server, session);
        sessions.clear();
    }

    public int sessionCount() { return sessions.size(); }
    public Profile profile() { return profile; }

    /** Checks a conservative area without requesting or loading any chunk. */
    public static boolean loadedArea(ServerWorld world, BlockPos center, int horizontalMargin, int verticalMargin) {
        if (world == null || center == null || horizontalMargin < 0 || verticalMargin < 0) return false;
        if (center.getY() - verticalMargin < world.getBottomY()
                || center.getY() + verticalMargin >= world.getTopY()) return false;
        var border = world.getWorldBorder();
        if (!border.contains(center.getX() - horizontalMargin, center.getZ() - horizontalMargin)
                || !border.contains(center.getX() + horizontalMargin, center.getZ() + horizontalMargin)) return false;
        int minChunkX = MathHelper.floor((center.getX() - horizontalMargin) / 16.0);
        int maxChunkX = MathHelper.floor((center.getX() + horizontalMargin) / 16.0);
        int minChunkZ = MathHelper.floor((center.getZ() - horizontalMargin) / 16.0);
        int maxChunkZ = MathHelper.floor((center.getZ() + horizontalMargin) / 16.0);
        for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++)
            for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++)
                if (!world.getChunkManager().isChunkLoaded(chunkX, chunkZ)) return false;
        return true;
    }

    private int calmLength(ServerPlayerEntity player) {
        int range = profile.durations().maxCalmTicks() - profile.durations().minCalmTicks() + 1;
        return profile.durations().minCalmTicks() + (range == 1 ? 0 : player.getRandom().nextInt(range));
    }

    private void advancePhase(MinecraftServer server, Session session, ServerPlayerEntity player) {
        session.phaseAge = 0;
        session.phase = switch (session.phase) {
            case CALM -> Phase.WARNING;
            case WARNING -> Phase.ACTIVE;
            case ACTIVE -> Phase.CALM;
        };
        session.phaseLength = switch (session.phase) {
            case CALM -> calmLength(player);
            case WARNING -> profile.durations().warningTicks();
            case ACTIVE -> profile.durations().activeTicks();
        };
        handler.onPhaseChange(server, session, session.phase);
    }

    private void stopSession(MinecraftServer server, Session session) {
        handler.onSessionStop(server, session);
        for (OwnedResource resource : List.copyOf(session.resources)) resource.clear(server);
        session.resources.clear();
        sessions.remove(session.ownerId(), session);
    }
}
