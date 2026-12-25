package validation;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.client.ClientDataHolder;
import com.cursecycle.client.gui.*;
import com.cursecycle.config.CurseCycleConfig;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.util.ScreenshotRecorder;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Real renderer, isolated options/config, programmatic UI actions; no world or player needed. */
public final class VisualProbe implements ClientModInitializer {
    private static final List<String> CANDIDATES = List.of("no_sprint", "gills", "bitter_experience",
            "the_floor_is_lava", "double_challenge", "no_block_breaking");
    private static final String DOUBLE = "double_challenge:heartbeat,no_sprint";
    private int ticks;
    private boolean started;
    private int checks;

    @Override public void onInitializeClient() {
        if (Boolean.getBoolean("cursecycle.difficultyProbe")) {
            initializeDifficultyProbe();
            return;
        }
        if (Boolean.getBoolean("cursecycle.overlayProbe")) {
            initializeOverlayProbe();
            return;
        }
        if (Boolean.getBoolean("cursecycle.hudScaleProbe")) {
            initializeHudScaleProbe();
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (!started) {
                    if (client.getOverlay() != null || client.currentScreen == null) return;
                    started = true;
                    client.options.pauseOnLostFocus = false;
                    client.options.getMaxFps().setValue(60);
                    GLFW.glfwHideWindow(client.getWindow().getHandle());
                    CurseCycleMod.getConfig().enableWheelAnimation = true;
                    ClientDataHolder.updateState(26, 7600, List.of("heartbeat", "blocked_direction"),
                            DOUBLE, List.of("no_sprint", DOUBLE, "gills", "netherite_mobs"), "forward");
                    client.setScreen(new WheelScreen(CANDIDATES, "the_floor_is_lava"));
                }
                ticks++;
                if (ticks > 550) throw new AssertionError("visual probe timed out");
                switch (ticks) {
                    case 35 -> capture(client, "wheel-spinning");
                    case 115 -> capture(client, "wheel-result");
                    case 120 -> client.setScreen(new WheelScreen(CANDIDATES, DOUBLE));
                    case 235 -> capture(client, "wheel-double");
                    case 240 -> client.setScreen(new MainMenuScreen());
                    case 245 -> capture(client, "journal-active");
                    case 250 -> press(client, "text.cursecycle.menu.tab.next");
                    case 255 -> capture(client, "journal-next");
                    case 260 -> press(client, "text.cursecycle.menu.tab.history");
                    case 265 -> capture(client, "journal-history");
                    case 270 -> press(client, "text.cursecycle.menu.tab.settings");
                    case 275 -> {
                        capture(client, "journal-settings");
                        var config = CurseCycleMod.getConfig();
                        boolean original = config.enableHudOverlay;
                        buttons(client).get(5).onPress();
                        check(config.enableHudOverlay != original, "HUD toggle");
                        buttons(client).get(5).onPress();
                        check(config.enableHudOverlay == original, "HUD toggle restore");
                        int x = config.hudPositionX;
                        buttons(client).get(7).onPress();
                        check(config.hudPositionX == x + 10, "HUD position button");
                        buttons(client).get(6).onPress();
                        check(config.hudPositionX == x, "HUD position restore");
                        boolean animation = config.enableWheelAnimation;
                        buttons(client).get(10).onPress();
                        check(config.enableWheelAnimation != animation, "wheel toggle");
                        buttons(client).get(10).onPress();
                    }
                    case 280 -> {
                        press(client, "text.cursecycle.menu.tab.active");
                        Screen menu = client.currentScreen;
                        int x = (menu.width - Math.min(480, menu.width - 20)) / 2;
                        int y = (menu.height - Math.min(310, menu.height - 20)) / 2;
                        check(menu.mouseClicked(x + 60, y + 80, 0), "open challenge rules");
                    }
                    case 285 -> capture(client, "journal-rules");
                    case 290 -> {
                        check(client.currentScreen.keyPressed(GLFW.GLFW_KEY_ESCAPE, 0, 0), "Escape closes rules");
                        check(buttons(client).size() >= 5, "journal tabs restored after modal");
                        client.setScreen(new Screen(Text.literal("HUD fixture")) {
                            @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
                                context.fill(0, 0, width, height, 0xFF25252E);
                                CurseCycleHudOverlay.render(context, new CurseCycleConfig(), 24_000,
                                        List.of("heartbeat", "blocked_direction"), DOUBLE);
                            }
                        });
                    }
                    case 295 -> capture(client, "hud");
                    case 296 -> client.setScreen(new Screen(Text.literal("HUD reset fixture")) {
                        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
                            context.fill(0, 0, width, height, 0xFF25252E);
                            CurseCycleHudOverlay.render(context, new CurseCycleConfig(), 120_000,
                                    List.of("no_sprint"), "");
                        }
                    });
                    case 299 -> capture(client, "hud-reset");
                    case 300 -> {
                        client.getWindow().setWindowedSize(854, 480);
                        client.options.getGuiScale().setValue(2);
                        client.onResolutionChanged();
                        client.setScreen(new WheelScreen(CANDIDATES, "bitter_experience"));
                    }
                    case 415 -> capture(client, "wheel-small");
                    case 420 -> client.setScreen(new MainMenuScreen());
                    case 425 -> capture(client, "journal-small");
                    case 430 -> {
                        press(client, "text.cursecycle.menu.tab.settings");
                        check(buttons(client).stream().allMatch(b -> b.getY() >= 0 && b.getY() + b.getHeight() <= client.currentScreen.height),
                                "all settings controls fit smallest vanilla GUI");
                    }
                    case 435 -> capture(client, "settings-small");
                    case 440 -> client.setScreen(new WheelScreen(List.of(), "unknown_challenge"));
                    case 545 -> {
                        capture(client, "wheel-unknown");
                        check(!client.currentScreen.shouldPause(), "wheel does not pause world");
                        System.out.println("CURSECYCLE_VISUAL_PROBE_PASSED checks=" + checks);
                        client.scheduleStop();
                    }
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.out.println("CURSECYCLE_VISUAL_PROBE_FAILED");
                client.scheduleStop();
                throw new RuntimeException(failure);
            }
        });
    }

    private void initializeOverlayProbe() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (!started) {
                    if (client.getOverlay() != null || client.currentScreen == null) return;
                    started = true;
                    GLFW.glfwHideWindow(client.getWindow().getHandle());
                    resize(client, 854, 480, 2);
                    var ids = com.cursecycle.challenge.ChallengeRegistry.getAll().stream()
                            .map(com.cursecycle.challenge.Challenge::getId).toList();
                    ClientDataHolder.updateState(30, 7600, ids, "no_sprint", ids, "forward",
                            new com.cursecycle.network.CurseCycleSyncPayload.CycleStatus(true, ids.size(), 1000, false, false));
                    showOverlayHud(client);
                }
                ticks++;
                switch (ticks) {
                    case 5 -> capture(client, "overlay-hud-many-small");
                    case 10 -> {
                        ClientDataHolder.updateState(30, 0, List.of("no_jumping", "auto_jump"), "",
                                List.of(DOUBLE, "no_jumping", "auto_jump"), "",
                                new com.cursecycle.network.CurseCycleSyncPayload.CycleStatus(true, 2, 1, false, true));
                        showOverlayHud(client);
                    }
                    case 15 -> capture(client, "overlay-hud-no-candidates");
                    case 20 -> { client.setScreen(new MainMenuScreen()); press(client, "text.cursecycle.menu.tab.active"); }
                    case 25 -> capture(client, "overlay-journal-active-small");
                    case 30 -> press(client, "text.cursecycle.menu.tab.next");
                    case 35 -> {
                        capture(client, "overlay-journal-next-small");
                        client.currentScreen.mouseScrolled(200, 120, 0, -20);
                    }
                    case 40 -> capture(client, "overlay-journal-next-scrolled-small");
                    case 45 -> press(client, "text.cursecycle.menu.tab.history");
                    case 50 -> capture(client, "overlay-journal-history-small");
                    case 55 -> {
                        CurseCycleMod.getConfig().enableWheelAnimation = true;
                        client.setScreen(new WheelScreen(List.of("no_sprint", "no_jumping"), "no_sprint", true));
                    }
                    case 60 -> capture(client, "overlay-wheel-spinning-small");
                    case 160 -> {
                        check(client.currentScreen.getNarratedTitle().getString().contains("Overlay"), "wheel narration identifies Overlay");
                        capture(client, "overlay-wheel-result-small");
                    }
                    case 165 -> {
                        ClientDataHolder.updateState(30, 7600, List.of("heartbeat", "blocked_direction"),
                                DOUBLE, List.of(DOUBLE), "forward");
                        showOverlayHud(client);
                    }
                    case 170 -> {
                        capture(client, "classic-hud-regression-small");
                        check(!ClientDataHolder.isOverlayMode(), "Classic sync restores Classic display");
                        System.out.println("CURSECYCLE_OVERLAY_PROBE_PASSED checks=" + checks);
                        client.scheduleStop();
                    }
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.out.println("CURSECYCLE_OVERLAY_PROBE_FAILED");
                client.scheduleStop();
                throw new RuntimeException(failure);
            }
        });
    }

    private void initializeDifficultyProbe() {
        var catastrophes = List.of("black_hole", "meteor_shower");
        var candidates = List.of("black_hole", "meteor_shower", "blood_tribute");
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (!started) {
                    if (client.getOverlay() != null || client.currentScreen == null) return;
                    started = true;
                    GLFW.glfwHideWindow(client.getWindow().getHandle());
                    CurseCycleMod.getConfig().enableWheelAnimation = true;
                    ClientDataHolder.updateState(26, 7600, catastrophes, "meteor_shower", catastrophes, "forward");
                    client.setScreen(new WheelScreen(candidates, "black_hole"));
                }
                ticks++;
                switch (ticks) {
                    case 5 -> capture(client, "catastrophe-wheel-spinning");
                    case 115 -> {
                        check(client.currentScreen.getNarratedTitle().getString().contains("Ну и дыра"),
                                "black hole wheel result is present");
                        capture(client, "catastrophe-wheel-black-hole");
                        client.setScreen(new WheelScreen(candidates, "meteor_shower"));
                    }
                    case 230 -> {
                        check(client.currentScreen.getNarratedTitle().getString().contains("Метеослужба предупреждала"),
                                "meteor shower wheel result is present");
                        capture(client, "catastrophe-wheel-meteor-shower");
                    }
                    case 240 -> client.setScreen(new MainMenuScreen());
                    case 245 -> capture(client, "catastrophe-journal-active");
                    case 250 -> press(client, "text.cursecycle.menu.tab.next");
                    case 255 -> capture(client, "catastrophe-journal-next");
                    case 260 -> press(client, "text.cursecycle.menu.tab.history");
                    case 265 -> capture(client, "catastrophe-journal-history");
                    case 270 -> showOverlayHud(client);
                    case 275 -> {
                        capture(client, "catastrophe-hud");
                        System.out.println("CURSECYCLE_DIFFICULTY_PROBE_PASSED checks=" + checks);
                        client.scheduleStop();
                    }
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.out.println("CURSECYCLE_DIFFICULTY_PROBE_FAILED");
                client.scheduleStop();
                throw new RuntimeException(failure);
            }
        });
    }

    private void showOverlayHud(MinecraftClient client) {
        client.setScreen(new Screen(Text.literal("Cycle HUD fixture")) {
            @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
                context.fill(0, 0, width, height, 0xFF25252E);
                CurseCycleHudOverlay.render(context, new CurseCycleConfig(), ClientDataHolder.getTicksUntilNext(),
                        ClientDataHolder.getActiveChallengeIds(), ClientDataHolder.getNextChallengeId());
            }
        });
    }

    private void initializeHudScaleProbe() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                if (!started) {
                    if (client.getOverlay() != null || client.currentScreen == null) return;
                    started = true;
                    client.options.pauseOnLostFocus = false;
                    client.options.getMaxFps().setValue(60);
                    GLFW.glfwHideWindow(client.getWindow().getHandle());
                    ClientDataHolder.updateState(26, 7600, List.of("heartbeat", "heavy_body"),
                            DOUBLE, List.of(), "forward");
                    client.setScreen(new Screen(Text.literal("HUD scale fixture")) {
                        @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
                            context.fill(0, 0, width, height, 0xFF25252E);
                            // Vanilla landmarks for judging the real overlay sizes without loading a world.
                            context.drawGuiTexture(Identifier.ofVanilla("hud/hotbar"), width / 2 - 91, height - 22, 182, 22);
                            context.drawGuiTexture(Identifier.ofVanilla("hud/crosshair"), width / 2 - 7, height / 2 - 7, 15, 15);
                            CurseCycleHudOverlay.render(context, new CurseCycleConfig(), 7600,
                                    List.of("heartbeat", "heavy_body"), DOUBLE);
                            Text key = ticks >= 25 && ticks < 35 ? longKeyLabel()
                                    : InputUtil.Type.KEYSYM.createFromCode(GLFW.GLFW_KEY_B).getLocalizedText();
                            String label = ticks >= 35 ? "accepted" : ticks >= 25 ? "grace" : "beat";
                            HeartbeatOverlay.renderFeedback(context, Text.translatable("text.cursecycle.heartbeat." + label,
                                    key, 3), ticks >= 25 && ticks < 35 ? 40 : 121, 120, ticks >= 35);
                            HeavyBodyOverlay.renderStamina(context, ticks >= 35 ? 0 : 25, ticks >= 35);
                        }
                    });
                }
                ticks++;
                switch (ticks) {
                    case 5 -> capture(client, "hud-scale-2");
                    case 10 -> resize(client, 2560, 1440, 6);
                    case 15 -> {
                        check(client.getWindow().getScaleFactor() == 6, "actual GUI scale 6 at 2560x1440");
                        capture(client, "hud-scale-6-wide");
                    }
                    case 20 -> resize(client, 1920, 1440, 6);
                    case 25 -> {
                        check(client.getWindow().getScaleFactor() == 6, "actual GUI scale 6 at 1920x1440");
                        capture(client, "hud-scale-6-narrow");
                    }
                    case 30 -> {
                        var label = Text.translatable("text.cursecycle.heartbeat.grace", longKeyLabel(), 3);
                        var lines = client.textRenderer.wrapLines(label, 166);
                        check(lines.size() > 1, "long bound-key label wraps");
                        check(lines.stream().allMatch(line -> client.textRenderer.getWidth(line) <= 166), "wrapped label fits panel");
                        capture(client, "hud-scale-6-long-key");
                    }
                    case 35 -> resize(client, 854, 480, 2);
                    case 40 -> {
                        capture(client, "hud-scale-small");
                        System.out.println("CURSECYCLE_HUD_SCALE_PROBE_PASSED checks=" + checks);
                        client.scheduleStop();
                    }
                }
            } catch (Throwable failure) {
                failure.printStackTrace();
                System.out.println("CURSECYCLE_HUD_SCALE_PROBE_FAILED");
                client.scheduleStop();
                throw new RuntimeException(failure);
            }
        });
    }

    private Text longKeyLabel() {
        // Deliberately long synthetic binding label to exercise wrapping in either language.
        return Text.literal("Дополнительная кнопка мыши 12");
    }

    private void resize(MinecraftClient client, int width, int height, int guiScale) {
        client.getWindow().setWindowedSize(width, height);
        client.options.getGuiScale().setValue(guiScale);
        client.onResolutionChanged();
    }

    private List<ButtonWidget> buttons(MinecraftClient client) {
        return client.currentScreen.children().stream().filter(ButtonWidget.class::isInstance)
                .map(ButtonWidget.class::cast).toList();
    }

    private void press(MinecraftClient client, String key) {
        String label = Text.translatable(key).getString();
        ButtonWidget button = buttons(client).stream().filter(b -> b.getMessage().getString().equals(label))
                .findFirst().orElseThrow(() -> new AssertionError("missing button " + key));
        check(button.active, "enabled button " + key);
        button.onPress();
    }

    private void capture(MinecraftClient client, String name) throws Exception {
        Path output = Path.of("..", "screenshots");
        Files.createDirectories(output);
        try (var image = ScreenshotRecorder.takeScreenshot(client.getFramebuffer())) {
            image.writeTo(output.resolve(name + ".png"));
        }
        checks++;
        System.out.println("VISUAL_CAPTURE " + name + " " + client.getWindow().getFramebufferWidth()
                + "x" + client.getWindow().getFramebufferHeight());
    }

    private void check(boolean value, String reason) {
        checks++;
        if (!value) throw new AssertionError(reason);
    }
}
