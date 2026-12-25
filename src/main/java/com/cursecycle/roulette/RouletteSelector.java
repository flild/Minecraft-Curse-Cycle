package com.cursecycle.roulette;

import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeCompatibility;
import com.cursecycle.challenge.ChallengeDifficulty;
import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.ChallengeUtils;
import com.cursecycle.config.CurseCycleConfig;
import com.cursecycle.state.CurseCycleState;

import java.util.*;

public class RouletteSelector {

    public static class WheelCandidate {
        public final Challenge challenge;
        public final ChallengeDifficulty difficulty;

        public WheelCandidate(Challenge challenge, ChallengeDifficulty difficulty) {
            this.challenge = challenge;
            this.difficulty = difficulty;
        }
    }

    /**
     * Prepares a candidate list (wheel items) and selects a winner according to config weights & history.
     */
    public static WheelResult selectNextChallenge(CurseCycleConfig config, CurseCycleState state) {
        List<Integer> weights = config.getWeightsForDay(state.getCurrentDay());
        int targetEasyCount = state.isOverlayMode() ? 0 : weights.get(0);
        int targetMediumCount = state.isOverlayMode() ? 0 : weights.get(1);
        int targetHardCount = state.isOverlayMode() ? 0 : weights.get(2);
        int targetCatastropheCount = state.isOverlayMode() ? 0 : weights.get(3);
        if (state.isOverlayMode()) {
            int[] sectors = overlaySectorCounts(config);
            targetEasyCount = sectors[0];
            targetMediumCount = sectors[1];
            targetHardCount = sectors[2];
            targetCatastropheCount = sectors[3];
        }

        List<Challenge> availableEasy = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.EASY), state);
        List<Challenge> availableMedium = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.MEDIUM), state);
        List<Challenge> availableHard = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.HARD), state);
        List<Challenge> availableCatastrophe = filterEligible(
                ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.CATASTROPHE), state);

        List<String> pool = state.getCurrentPool();
        Set<String> eligibleIds = new LinkedHashSet<>();
        availableEasy.forEach(c -> eligibleIds.add(c.getId()));
        availableMedium.forEach(c -> eligibleIds.add(c.getId()));
        availableHard.forEach(c -> eligibleIds.add(c.getId()));
        availableCatastrophe.forEach(c -> eligibleIds.add(c.getId()));
        Set<String> bagEligibleIds = new LinkedHashSet<>(eligibleIds);
        if (state.isOverlayMode()) {
            ChallengeRegistry.getAll().stream().filter(Challenge::isEnabled)
                    .filter(c -> !ChallengeUtils.isDoubleChallenge(c.getId()))
                    .forEach(c -> bagEligibleIds.add(c.getId()));
        }
        pool.retainAll(bagEligibleIds);

        if (pool.isEmpty()) {
            pool.addAll(bagEligibleIds);
        }

        // Keep the previous winner in the bag, but defer it for this draw if alternatives exist.
        List<String> drawPool = new ArrayList<>(pool);
        drawPool.retainAll(eligibleIds);
        // Conflicting IDs stay in the saved bag for a later round. If all currently
        // compatible IDs have already left it, allow those compatible IDs to repeat.
        if (drawPool.isEmpty() && state.isOverlayMode()) drawPool.addAll(eligibleIds);
        if (drawPool.size() > 1) drawPool.remove(state.getLastDrawnChallengeId());
        if (drawPool.isEmpty() && state.isOverlayMode()) drawPool.addAll(eligibleIds);

        List<Challenge> selectedForWheel = new ArrayList<>();
        selectedForWheel.addAll(pickCandidates(availableEasy, targetEasyCount, drawPool));
        selectedForWheel.addAll(pickCandidates(availableMedium, targetMediumCount, drawPool));
        selectedForWheel.addAll(pickCandidates(availableHard, targetHardCount, drawPool));
        selectedForWheel.addAll(pickCandidates(availableCatastrophe, targetCatastropheCount, drawPool));

        // Difficulty weights are preferred sector counts. Fill shortages with other unseen challenges,
        // including zero-weight difficulties, before repeating any challenge within the wheel.
        int targetCount = state.isOverlayMode() ? 12
                : targetEasyCount + targetMediumCount + targetHardCount + targetCatastropheCount;
        Set<String> selectedIds = new HashSet<>();
        selectedForWheel.forEach(c -> selectedIds.add(c.getId()));
        List<Challenge> fallback = ChallengeRegistry.getAll().stream()
                .filter(Challenge::isEnabled)
                .filter(c -> isEligible(c, state))
                .filter(c -> !selectedIds.contains(c.getId()))
                .toList();
        selectedForWheel.addAll(pickCandidates(fallback, targetCount - selectedForWheel.size(), drawPool));

        if (selectedForWheel.isEmpty()) {
            state.markDirty();
            return null;
        }

        // Only repeat sectors when the entire remaining bag is smaller than the wheel.
        List<Challenge> repeatCandidates = new ArrayList<>(selectedForWheel);
        Collections.shuffle(repeatCandidates);
        for (int i = 0; selectedForWheel.size() < targetCount; i++) {
            selectedForWheel.add(repeatCandidates.get(i % repeatCandidates.size()));
        }

        Collections.shuffle(selectedForWheel);

        Random random = new Random();
        Challenge winner = selectedForWheel.get(random.nextInt(selectedForWheel.size()));

        pool.remove(winner.getId());
        state.setLastDrawnChallengeId(winner.getId());
        state.markDirty();

        List<Challenge> subChallenges = new ArrayList<>();
        if (ChallengeUtils.isDoubleChallenge(winner.getId())) {
            List<String> subIds = ChallengeUtils.resolveToActiveIds(winner.getId());
            for (String subId : subIds) {
                Challenge sc = ChallengeRegistry.get(subId);
                if (sc != null) subChallenges.add(sc);
            }
        }

        return new WheelResult(selectedForWheel, winner, subChallenges);
    }

    private static int[] overlaySectorCounts(CurseCycleConfig config) {
        int[] chances = {config.overlayEasyChance, config.overlayMediumChance,
                config.overlayHardChance, config.overlayCatastropheChance};
        int[] counts = new int[chances.length];
        int[] remainders = new int[chances.length];
        int assigned = 0;
        for (int i = 0; i < chances.length; i++) {
            counts[i] = chances[i] * 12 / 100;
            remainders[i] = chances[i] * 12 % 100;
            assigned += counts[i];
        }
        while (assigned < 12) {
            int best = 0;
            for (int i = 1; i < remainders.length; i++)
                if (remainders[i] > remainders[best]) best = i;
            counts[best]++;
            remainders[best] = -1;
            assigned++;
        }
        return counts;
    }

    private static List<Challenge> filterEligible(List<Challenge> candidates, CurseCycleState state) {
        return candidates.stream().filter(c -> isEligible(c, state)).toList();
    }

    /** Overlay candidates are filtered by observed mechanics, never by an ID-name heuristic. */
    private static boolean isEligible(Challenge candidate, CurseCycleState state) {
        if (!state.isOverlayMode()) return true;
        if (ChallengeUtils.isDoubleChallenge(candidate.getId())) return false;

        List<String> active = new ArrayList<>(state.getActiveChallengeIds());
        if (active.contains(candidate.getId())) return false;
        int limit = Math.max(1, state.getOverlayLimitForSelection());
        if (active.size() >= limit && !active.isEmpty()) active.remove(0);
        String id = candidate.getId();
        for (String activeId : active)
            if (ChallengeCompatibility.conflicts(id, activeId)) return false;
        return true;
    }

    public static boolean isEligibleOverlayCandidate(String challengeId, CurseCycleState state) {
        Challenge challenge = ChallengeRegistry.get(challengeId);
        return challenge != null && challenge.isEnabled() && isEligible(challenge, state);
    }

    private static List<Challenge> pickCandidates(List<Challenge> available, int count, List<String> pool) {
        List<Challenge> result = new ArrayList<>();
        if (available.isEmpty()) return result;

        List<Challenge> inPool = available.stream().filter(c -> pool.contains(c.getId())).toList();
        if (inPool.isEmpty()) return result;

        List<Challenge> copy = new ArrayList<>(inPool);
        Collections.shuffle(copy);

        for (int i = 0; i < count && i < copy.size(); i++) {
            result.add(copy.get(i));
        }
        return result;
    }

    public static class WheelResult {
        public final List<Challenge> wheelItems;
        public final Challenge winner;
        public final List<Challenge> subChallenges;

        public WheelResult(List<Challenge> wheelItems, Challenge winner, List<Challenge> subChallenges) {
            this.wheelItems = wheelItems;
            this.winner = winner;
            this.subChallenges = subChallenges != null ? subChallenges : Collections.emptyList();
        }

        public String getEncodedWinnerId() {
            if (ChallengeUtils.isDoubleChallenge(winner.getId()) && !subChallenges.isEmpty()) {
                List<String> subIds = subChallenges.stream().map(Challenge::getId).toList();
                return ChallengeUtils.encodeDoubleChallenge(subIds);
            }
            return winner.getId();
        }
    }
}
