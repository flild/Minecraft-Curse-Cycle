package com.cursecycle.network;

import com.cursecycle.CurseCycleMod;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

import java.util.List;

public record CurseCycleSettingsRequestPayload(boolean save, boolean overlayMode, int maxActiveChallenges,
                                               double classicIntervalDays, double classicNoticeDays,
                                               int classicPreparationSeconds, double overlayIntervalDays,
                                               double overlayNoticeDays, int overlayPreparationSeconds,
                                               int overlayEasyChance, int overlayMediumChance,
                                               List<String> enabledChallengeIds) implements CustomPayload {
    public static final Id<CurseCycleSettingsRequestPayload> ID =
            new Id<>(Identifier.of(CurseCycleMod.MOD_ID, "cycle_settings_request_v1"));

    private record Timing(double interval, double notice, int preparation) {}
    private record TimingPair(Timing classic, Timing overlay) {}
    private record Header(boolean save, boolean overlayMode, int limit, int easy, int medium) {}

    private static final PacketCodec<RegistryByteBuf, Timing> TIMING_CODEC = PacketCodec.tuple(
            PacketCodecs.DOUBLE, Timing::interval, PacketCodecs.DOUBLE, Timing::notice,
            PacketCodecs.VAR_INT, Timing::preparation, Timing::new);
    private static final PacketCodec<RegistryByteBuf, TimingPair> PAIR_CODEC = PacketCodec.tuple(
            TIMING_CODEC, TimingPair::classic, TIMING_CODEC, TimingPair::overlay, TimingPair::new);
    private static final PacketCodec<RegistryByteBuf, Header> HEADER_CODEC = PacketCodec.tuple(
            PacketCodecs.BOOL, Header::save, PacketCodecs.BOOL, Header::overlayMode,
            PacketCodecs.VAR_INT, Header::limit, PacketCodecs.VAR_INT, Header::easy,
            PacketCodecs.VAR_INT, Header::medium, Header::new);
    public static final PacketCodec<RegistryByteBuf, CurseCycleSettingsRequestPayload> CODEC = PacketCodec.tuple(
            HEADER_CODEC, value -> new Header(value.save(), value.overlayMode(), value.maxActiveChallenges(),
                    value.overlayEasyChance(), value.overlayMediumChance()),
            PAIR_CODEC, value -> new TimingPair(new Timing(value.classicIntervalDays(), value.classicNoticeDays(), value.classicPreparationSeconds()),
                    new Timing(value.overlayIntervalDays(), value.overlayNoticeDays(), value.overlayPreparationSeconds())),
            PacketCodecs.STRING.collect(PacketCodecs.toList()), CurseCycleSettingsRequestPayload::enabledChallengeIds,
            (header, pair, ids) -> new CurseCycleSettingsRequestPayload(header.save(), header.overlayMode(), header.limit(),
                    pair.classic().interval(), pair.classic().notice(), pair.classic().preparation(),
                     pair.overlay().interval(), pair.overlay().notice(), pair.overlay().preparation(),
                     header.easy(), header.medium(), ids));

    public CurseCycleSettingsRequestPayload {
        enabledChallengeIds = List.copyOf(enabledChallengeIds == null ? List.of() : enabledChallengeIds);
    }

    public CurseCycleSettingsRequestPayload(boolean save, boolean overlayMode, int maxActiveChallenges,
                                            double classicIntervalDays, double classicNoticeDays,
                                            int classicPreparationSeconds, double overlayIntervalDays,
                                            double overlayNoticeDays, int overlayPreparationSeconds,
                                            List<String> enabledChallengeIds) {
        this(save, overlayMode, maxActiveChallenges, classicIntervalDays, classicNoticeDays,
                classicPreparationSeconds, overlayIntervalDays, overlayNoticeDays,
                overlayPreparationSeconds, 50, 30, enabledChallengeIds);
    }

    @Override
    public Id<? extends CustomPayload> getId() { return ID; }
}
