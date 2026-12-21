package com.cursecycle.challenge.impl;

import com.cursecycle.challenge.*;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.network.SimonSaysStatePayload;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageType;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/** Server-observed actions; no C2S success packet or client clock. */
public final class SimonSaysChallenge extends Challenge {
    public static final String ID = "simon_says";
    public static final int MIN_INTERVAL = 150, MAX_INTERVAL = 600, WINDOW = 300, STOP_TICKS = 40;
    public static final int HOLD_TICKS = 20, CROUCH_TICKS = 40, SWINGS = 3;
    public static final int KILL_TARGET_RADIUS = 48;
    public static final RegistryKey<DamageType> DAMAGE_TYPE = RegistryKey.of(RegistryKeys.DAMAGE_TYPE,
            Identifier.of("cursecycle", ID));
    private static final Map<MinecraftServer, Map<UUID, Session>> SESSIONS = new HashMap<>();

    public enum Action { JUMP, CROUCH, STOP, SWAP, TURN, LOOK_UP, LOOK_DOWN, SWING,
        DOUBLE_JUMP, DOUBLE_CROUCH, WALK, SPRINT, CHAT,
        JUMP_TURN, LOOK_UP_DOWN, SWAP_CROUCH, SNEAK_WALK, KILL }

    public SimonSaysChallenge() {
        super(ID, "Саймон говорит",
                "Делай что говорят",
                "Выполни команду Саймона за 15 секунд, иначе потеряешь здоровье.",
                ChallengeDifficulty.MEDIUM, ChallengeScope.GLOBAL);
    }

    private static final class Session {
        final ServerPlayerEntity player;
        final Object world;
        final CurseCycleState state;
        final long activation;
        final int start;
        int lastTick, stillTicks, slot, waitDuration;
        long next, issued;
        int result;
        long resultUntil;
        Action action;
        Vec3d position;
        ItemStack held = ItemStack.EMPTY;
        boolean sneaking;
        float yaw;
        boolean lookUpArmed, lookDownArmed;
        int jumps, crouches, lastJumpTick, swings, lastSwingTick, heldTicks, stage;
        double walked;

        Session(ServerPlayerEntity p) {
            player = p;
            world = p.getWorld();
            state = CurseCycleState.getServerState(p.getServer());
            activation = state.getChallengeGeneration(ID);
            start = lastTick = p.getServer().getTicks();
            waitDuration = interval(p);
            next = waitDuration;
        }
        long age() { return Integer.toUnsignedLong(player.getServer().getTicks() - start); }
        boolean matches(ServerPlayerEntity p) {
            return player == p && p.networkHandler.player == p && p.getWorld() == world
                    && CurseCycleState.getServerState(p.getServer()) == state
                    && state.getChallengeGeneration(ID) == activation;
        }
    }

    private static int interval(ServerPlayerEntity p) {
        return MIN_INTERVAL + p.getRandom().nextInt(MAX_INTERVAL - MIN_INTERVAL + 1);
    }
    private static boolean active(ServerPlayerEntity p) {
        return !p.isRemoved() && ChallengeActivity.active(p, ID)
                && p.getServer().getPlayerManager().getPlayer(p.getUuid()) == p;
    }
    private static Session session(ServerPlayerEntity p) {
        var sessions = SESSIONS.computeIfAbsent(p.getServer(), ignored -> new HashMap<>());
        var s = sessions.get(p.getUuid());
        if (s == null || !s.matches(p)) {
            if (s != null) clearHud(s);
            s = new Session(p);
            sessions.put(p.getUuid(), s);
        }
        return s;
    }

    /** Only commands possible with the player's current companions and inventory. */
    public static List<Action> availableActions(ServerPlayerEntity p) {
        var actions = new ArrayList<>(List.of(Action.CROUCH, Action.DOUBLE_CROUCH, Action.TURN,
                Action.LOOK_UP, Action.LOOK_DOWN, Action.SWING, Action.CHAT));
        if (!ChallengeActivity.active(p, NoJumpingChallenge.ID)
                && !ChallengeActivity.active(p, AutoJumpChallenge.ID) && HeavyBodyChallenge.onFoot(p)) {
            actions.add(Action.JUMP);
            actions.add(Action.DOUBLE_JUMP);
            actions.add(Action.JUMP_TURN);
        }
        if (HeavyBodyChallenge.onFoot(p)) {
            actions.add(Action.WALK);
            actions.add(Action.SNEAK_WALK);
            if (!ChallengeActivity.active(p, NoSprintChallenge.ID) && !HeavyBodyChallenge.cannotSprint(p)
                    && p.getHungerManager().getFoodLevel() > 6) actions.add(Action.SPRINT);
        }
        if (!ChallengeActivity.active(p, "stuck_throttle") && !ChallengeActivity.active(p, AutoJumpChallenge.ID)
                && !ChallengeActivity.active(p, AdhdNoStandingStillChallenge.ID)) actions.add(Action.STOP);
        for (int i = 0; i < 9; i++) {
            if (i != p.getInventory().selectedSlot
                    && !ItemStack.areItemsAndComponentsEqual(p.getMainHandStack(), p.getInventory().getStack(i))) {
                actions.add(Action.SWAP);
                actions.add(Action.SWAP_CROUCH);
                break;
            }
        }
        actions.add(Action.LOOK_UP_DOWN);
        if (!ChallengeActivity.active(p, "pacifist") && !p.getServerWorld().getEntitiesByClass(
                LivingEntity.class, p.getBoundingBox().expand(KILL_TARGET_RADIUS), target -> killTarget(p, target)
                        && target.isAlive() && !target.isInvulnerable()
                        && p.squaredDistanceTo(target) <= KILL_TARGET_RADIUS * KILL_TARGET_RADIUS
                        && p.canSee(target)).isEmpty())
            actions.add(Action.KILL);
        return actions;
    }

    private static boolean killTarget(ServerPlayerEntity p, LivingEntity target) {
        return target != p && (target instanceof MobEntity || target instanceof ServerPlayerEntity other
                && p.getServer().isPvpEnabled() && !other.isCreative() && !other.isSpectator() && p.shouldDamagePlayer(other));
    }

    private static void issue(Session s) {
        var actions = availableActions(s.player);
        s.action = actions.get(s.player.getRandom().nextInt(actions.size()));
        s.result = 0;
        s.issued = s.age();
        // No next-command clock runs while the current command is pending.
        s.next = Long.MAX_VALUE;
        s.waitDuration = 0;
        s.position = s.player.getPos();
        s.slot = s.player.getInventory().selectedSlot;
        s.held = s.player.getMainHandStack().copy();
        s.sneaking = s.player.isSneaking();
        s.yaw = s.player.getYaw();
        s.lookUpArmed = s.player.getPitch() > -60;
        s.lookDownArmed = s.player.getPitch() < 60;
        s.jumps = s.crouches = 0;
        s.lastJumpTick = s.player.getServer().getTicks() - 1;
        s.lastSwingTick = s.lastJumpTick;
        s.swings = s.heldTicks = s.stage = 0;
        s.walked = 0;
        s.stillTicks = 0;
        send(s);
        s.player.playSoundToPlayer(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), SoundCategory.PLAYERS, 0.8F, 1.2F);
    }
    private static void send(Session s) {
        long age = s.age();
        int phase = s.action != null ? SimonSaysStatePayload.COMMAND
                : age < s.resultUntil ? s.result : SimonSaysStatePayload.WAITING;
        long remaining = s.action != null ? s.issued + WINDOW - age
                : phase == SimonSaysStatePayload.WAITING ? s.next - age : s.resultUntil - age;
        int duration = s.action != null ? WINDOW
                : phase == SimonSaysStatePayload.WAITING ? s.waitDuration : 40;
        ServerPlayNetworking.send(s.player, new SimonSaysStatePayload(phase,
                s.action == null ? "" : s.action.name().toLowerCase(Locale.ROOT),
                (int) Math.max(0, remaining), duration));
    }
    private static void clearHud(Session s) {
        ServerPlayNetworking.send(s.player, new SimonSaysStatePayload(SimonSaysStatePayload.HIDDEN, "", 0, 0));
    }
    private static void result(Session s, int phase) {
        s.action = null;
        s.result = phase;
        s.resultUntil = s.age() + 40;
        startWaiting(s);
        send(s);
    }
    private static void startWaiting(Session s) {
        s.waitDuration = interval(s.player);
        s.next = s.age() + s.waitDuration;
    }
    private static void complete(Session s) {
        result(s, SimonSaysStatePayload.SUCCESS);
    }
    /** Reuse the existing hook after LivingEntity.jump installs a real impulse. */
    public static void jumped(ServerPlayerEntity p) {
        observed(p, Action.JUMP);
    }
    /** Called by the vanilla hand-swing receiver after its main-thread check. */
    public static void swung(ServerPlayerEntity p) {
        observed(p, Action.SWING);
    }
    /** Called only for an accepted public chat message, never for a slash command. */
    public static void chatted(ServerPlayerEntity p, String message) {
        if (!message.isBlank()) observed(p, Action.CHAT);
    }
    /** Final player melee/projectile blow, confirmed by AFTER_DEATH. */
    public static void died(LivingEntity victim, DamageSource source) {
        var p = DamageHooks.directPlayerAttacker(source);
        if (p != null && !victim.isAlive() && victim.getWorld() == p.getWorld() && killTarget(p, victim))
            observed(p, Action.KILL);
    }
    private static void observed(ServerPlayerEntity p, Action action) {
        var sessions = SESSIONS.get(p.getServer());
        var s = sessions == null ? null : sessions.get(p.getUuid());
        if (s == null || !s.matches(p) || !active(p) || s.age() <= s.issued || s.age() > s.issued + WINDOW) return;
        if (action == Action.JUMP && (s.action == Action.JUMP || s.action == Action.DOUBLE_JUMP
                || s.action == Action.JUMP_TURN)) {
            // Running/auto-bouncing cannot satisfy an instruction to jump in place.
            if (p.isSprinting() || p.getPos().subtract(s.position).horizontalLengthSquared() > 0.0025) return;
            int now = p.getServer().getTicks();
            if (s.lastJumpTick == now) return;
            s.lastJumpTick = now;
            ++s.jumps;
            if (s.action == Action.JUMP_TURN) s.yaw = p.getYaw();
            if (s.action != Action.JUMP_TURN && s.jumps >= (s.action == Action.DOUBLE_JUMP ? 2 : 1)) complete(s);
        } else if (action == Action.SWING && s.action == Action.SWING) {
            int now = p.getServer().getTicks();
            if (s.lastSwingTick == now) return;
            s.lastSwingTick = now;
            if (++s.swings >= SWINGS) complete(s);
        } else if (s.action == action) complete(s);
    }

    /** Ordinary sync is idempotent and cannot extend a command's deadline. */
    public static void sync(ServerPlayerEntity p) {
        if (active(p)) send(session(p));
        else forget(p);
    }
    public static void tick(MinecraftServer server) {
        var sessions = SESSIONS.get(server);
        if (sessions != null) for (var s : List.copyOf(sessions.values())) {
            if (!active(s.player) || !s.matches(s.player)) forget(s.player);
        }
        for (var p : server.getPlayerManager().getPlayerList()) {
            if (!active(p)) continue;
            var s = session(p);
            int now = server.getTicks();
            if (s.lastTick == now) continue;
            boolean consecutive = now - s.lastTick == 1;
            s.lastTick = now;
            long age = s.age();
            if (s.action == null) {
                if (age >= s.next) issue(s);
                else if (age % 5 == 0) send(s);
                continue;
            }
            // If the available set changes mid-window, cancel rather than impose an impossible penalty.
            if (!availableActions(p).contains(s.action) && s.action != Action.SWAP && s.action != Action.SWAP_CROUCH) {
                s.action = null; s.resultUntil = 0; startWaiting(s); send(s); continue;
            }
            if (age > s.issued + WINDOW) {
                // Before damage: callbacks may kill, teleport or stop this challenge.
                result(s, SimonSaysStatePayload.FAILURE);
                p.playSoundToPlayer(SoundEvents.BLOCK_NOTE_BLOCK_BASS.value(), SoundCategory.PLAYERS, 0.8F, 0.6F);
                p.damage(new DamageSource(p.getRegistryManager().get(RegistryKeys.DAMAGE_TYPE).entryOf(DAMAGE_TYPE)), 8F);
                continue;
            }
            boolean success = switch (s.action) {
                case JUMP, DOUBLE_JUMP, SWING, CHAT, KILL -> false;
                case CROUCH -> {
                    if (p.isSneaking() && !s.sneaking) s.stage = 1;
                    s.heldTicks = consecutive && s.stage == 1 && p.isSneaking() ? s.heldTicks + 1 : 0;
                    yield s.heldTicks >= CROUCH_TICKS;
                }
                case DOUBLE_CROUCH -> p.isSneaking() && !s.sneaking && ++s.crouches >= 2;
                case STOP -> {
                    s.stillTicks = consecutive && p.getPos().squaredDistanceTo(s.position) <= 0.0001
                            ? s.stillTicks + 1 : 0;
                    yield s.stillTicks >= STOP_TICKS;
                }
                case SWAP -> p.getInventory().selectedSlot != s.slot
                        && !ItemStack.areItemsAndComponentsEqual(s.held, p.getMainHandStack());
                case TURN -> Math.abs(MathHelper.wrapDegrees(p.getYaw() - s.yaw)) >= 150;
                case LOOK_UP, LOOK_DOWN -> {
                    boolean target = s.action == Action.LOOK_UP
                            ? s.lookUpArmed && p.getPitch() <= -60 : s.lookDownArmed && p.getPitch() >= 60;
                    s.heldTicks = consecutive && target ? s.heldTicks + 1 : 0;
                    yield s.heldTicks >= HOLD_TICKS;
                }
                case WALK -> {
                    var delta = p.getPos().subtract(s.position);
                    double yaw = Math.toRadians(p.getYaw());
                    double backward = delta.x * Math.sin(yaw) - delta.z * Math.cos(yaw);
                    if (consecutive && p.isOnGround() && !p.isSprinting() && delta.lengthSquared() <= 1)
                        s.walked += Math.max(0, backward);
                    yield s.walked + 1.0e-6 >= 5;
                }
                case SPRINT -> {
                    if (p.isSneaking() && !s.sneaking) s.stage = 1;
                    double distance = p.getPos().subtract(s.position).length();
                    if (consecutive && s.stage == 1 && p.isSprinting() && p.isOnGround() && distance <= 1)
                        s.walked += p.getPos().subtract(s.position).horizontalLength();
                    yield s.walked + 1.0e-6 >= 8;
                }
                case JUMP_TURN -> {
                    if (p.isOnGround()) s.jumps = 0;
                    yield s.jumps > 0 && Math.abs(MathHelper.wrapDegrees(p.getYaw() - s.yaw)) >= 150;
                }
                case LOOK_UP_DOWN -> {
                    if (s.lookUpArmed && p.getPitch() <= -60) s.stage = 1;
                    yield s.stage == 1 && p.getPitch() >= 60;
                }
                case SWAP_CROUCH -> {
                    boolean swapped = s.stage == 1;
                    if (s.stage == 0 && p.getInventory().selectedSlot != s.slot
                            && !ItemStack.areItemsAndComponentsEqual(s.held, p.getMainHandStack())) s.stage = 1;
                    // Swapping and crouching in the same observation is insufficient: keep the order explicit.
                    yield swapped && p.isSneaking() && !s.sneaking;
                }
                case SNEAK_WALK -> {
                    var delta = p.getPos().subtract(s.position);
                    if (consecutive && p.isOnGround() && p.isSneaking() && s.sneaking && delta.lengthSquared() <= 1)
                        s.walked += delta.horizontalLength();
                    yield s.walked + 1.0e-6 >= 5;
                }
            };
            if (p.getPitch() > -60) s.lookUpArmed = true;
            if (p.getPitch() < 60) s.lookDownArmed = true;
            s.sneaking = p.isSneaking();
            s.position = p.getPos();
            if (success) complete(s);
            else if ((age - s.issued) % 5 == 0) send(s);
        }
    }
    public static void forget(ServerPlayerEntity p) {
        var sessions = SESSIONS.get(p.getServer());
        var s = sessions == null ? null : sessions.get(p.getUuid());
        if (s == null || s.player != p) return;
        clearHud(s);
        sessions.remove(p.getUuid());
        if (sessions.isEmpty()) SESSIONS.remove(p.getServer());
    }
    public static void clear(MinecraftServer server) { SESSIONS.remove(server); }
    @Override public void onStart(MinecraftServer server, ServerPlayerEntity p) { sync(p); }
    @Override public void onStop(MinecraftServer server, ServerPlayerEntity p) { forget(p); }
    @Override public void onPlayerRespawn(MinecraftServer server, ServerPlayerEntity oldPlayer, ServerPlayerEntity newPlayer, boolean alive) {
        forget(oldPlayer); sync(newPlayer);
    }
}
