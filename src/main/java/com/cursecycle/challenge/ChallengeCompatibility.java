package com.cursecycle.challenge;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/** Central capability based compatibility rules shared by Overlay and double_challenge. */
public final class ChallengeCompatibility {
    private ChallengeCompatibility() {}

    public static boolean areCompatible(List<String> challengeIds) {
        for (int first = 0; first < challengeIds.size(); first++) {
            for (int second = first + 1; second < challengeIds.size(); second++) {
                if (conflicts(challengeIds.get(first), challengeIds.get(second))) return false;
            }
        }
        return true;
    }

    public static boolean conflicts(String first, String second) {
        if (first == null || second == null || first.equals(second)) return true;

        Set<ChallengeCapability> firstCapabilities = capabilities(first);
        Set<ChallengeCapability> secondCapabilities = capabilities(second);
        if (firstCapabilities.contains(ChallengeCapability.VERTICAL_PHYSICS)
                && secondCapabilities.contains(ChallengeCapability.VERTICAL_PHYSICS)) return true;
        if (firstCapabilities.contains(ChallengeCapability.VERTICAL_PHYSICS)
                && secondCapabilities.contains(ChallengeCapability.MOVEMENT_RESTRICTION)) return true;
        if (secondCapabilities.contains(ChallengeCapability.VERTICAL_PHYSICS)
                && firstCapabilities.contains(ChallengeCapability.MOVEMENT_RESTRICTION)) return true;
        if (firstCapabilities.contains(ChallengeCapability.TELEPORT)
                && secondCapabilities.contains(ChallengeCapability.TELEPORT)) return true;
        if (firstCapabilities.contains(ChallengeCapability.MOVEMENT_FORCE)
                && secondCapabilities.contains(ChallengeCapability.MOVEMENT_RESTRICTION)) return true;
        if (secondCapabilities.contains(ChallengeCapability.MOVEMENT_FORCE)
                && firstCapabilities.contains(ChallengeCapability.MOVEMENT_RESTRICTION)) return true;

        // Existing conditional mechanics retain their established incompatible pairs.
        Set<String> pair = Set.of(first, second);
        return pair.equals(Set.of("forced_third_person_front", "forced_third_person_rpg"))
                || pair.equals(Set.of("tiny_player", "giant_player"))
                || pair.equals(Set.of("no_jumping", "auto_jump"))
                || pair.equals(Set.of("upside_down_camera", "inverted_mouse"))
                || pair.equals(Set.of("gills", "floor_is_water"))
                || pair.equals(Set.of("gills", "drought"))
                || pair.equals(Set.of("all_debuffs", "simon_says"))
                || pair.equals(Set.of("all_debuffs", "heavy_body"))
                || pair.equals(Set.of("all_debuffs", "no_sprint"))
                || pair.equals(Set.of("blocked_direction", "simon_says"))
                || pair.equals(Set.of("stuck_throttle", "movement_memory"))
                || pair.equals(Set.of("stuck_throttle", "inverted_keyboard"))
                || pair.equals(Set.of("heavy_body", "no_sprint"))
                || pair.equals(Set.of("heavy_body", "no_jumping"))
                || pair.equals(Set.of("auto_jump", "fragile_floor"))
                || pair.equals(Set.of("auto_jump", "adhd_no_standing_still"))
                || pair.equals(Set.of("blocked_direction", "stuck_throttle"));
    }

    public static Set<ChallengeCapability> capabilities(String challengeId) {
        EnumSet<ChallengeCapability> capabilities = EnumSet.noneOf(ChallengeCapability.class);
        switch (challengeId) {
            case "earthquake", "tornado", "tsunami" -> capabilities.add(ChallengeCapability.MOVEMENT_FORCE);
            case "volcanic_eruption", "lightning_storm" -> capabilities.add(ChallengeCapability.TEMPORARY_FIRE);
            case "supercell_storm", "blizzard" -> capabilities.add(ChallengeCapability.VISION);
            case "spatial_rift" -> capabilities.add(ChallengeCapability.TELEPORT);
            case "gravity_storm" -> capabilities.add(ChallengeCapability.VERTICAL_PHYSICS);
            case "blood_moon" -> capabilities.add(ChallengeCapability.SPAWN_HOSTILES);
            default -> {}
        }

        switch (challengeId) {
            case "low_gravity", "gravity_ten", "gravity_storm" -> capabilities.add(ChallengeCapability.VERTICAL_PHYSICS);
            case "heavy_body", "no_jumping" -> capabilities.add(ChallengeCapability.MOVEMENT_RESTRICTION);
            case "damage_teleport" -> capabilities.add(ChallengeCapability.TELEPORT);
            default -> {}
        }
        return Set.copyOf(capabilities);
    }
}
