package com.cursecycle.network;

import net.minecraft.network.RegistryByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.registry.DynamicRegistryManager;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CurseCycleSettingsPayloadTest {
    @Test
    void serverSettingsPayloadRoundTripsAllFields() {
        var value = new CurseCycleSettingsPayload(true, 1000, 2.5, 0.5, 60,
                1.25, 0.25, 30, 50, 20, 20, 10,
                List.of("heavy_body", "test_easy"), true,
                CurseCycleSettingsPayload.SAVED);
        var buffer = new RegistryByteBuf(Unpooled.buffer(), DynamicRegistryManager.EMPTY);
        try {
            CurseCycleSettingsPayload.CODEC.encode(buffer, value);
            assertEquals(value, CurseCycleSettingsPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }

    @Test
    void serverSettingsRequestRoundTripsLargeOverlayLimit() {
        var value = new CurseCycleSettingsRequestPayload(true, true, 1000, 5, 1, 60,
                5, 1, 60, 40, 30, 20, 10, List.of("no_sprint"));
        var buffer = new RegistryByteBuf(Unpooled.buffer(), DynamicRegistryManager.EMPTY);
        try {
            CurseCycleSettingsRequestPayload.CODEC.encode(buffer, value);
            assertEquals(value, CurseCycleSettingsRequestPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
