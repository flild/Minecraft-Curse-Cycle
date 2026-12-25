package com.cursecycle.client.gui;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ChallengeUtils;
import com.cursecycle.challenge.impl.FloorIsLavaChallenge;
import com.cursecycle.client.BlockedDirectionInput;
import com.cursecycle.client.ClientDataHolder;
import com.cursecycle.client.ClientCurseCycleSettings;
import com.cursecycle.config.TimingSettings;
import com.cursecycle.network.CurseCycleSettingsPayload;
import com.cursecycle.network.CurseCycleSettingsRequestPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

/** The H-key journal also explains the mod and edits the server's timing settings. */
public class MainMenuScreen extends Screen {
    private static final int HOME = 0, ACTIVE = 1, NEXT = 2, HISTORY = 3, COMMANDS = 4, SETTINGS = 5, DEBUG = 6;
    private static final String[] TABS = {"home", "active", "next", "history", "commands", "settings", "debug"};
    private static final List<SafeFloor> SAFE_FLOORS = List.of(
            new SafeFloor(new ItemStack(Items.RED_BED), "beds"),
            new SafeFloor(new ItemStack(Items.WHITE_WOOL), "wool"),
            new SafeFloor(new ItemStack(Items.WHITE_CARPET), "carpets"),
            new SafeFloor(new ItemStack(Items.HAY_BLOCK), "hay"));
    private int activeTab = ACTIVE;
    private int historyPage;
    private int scroll;
    private int modalScroll;
    private Challenge modal;
    private int left, top, panelWidth, panelHeight, bodyTop, bodyBottom;
    private final List<Entry> entries = new ArrayList<>();
    private int contentHeight;
    private String stateSignature = "";
    private final List<Paragraph> paragraphs = new ArrayList<>();
    private final List<SettingControl> settingControls = new ArrayList<>();
    private String[] classicDraft, overlayDraft;
    private String limitDraft;
    private int easyChanceDraft, mediumChanceDraft, hardChanceDraft, catastropheChanceDraft;
    private int chanceSliderRow = -1;
    private int draggingChanceBoundary = -1;
    private CurseCycleSettingsPayload baseline;
    private boolean overlayDraftMode;
    private Set<String> enabledDraft = new LinkedHashSet<>();
    private long settingsRevision = -1;
    private boolean saving;
    private int saveTicks;
    private String saveStatus = "";
    private CurseButton applyButton;

    public MainMenuScreen() {
        super(Text.translatable("text.cursecycle.menu.title"));
    }

    @Override protected void init() {
        panelWidth = Math.min(480, width - 20);
        panelHeight = Math.min(370, height - 20);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int columns = panelWidth >= 400 ? 6 : 3;
        int tabRows = (TABS.length + columns - 1) / columns;
        bodyTop = Math.max(top + 65, top + 35 + tabRows * 25 + 5);
        bodyBottom = top + panelHeight - 37;
        if (modal != null) {
            addDrawableChild(button(left + panelWidth - 80, top + panelHeight - 27, 68,
                    Text.translatable("gui.back"), b -> { modal = null; modalScroll = 0; clearAndInit(); }));
            return;
        }
        int tabWidth = (panelWidth - 24) / columns;
        for (int i = 0; i < TABS.length; i++) {
            final int tab = i;
            addDrawableChild(new CurseButton(left + 12 + (i % columns) * tabWidth, top + 35 + (i / columns) * 25, tabWidth - 3, 22,
                    Text.translatable("text.cursecycle.menu.tab." + TABS[i]), i == activeTab, b -> {
                activeTab = tab; scroll = 0; clearAndInit();
            }));
        }
        addDrawableChild(button(left + panelWidth - 80, top + panelHeight - 27, 68,
                Text.translatable("gui.done"), b -> close()));
        entries.clear();
        paragraphs.clear();
        settingControls.clear();
        applyButton = null;
        contentHeight = 0;
        if (activeTab == HOME) {
            buildHome();
        } else if (activeTab == COMMANDS) {
            buildCommands();
        } else if (activeTab == DEBUG) {
            buildDebug();
        } else if (activeTab == ACTIVE) {
            if (ClientDataHolder.isOverlayMode()) {
                paragraph(Text.translatable("text.cursecycle.overlay.status", ClientDataHolder.getGlobalActiveCount(),
                        ClientDataHolder.getOverlayLimit()), CurseStyle.BRONZE);
                paragraph(Text.translatable("text.cursecycle.overlay.active_help"), CurseStyle.MUTED);
            }
            for (String id : ClientDataHolder.getActiveChallengeIds()) addEntry(id, true);
        } else if (activeTab == NEXT) {
            if (ClientDataHolder.isOverlayMode())
                paragraph(Text.translatable("text.cursecycle.overlay.selection_help"), CurseStyle.MUTED);
            String next = ClientDataHolder.getNextChallengeId();
            if (next != null && !next.isEmpty()) {
                List<String> subs = ChallengeUtils.parseSubChallengeIds(next);
                if (subs.isEmpty()) addEntry(next, true);
                else for (String id : subs) addEntry(id, true);
            }
        } else if (activeTab == HISTORY) {
            if (ClientDataHolder.isOverlayMode())
                paragraph(Text.translatable("text.cursecycle.overlay.history_help"), CurseStyle.MUTED);
            List<String> history = ClientDataHolder.getHistoryChallengeIds();
            int perPage = historyPerPage();
            int pages = Math.max(1, (history.size() + perPage - 1) / perPage);
            historyPage = Math.clamp(historyPage, 0, pages - 1);
            for (int i = history.size() - 1 - historyPage * perPage, n = 0; i >= 0 && n < perPage; i--, n++) {
                addEntry(history.get(i), false);
            }
            var older = addDrawableChild(button(left + 12, top + panelHeight - 27, 64,
                    Text.translatable("text.cursecycle.menu.older"), b -> { historyPage++; scroll = 0; clearAndInit(); }));
            older.active = historyPage + 1 < pages;
            var newer = addDrawableChild(button(left + 81, top + panelHeight - 27, 64,
                    Text.translatable("text.cursecycle.menu.newer"), b -> { historyPage--; scroll = 0; clearAndInit(); }));
            newer.active = historyPage > 0;
        } else {
            buildSettings();
        }
        if (ClientDataHolder.isOverlayMode() && entries.isEmpty()
                && (activeTab == ACTIVE || activeTab == NEXT || activeTab == HISTORY)) {
            String key = activeTab == ACTIVE ? "text.cursecycle.no_active"
                    : activeTab == HISTORY ? "text.cursecycle.menu.no_history"
                    : ClientDataHolder.hasNoCandidates() ? "text.cursecycle.overlay.no_candidates"
                    : "text.cursecycle.menu.no_next";
            paragraph(Text.translatable(key), CurseStyle.MUTED);
        }
        scroll = Math.clamp(scroll, 0, Math.max(0, contentHeight - (bodyBottom - bodyTop)));
        positionSettingControls();
    }

    private CurseButton button(int x, int y, int w, Text text, ButtonWidget.PressAction action) {
        return new CurseButton(x, y, w, 20, text, false, action);
    }

    private void addEntry(String rawId, boolean rules) {
        Challenge challenge = ChallengeRegistry.get(ChallengeUtils.getBaseChallengeId(rawId));
        String name = CurseStyle.name(rawId);
        List<String> subs = ChallengeUtils.parseSubChallengeIds(rawId);
        String desc = !subs.isEmpty() ? String.join(" / ", subs.stream().map(CurseStyle::name).toList())
                : challenge == null ? "" : challenge.getShortDescription();
        String feedback = BlockedDirectionInput.feedback(rawId);
        int available = panelWidth - 68;
        int nameLines = textRenderer.wrapLines(Text.literal(name), available - 62).size();
        int descLines = textRenderer.wrapLines(Text.literal(desc), available).size();
        int h = Math.max(36, nameLines * 11 + descLines * 11 + (feedback.isEmpty() ? 0 : 11) + 15);
        entries.add(new Entry(rawId, challenge, name, desc, feedback, rules, contentHeight, h));
        contentHeight += h + 6;
    }

    private int historyPerPage() {
        return Math.max(1, (bodyBottom - bodyTop) / 48);
    }

    private void paragraph(String key, int color, Object... args) {
        paragraph(Text.translatable("text.cursecycle.menu." + key, args), color);
    }

    private void paragraph(Text text, int color) {
        List<OrderedText> lines = textRenderer.wrapLines(text, panelWidth - 36);
        paragraphs.add(new Paragraph(lines, contentHeight, color));
        contentHeight += lines.size() * 11 + 9;
    }

    private void buildHome() {
        paragraph("home.about_title", CurseStyle.BRONZE);
        paragraph("home.about", CurseStyle.TEXT);
        paragraph("home.rules_title", CurseStyle.BRONZE);
        if (ClientDataHolder.isOverlayMode()) paragraph(Text.translatable("text.cursecycle.overlay.rules"), CurseStyle.TEXT);
        else paragraph("home.rules", CurseStyle.TEXT);
        var snapshot = ClientCurseCycleSettings.get();
        if (snapshot != null)
            paragraph("home.timing", CurseStyle.MUTED, snapshot.overlayMode() ? "Overlay" : "Classic",
                    snapshot.overlayMode() ? formatDays(snapshot.overlayIntervalDays()) : formatDays(snapshot.classicIntervalDays()));
        paragraph("home.use_title", CurseStyle.BRONZE);
        paragraph("home.use", CurseStyle.TEXT,
                com.cursecycle.CurseCycleClient.openMenuKeyBinding.getBoundKeyLocalizedText());
        paragraph("home.settings", CurseStyle.TEXT);
    }

    private void buildCommands() {
        paragraph("commands.read_title", CurseStyle.BRONZE);
        boolean overlay = ClientDataHolder.isOverlayMode();
        for (String command : List.of("active", "next", "history", "list")) {
            String key = overlay && !command.equals("list") ? "commands.overlay." + command : "commands." + command;
            paragraph(key, CurseStyle.TEXT);
        }
        paragraph("commands.admin_title", CurseStyle.BRONZE);
        paragraph("commands.permissions", CurseStyle.MUTED);
        for (String command : List.of("trigger_spin", "activate_next", "activate", "setday", "reset")) {
            String key = overlay && List.of("trigger_spin", "activate_next", "activate").contains(command)
                    ? "commands.overlay." + command : "commands." + command;
            paragraph(key, CurseStyle.TEXT);
        }
        paragraph("commands.alias", CurseStyle.MUTED);
    }

    private void buildDebug() {
        paragraph("debug.title", CurseStyle.BRONZE);
        paragraph("debug.description", CurseStyle.TEXT);
        paragraph("debug.permissions", CurseStyle.MUTED);

        int row = contentHeight;
        addSettingControl(button(left + 12, top + row, Math.min(150, panelWidth - 24),
                Text.translatable("text.cursecycle.menu.debug.trigger_spin"),
                b -> runDebugCommand("fdc trigger_spin")), row);
        contentHeight += 29;
        paragraph(ClientDataHolder.isOverlayMode() ? "debug.overlay.trigger_spin_help" : "debug.trigger_spin_help",
                CurseStyle.MUTED);

        row = contentHeight;
        addSettingControl(button(left + 12, top + row, Math.min(150, panelWidth - 24),
                Text.translatable("text.cursecycle.menu.debug.activate_next"),
                b -> runDebugCommand("fdc activate_next")), row);
        contentHeight += 29;
        paragraph(ClientDataHolder.isOverlayMode() ? "debug.overlay.activate_next_help" : "debug.activate_next_help",
                CurseStyle.MUTED);

        row = contentHeight;
        addSettingControl(button(left + 12, top + row, Math.min(150, panelWidth - 24),
                Text.translatable("text.cursecycle.menu.debug.reset"),
                b -> runDebugCommand("fdc reset")), row);
        contentHeight += 29;
        paragraph("debug.reset_help", CurseStyle.MUTED);
    }

    private void runDebugCommand(String command) {
        if (client != null && client.getNetworkHandler() != null)
            client.getNetworkHandler().sendChatCommand(command);
    }

    private void loadSettingsDraft() {
        var snapshot = ClientCurseCycleSettings.get();
        if (snapshot == null) return;
        baseline = snapshot;
        overlayDraftMode = snapshot.overlayMode();
        limitDraft = Integer.toString(snapshot.maxActiveChallenges());
        easyChanceDraft = snapshot.overlayEasyChance();
        mediumChanceDraft = snapshot.overlayMediumChance();
        hardChanceDraft = snapshot.overlayHardChance();
        catastropheChanceDraft = snapshot.overlayCatastropheChance();
        classicDraft = new String[]{formatDays(snapshot.classicIntervalDays()), "", formatDays(snapshot.classicNoticeDays()), "",
                Integer.toString(snapshot.classicPreparationSeconds())};
        overlayDraft = new String[]{formatDays(snapshot.overlayIntervalDays()), "", formatDays(snapshot.overlayNoticeDays()), "",
                Integer.toString(snapshot.overlayPreparationSeconds())};
        enabledDraft = new LinkedHashSet<>(snapshot.enabledChallengeIds());
    }

    private static String formatDays(double days) {
        return java.math.BigDecimal.valueOf(days).stripTrailingZeros().toPlainString();
    }

    private TimingSettings parsedTiming(String[] draft) {
        if (draft == null) return null;
        try {
            var settings = new TimingSettings(parseDurationDays(draft[0], draft[1]),
                    parseDurationDays(draft[2], draft[3]), Integer.parseInt(draft[4]));
            return settings.isValid() ? settings : null;
        } catch (NumberFormatException ignored) { return null; }
    }

    private static double parseDurationDays(String daysValue, String minutesValue) {
        String days = daysValue.trim().replace(',', '.');
        String minutes = minutesValue.trim().replace(',', '.');
        if (!days.isEmpty() && !minutes.isEmpty()) throw new NumberFormatException("Choose one duration unit");
        if (!minutes.isEmpty()) return Double.parseDouble(minutes) / 20.0;
        return Double.parseDouble(days);
    }

    private int parsedLimit() {
        try { return Integer.parseInt(limitDraft); } catch (NumberFormatException ignored) { return -1; }
    }

    private boolean chancesAreValid() {
        return easyChanceDraft >= 0 && mediumChanceDraft >= 0 && hardChanceDraft >= 0
                && catastropheChanceDraft >= 0
                && easyChanceDraft + mediumChanceDraft + hardChanceDraft + catastropheChanceDraft == 100;
    }

    private void buildSettings() {
        if (baseline == null) loadSettingsDraft();
        paragraph("setting.server", CurseStyle.BRONZE);
        var snapshot = ClientCurseCycleSettings.get();
        String access = snapshot == null
                ? supportsSettings() ? "loading" : "unavailable"
                : snapshot.editable() ? "scope" : "readonly";
        paragraph("setting." + access, CurseStyle.MUTED);
        int controlsX = left + panelWidth - 112;
        int row = contentHeight;
        settingLabel("mode", row);
        var modeButton = button(controlsX, bodyTop + row, 96,
                modeText(overlayDraftMode), b -> { overlayDraftMode = !overlayDraftMode; saveStatus = ""; clearAndInit(); });
        modeButton.active = snapshot != null && snapshot.editable() && !saving;
        addSettingControl(modeButton, row);
        contentHeight += 29;
        row = contentHeight;
        settingLabel("limit", row);
        var limit = new TextFieldWidget(textRenderer, controlsX, bodyTop + row, 96,
                20, Text.translatable("text.cursecycle.menu.setting.limit"));
        limit.setMaxLength(6);
        limit.setText(limitDraft == null ? "" : limitDraft);
        limit.setTextPredicate(value -> value.chars().allMatch(Character::isDigit));
        limit.setChangedListener(value -> { limitDraft = value; saveStatus = ""; updateApplyButton(); });
        limit.setEditable(snapshot != null && snapshot.editable() && !saving);
        addSettingControl(limit, row);
        contentHeight += 29;

        paragraph("setting.classic", CurseStyle.BRONZE);
        contentHeight = buildTimingFields("classic", classicDraft, snapshot, contentHeight);
        paragraph("setting.overlay", CurseStyle.BRONZE);
        contentHeight = buildTimingFields("overlay", overlayDraft, snapshot, contentHeight);
        if (snapshot != null) {
            chanceSliderRow = contentHeight;
            contentHeight += 34;
        }
        paragraph("setting.toggles", CurseStyle.BRONZE);
        paragraph("setting.toggles_help", CurseStyle.MUTED);
        for (var challenge : ChallengeRegistry.getAll()) {
            int toggleRow = contentHeight;
            boolean enabled = enabledDraft.contains(challenge.getId());
            var toggle = button(left + 12, bodyTop + toggleRow, panelWidth - 24,
                    Text.literal((enabled ? "✓ " : "□ ") + challenge.getName() + " — ")
                            .append(challenge.getDifficulty().getText()), b -> {
                        if (enabledDraft.contains(challenge.getId())) enabledDraft.remove(challenge.getId());
                        else enabledDraft.add(challenge.getId());
                        saveStatus = ""; clearAndInit();
                    });
            toggle.active = snapshot != null && snapshot.editable() && !saving;
            addSettingControl(toggle, toggleRow);
            contentHeight += 24;
        }
        contentHeight += 3;
        paragraph("setting.display", CurseStyle.BRONZE);
        var config = CurseCycleMod.getConfig();
        int rowY = contentHeight;
        settingLabel("hud", rowY);
        addSettingControl(button(controlsX, bodyTop + rowY, 96, switchText(config.enableHudOverlay), b -> {
            config.enableHudOverlay = !config.enableHudOverlay; config.save(); clearAndInit();
        }), rowY);
        rowY += 29;
        final int scaleY = rowY;
        settingLabel("hud_scale", rowY);
        var smaller = button(controlsX, bodyTop + scaleY, 26, Text.literal("-"), b -> {
            config.hudScalePercent = Math.max(50, config.hudScalePercent - 10); config.save(); clearAndInit();
        });
        smaller.active = config.hudScalePercent > 50;
        addSettingControl(smaller, rowY);
        var larger = button(controlsX + 70, bodyTop + scaleY, 26, Text.literal("+"), b -> {
            config.hudScalePercent = Math.min(100, config.hudScalePercent + 10); config.save(); clearAndInit();
        });
        larger.active = config.hudScalePercent < 100;
        addSettingControl(larger, rowY);
        settingControls.add(new SettingControl(null, rowY, config.hudScalePercent + "%"));
        rowY += 29;
        final int xY = rowY;
        settingLabel("hud_x", rowY);
        addSettingControl(button(controlsX, bodyTop + xY, 26, Text.literal("-"), b -> {
            config.hudPositionX = Math.max(0, config.hudPositionX - 10); config.save(); clearAndInit();
        }), rowY);
        addSettingControl(button(controlsX + 70, bodyTop + xY, 26, Text.literal("+"), b -> {
            config.hudPositionX = Math.min(width - 30, config.hudPositionX + 10); config.save(); clearAndInit();
        }), rowY);
        settingValue(config.hudPositionX, rowY);
        rowY += 29;
        final int yY = rowY;
        settingLabel("hud_y", rowY);
        addSettingControl(button(controlsX, bodyTop + yY, 26, Text.literal("-"), b -> {
            config.hudPositionY = Math.max(0, config.hudPositionY - 10); config.save(); clearAndInit();
        }), rowY);
        addSettingControl(button(controlsX + 70, bodyTop + yY, 26, Text.literal("+"), b -> {
            config.hudPositionY = Math.min(height - 30, config.hudPositionY + 10); config.save(); clearAndInit();
        }), rowY);
        settingValue(config.hudPositionY, rowY);
        rowY += 29;
        settingLabel("wheel", rowY);
        addSettingControl(button(controlsX, bodyTop + rowY, 96, switchText(config.enableWheelAnimation), b -> {
            config.enableWheelAnimation = !config.enableWheelAnimation; config.save(); clearAndInit();
        }), rowY);
        contentHeight = rowY + 27;
        applyButton = addDrawableChild(button(left + 12, top + panelHeight - 27, 120,
                Text.translatable("text.cursecycle.menu.setting." + (saving ? "saving" : "apply")), b -> {
                    var classic = parsedTiming(classicDraft);
                    var overlay = parsedTiming(overlayDraft);
                    int max = parsedLimit();
                    if (classic == null || overlay == null || max < 1 || !supportsSettings()) return;
                    saving = true; saveTicks = 0; saveStatus = "saving";
                    ClientPlayNetworking.send(new CurseCycleSettingsRequestPayload(true, overlayDraftMode, max,
                            classic.intervalDays(), classic.noticeDays(), classic.preparationSeconds(),
                            overlay.intervalDays(), overlay.noticeDays(), overlay.preparationSeconds(),
                            easyChanceDraft, mediumChanceDraft, hardChanceDraft, catastropheChanceDraft,
                            List.copyOf(enabledDraft)));
                    clearAndInit();
                }));
        updateApplyButton();
    }

    private int buildTimingFields(String prefix, String[] draft, CurseCycleSettingsPayload snapshot, int start) {
        start = buildDurationFields(prefix, "interval", draft, 0, snapshot, start);
        start = buildDurationFields(prefix, "notice", draft, 2, snapshot, start);
        int row = start;
        var lines = textRenderer.wrapLines(Text.translatable("text.cursecycle.menu.setting." + prefix + "_preparation"), panelWidth - 146);
        paragraphs.add(new Paragraph(lines, row + 5, CurseStyle.TEXT));
        var preparation = new TextFieldWidget(textRenderer, left + panelWidth - 112, bodyTop + row, 96, 20,
                Text.translatable("text.cursecycle.menu.setting." + prefix + "_preparation"));
        preparation.setMaxLength(10);
        preparation.setText(draft == null ? "" : draft[4]);
        preparation.setTextPredicate(value -> value.chars().allMatch(Character::isDigit));
        preparation.setChangedListener(value -> { if (draft != null) draft[4] = value; saveStatus = ""; updateApplyButton(); });
        preparation.setEditable(snapshot != null && snapshot.editable() && !saving);
        addSettingControl(preparation, row);
        start += Math.max(25, lines.size() * 11 + 10);
        return start;
    }

    private int buildDurationFields(String prefix, String label, String[] draft, int index,
                                    CurseCycleSettingsPayload snapshot, int row) {
        var lines = textRenderer.wrapLines(Text.translatable("text.cursecycle.menu.setting." + prefix + "_" + label),
                panelWidth - 146);
        paragraphs.add(new Paragraph(lines, row + 5, CurseStyle.TEXT));
        int x = left + panelWidth - 112;
        int gap = 4;
        int fieldWidth = 46;
        var days = durationField(prefix + "_" + label + "_days", x, bodyTop + row, fieldWidth,
                draft[index], "[0-9]*([.,][0-9]*)?");
        var minutes = durationField(prefix + "_" + label + "_minutes", x + fieldWidth + gap,
                bodyTop + row, fieldWidth, draft[index + 1], "[0-9]*([.,][0-9]*)?");
        days.setChangedListener(value -> {
            if (draft != null) { draft[index] = value; if (!value.isEmpty()) { draft[index + 1] = ""; minutes.setText(""); } }
            saveStatus = ""; updateApplyButton();
        });
        minutes.setChangedListener(value -> {
            if (draft != null) { draft[index + 1] = value; if (!value.isEmpty()) { draft[index] = ""; days.setText(""); } }
            saveStatus = ""; updateApplyButton();
        });
        days.setEditable(snapshot != null && snapshot.editable() && !saving);
        minutes.setEditable(snapshot != null && snapshot.editable() && !saving);
        addSettingControl(days, row);
        addSettingControl(minutes, row);
        return row + Math.max(25, lines.size() * 11 + 10);
    }

    private TextFieldWidget durationField(String label, int x, int y, int width, String value, String predicate) {
        var field = new TextFieldWidget(textRenderer, x, y, width, 20,
                Text.translatable("text.cursecycle.menu.setting." + label));
        field.setMaxLength(16);
        field.setText(value);
        field.setPlaceholder(Text.translatable(label.endsWith("_days")
                ? "text.cursecycle.menu.setting.days_placeholder"
                : "text.cursecycle.menu.setting.minutes_placeholder"));
        field.setTextPredicate(text -> text.matches(predicate));
        return field;
    }

    private void settingLabel(String key, int row) {
        paragraphs.add(new Paragraph(textRenderer.wrapLines(Text.translatable("text.cursecycle.menu.setting." + key),
                panelWidth - 146), row + 6, CurseStyle.TEXT));
    }

    private void settingValue(int value, int row) {
        // A separate narrow text column between the +/- buttons.
        settingControls.add(new SettingControl(null, row, Integer.toString(value)));
    }

    private void addSettingControl(ClickableWidget widget, int row) {
        addDrawableChild(widget);
        settingControls.add(new SettingControl(widget, row, null));
    }

    private void positionSettingControls() {
        for (var control : settingControls) {
            if (control.widget == null) continue;
            int y = bodyTop + control.offset - scroll;
            control.widget.setY(y);
            control.widget.visible = y >= bodyTop && y + control.widget.getHeight() <= bodyBottom;
        }
    }

    private void updateApplyButton() {
        if (applyButton == null) return;
        var snapshot = ClientCurseCycleSettings.get();
        applyButton.active = !saving && snapshot != null && snapshot.editable()
                && parsedTiming(classicDraft) != null && parsedTiming(overlayDraft) != null
                && parsedLimit() > 0 && chancesAreValid() && supportsSettings();
    }

    private boolean draftsMatch(CurseCycleSettingsPayload snapshot) {
        var classic = parsedTiming(classicDraft);
        var overlay = parsedTiming(overlayDraft);
        return classic != null && overlay != null && parsedLimit() == snapshot.maxActiveChallenges()
                && overlayDraftMode == snapshot.overlayMode()
                && classic.intervalDays() == snapshot.classicIntervalDays()
                && classic.noticeDays() == snapshot.classicNoticeDays()
                && classic.preparationSeconds() == snapshot.classicPreparationSeconds()
                && overlay.intervalDays() == snapshot.overlayIntervalDays()
                && overlay.noticeDays() == snapshot.overlayNoticeDays()
                && overlay.preparationSeconds() == snapshot.overlayPreparationSeconds()
                && easyChanceDraft == snapshot.overlayEasyChance()
                && mediumChanceDraft == snapshot.overlayMediumChance()
                && hardChanceDraft == snapshot.overlayHardChance()
                && catastropheChanceDraft == snapshot.overlayCatastropheChance()
                && enabledDraft.equals(new LinkedHashSet<>(snapshot.enabledChallengeIds()));
    }

    private boolean supportsSettings() {
        return client != null && client.getNetworkHandler() != null && ClientPlayNetworking.canSend(CurseCycleSettingsRequestPayload.ID);
    }

    private Text switchText(boolean value) {
        return Text.translatable(value ? "options.on" : "options.off");
    }

    private Text modeText(boolean overlay) {
        return Text.translatable(overlay ? "text.cursecycle.menu.setting.mode_overlay"
                : "text.cursecycle.menu.setting.mode_classic");
    }

    @Override public void tick() {
        if (settingsRevision != ClientCurseCycleSettings.revision()) {
            settingsRevision = ClientCurseCycleSettings.revision();
            var snapshot = ClientCurseCycleSettings.get();
            if (snapshot != null) {
                boolean reloadDraft = baseline == null || saving || draftsMatch(baseline);
                if (reloadDraft) loadSettingsDraft();
                else baseline = snapshot;
                saveStatus = switch (snapshot.result()) {
                    case CurseCycleSettingsPayload.SAVED -> "saved";
                    case CurseCycleSettingsPayload.DENIED -> "readonly";
                    case CurseCycleSettingsPayload.INVALID -> "invalid";
                    case CurseCycleSettingsPayload.SAVE_FAILED -> "failed";
                    default -> "";
                };
                saving = false;
            }
            clearAndInit();
        }
        if (saving && ++saveTicks > 200) {
            saving = false; saveStatus = "timeout"; clearAndInit();
        }
        String signature = ClientDataHolder.getActiveChallengeIds().toString()
                + ClientDataHolder.getNextChallengeId() + ClientDataHolder.getHistoryChallengeIds()
                + ClientDataHolder.getBlockedDirection() + ClientDataHolder.isOverlayMode()
                + ClientDataHolder.hasNoCandidates() + ClientDataHolder.getGlobalActiveCount() + ClientDataHolder.getOverlayLimit();
        if (!stateSignature.equals(signature)) {
            stateSignature = signature;
            if (activeTab != SETTINGS) clearAndInit();
        }
    }

    @Override public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // Painted explicitly before the panel; Screen.render calls this again before widgets.
    }

    @Override public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        CurseStyle.backdrop(context, width, height);
        CurseStyle.panel(context, left, top, panelWidth, panelHeight);
        context.drawTextWithShadow(textRenderer, "CURSE-CYCLE", left + 13, top + 13, CurseStyle.BRONZE);
        Text label = Text.translatable(modal == null ? "text.cursecycle.menu.journal" : "text.cursecycle.menu.rules");
        context.drawTextWithShadow(textRenderer, label,
                left + panelWidth - 13 - textRenderer.getWidth(label), top + 13, CurseStyle.MUTED);
        if (modal != null) {
            renderModal(context);
        } else if (activeTab == HOME || activeTab == COMMANDS || activeTab == DEBUG || activeTab == SETTINGS) {
            renderParagraphs(context);
        } else {
            renderParagraphs(context);
            context.enableScissor(left + 10, bodyTop, left + panelWidth - 10, bodyBottom);
            if (entries.isEmpty() && !ClientDataHolder.isOverlayMode()) {
                String key = activeTab == ACTIVE ? "text.cursecycle.no_active"
                        : activeTab == NEXT ? (ClientDataHolder.hasNoCandidates() ? "text.cursecycle.overlay.no_candidates"
                        : "text.cursecycle.menu.no_next") : "text.cursecycle.menu.no_history";
                CurseStyle.wrapped(context, textRenderer, Text.translatable(key),
                        left + 14, bodyTop + contentHeight - scroll + 8, panelWidth - 28, CurseStyle.MUTED);
            }
            for (Entry entry : entries) renderEntry(context, entry, mouseX, mouseY);
            context.disableScissor();
            drawScroll(context, scroll, contentHeight, bodyTop, bodyBottom);
            if (activeTab == HISTORY) {
                int pages = Math.max(1, (ClientDataHolder.getHistoryChallengeIds().size() + historyPerPage() - 1) / historyPerPage());
                context.drawTextWithShadow(textRenderer, (historyPage + 1) + " / " + pages,
                        left + 156, top + panelHeight - 21, CurseStyle.MUTED);
            }
        }
        if (activeTab == SETTINGS && chanceSliderRow >= 0) renderChanceSlider(context);
        super.render(context, mouseX, mouseY, delta);
        if (modal == null && (activeTab == HOME || activeTab == COMMANDS || activeTab == DEBUG) && contentHeight > bodyBottom - bodyTop)
            context.drawTextWithShadow(textRenderer, Text.translatable("text.cursecycle.menu.scroll_hint"),
                    left + 14, top + panelHeight - 21, CurseStyle.MUTED);
        if (modal == null && activeTab == SETTINGS && !saveStatus.isEmpty())
            context.drawTextWithShadow(textRenderer, CurseStyle.trim(textRenderer,
                    Text.translatable("text.cursecycle.menu.setting." + saveStatus).getString(), panelWidth - 234),
                    left + 141, top + panelHeight - 21, CurseStyle.MUTED);
    }

    private int sliderX() { return left + 18; }
    private int sliderWidth() { return panelWidth - 36; }
    private int sliderY() { return bodyTop + chanceSliderRow - scroll + 22; }

    private void renderChanceSlider(DrawContext context) {
        int textY = bodyTop + chanceSliderRow - scroll;
        Text chances = Text.translatable("text.cursecycle.menu.setting.overlay_chances",
                easyChanceDraft, mediumChanceDraft, hardChanceDraft, catastropheChanceDraft);
        for (var line : textRenderer.wrapLines(chances, panelWidth - 36)) {
            if (textY >= bodyTop && textY + 9 <= bodyBottom)
                context.drawTextWithShadow(textRenderer, line, left + 14, textY, CurseStyle.TEXT);
            textY += 11;
        }
        int y = sliderY();
        if (y < bodyTop || y + 7 > bodyBottom) return;
        int x = sliderX();
        int width = sliderWidth();
        int easy = x + width * easyChanceDraft / 100;
        int medium = x + width * (easyChanceDraft + mediumChanceDraft) / 100;
        int hard = x + width * (easyChanceDraft + mediumChanceDraft + hardChanceDraft) / 100;
        context.fill(x, y, x + width, y + 3, CurseStyle.EDGE);
        context.fill(x, y, easy, y + 3, 0xFF67B56B);
        context.fill(easy, y, medium, y + 3, 0xFFD2A84A);
        context.fill(medium, y, hard, y + 3, 0xFFB85151);
        context.fill(hard, y, x + width, y + 3, 0xFF8E5BA6);
        context.fill(easy - 3, y - 4, easy + 4, y + 7, 0xFFE4E0D9);
        context.fill(medium - 3, y - 4, medium + 4, y + 7, 0xFFE4E0D9);
        context.fill(hard - 3, y - 4, hard + 4, y + 7, 0xFFE4E0D9);
    }

    private void updateChanceSlider(double mouseX) {
        int value = Math.clamp((int) Math.round((mouseX - sliderX()) * 100.0 / sliderWidth()), 0, 100);
        int[] shares = {easyChanceDraft, mediumChanceDraft, hardChanceDraft, catastropheChanceDraft};
        int previous = 0;
        for (int i = 0; i < draggingChanceBoundary; i++) previous += shares[i];
        int end = previous + shares[draggingChanceBoundary] + shares[draggingChanceBoundary + 1];
        int boundary = Math.clamp(value, previous, end);
        shares[draggingChanceBoundary] = boundary - previous;
        shares[draggingChanceBoundary + 1] = end - boundary;
        easyChanceDraft = shares[0];
        mediumChanceDraft = shares[1];
        hardChanceDraft = shares[2];
        catastropheChanceDraft = shares[3];
        saveStatus = "";
        updateApplyButton();
    }

    private void renderEntry(DrawContext context, Entry entry, int mouseX, int mouseY) {
        int x = left + 12, y = bodyTop + entry.offset - scroll, w = panelWidth - 24;
        if (y + entry.height < bodyTop || y > bodyBottom) return;
        boolean hovered = entry.rules && entry.challenge != null && mouseX >= x && mouseX < x + w
                && mouseY >= Math.max(y, bodyTop) && mouseY < Math.min(y + entry.height, bodyBottom);
        context.fill(x, y, x + w, y + entry.height, hovered ? 0xFF302936 : 0xFF201D26);
        context.fill(x, y, x + 2, y + entry.height, CurseStyle.color(entry.challenge));
        CurseStyle.icon(context, entry.rawId, x + 8, y + 8);
        int lineY = CurseStyle.wrapped(context, textRenderer, Text.literal(entry.name),
                x + 31, y + 7, w - 100, CurseStyle.TEXT);
        if (entry.challenge != null) {
            Text difficulty = entry.challenge.getDifficulty().getText();
            context.drawTextWithShadow(textRenderer, difficulty, x + w - textRenderer.getWidth(difficulty) - 8,
                    y + 7, CurseStyle.color(entry.challenge));
        }
        if (!entry.feedback.isEmpty()) {
            lineY = CurseStyle.wrapped(context, textRenderer, Text.literal(entry.feedback),
                    x + 31, lineY + 1, w - 40, CurseStyle.PURPLE);
        }
        CurseStyle.wrapped(context, textRenderer, Text.literal(entry.desc),
                x + 31, lineY + 3, w - 40, CurseStyle.MUTED);
    }

    private void renderParagraphs(DrawContext context) {
        context.enableScissor(left + 10, bodyTop, left + panelWidth - 10, bodyBottom);
        for (var paragraph : paragraphs) {
            int y = bodyTop + paragraph.offset - scroll;
            for (var line : paragraph.lines) {
                context.drawTextWithShadow(textRenderer, line, left + 14, y, paragraph.color);
                y += 11;
            }
        }
        for (var control : settingControls) if (control.value != null)
            context.drawCenteredTextWithShadow(textRenderer, control.value, left + panelWidth - 64,
                    bodyTop + control.offset - scroll + 6, CurseStyle.MUTED);
        context.disableScissor();
        drawScroll(context, scroll, contentHeight, bodyTop, bodyBottom);
    }

    private void renderModal(DrawContext context) {
        CurseStyle.icon(context, modal.getId(), left + 13, top + 35);
        int nameEnd = CurseStyle.wrapped(context, textRenderer, Text.literal(modal.getName()),
                left + 37, top + 35, panelWidth - 52, CurseStyle.TEXT);
        context.drawTextWithShadow(textRenderer, modal.getDifficulty().getText(),
                left + 37, nameEnd + 3, CurseStyle.color(modal));
        int start = nameEnd + 24, end = top + panelHeight - 38;
        String feedback = BlockedDirectionInput.feedback(modal.getId());
        Text rules = Text.literal(modal.getDetailedRules() + (feedback.isEmpty() ? "" : "\n" + feedback));
        List<OrderedText> lines = textRenderer.wrapLines(rules, panelWidth - 32);
        boolean showSafeFloors = modal.getId().equals(FloorIsLavaChallenge.ID);
        List<List<OrderedText>> safeLabels = showSafeFloors ? SAFE_FLOORS.stream()
                .map(floor -> textRenderer.wrapLines(Text.translatable("text.cursecycle.menu.safe_floor." + floor.key),
                        Math.max(24, panelWidth - 58))).toList() : List.of();
        int totalHeight = lines.size() * 11;
        if (showSafeFloors) totalHeight += 25 + safeLabels.stream().mapToInt(label -> Math.max(18, label.size() * 11) + 4).sum();
        int available = Math.max(11, end - start);
        modalScroll = Math.clamp(modalScroll, 0, Math.max(0, totalHeight - available));
        context.enableScissor(left + 12, start, left + panelWidth - 12, end);
        int y = start - modalScroll;
        for (OrderedText line : lines) {
            context.drawTextWithShadow(textRenderer, line, left + 14, y, CurseStyle.MUTED);
            y += 11;
        }
        if (showSafeFloors) {
            y += 10;
            context.drawTextWithShadow(textRenderer, Text.translatable("text.cursecycle.menu.safe_floor"),
                    left + 14, y, CurseStyle.TEXT);
            y += 15;
            for (int i = 0; i < SAFE_FLOORS.size(); i++) {
                context.drawItem(SAFE_FLOORS.get(i).stack, left + 14, y);
                int labelY = y + 3;
                for (var line : safeLabels.get(i)) {
                    context.drawTextWithShadow(textRenderer, line, left + 36, labelY, CurseStyle.MUTED);
                    labelY += 11;
                }
                y += Math.max(18, safeLabels.get(i).size() * 11) + 4;
            }
        }
        context.disableScissor();
        drawScroll(context, modalScroll, totalHeight, start, end);
    }

    private void drawScroll(DrawContext context, int offset, int total, int start, int end) {
        int visible = end - start;
        if (total <= visible || visible <= 0) return;
        int h = Math.max(12, visible * visible / total);
        int y = start + (visible - h) * offset / Math.max(1, total - visible);
        context.fill(left + panelWidth - 7, start, left + panelWidth - 6, end, CurseStyle.EDGE);
        context.fill(left + panelWidth - 7, y, left + panelWidth - 6, y + h, CurseStyle.BRONZE);
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (activeTab == SETTINGS && button == 0 && chanceSliderRow >= 0
                && mouseY >= sliderY() - 7 && mouseY <= sliderY() + 10
                && mouseX >= sliderX() && mouseX <= sliderX() + sliderWidth()) {
            int[] boundaries = {easyChanceDraft, easyChanceDraft + mediumChanceDraft,
                    easyChanceDraft + mediumChanceDraft + hardChanceDraft};
            draggingChanceBoundary = 0;
            for (int i = 1; i < boundaries.length; i++)
                if (Math.abs(mouseX - sliderX() - sliderWidth() * boundaries[i] / 100)
                        < Math.abs(mouseX - sliderX() - sliderWidth() * boundaries[draggingChanceBoundary] / 100))
                    draggingChanceBoundary = i;
            updateChanceSlider(mouseX);
            return true;
        }
        if (modal == null && button == 0 && mouseY >= bodyTop && mouseY < bodyBottom) {
            for (Entry entry : entries) {
                int y = bodyTop + entry.offset - scroll;
                if (entry.rules && entry.challenge != null && mouseX >= left + 12 && mouseX < left + panelWidth - 12
                        && mouseY >= y && mouseY < y + entry.height) {
                    modal = entry.challenge; modalScroll = 0; clearAndInit(); return true;
                }
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (button == 0 && draggingChanceBoundary >= 0) {
            updateChanceSlider(mouseX);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override public boolean mouseReleased(double mouseX, double mouseY, int button) {
        draggingChanceBoundary = -1;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (modal != null) modalScroll = Math.max(0, modalScroll - (int) (vertical * 22));
        else scroll = Math.clamp(scroll - (int) (vertical * 22), 0,
                Math.max(0, contentHeight - (bodyBottom - bodyTop)));
        positionSettingControls();
        return true;
    }

    @Override public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && modal != null) {
            modal = null; modalScroll = 0; clearAndInit(); return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private record Entry(String rawId, Challenge challenge, String name, String desc, String feedback,
                         boolean rules, int offset, int height) {}
    private record Paragraph(List<OrderedText> lines, int offset, int color) {}
    private record SettingControl(ClickableWidget widget, int offset, String value) {}
    private record SafeFloor(ItemStack stack, String key) {}
}
