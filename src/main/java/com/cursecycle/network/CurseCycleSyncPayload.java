package com.cursecycle.network;

import com.cursecycle.CurseCycleMod;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.List;

public class CurseCycleSyncPayload implements CustomPayload {
    public static final Id<CurseCycleSyncPayload> ID = new Id<>(Identifier.of(CurseCycleMod.MOD_ID, "sync_state"));

    private static final PacketCodec<RegistryByteBuf, CurseCycleSyncPayload> STATE_CODEC = PacketCodec.tuple(
        PacketCodecs.VAR_LONG, CurseCycleSyncPayload::currentDay,
        PacketCodecs.VAR_LONG, CurseCycleSyncPayload::ticksUntilNext,
        PacketCodecs.STRING.collect(PacketCodecs.toList()), CurseCycleSyncPayload::activeChallengeIds,
        PacketCodecs.STRING, CurseCycleSyncPayload::nextChallengeId,
        PacketCodecs.STRING.collect(PacketCodecs.toList()), CurseCycleSyncPayload::historyChallengeIds,
        PacketCodecs.STRING, CurseCycleSyncPayload::blockedDirection,
        CurseCycleSyncPayload::new
    );

    public record CycleStatus(boolean overlayMode, int activeCount, int limit,
                              boolean preparing, boolean noCandidates) {
        public static final PacketCodec<RegistryByteBuf, CycleStatus> CODEC = PacketCodec.tuple(
                PacketCodecs.BOOL, CycleStatus::overlayMode,
                PacketCodecs.VAR_INT, CycleStatus::activeCount,
                PacketCodecs.VAR_INT, CycleStatus::limit,
                PacketCodecs.BOOL, CycleStatus::preparing,
                PacketCodecs.BOOL, CycleStatus::noCandidates,
                CycleStatus::new);
    }

    public static final PacketCodec<RegistryByteBuf, CurseCycleSyncPayload> CODEC = PacketCodec.tuple(
            STATE_CODEC, payload -> payload,
            CycleStatus.CODEC, CurseCycleSyncPayload::cycleStatus,
            (payload, status) -> new CurseCycleSyncPayload(payload.currentDay, payload.ticksUntilNext,
                    payload.activeChallengeIds, payload.nextChallengeId, payload.historyChallengeIds,
                    payload.blockedDirection, status));

    private final long currentDay;
    private final long ticksUntilNext;
    private final List<String> activeChallengeIds;
    private final String nextChallengeId;
    private final List<String> historyChallengeIds;
    private final String blockedDirection;
    private final CycleStatus cycleStatus;

    public CurseCycleSyncPayload(long currentDay, long ticksUntilNext, List<String> activeChallengeIds, String nextChallengeId, List<String> historyChallengeIds) {
        this(currentDay, ticksUntilNext, activeChallengeIds, nextChallengeId, historyChallengeIds, "");
    }

    public CurseCycleSyncPayload(long currentDay, long ticksUntilNext, List<String> activeChallengeIds, String nextChallengeId, List<String> historyChallengeIds, String blockedDirection) {
        this(currentDay, ticksUntilNext, activeChallengeIds, nextChallengeId, historyChallengeIds, blockedDirection,
                new CycleStatus(false, activeChallengeIds.size(), 0,
                        activeChallengeIds.isEmpty() && historyChallengeIds.isEmpty(), false));
    }

    public CurseCycleSyncPayload(long currentDay, long ticksUntilNext, List<String> activeChallengeIds,
                                 String nextChallengeId, List<String> historyChallengeIds, String blockedDirection,
                                 CycleStatus cycleStatus) {
        this.currentDay = currentDay;
        this.ticksUntilNext = ticksUntilNext;
        this.activeChallengeIds = activeChallengeIds;
        this.nextChallengeId = nextChallengeId != null ? nextChallengeId : "";
        this.historyChallengeIds = historyChallengeIds;
        this.blockedDirection = blockedDirection;
        this.cycleStatus = cycleStatus;
    }

    public long currentDay() { return currentDay; }
    public long ticksUntilNext() { return ticksUntilNext; }
    public List<String> activeChallengeIds() { return activeChallengeIds; }
    public String nextChallengeId() { return nextChallengeId; }
    public List<String> historyChallengeIds() { return historyChallengeIds; }
    public String blockedDirection() { return blockedDirection; }
    public CycleStatus cycleStatus() { return cycleStatus; }

    @Override
    public Id<? extends CustomPayload> getId() {
        return ID;
    }
}
