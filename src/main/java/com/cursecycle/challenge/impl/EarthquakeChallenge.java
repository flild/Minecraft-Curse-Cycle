package com.cursecycle.challenge.impl;

import com.cursecycle.challenge.CatastrophePhaseRuntime;
import com.cursecycle.challenge.Challenge;
import com.cursecycle.challenge.ChallengeDifficulty;
import com.cursecycle.challenge.ChallengeScope;
import net.minecraft.block.BlockState;
import net.minecraft.particle.BlockStateParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Radial branching fault lines open one after another during each earthquake. */
public final class EarthquakeChallenge extends Challenge {
    public static final String ID = "earthquake";
    public static final int MIN_CALM_TICKS = 400;
    public static final int MAX_CALM_TICKS = 600;
    public static final int WARNING_TICKS = 60;
    public static final int ACTIVE_TICKS = 520;
    public static final int MIN_FAULT_COUNT = 2;
    public static final int MAX_FAULT_COUNT = 8;
    public static final float FAULT_DAMAGE = 5.0F;
    private static final int MIN_FAULT_LENGTH = 22;
    private static final int MAX_FAULT_LENGTH = 30;
    private static final int FAULT_PREVIEW_TICKS = 20;
    private static final int MAX_FAULT_WIDTH = 3;
    private static final int MIN_FAULT_Y_OFFSET = -6;
    private static final int MAX_FAULT_Y_OFFSET = 6;
    private static final double FAULT_HIT_RADIUS = 1.25;
    private static final Map<MinecraftServer, CatastrophePhaseRuntime> RUNTIMES = new HashMap<>();

    public EarthquakeChallenge() {
        super(ID, "Земля ходит ходуном", "От четырёх до восьми разломов рвут землю вокруг игрока.",
                "Сначала показывается ближайшая трасса разлома, а через секунду она раскрывается. " +
                        "Разломы идут по одному, начинаются в разных точках вокруг игрока, петляют и могут идти прямо на него. " +
                        "Блоки взлетают и исчезают; только нахождение на раскрывающемся разломе наносит урон и подбрасывает. " +
                        "Разрушения остаются. Между землетрясениями — 20–30 секунд.",
                ChallengeDifficulty.CATASTROPHE, ChallengeScope.GLOBAL);
    }

    private record Segment(double x, double y, double z, double direction) {}

    private static final class Fault {
        private final List<Segment> segments;
        private int nextSegment;

        private Fault(List<Segment> segments) {
            this.segments = segments;
        }
    }

    private static final class Quake {
        private final List<Fault> faults;
        private final int faultCount;
        private int nextFault;
        private int previewTicks;
        private int touchedTicks;
        private boolean touchedThisTick;

        private Quake(List<Fault> faults, int faultCount) {
            this.faults = faults;
            this.faultCount = faultCount;
        }

        private Fault currentFault() {
            return nextFault < faults.size() ? faults.get(nextFault) : null;
        }

        private boolean canSpawnFault() {
            return faults.size() < faultCount;
        }
    }

    private static final class QuakeHandler implements CatastrophePhaseRuntime.Handler {
        private final Map<CatastrophePhaseRuntime.Session, Quake> quakes = new HashMap<>();

        @Override
        public void onPhaseChange(MinecraftServer server, CatastrophePhaseRuntime.Session session,
                                  CatastrophePhaseRuntime.Phase phase) {
            if (phase == CatastrophePhaseRuntime.Phase.WARNING) {
                var player = session.player();
                var quake = createQuake(player);
                quakes.put(session, quake);
                player.sendMessage(Text.literal("§c§lЗЕМЛЕТРЯСЕНИЕ! §eРазлом появится рядом и будет показан за секунду до раскрытия!"), true);
                session.world().playSound(null, player.getBlockPos(), SoundEvents.ENTITY_WARDEN_HEARTBEAT,
                        SoundCategory.HOSTILE, 1.8F, .55F);
            } else if (phase == CatastrophePhaseRuntime.Phase.ACTIVE) {
                var player = session.player();
                var quake = quakes.get(session);
                if (quake == null) {
                    quake = createQuake(player);
                    quakes.put(session, quake);
                }
                if (quake.currentFault() == null) {
                    spawnNextFault(player, quake);
                }
                quake.previewTicks = FAULT_PREVIEW_TICKS;
                session.world().playSound(null, player.getBlockPos(), SoundEvents.BLOCK_STONE_BREAK,
                        SoundCategory.HOSTILE, 2.4F, .45F);
            } else {
                quakes.remove(session);
            }
        }

        @Override
        public void onTick(MinecraftServer server, CatastrophePhaseRuntime.Session session,
                           CatastrophePhaseRuntime.Phase phase, int phaseAge) {
            var quake = quakes.get(session);
            if (quake == null) return;
            if (phase == CatastrophePhaseRuntime.Phase.WARNING) {
                if (phaseAge == WARNING_TICKS - FAULT_PREVIEW_TICKS) {
                    spawnNextFault(session.player(), quake);
                    previewFault(session.world(), quake.currentFault(), true);
                } else if (phaseAge > WARNING_TICKS - FAULT_PREVIEW_TICKS
                        && phaseAge % 2 == 0) {
                    previewFault(session.world(), quake.currentFault(), false);
                }
            } else if (phase == CatastrophePhaseRuntime.Phase.ACTIVE) {
                openNextSegment(session.world(), session.player(), quake);
            }
        }

        @Override
        public void onSessionStop(MinecraftServer server, CatastrophePhaseRuntime.Session session) {
            quakes.remove(session);
        }
    }

    private static Quake createQuake(ServerPlayerEntity player) {
        var random = player.getRandom();
        int faultCount = MIN_FAULT_COUNT + random.nextInt(MAX_FAULT_COUNT - MIN_FAULT_COUNT + 1);
        return new Quake(new ArrayList<>(faultCount), faultCount);
    }

    private static void spawnNextFault(ServerPlayerEntity player, Quake quake) {
        if (!quake.canSpawnFault()) return;
        var random = player.getRandom();
        Vec3d origin = player.getPos();
        int anchorY = player.getBlockPos().getY() - 1;
        int index = quake.faults.size();
        double angleOffset = random.nextDouble() * Math.PI * 2;
        double startAngle = angleOffset + (random.nextDouble() - .5) * .35;
        double radius = 5.0 + random.nextDouble() * 7.0;
        double startX = origin.x + Math.cos(startAngle) * radius;
        double startZ = origin.z + Math.sin(startAngle) * radius;
        boolean headsForPlayer = index == 0 || random.nextInt(3) != 0;
        double direction = headsForPlayer
                ? Math.atan2(origin.z - startZ, origin.x - startX) + (random.nextDouble() - .5) * .38
                : startAngle + (random.nextBoolean() ? Math.PI / 2 : -Math.PI / 2)
                + (random.nextDouble() - .5) * .7;
        int length = MIN_FAULT_LENGTH + random.nextInt(MAX_FAULT_LENGTH - MIN_FAULT_LENGTH + 1);
        quake.faults.add(createFault(startX, startZ, anchorY, direction, length, index));
    }

    private static Fault createFault(double startX, double startZ, int y, double direction,
                                     int length, int faultIndex) {
        var result = new ArrayList<Segment>(length + 16);
        double x = startX;
        double z = startZ;
        double heading = direction;
        for (int step = 0; step < length; step++) {
            double bend = ((step * 17 + faultIndex * 11) % 9 - 4) * .09;
            heading += bend;
            x += Math.cos(heading) * .78;
            z += Math.sin(heading) * .78;
            result.add(new Segment(x, y, z, heading));
            if (step == length / 2 || step == length - 6) {
                double branchDirection = heading + (step == length / 2 ? .82 : -.95);
                appendBranch(result, x, y, z, branchDirection, 7, faultIndex + step);
            }
        }
        return new Fault(result);
    }

    private static void appendBranch(List<Segment> result, double x, int y, double z,
                                     double direction, int length, int branchIndex) {
        for (int step = 0; step < length; step++) {
            double bend = ((step * 5 + branchIndex) % 5 - 2) * .11;
            direction += bend;
            x += Math.cos(direction) * .76;
            z += Math.sin(direction) * .76;
            result.add(new Segment(x, y, z, direction));
        }
    }

    private static void previewFault(ServerWorld world, Fault fault, boolean loud) {
        if (fault == null) return;
        for (Segment segment : fault.segments) {
            world.spawnParticles(ParticleTypes.CRIT, segment.x(), segment.y() + .35, segment.z(),
                    1, .12, .08, .12, .01);
            world.spawnParticles(ParticleTypes.SMOKE, segment.x(), segment.y() + .1, segment.z(),
                    1, .08, .04, .08, .005);
        }
        if (loud) {
            Segment first = fault.segments.getFirst();
            world.playSound(null, BlockPos.ofFloored(first.x(), first.y(), first.z()),
                    SoundEvents.BLOCK_STONE_HIT, SoundCategory.HOSTILE, 1.2F, .65F);
        }
    }

    private static void openNextSegment(ServerWorld world, ServerPlayerEntity player, Quake quake) {
        quake.touchedThisTick = false;
        Fault fault = quake.currentFault();
        if (fault == null) return;
        if (quake.previewTicks > 0) {
            if (quake.previewTicks % 2 == 0) previewFault(world, fault, false);
            quake.previewTicks--;
            quake.touchedTicks = 0;
            return;
        }
        if (fault.nextSegment < fault.segments.size()) {
            openSegment(world, fault.segments.get(fault.nextSegment++), player, quake);
        } else if (quake.nextFault + 1 < quake.faults.size()) {
            quake.nextFault++;
            quake.previewTicks = FAULT_PREVIEW_TICKS;
            previewFault(world, quake.currentFault(), true);
        } else if (quake.canSpawnFault()) {
            spawnNextFault(player, quake);
            quake.nextFault++;
            quake.previewTicks = FAULT_PREVIEW_TICKS;
            previewFault(world, quake.currentFault(), true);
        }
        if (quake.touchedThisTick) {
            quake.touchedTicks++;
            if (quake.touchedTicks == 1) player.sendMessage(Text.literal("§c§lРАЗЛОМ ПОД НОГАМИ!"), true);
        } else {
            quake.touchedTicks = 0;
        }
    }

    private static boolean openSegment(ServerWorld world, Segment segment,
                                       ServerPlayerEntity player, Quake quake) {
        double sideX = -Math.sin(segment.direction());
        double sideZ = Math.cos(segment.direction());
        double xDistance = player.getX() - segment.x();
        double zDistance = player.getZ() - segment.z();
        double lateral = Math.abs(xDistance * sideX + zDistance * sideZ);
        double along = xDistance * Math.cos(segment.direction()) + zDistance * Math.sin(segment.direction());
        boolean playerStandingOnSegment = Math.abs(along) <= .9 && lateral <= FAULT_HIT_RADIUS
                && Math.abs(player.getY() - (segment.y() + 1.0)) < 2.2;

        boolean removedAny = false;
        for (int width = -MAX_FAULT_WIDTH; width <= MAX_FAULT_WIDTH; width++) {
            int blockX = MathHelper.floor(segment.x() + sideX * width);
            int blockZ = MathHelper.floor(segment.z() + sideZ * width);
            for (int yOffset = MIN_FAULT_Y_OFFSET; yOffset <= MAX_FAULT_Y_OFFSET; yOffset++) {
                BlockPos pos = new BlockPos(blockX, MathHelper.floor(segment.y()) + yOffset, blockZ);
                if (!world.isChunkLoaded(pos)) continue;
                BlockState state = world.getBlockState(pos);
                if (!breakable(world, pos, state)) continue;
                world.removeBlock(pos, false);
                removedAny = true;
                throwDebris(world, pos, state, segment.direction());
            }
        }

        if (playerStandingOnSegment) {
            quake.touchedThisTick = true;
            if (quake.touchedTicks % 10 == 0 && !player.isCreative() && !player.isSpectator()) {
                double lateralDirection = xDistance * sideX + zDistance * sideZ;
                double pushX = Math.cos(segment.direction()) * .22 + sideX * Math.signum(lateralDirection) * .14;
                double pushZ = Math.sin(segment.direction()) * .22 + sideZ * Math.signum(lateralDirection) * .14;
                Vec3d velocity = player.getVelocity();
                player.setVelocity(velocity.x * .45 + pushX, Math.max(velocity.y, .68), velocity.z * .45 + pushZ);
                player.velocityModified = true;
                player.fallDistance = 0;
                player.damage(world.getDamageSources().generic(), FAULT_DAMAGE);
            }
        }

        if (removedAny) {
            world.playSound(null, BlockPos.ofFloored(segment.x(), segment.y(), segment.z()),
                    SoundEvents.BLOCK_STONE_BREAK, SoundCategory.HOSTILE, .75F, .55F);
        }
        return true;
    }

    private static void throwDebris(ServerWorld world, BlockPos pos, BlockState state, double direction) {
        world.spawnParticles(new BlockStateParticleEffect(ParticleTypes.BLOCK, state),
                pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5,
                0, Math.cos(direction) * .12, .85, Math.sin(direction) * .12, .35);
        world.spawnParticles(ParticleTypes.CLOUD, pos.getX() + .5, pos.getY() + .65, pos.getZ() + .5,
                2, .2, .15, .2, .08);
        if (Math.floorMod(pos.getX() * 31 + pos.getY() * 17 + pos.getZ(), 4) == 0) {
            world.spawnParticles(ParticleTypes.CLOUD, pos.getX() + .5, pos.getY() + .45, pos.getZ() + .5,
                    2, .18, .12, .18, .035);
        }
    }

    private static boolean breakable(ServerWorld world, BlockPos pos, BlockState state) {
        return !state.isAir() && state.getFluidState().isEmpty() && !state.hasBlockEntity()
                && state.getHardness(world, pos) >= 0 && state.getBlock().getBlastResistance() < 1200;
    }

    private static CatastrophePhaseRuntime runtime(MinecraftServer server) {
        return RUNTIMES.computeIfAbsent(server, ignored -> new CatastrophePhaseRuntime(
                new CatastrophePhaseRuntime.Profile(ID, new CatastrophePhaseRuntime.Durations(
                        MIN_CALM_TICKS, MAX_CALM_TICKS, WARNING_TICKS, ACTIVE_TICKS)), new QuakeHandler()));
    }

    @Override public void onTick(MinecraftServer server, ServerPlayerEntity player) { runtime(server).tick(server, player); }
    @Override public void onStop(MinecraftServer server, ServerPlayerEntity player) { runtime(server).forget(server, player); }
    @Override public void onPlayerRespawn(MinecraftServer server, ServerPlayerEntity oldPlayer,
                                          ServerPlayerEntity newPlayer, boolean alive) { runtime(server).forget(server, oldPlayer); }
    @Override public void onStopWorld(MinecraftServer server) {
        var runtime = RUNTIMES.remove(server);
        if (runtime != null) runtime.clear(server);
    }
}
