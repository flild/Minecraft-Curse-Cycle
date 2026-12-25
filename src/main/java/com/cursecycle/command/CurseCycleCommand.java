package com.cursecycle.command;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ChallengeUtils;
import com.cursecycle.network.NetworkHandler;
import com.cursecycle.roulette.RouletteSelector;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;

public class CurseCycleCommand {

    public static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(buildCommands("fdc"));
        dispatcher.register(buildCommands("cursecycle"));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> buildCommands(String rootAlias) {
        return CommandManager.literal(rootAlias)
            .then(CommandManager.literal("active").executes(ctx -> showActive(ctx.getSource())))
            .then(CommandManager.literal("next").executes(ctx -> showNext(ctx.getSource())))
            .then(adminCommand("trigger_spin").executes(ctx -> triggerSpin(ctx.getSource())))
            .then(adminCommand("activate_next").executes(ctx -> activateNext(ctx.getSource())))
            .then(adminCommand("activate")
                .then(CommandManager.argument("id", StringArgumentType.string())
                    .suggests((ctx, builder) -> {
                        String prefix = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
                        for (Challenge challenge : ChallengeRegistry.getAll()) {
                            if (challenge.isEnabled() && challenge.getId().startsWith(prefix)) {
                                builder.suggest(challenge.getId());
                            }
                        }
                        return builder.buildFuture();
                    })
                    .executes(ctx -> activateChallenge(ctx.getSource(), StringArgumentType.getString(ctx, "id")))))
            .then(CommandManager.literal("list").executes(ctx -> listChallenges(ctx.getSource())))
            .then(CommandManager.literal("history").executes(ctx -> showHistory(ctx.getSource())))
            .then(adminCommand("setday")
                .then(CommandManager.argument("day", LongArgumentType.longArg(1, Long.MAX_VALUE / 24000L))
                    .executes(ctx -> setDay(ctx.getSource(), LongArgumentType.getLong(ctx, "day")))))
            .then(adminCommand("reset").executes(ctx -> resetState(ctx.getSource())));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> adminCommand(String name) {
        return CommandManager.literal(name).requires(source -> source.hasPermissionLevel(2));
    }

    private static int showActive(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        List<String> activeIds = state.getActiveChallengeIds();
        if (state.isOverlayMode()) {
            source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.status", activeIds.size(),
                    state.getOverlayLimitForSelection()).formatted(Formatting.GOLD), false);
            source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.active_help").formatted(Formatting.GRAY), false);
        }

        if (activeIds.isEmpty()) {
            source.sendFeedback(() -> Text.literal("[Curse-Cycle] Нет активных испытаний.").formatted(Formatting.GRAY), false);
        } else {
            source.sendFeedback(() -> Text.literal("[Curse-Cycle] Активные испытания:").formatted(Formatting.GOLD), false);
            for (String id : activeIds) {
                Challenge c = ChallengeRegistry.get(id);
                String name = c != null ? c.getName() : id;
                Formatting f = c != null ? c.getDifficulty().getColor() : Formatting.WHITE;
                MutableText message = Text.literal(" - " + name + " (" + id + ")");
                if (c != null) message.append(Text.literal(" - ")).append(c.getDifficulty().getText());
                source.sendFeedback(() -> message.copy().formatted(f), false);
            }
        }
        return 1;
    }

    private static int showNext(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        String nextId = state.getNextChallengeId();
        if (state.isOverlayMode())
            source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.selection_help").formatted(Formatting.GRAY), false);

        if (state.isOverlayMode() && state.hasNoOverlayCandidates()) {
            source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.no_candidates").formatted(Formatting.GRAY), false);
        } else if (nextId == null || nextId.isEmpty()) {
            source.sendFeedback(() -> Text.literal("[Curse-Cycle] Следующее испытание еще не выбрано.").formatted(Formatting.GRAY), false);
        } else {
            source.sendFeedback(() -> challengeWithDifficulty("[Curse-Cycle] Следующее испытание: ", nextId)
                    .formatted(Formatting.AQUA), false);
        }
        return 1;
    }

    private static int triggerSpin(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        RouletteSelector.WheelResult result = CycleManager.selectUpcomingChallenge(state, CurseCycleMod.getConfig(),
                source.getServer().getOverworld().getTimeOfDay());

        if (result == null) {
            CycleManager.syncState(source.getServer(), state, CurseCycleMod.getConfig());
            source.sendError(Text.literal("[Curse-Cycle] Ошибка: нет доступных испытаний для запуска колеса!"));
            return 0;
        }

        String encodedWinner = result.getEncodedWinnerId();

        List<String> candidateIds = result.wheelItems.stream().map(Challenge::getId).toList();
        NetworkHandler.triggerWheelForAll(source.getServer(), candidateIds, encodedWinner);
        CycleManager.syncState(source.getServer(), state, CurseCycleMod.getConfig());

        source.sendFeedback(() -> Text.literal("[Curse-Cycle] Принудительно запущено колесо фортуны!").formatted(Formatting.GREEN), true);
        return 1;
    }

    private static int activateNext(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        List<String> previous = List.copyOf(state.getActiveChallengeIds());
        String nextId = state.getNextChallengeId();
        if (nextId == null || nextId.isEmpty()) {
            source.sendError(Text.literal("[Curse-Cycle] Следующее испытание не выбрано. Сначала: /fdc trigger_spin"));
            return 0;
        }
        if (!CycleManager.activateManually(source.getServer(), state, nextId)) {
            source.sendError(Text.literal("[Curse-Cycle] Выбранное испытание недоступно. Запустите /fdc trigger_spin заново."));
            return 0;
        }
        if (state.isOverlayMode()) sendOverlayActivationFeedback(source, state, previous);
        return 1;
    }

    private static int activateChallenge(ServerCommandSource source, String id) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        List<String> previous = List.copyOf(state.getActiveChallengeIds());
        if (!CycleManager.activateManually(source.getServer(), state, id)) {
            source.sendError(Text.literal(state.isOverlayMode()
                    ? "[Curse-Cycle] Нет новых включённых ID для добавления (неизвестный, отключённый или уже активный): " + id
                    : "[Curse-Cycle] Неизвестное или отключённое испытание: " + id));
            return 0;
        }
        if (state.isOverlayMode()) {
            sendOverlayActivationFeedback(source, state, previous);
            return 1;
        }
        source.sendFeedback(() -> challengeWithDifficulty("[Curse-Cycle] Испытание активировано: ", id)
                .append(Text.literal(". Отсчёт начат заново.")).formatted(Formatting.GREEN), true);
        return 1;
    }

    private static void sendOverlayActivationFeedback(ServerCommandSource source, CurseCycleState state,
                                                       List<String> previous) {
        MutableText added = state.getActiveChallengeIds().stream()
                .filter(id -> !previous.contains(id))
                .map(id -> challengeWithDifficulty("", id).append(Text.literal(" (" + id + ")")))
                .reduce((first, next) -> first.append(Text.literal(", ")).append(next))
                .orElse(Text.empty());
        source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.manual_added", added,
                state.getActiveChallengeIds().size(), state.getOverlayLimitForSelection())
                .formatted(Formatting.GREEN), true);
    }

    private static int listChallenges(ServerCommandSource source) {
        source.sendFeedback(() -> Text.literal("[Curse-Cycle] Зарегистрированные испытания:").formatted(Formatting.GOLD), false);
        for (Challenge c : ChallengeRegistry.getAll()) {
            Formatting f = c.getDifficulty().getColor();
            String status = c.isEnabled() ? " [ВКЛ]" : " [ВЫКЛ]";
            source.sendFeedback(() -> Text.literal(" • " + c.getName() + " (" + c.getId() + ") - ")
                    .append(c.getDifficulty().getText()).append(Text.literal(status)).formatted(f), false);
        }
        return 1;
    }

    private static int showHistory(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        List<CurseCycleState.HistoryEntry> history = state.getHistory();
        if (state.isOverlayMode())
            source.sendFeedback(() -> Text.translatable("text.cursecycle.overlay.history_help").formatted(Formatting.GRAY), false);

        if (history.isEmpty()) {
            source.sendFeedback(() -> Text.literal("[Curse-Cycle] История выпадавших испытаний пуста.").formatted(Formatting.GRAY), false);
        } else {
            source.sendFeedback(() -> Text.literal("[Curse-Cycle] История испытаний:").formatted(Formatting.GOLD), false);
            for (CurseCycleState.HistoryEntry entry : history) {
                source.sendFeedback(() -> challengeWithDifficulty(" - День " + entry.day + ": ", entry.challengeId), false);
            }
        }
        return 1;
    }

    private static MutableText challengeWithDifficulty(String prefix, String challengeId) {
        MutableText text = Text.literal(prefix + ChallengeUtils.getFormattedDisplayName(challengeId));
        Challenge challenge = ChallengeRegistry.get(ChallengeUtils.getBaseChallengeId(challengeId));
        if (challenge != null) text.append(Text.literal(" (")).append(challenge.getDifficulty().getText()).append(Text.literal(")"));
        return text;
    }

    private static int setDay(ServerCommandSource source, long day) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());
        long newTimeOfDay = (day - 1) * 24000L;
        if (source.getServer().getOverworld() != null) {
            source.getServer().getOverworld().setTimeOfDay(newTimeOfDay);
        }
        state.setCurrentDay(day);
        state.setTotalInGameTicks(newTimeOfDay);
        CycleManager.updateSchedule(source.getServer(), CurseCycleMod.getConfig());
        CycleManager.syncState(source.getServer(), state, CurseCycleMod.getConfig());

        source.sendFeedback(() -> Text.literal("[Curse-Cycle] Игровой день успешно изменен на День " + day).formatted(Formatting.GREEN), true);
        return 1;
    }

    private static int resetState(ServerCommandSource source) {
        CurseCycleState state = CurseCycleState.getServerState(source.getServer());

        CycleManager.stopAllChallenges(source.getServer(), state);
        state.reset();
        source.getServer().getOverworld().setTimeOfDay(0);
        CycleManager.updateSchedule(source.getServer(), CurseCycleMod.getConfig());
        CycleManager.syncState(source.getServer(), state, CurseCycleMod.getConfig());

        source.sendFeedback(() -> Text.literal("[Curse-Cycle] Состояние Curse-Cycle сброшено к начальному!").formatted(Formatting.YELLOW), true);
        return 1;
    }
}
