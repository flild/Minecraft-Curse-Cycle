package com.cursecycle.state;

import com.cursecycle.CurseCycleMod;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeRegistry;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.registry.RegistryWrapper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.PersistentState;
import net.minecraft.world.PersistentStateManager;
import net.minecraft.world.World;

import java.util.*;

public class CurseCycleState extends PersistentState {
    public static final String STATE_KEY = "cursecycle_state";

    private long activationSerial = 0;
    private NbtCompound challengeData = new NbtCompound();
    private final Map<String, Long> challengeGenerations = new HashMap<>();
    // Continuous GLOBAL netherite interval; survives companion/same-ID activations and restarts.
    private String netheriteMobsSession = "";

    public String getNetheriteMobsSession() { return netheriteMobsSession; }
    public void setNetheriteMobsSession(String session) {
        netheriteMobsSession = session;
        markDirty();
    }

    public long getActivationSerial() { return activationSerial; }
    public long getChallengeGeneration(String challengeId) {
        return challengeGenerations.getOrDefault(challengeId, activationSerial);
    }

    /** Starts one challenge without invalidating data or runtime guards belonging to other IDs. */
    public long beginChallengeActivation(String challengeId) {
        long generation = getChallengeGeneration(challengeId) + 1;
        challengeGenerations.put(challengeId, generation);
        challengeData.remove(challengeId);
        if (!overlayMode) initialPreparationComplete = true;
        markDirty();
        return generation;
    }

    /** Ends one challenge and clears only its persisted state. */
    public void endChallenge(String challengeId) {
        challengeGenerations.put(challengeId, getChallengeGeneration(challengeId) + 1);
        challengeData.remove(challengeId);
        markDirty();
    }

    public void beginActivation() {
        beginActivation(activeChallengeIds);
    }

    /** Classic replaces GLOBAL activations while retaining unrelated PERSONAL sessions. */
    void beginActivation(List<String> nextIds) {
        var restarting = new HashSet<>(activeChallengeIds);
        restarting.addAll(nextIds);
        var retainedData = new NbtCompound();
        for (var ids : personalActiveChallenges.values()) {
            for (String id : ids) {
                if (restarting.contains(id)) continue;
                challengeGenerations.putIfAbsent(id, activationSerial);
                if (challengeData.contains(id)) retainedData.put(id, challengeData.get(id).copy());
            }
        }
        long highestGeneration = challengeGenerations.values().stream().mapToLong(Long::longValue).max().orElse(0);
        activationSerial = Math.max(activationSerial + 1, highestGeneration + 1);
        challengeData = retainedData;
        for (String id : restarting) challengeGenerations.put(id, activationSerial);
        initialPreparationComplete = true;
        modePreparationPending = false;
        markDirty();
    }
    public NbtCompound getChallengeData() { return challengeData; }

    private long totalInGameTicks = 0;
    private long cycleOriginTicks = 0;
    private long currentDay = 1;
    private final List<String> activeChallengeIds = new ArrayList<>();
    private String nextChallengeId = null;
    private boolean spinTriggeredForCurrentCycle = false;
    private long lastActivatedCycle = -1;
    private long lastSpinCycle = -1;
    private final Map<UUID, List<String>> personalActiveChallenges = new HashMap<>();
    private final List<HistoryEntry> history = new ArrayList<>();
    private final List<String> currentPool = new ArrayList<>();
    private String lastDrawnChallengeId = null;
    private boolean initialPreparationComplete;
    private long initialPreparationTicks = -1;
    private int initialWheelTicks = -1;
    private Integer lastPreparationServerTick;
    private boolean overlayMode;
    private boolean modePreparationPending;
    private int appliedOverlayLimit;
    private boolean noOverlayCandidates;

    public static class HistoryEntry {
        public final String challengeId;
        public final long day;
        public final long timestamp;

        public HistoryEntry(String challengeId, long day, long timestamp) {
            this.challengeId = challengeId;
            this.day = day;
            this.timestamp = timestamp;
        }

        public NbtCompound writeNbt() {
            NbtCompound nbt = new NbtCompound();
            nbt.putString("challengeId", challengeId);
            nbt.putLong("day", day);
            nbt.putLong("timestamp", timestamp);
            return nbt;
        }

        public static HistoryEntry readNbt(NbtCompound nbt) {
            return new HistoryEntry(
                nbt.getString("challengeId"),
                nbt.getLong("day"),
                nbt.getLong("timestamp")
            );
        }
    }

    public CurseCycleState() {}

    public void reset() {
        personalActiveChallenges.clear();
        beginActivation();
        totalInGameTicks = 0;
        cycleOriginTicks = 0;
        currentDay = 1;
        activeChallengeIds.clear();
        nextChallengeId = null;
        spinTriggeredForCurrentCycle = false;
        lastActivatedCycle = -1;
        lastSpinCycle = -1;
        personalActiveChallenges.clear();
        history.clear();
        currentPool.clear();
        lastDrawnChallengeId = null;
        initialPreparationComplete = false;
        initialPreparationTicks = -1;
        initialWheelTicks = -1;
        lastPreparationServerTick = null;
        overlayMode = false;
        appliedOverlayLimit = 0;
        noOverlayCandidates = false;
        modePreparationPending = false;
        markDirty();
    }

    public static CurseCycleState getServerState(MinecraftServer server) {
        PersistentStateManager stateManager = server.getWorld(World.OVERWORLD).getPersistentStateManager();
        CurseCycleState state = stateManager.get(new Type<>(
            CurseCycleState::new,
            CurseCycleState::createFromNbt,
            null
        ), STATE_KEY);
        if (state == null) {
            state = new CurseCycleState();
            stateManager.set(STATE_KEY, state);
        }
        return state;
    }

    public static CurseCycleState createFromNbt(NbtCompound tag, RegistryWrapper.WrapperLookup registryLookup) {
        CurseCycleState state = new CurseCycleState();
        state.activationSerial = tag.getLong("activationSerial");
        state.netheriteMobsSession = tag.getString("netheriteMobsSession");
        state.challengeData = tag.getCompound("challengeData").copy();
        if (tag.contains("challengeGenerations", NbtElement.COMPOUND_TYPE)) {
            NbtCompound generations = tag.getCompound("challengeGenerations");
            for (String id : generations.getKeys()) state.challengeGenerations.put(id, generations.getLong(id));
        }
        state.totalInGameTicks = tag.getLong("totalInGameTicks");
        state.cycleOriginTicks = Math.max(0, tag.getLong("cycleOriginTicks"));
        state.initialPreparationTicks = tag.contains("initialPreparationTicks")
                ? Math.max(-1, tag.getLong("initialPreparationTicks")) : -1;
        state.initialWheelTicks = tag.contains("initialWheelTicks")
                ? Math.clamp(tag.getInt("initialWheelTicks"), -1, com.cursecycle.roulette.WheelTiming.DURATION_TICKS) : -1;
        state.initialPreparationComplete = tag.getBoolean("initialPreparationComplete");
        state.overlayMode = tag.getBoolean("overlayMode");
        state.modePreparationPending = tag.getBoolean("modePreparationPending");
        state.appliedOverlayLimit = Math.max(0, tag.getInt("appliedOverlayLimit"));
        state.noOverlayCandidates = tag.getBoolean("noOverlayCandidates");
        state.currentDay = tag.getLong("currentDay");
        if (state.currentDay < 1) state.currentDay = 1;

        state.activeChallengeIds.clear();
        NbtList activeList = tag.getList("activeChallengeIds", NbtElement.STRING_TYPE);
        for (int i = 0; i < activeList.size(); i++) {
            state.activeChallengeIds.add(activeList.getString(i));
            // Legacy saves used one generation for the whole active set.
            state.challengeGenerations.putIfAbsent(activeList.getString(i), state.activationSerial);
        }

        if (tag.contains("nextChallengeId")) {
            state.nextChallengeId = tag.getString("nextChallengeId");
            if (state.nextChallengeId.isEmpty()) state.nextChallengeId = null;
        }

        state.spinTriggeredForCurrentCycle = tag.getBoolean("spinTriggeredForCurrentCycle");
        if (tag.contains("lastActivatedCycle")) {
            state.lastActivatedCycle = tag.getLong("lastActivatedCycle");
        }
        if (tag.contains("lastSpinCycle")) {
            state.lastSpinCycle = tag.getLong("lastSpinCycle");
        }

        state.personalActiveChallenges.clear();
        if (tag.contains("personalActiveChallenges")) {
            NbtCompound personalTag = tag.getCompound("personalActiveChallenges");
            for (String uuidStr : personalTag.getKeys()) {
                try {
                    UUID uuid = UUID.fromString(uuidStr);
                    NbtList list = personalTag.getList(uuidStr, NbtElement.STRING_TYPE);
                    List<String> pList = new ArrayList<>();
                    for (int i = 0; i < list.size(); i++) {
                        pList.add(list.getString(i));
                        state.challengeGenerations.putIfAbsent(list.getString(i), state.activationSerial);
                    }
                    state.personalActiveChallenges.put(uuid, pList);
                } catch (IllegalArgumentException ignored) {}
            }
        }

        state.history.clear();
        NbtList historyList = tag.getList("history", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < historyList.size(); i++) {
            state.history.add(HistoryEntry.readNbt(historyList.getCompound(i)));
        }

        state.currentPool.clear();
        NbtList poolList = tag.getList("currentPool", NbtElement.STRING_TYPE);
        for (int i = 0; i < poolList.size(); i++) {
            state.currentPool.add(poolList.getString(i));
        }

        if (tag.contains("lastDrawnChallengeId")) {
            state.lastDrawnChallengeId = tag.getString("lastDrawnChallengeId");
            if (state.lastDrawnChallengeId.isEmpty()) state.lastDrawnChallengeId = null;
        }

        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound tag, RegistryWrapper.WrapperLookup registryLookup) {
        tag.putLong("activationSerial", activationSerial);
        NbtCompound generations = new NbtCompound();
        challengeGenerations.forEach(generations::putLong);
        tag.put("challengeGenerations", generations);
        tag.putString("netheriteMobsSession", netheriteMobsSession);
        tag.put("challengeData", challengeData.copy());
        tag.putLong("totalInGameTicks", totalInGameTicks);
        tag.putLong("cycleOriginTicks", cycleOriginTicks);
        tag.putLong("currentDay", currentDay);
        tag.putBoolean("initialPreparationComplete", initialPreparationComplete);
        tag.putLong("initialPreparationTicks", initialPreparationTicks);
        tag.putInt("initialWheelTicks", initialWheelTicks);
        tag.putBoolean("overlayMode", overlayMode);
        tag.putBoolean("modePreparationPending", modePreparationPending);
        tag.putInt("appliedOverlayLimit", appliedOverlayLimit);
        tag.putBoolean("noOverlayCandidates", noOverlayCandidates);

        NbtList activeList = new NbtList();
        for (String id : activeChallengeIds) {
            activeList.add(NbtString.of(id));
        }
        tag.put("activeChallengeIds", activeList);

        if (nextChallengeId != null) {
            tag.putString("nextChallengeId", nextChallengeId);
        }

        tag.putBoolean("spinTriggeredForCurrentCycle", spinTriggeredForCurrentCycle);
        tag.putLong("lastActivatedCycle", lastActivatedCycle);
        tag.putLong("lastSpinCycle", lastSpinCycle);

        NbtCompound personalTag = new NbtCompound();
        for (Map.Entry<UUID, List<String>> entry : personalActiveChallenges.entrySet()) {
            NbtList list = new NbtList();
            for (String id : entry.getValue()) {
                list.add(NbtString.of(id));
            }
            personalTag.put(entry.getKey().toString(), list);
        }
        tag.put("personalActiveChallenges", personalTag);

        NbtList historyList = new NbtList();
        for (HistoryEntry entry : history) {
            historyList.add(entry.writeNbt());
        }
        tag.put("history", historyList);

        NbtList poolList = new NbtList();
        for (String id : currentPool) {
            poolList.add(NbtString.of(id));
        }
        tag.put("currentPool", poolList);

        if (lastDrawnChallengeId != null) {
            tag.putString("lastDrawnChallengeId", lastDrawnChallengeId);
        }

        return tag;
    }

    /** Restart only the challenge schedule; world time, history and remaining pool are retained. */
    public void restartCycleAt(long timeOfDay) {
        modePreparationPending = false;
        initialPreparationComplete = true;
        initialPreparationTicks = -1;
        initialWheelTicks = -1;
        cycleOriginTicks = Math.max(0, timeOfDay);
        totalInGameTicks = cycleOriginTicks;
        currentDay = cycleOriginTicks / 24000L + 1;
        nextChallengeId = null;
        spinTriggeredForCurrentCycle = false;
        lastActivatedCycle = 0;
        lastSpinCycle = -1;
        markDirty();
    }

    public long getCycleOriginTicks() { return cycleOriginTicks; }

    /** Legacy worlds that already started a cycle retain their current challenges and timing. */
    public boolean isInitialPreparationPending() {
        if (modePreparationPending) return !initialPreparationComplete;
        if (overlayMode) return !initialPreparationComplete;
        return !initialPreparationComplete && lastActivatedCycle < 0 && history.isEmpty()
                && activeChallengeIds.isEmpty()
                && personalActiveChallenges.values().stream().allMatch(List::isEmpty);
    }

    public boolean isOverlayMode() { return overlayMode; }

    public void switchMode(boolean overlay, long timeOfDay) {
        overlayMode = overlay;
        appliedOverlayLimit = 0;
        restartCycleAt(timeOfDay);
        initialPreparationComplete = false;
        modePreparationPending = true;
        lastActivatedCycle = -1;
        lastPreparationServerTick = null;
        noOverlayCandidates = false;
        currentPool.clear();
        lastDrawnChallengeId = null;
    }

    int getAppliedOverlayLimit() { return appliedOverlayLimit; }
    public void setAppliedOverlayLimit(int limit) { appliedOverlayLimit = limit; markDirty(); }
    public int getOverlayLimitForSelection() { return appliedOverlayLimit > 0 ? appliedOverlayLimit : 5; }

    public void setInitialPreparationComplete() {
        initialPreparationComplete = true;
        modePreparationPending = false;
        markDirty();
    }

    public void beginOverlayCycle() {
        initialPreparationComplete = true;
        modePreparationPending = false;
        initialPreparationTicks = -1;
        initialWheelTicks = -1;
        lastPreparationServerTick = null;
        markDirty();
    }

    public boolean hasNoOverlayCandidates() { return noOverlayCandidates; }
    void setNoOverlayCandidates(boolean unavailable) {
        if (noOverlayCandidates == unavailable) return;
        noOverlayCandidates = unavailable;
        markDirty();
    }

    long getInitialPreparationTicks() { return initialPreparationTicks; }
    void setInitialPreparationTicks(long ticks) { initialPreparationTicks = ticks; markDirty(); }
    int getInitialWheelTicks() { return initialWheelTicks; }
    void setInitialWheelTicks(int ticks) { initialWheelTicks = ticks; markDirty(); }

    boolean claimPreparationTick(int serverTick) {
        if (lastPreparationServerTick != null && lastPreparationServerTick == serverTick) return false;
        lastPreparationServerTick = serverTick;
        return true;
    }

    // Getters and setters
    public long getTotalInGameTicks() { return totalInGameTicks; }
    public void setTotalInGameTicks(long totalInGameTicks) { this.totalInGameTicks = totalInGameTicks; markDirty(); }

    public long getCurrentDay() { return currentDay; }
    public void setCurrentDay(long currentDay) { this.currentDay = currentDay; markDirty(); }

    public List<String> getActiveChallengeIds() { return activeChallengeIds; }

    public String getNextChallengeId() { return nextChallengeId; }
    public void setNextChallengeId(String nextChallengeId) { this.nextChallengeId = nextChallengeId; markDirty(); }

    public boolean isSpinTriggeredForCurrentCycle() { return spinTriggeredForCurrentCycle; }
    public void setSpinTriggeredForCurrentCycle(boolean spinTriggeredForCurrentCycle) { this.spinTriggeredForCurrentCycle = spinTriggeredForCurrentCycle; markDirty(); }

    public long getLastActivatedCycle() { return lastActivatedCycle; }
    public void setLastActivatedCycle(long lastActivatedCycle) { this.lastActivatedCycle = lastActivatedCycle; markDirty(); }

    public long getLastSpinCycle() { return lastSpinCycle; }
    public void setLastSpinCycle(long lastSpinCycle) { this.lastSpinCycle = lastSpinCycle; markDirty(); }

    public Map<UUID, List<String>> getPersonalActiveChallenges() { return personalActiveChallenges; }

    /** Read-only lookup: checking a mechanic must not create a saved assignment for every visitor. */
    public List<String> findPersonalActiveChallengeIds(UUID uuid) {
        return personalActiveChallenges.getOrDefault(uuid, Collections.emptyList());
    }

    /** Mutable assignment access. Call markDirty after changing its contents. */
    public List<String> getPersonalActiveChallengeIds(UUID uuid) {
        return personalActiveChallenges.computeIfAbsent(uuid, k -> new ArrayList<>());
    }

    public List<HistoryEntry> getHistory() { return history; }
    public void addHistory(String challengeId, long day) {
        history.add(new HistoryEntry(challengeId, day, System.currentTimeMillis()));
        markDirty();
    }

    public List<String> getCurrentPool() { return currentPool; }
    public String getLastDrawnChallengeId() { return lastDrawnChallengeId; }
    public void setLastDrawnChallengeId(String lastDrawnChallengeId) { this.lastDrawnChallengeId = lastDrawnChallengeId; markDirty(); }
}
