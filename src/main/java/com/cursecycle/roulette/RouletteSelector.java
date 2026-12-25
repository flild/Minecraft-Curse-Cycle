package com.cursecycle.roulette;

import com.cursecycle.challenge.Challenge;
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
        int targetEasyCount = state.isOverlayMode() ? config.overlayEasyChance : weights.get(0);
        int targetMediumCount = state.isOverlayMode() ? config.overlayMediumChance : weights.get(1);
        int targetHardCount = state.isOverlayMode() ? 100 - targetEasyCount - targetMediumCount : weights.get(2);
        if (state.isOverlayMode()) {
            int easyChance = targetEasyCount;
            int mediumChance = targetMediumCount;
            int hardChance = targetHardCount;
            targetEasyCount = (easyChance * 12 + 50) / 100;
            targetMediumCount = (mediumChance * 12 + 50) / 100;
            targetHardCount = (hardChance * 12 + 50) / 100;
            while (targetEasyCount + targetMediumCount + targetHardCount < 12) {
                if (easyChance >= mediumChance && easyChance >= hardChance) targetEasyCount++;
                else if (mediumChance >= hardChance) targetMediumCount++;
                else targetHardCount++;
            }
            while (targetEasyCount + targetMediumCount + targetHardCount > 12) {
                if (targetEasyCount >= targetMediumCount && targetEasyCount >= targetHardCount && targetEasyCount > 0)
                    targetEasyCount--;
                else if (targetMediumCount >= targetHardCount && targetMediumCount > 0) targetMediumCount--;
                else targetHardCount--;
            }
            if (100 - config.overlayEasyChance - config.overlayMediumChance > 0 && targetHardCount == 0) {
                targetHardCount = 1;
                if (targetEasyCount >= targetMediumCount && targetEasyCount > 0) targetEasyCount--;
                else if (targetMediumCount > 0) targetMediumCount--;
            }
        }

        List<Challenge> availableEasy = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.EASY), state);
        List<Challenge> availableMedium = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.MEDIUM), state);
        List<Challenge> availableHard = filterEligible(ChallengeRegistry.getEnabledByDifficulty(ChallengeDifficulty.HARD), state);

        List<String> pool = state.getCurrentPool();
        Set<String> eligibleIds = new LinkedHashSet<>();
        availableEasy.forEach(c -> eligibleIds.add(c.getId()));
        availableMedium.forEach(c -> eligibleIds.add(c.getId()));
        availableHard.forEach(c -> eligibleIds.add(c.getId()));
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

        // Difficulty weights are preferred sector counts. Fill shortages with other unseen challenges,
        // including zero-weight difficulties, before repeating any challenge within the wheel.
        int targetCount = targetEasyCount + targetMediumCount + targetHardCount;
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
        for (String activeId : active) {
            if (conflicts(id, activeId)) return false;
        }
        return true;
    }

    private static boolean conflicts(String first, String second) {
        if (first.equals(second)) return true;
        Set<String> pair = Set.of(first, second);
        if (pair.equals(Set.of("forced_third_person_front", "forced_third_person_rpg"))) return true;
        if (pair.equals(Set.of("tiny_player", "giant_player"))) return true;
        if (pair.equals(Set.of("no_jumping", "auto_jump"))) return true;
        if (pair.equals(Set.of("upside_down_camera", "inverted_mouse"))) return true;
        if (pair.equals(Set.of("gills", "floor_is_water"))) return true;
        if (pair.equals(Set.of("gills", "drought"))) return true;
        if (pair.equals(Set.of("all_debuffs", "simon_says"))) return true;
        if (pair.equals(Set.of("all_debuffs", "heavy_body"))) return true;
        if (pair.equals(Set.of("all_debuffs", "no_sprint"))) return true;
        if (pair.equals(Set.of("blocked_direction", "simon_says"))) return true;
        if (pair.equals(Set.of("stuck_throttle", "movement_memory"))) return true;
        if (pair.equals(Set.of("stuck_throttle", "inverted_keyboard"))) return true;
        if (pair.equals(Set.of("heavy_body", "no_sprint"))) return true;
        if (pair.equals(Set.of("heavy_body", "no_jumping"))) return true;
        if (pair.equals(Set.of("auto_jump", "fragile_floor"))) return true;
        if (pair.equals(Set.of("auto_jump", "adhd_no_standing_still"))) return true;
        // blocked_direction chooses its direction only at activation, so the possible
        // FORWARD conflict must be excluded before either conditional pair is drawn.
        if (pair.equals(Set.of("blocked_direction", "stuck_throttle"))) return true;
        return false;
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
