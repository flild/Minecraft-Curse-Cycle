package com.cursecycle.client;

import com.cursecycle.network.CurseCycleSettingsPayload;

public final class ClientCurseCycleSettings {
    private static CurseCycleSettingsPayload snapshot;
    private static long revision;

    private ClientCurseCycleSettings() {}

    public static void receive(CurseCycleSettingsPayload value) { snapshot = value; revision++; }
    public static CurseCycleSettingsPayload get() { return snapshot; }
    public static long revision() { return revision; }
    public static void reset() { snapshot = null; revision++; }
}
