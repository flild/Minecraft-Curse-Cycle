package com.cursecycle.network;

import io.netty.buffer.Unpooled;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.registry.DynamicRegistryManager;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CurseCycleSyncPayloadTest {
    @Test
    void stateRoundTripsOverlayStatusAndSeveralIds() {
        var status = new CurseCycleSyncPayload.CycleStatus(true, 3, 1000, true, true);
        var value = new CurseCycleSyncPayload(42, 100, List.of("no_sprint", "no_jumping", "auto_jump"),
                null, List.of("double_challenge:gills,no_sprint", "no_jumping"), "left", status);
        var buffer = new RegistryByteBuf(Unpooled.buffer(), DynamicRegistryManager.EMPTY);
        try {
            CurseCycleSyncPayload.CODEC.encode(buffer, value);
            var decoded = CurseCycleSyncPayload.CODEC.decode(buffer);
            assertEquals(value.currentDay(), decoded.currentDay());
            assertEquals(value.ticksUntilNext(), decoded.ticksUntilNext());
            assertEquals(value.activeChallengeIds(), decoded.activeChallengeIds());
            assertEquals("", decoded.nextChallengeId());
            assertEquals(value.historyChallengeIds(), decoded.historyChallengeIds());
            assertEquals("left", decoded.blockedDirection());
            assertEquals(status, decoded.cycleStatus());
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }

    @Test
    void wheelCarriesItsOwnModeBeforeTheStatePacketArrives() {
        var buffer = new RegistryByteBuf(Unpooled.buffer(), DynamicRegistryManager.EMPTY);
        try {
            var value = new TriggerWheelPayload(List.of("no_jumping", "no_sprint"), "no_sprint", true);
            TriggerWheelPayload.CODEC.encode(buffer, value);
            var decoded = TriggerWheelPayload.CODEC.decode(buffer);
            assertTrue(decoded.overlayMode());
            assertEquals(value.candidateIds(), decoded.candidateIds());
            assertEquals(value.winnerId(), decoded.winnerId());
            assertFalse(buffer.isReadable());
        } finally { buffer.release(); }
    }
}
