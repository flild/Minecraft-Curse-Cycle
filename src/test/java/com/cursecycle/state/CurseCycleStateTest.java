package com.cursecycle.state;

import net.minecraft.nbt.NbtCompound;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CurseCycleStateTest {
    @Test
    void readOnlyLookupsDoNotRetainVisitorsOrDirtyTheSave() {
        var state = new CurseCycleState();
        for (int i = 0; i < 10_000; i++)
            assertTrue(state.findPersonalActiveChallengeIds(new UUID(0, i)).isEmpty());
        assertTrue(state.getPersonalActiveChallenges().isEmpty());
        assertFalse(state.isDirty());
        assertTrue(state.writeNbt(new NbtCompound(), null).getCompound("personalActiveChallenges").isEmpty());
    }

    @Test
    void mutableAssignmentsRemainVisibleToLookupAndSurviveNbt() {
        var state = new CurseCycleState();
        var uuid = UUID.randomUUID();
        state.getPersonalActiveChallengeIds(uuid).add("no_sprint");
        state.markDirty();
        assertEquals(List.of("no_sprint"), state.findPersonalActiveChallengeIds(uuid));
        var restored = CurseCycleState.createFromNbt(state.writeNbt(new NbtCompound(), null), null);
        assertEquals(List.of("no_sprint"), restored.findPersonalActiveChallengeIds(uuid));
        state.getPersonalActiveChallengeIds(uuid).clear();
        assertTrue(state.findPersonalActiveChallengeIds(uuid).isEmpty());
        assertEquals(List.of("no_sprint"), restored.findPersonalActiveChallengeIds(uuid));
    }

    @Test
    void challengeGenerationsAreIndependentMonotonicAndPersisted() {
        var state = new CurseCycleState();
        long firstA = state.beginChallengeActivation("no_sprint");
        long firstB = state.beginChallengeActivation("no_jumping");
        assertEquals(1, firstA);
        assertEquals(1, firstB);

        long secondA = state.beginChallengeActivation("no_sprint");
        assertTrue(secondA > firstA);
        assertEquals(secondA, state.getChallengeGeneration("no_sprint"));
        assertEquals(firstB, state.getChallengeGeneration("no_jumping"));

        state.endChallenge("no_sprint");
        long thirdA = state.beginChallengeActivation("no_sprint");
        assertTrue(thirdA > secondA);

        var restored = CurseCycleState.createFromNbt(state.writeNbt(new NbtCompound(), null), null);
        assertEquals(thirdA, restored.getChallengeGeneration("no_sprint"));
        assertEquals(firstB, restored.getChallengeGeneration("no_jumping"));
    }

    @Test
    void legacyActiveIdsUseTheClassicActivationSerialAsTheirInitialGeneration() {
        var tag = new NbtCompound();
        tag.putLong("activationSerial", 17);
        var active = new net.minecraft.nbt.NbtList();
        active.add(net.minecraft.nbt.NbtString.of("no_sprint"));
        active.add(net.minecraft.nbt.NbtString.of("no_jumping"));
        tag.put("activeChallengeIds", active);

        var restored = CurseCycleState.createFromNbt(tag, null);
        assertEquals(17, restored.getChallengeGeneration("no_sprint"));
        assertEquals(17, restored.getChallengeGeneration("no_jumping"));
    }
    @Test
    void manualSchedulePersistsWithoutClearingHistoryOrBagAndLegacyNbtKeepsZeroOrigin() {
        var state = new CurseCycleState();
        state.addHistory("gills", 4);
        state.getCurrentPool().add("no_jumping");
        state.setNextChallengeId("all_debuffs");
        state.restartCycleAt(119_999);
        assertEquals(5, state.getCurrentDay());
        assertEquals(119_999, state.getTotalInGameTicks());
        assertEquals(1, state.getHistory().size());
        assertEquals(List.of("no_jumping"), state.getCurrentPool());
        assertNull(state.getNextChallengeId());
        assertFalse(state.isSpinTriggeredForCurrentCycle());
        assertEquals(0, state.getLastActivatedCycle());
        assertEquals(-1, state.getLastSpinCycle());
        assertTrue(state.isDirty());
        var tag = state.writeNbt(new NbtCompound(), null);
        var restored = CurseCycleState.createFromNbt(tag, null);
        assertEquals(119_999, restored.getCycleOriginTicks());
        tag.remove("cycleOriginTicks");
        assertEquals(0, CurseCycleState.createFromNbt(tag, null).getCycleOriginTicks());
    }

}
