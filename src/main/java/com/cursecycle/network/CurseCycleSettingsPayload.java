package com.cursecycle.network;

import com.cursecycle.CurseCycleMod;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.List;

/** The authoritative server-owned settings shown in the H menu. */
public record CurseCycleSettingsPayload(boolean overlayMode, int maxActiveChallenges,
                                        double classicIntervalDays, double classicNoticeDays,
                                         int classicPreparationSeconds, double overlayIntervalDays,
                                         double overlayNoticeDays, int overlayPreparationSeconds,
                                         int overlayEasyChance, int overlayMediumChance,
                                         List<String> enabledChallengeIds, boolean editable, int result)
        implements CustomPayload {
    public static final int SNAPSHOT = 0, SAVED = 1, DENIED = 2, INVALID = 3, SAVE_FAILED = 4;
    public static final Id<CurseCycleSettingsPayload> ID =
            new Id<>(Identifier.of(CurseCycleMod.MOD_ID, "cycle_settings_v1"));

    private record Timing(double interval, double notice, int preparation) {}
    private record TimingPair(Timing classic, Timing overlay) {}
    private record Header(boolean overlayMode, int limit, int easy, int medium, boolean editable, int result) {}

    private static final PacketCodec<RegistryByteBuf, Timing> TIMING_CODEC = PacketCodec.tuple(
            PacketCodecs.DOUBLE, Timing::interval, PacketCodecs.DOUBLE, Timing::notice,
            PacketCodecs.VAR_INT, Timing::preparation, Timing::new);
    private static final PacketCodec<RegistryByteBuf, TimingPair> PAIR_CODEC = PacketCodec.tuple(
            TIMING_CODEC, TimingPair::classic, TIMING_CODEC, TimingPair::overlay, TimingPair::new);
    private static final PacketCodec<RegistryByteBuf, Header> HEADER_CODEC = PacketCodec.tuple(
            PacketCodecs.BOOL, Header::overlayMode, PacketCodecs.VAR_INT, Header::limit,
            PacketCodecs.VAR_INT, Header::easy, PacketCodecs.VAR_INT, Header::medium,
            PacketCodecs.BOOL, Header::editable, PacketCodecs.VAR_INT, Header::result, Header::new);
    public static final PacketCodec<RegistryByteBuf, CurseCycleSettingsPayload> CODEC = PacketCodec.tuple(
            HEADER_CODEC, value -> new Header(value.overlayMode(), value.maxActiveChallenges(), value.overlayEasyChance(),
                    value.overlayMediumChance(), value.editable(), value.result()),
            PAIR_CODEC, value -> new TimingPair(new Timing(value.classicIntervalDays(), value.classicNoticeDays(), value.classicPreparationSeconds()),
                    new Timing(value.overlayIntervalDays(), value.overlayNoticeDays(), value.overlayPreparationSeconds())),
            PacketCodecs.STRING.collect(PacketCodecs.toList()), CurseCycleSettingsPayload::enabledChallengeIds,
            (header, pair, ids) -> new CurseCycleSettingsPayload(header.overlayMode(), header.limit(),
                    pair.classic().interval(), pair.classic().notice(), pair.classic().preparation(),
                     pair.overlay().interval(), pair.overlay().notice(), pair.overlay().preparation(),
                     header.easy(), header.medium(),
                     ids, header.editable(), header.result()));

    public CurseCycleSettingsPayload {
        enabledChallengeIds = List.copyOf(enabledChallengeIds == null ? List.of() : enabledChallengeIds);
    }

    public CurseCycleSettingsPayload(boolean overlayMode, int maxActiveChallenges,
                                     double classicIntervalDays, double classicNoticeDays,
                                     int classicPreparationSeconds, double overlayIntervalDays,
                                     double overlayNoticeDays, int overlayPreparationSeconds,
                                     List<String> enabledChallengeIds, boolean editable, int result) {
        this(overlayMode, maxActiveChallenges, classicIntervalDays, classicNoticeDays, classicPreparationSeconds,
                overlayIntervalDays, overlayNoticeDays, overlayPreparationSeconds, 50, 30,
                enabledChallengeIds, editable, result);
    }

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
