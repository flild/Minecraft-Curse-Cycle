package com.cursecycle.challenge;

/** Mechanical capabilities used to decide whether two challenges can share a cycle. */
public enum ChallengeCapability {
    BLOCK_MUTATION,
    MOVEMENT_FORCE,
    MOVEMENT_RESTRICTION,
    VERTICAL_PHYSICS,
    TELEPORT,
    VISION,
    SPAWN_HOSTILES,
    TEMPORARY_FIRE
}
