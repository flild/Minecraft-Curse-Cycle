package com.cursecycle;

import com.cursecycle.challenge.ChallengeRegistry;
import com.cursecycle.challenge.impl.NetheriteMobsChallenge;
import com.cursecycle.state.CurseCycleState;
import com.cursecycle.state.CycleManager;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.SharedConstants;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.NbtComponent;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.*;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameMode;
import net.minecraft.world.World;
import net.minecraft.world.TeleportTarget;
import net.minecraft.util.math.Vec3d;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.village.raid.Raid;
import java.util.*;

public class NetheriteMobsGameTest implements FabricGameTest {
    private static final String ID = NetheriteMobsChallenge.ID;
    private static final List<EquipmentSlot> ARMOR = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET);

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_mobs")
    public void stoppingGlobalOwnershipKeepsPersonalAssignmentAndEndsWorldSession(TestContext c) {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            var player = s.player();
            s.activate(ID);
            var mob = spawn(c, c.getWorld(), EntityType.COW, cleanup);
            finish(c.getWorld(), mob);
            String session = s.state.getNetheriteMobsSession();
            long generation = s.state.getChallengeGeneration(ID);
            s.state.getPersonalActiveChallengeIds(player.getUuid()).add(ID);

            c.assertTrue(CycleManager.stopChallenge(c.getWorld().getServer(), s.state, ID), "Global ID stopped");

            c.assertTrue(s.state.findPersonalActiveChallengeIds(player.getUuid()).contains(ID), "Personal assignment retained");
            c.assertEquals(generation, s.state.getChallengeGeneration(ID), "Personal activation generation retained");
            c.assertTrue(s.state.getNetheriteMobsSession().isEmpty(), "Global session ended");
            c.assertFalse(session.isEmpty(), "Global session existed");
            c.assertTrue(mob.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "World-issued armor removed");
        } finally {
            cleanup.forEach(Entity::discard);
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_birth_initialization")
    public void birthsIncludingPostSpawnInitialization(TestContext c) throws Exception {
        var cleanup = new ArrayList<Entity>();
        var w = c.getWorld();
        long originalTimeOfDay = w.getTimeOfDay();
        try (var s = new ChallengeScenario(c)) {
            // A real first tick may wear an undead mob's helmet in sunlight before we inspect it.
            w.setTimeOfDay(18000);
            w.calculateAmbientDarkness();
            var old = spawn(c, w, EntityType.ZOMBIE, cleanup);
            finish(w, old);
            old.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
            s.activate(ID);
            for (var type : List.of(EntityType.ZOMBIE, EntityType.SKELETON, EntityType.COW,
                    EntityType.VILLAGER, EntityType.SLIME, EntityType.WITHER, EntityType.ENDER_DRAGON)) {
                var mob = spawn(c, w, type, cleanup);
                var weapon = new ItemStack(Items.DIAMOND_SWORD);
                mob.equipStack(EquipmentSlot.MAINHAND, weapon);
                mob.setHealth(7);
                finish(w, mob);
                kit(c, mob);
                c.assertTrue(mob.getMainHandStack() == weapon, "Weapon unchanged " + type);
                c.assertEquals(7F, mob.getHealth(), "Health unchanged " + type);
                var helmet = mob.getEquippedStack(EquipmentSlot.HEAD);
                helmet.setDamage(13);
                finish(w, mob);
                c.assertTrue(helmet == mob.getEquippedStack(EquipmentSlot.HEAD), "Idempotent birth");
                c.assertEquals(13, helmet.getDamage(), "No durability refill");
                // Do not leave armed targets for later birth cases.
                mob.discard();
            }
            c.assertTrue(old.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.GOLDEN_HELMET), "Old mob untouched");
            old.discard();
            for (var reason : List.of(SpawnReason.NATURAL, SpawnReason.SPAWN_EGG, SpawnReason.SPAWNER)) {
                var mob = EntityType.ZOMBIE.spawn(w, c.getAbsolutePos(new BlockPos(2, 2, 2)), reason);
                mob.setAiDisabled(true);
                cleanup.add(mob);
                finish(w, mob);
                kit(c, mob);
                mob.discard();
            }
            var command = w.getServer().getCommandSource().withWorld(w).withLevel(2);
            c.assertTrue(w.getServer().getCommandManager().getDispatcher().execute(
                    "summon minecraft:cow ~ ~ ~ {Tags:[\"netherite_mobs_test\"]}", command) > 0, "Real summon command");
            var summoned = w.getEntitiesByType(EntityType.COW, e -> e.getCommandTags().contains("netherite_mobs_test"));
            c.assertEquals(1, summoned.size(), "One summoned mob");
            cleanup.addAll(summoned);
            finish(w, summoned.getFirst());
            kit(c, summoned.getFirst());
            var cow = spawn(c, w, EntityType.COW, cleanup);
            var mate = spawn(c, w, EntityType.COW, cleanup);
            cow.breed(w, mate);
            var babies = w.getEntitiesByType(EntityType.COW, Entity::isAlive).stream().filter(e -> e.isBaby()).toList();
            c.assertFalse(babies.isEmpty(), "Real breeding creates baby");
            cleanup.addAll(babies);
            for (var baby : babies) { finish(w, baby); kit(c, baby); }
            var zombie = spawn(c, w, EntityType.ZOMBIE, cleanup);
            finish(w, zombie);
            var converted = zombie.convertTo(EntityType.DROWNED, true);
            cleanup.add(converted);
            // Infection uses this ordering: convertTo/spawn, THEN initialize/equip.
            converted.initialize(w, w.getLocalDifficulty(converted.getBlockPos()), SpawnReason.CONVERSION, null);
            converted.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            finish(w, converted);
            kit(c, converted);
            for (var dimension : List.of(World.NETHER, World.END)) {
                var other = w.getServer().getWorld(dimension);
                var mob = spawn(c, other, EntityType.COW, cleanup);
                finish(other, mob);
                kit(c, mob);
            }
            var vehicle = spawn(c, w, EntityType.COW, cleanup);
            var rider = spawn(c, w, EntityType.ZOMBIE, cleanup);
            rider.startRiding(vehicle, true);
            w.tickEntity(vehicle);
            kit(c, rider);
        } finally {
            cleanup.forEach(Entity::discard);
            w.setTimeOfDay(originalTimeOfDay);
            w.calculateAmbientDarkness();
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_drops_conversion")
    public void dropsWearConversionAndEntityNbt(TestContext c) throws Exception {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            var w = c.getWorld();
            var player = s.player();
            s.activate(ID);
            var mob = spawn(c, w, EntityType.ZOMBIE, cleanup);
            mob.damage(w.getDamageSources().generic(), 0);
            kit(c, mob);
            var helmet = mob.getEquippedStack(EquipmentSlot.HEAD);
            helmet.setDamage(helmet.getMaxDamage() - 1);
            c.assertTrue(mob.tryEquip(new ItemStack(Items.NETHERITE_HELMET)).isEmpty(), "Pickup cannot replace marked armor");
            c.assertTrue(mob.getEquippedStack(EquipmentSlot.HEAD) == helmet, "Worn armor retained");
            c.assertFalse(mob.tryEquip(new ItemStack(Items.DIAMOND_SWORD)).isEmpty(), "Ordinary weapon pickup works");
            mob.timeUntilRegen = 0;
            mob.damage(w.getDamageSources().playerAttack(player), 8);
            c.assertTrue(mob.getEquippedStack(EquipmentSlot.HEAD).isEmpty(), "Actual armor break");
            c.assertTrue(mob.getHealth() > 12, "Plain netherite armor really reduces damage");
            finish(w, mob);
            c.assertTrue(mob.getEquippedStack(EquipmentSlot.HEAD).isEmpty(), "Broken armor never regenerates");
            c.assertFalse(mob.tryEquip(new ItemStack(Items.IRON_HELMET)).isEmpty(), "Empty slot takes normal armor");
            var saved = new NbtCompound();
            mob.saveNbt(saved);
            var uuid = mob.getUuid();
            mob.discard();
            var loaded = (MobEntity) EntityType.loadEntityWithPassengers(saved, w, e -> e);
            cleanup.add(loaded);
            c.assertTrue(w.tryLoadEntity(loaded), "Load via vanilla load entry point");
            finish(w, loaded);
            c.assertEquals(uuid, loaded.getUuid(), "Same UUID");
            c.assertTrue(loaded.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.IRON_HELMET), "Load never grants fresh kit");
            c.assertTrue(NetheriteMobsChallenge.isIssued(loaded.getEquippedStack(EquipmentSlot.CHEST)), "Origin survives entity NBT");
            var converted = loaded.convertTo(EntityType.DROWNED, true);
            cleanup.add(converted);
            finish(w, converted);
            c.assertTrue(NetheriteMobsChallenge.isIssued(converted.getEquippedStack(EquipmentSlot.CHEST)), "Conversion retains origin while active");
            c.assertTrue(converted.dropStack(converted.getEquippedStack(EquipmentSlot.CHEST).copy()) == null, "Marked replacement drop denied");
            var ordinary = converted.dropStack(new ItemStack(Items.ROTTEN_FLESH));
            cleanup.add(ordinary);
            c.assertTrue(ordinary != null, "Ordinary loot positive control");
            for (var slot : EquipmentSlot.values()) converted.setEquipmentDropChance(slot, 2);
            converted.equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
            var looting = new ItemStack(Items.NETHERITE_SWORD);
            looting.addEnchantment(w.getRegistryManager().get(RegistryKeys.ENCHANTMENT).getEntry(Enchantments.LOOTING).orElseThrow(), 3);
            player.equipStack(EquipmentSlot.MAINHAND, looting);
            converted.timeUntilRegen = 0;
            converted.damage(w.getDamageSources().playerAttack(player), 10000);
            c.assertFalse(converted.isAlive(), "Actual Looting III death");
            var drops = w.getEntitiesByClass(ItemEntity.class, converted.getBoundingBox().expand(3), e -> true);
            cleanup.addAll(drops);
            c.assertTrue(drops.stream().noneMatch(e -> NetheriteMobsChallenge.isIssued(e.getStack())), "No marked death loot");
            c.assertTrue(drops.stream().anyMatch(e -> e.getStack().isOf(Items.DIAMOND_SWORD)), "Normal guaranteed weapon drops");
            s.activate("no_sprint");
            var fresh = spawn(c, w, EntityType.COW, cleanup);
            finish(w, fresh);
            c.assertTrue(fresh.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "No grants after ending");
            s.activate(ID);
            // A saved pending birth cannot issue armor after its challenge has ended.
            var pending = spawn(c, w, EntityType.COW, cleanup);
            var pendingNbt = new NbtCompound();
            pending.saveNbt(pendingNbt);
            pending.discard();
            s.activate("no_sprint");
            var pendingLoaded = (MobEntity) EntityType.loadEntityWithPassengers(pendingNbt, w, e -> e);
            cleanup.add(pendingLoaded);
            c.assertTrue(w.tryLoadEntity(pendingLoaded), "Load unfinished birth");
            finish(w, pendingLoaded);
            noIssuedArmor(c, pendingLoaded);
            // Existing mobs from saves predating this mod have no birth marker either.
            var legacy = EntityType.COW.create(w);
            var legacyNbt = new NbtCompound();
            legacy.saveNbt(legacyNbt);
            legacyNbt.remove("cursecycle:mob_birth_recorded");
            legacyNbt.remove("cursecycle:netherite_armor_pending");
            s.activate(ID);
            var legacyLoaded = (MobEntity) EntityType.loadEntityWithPassengers(legacyNbt, w, e -> e);
            cleanup.add(legacyLoaded);
            c.assertTrue(w.tryLoadEntity(legacyLoaded), "Load legacy saved mob during active challenge");
            finish(w, legacyLoaded);
            c.assertTrue(legacyLoaded.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Legacy save never becomes a new spawn");
            var curing = spawn(c, w, EntityType.ZOMBIE_VILLAGER, cleanup);
            finish(w, curing);
            curing.setCustomName(net.minecraft.text.Text.literal("netherite-cure-test"));
            var cure = net.minecraft.entity.mob.ZombieVillagerEntity.class.getDeclaredMethod("finishConversion", ServerWorld.class);
            cure.setAccessible(true);
            cure.invoke(curing, w);
            var cured = w.getEntitiesByType(EntityType.VILLAGER,
                    e -> e.hasCustomName() && e.getCustomName().getString().equals("netherite-cure-test"));
            c.assertEquals(1, cured.size(), "Real cure creates one villager");
            cleanup.addAll(cured);
            finish(w, cured.getFirst());
            kit(c, cured.getFirst());
            s.activate("no_sprint");
            noIssuedArmor(c, cured.getFirst());
            s.activate(ID);
            var slime = spawn(c, w, EntityType.SLIME, cleanup);
            slime.setSize(4, true);
            finish(w, slime);
            slime.setHealth(0);
            slime.remove(Entity.RemovalReason.KILLED);
            var children = w.getEntitiesByType(EntityType.SLIME, e -> e.isAlive() && e != slime);
            c.assertFalse(children.isEmpty(), "Actual slime split");
            cleanup.addAll(children);
            for (var child : children) { finish(w, child); kit(c, child); }
        } finally { cleanup.stream().filter(Objects::nonNull).forEach(Entity::discard); }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_global_lifecycle")
    public void globalLifecyclePersistenceAndCommands(TestContext c) throws Exception {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            var w = c.getWorld();
            var server = w.getServer();
            var player = s.player();
            s.activate("double_challenge:netherite_mobs,no_sprint");
            for (var mode : GameMode.values()) {
                player.changeGameMode(mode);
                var mob = spawn(c, w, EntityType.COW, cleanup);
                finish(w, mob);
                kit(c, mob);
                c.assertTrue(player.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Players never outfitted");
            }
            player.changeGameMode(GameMode.SURVIVAL);
            player.setSprinting(true);
            c.assertFalse(player.isSprinting(), "Double companion works");
            var late = s.player();
            player.setHealth(0);
            player = s.respawn(player, false);
            for (var dimension : List.of(World.NETHER, World.END, World.OVERWORLD)) {
                player.teleport(server.getWorld(dimension), .5, 80, .5, 0, 0);
                player.onTeleportationDone();
                var mob = spawn(c, server.getWorld(dimension), EntityType.COW, cleanup);
                finish(server.getWorld(dimension), mob);
                kit(c, mob);
            }
            server.getPlayerManager().remove(late);
            late = s.player(late.getUuid());
            server.getPlayerManager().remove(late);
            var persistence = server.getOverworld().getPersistentStateManager();
            persistence.save();
            var disk = persistence.readNbt(CurseCycleState.STATE_KEY, null, SharedConstants.getGameVersion().getSaveVersion().getId());
            var restored = CurseCycleState.createFromNbt(disk.getCompound("data"), w.getRegistryManager());
            persistence.set(CurseCycleState.STATE_KEY, restored);
            c.assertTrue(NetheriteMobsChallenge.active(w), "Disk restores active GLOBAL rule");
            var mob = spawn(c, w, EntityType.COW, cleanup);
            finish(w, mob);
            kit(c, mob);
            CycleManager.activateChallenge(server, restored, "no_sprint");
            persistence.save();
            disk = persistence.readNbt(CurseCycleState.STATE_KEY, null, SharedConstants.getGameVersion().getSaveVersion().getId());
            restored = CurseCycleState.createFromNbt(disk.getCompound("data"), w.getRegistryManager());
            persistence.set(CurseCycleState.STATE_KEY, restored);
            c.assertFalse(NetheriteMobsChallenge.active(w), "Offline ending persists");
            noIssuedArmor(c, mob);
            restored.getPersonalActiveChallenges().put(player.getUuid(), new ArrayList<>(List.of(ID)));
            c.assertFalse(NetheriteMobsChallenge.active(w), "PERSONAL ID cannot enable GLOBAL world rule");
            for (var command : List.of("fdc list", "fdc activate netherite_mobs", "fdc active"))
                c.assertTrue(server.getCommandManager().getDispatcher().execute(command, server.getCommandSource().withLevel(2)) > 0, "Command " + command);
            var challenge = ChallengeRegistry.get(ID);
            try {
                challenge.setEnabled(false);
                var disabled = spawn(c, w, EntityType.COW, cleanup);
                finish(w, disabled);
                c.assertTrue(disabled.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Disabled gate");
            } finally { challenge.setEnabled(true); }
        } finally { cleanup.forEach(Entity::discard); }
        c.waitAndRun(5, c::complete);
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_mobs_empty_birth")
    public void repeatedActivationsRemoveArmorWhenRuleEnds(TestContext c) {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            var w = c.getWorld();
            var before = spawn(c, w, EntityType.COW, cleanup);
            s.activate("no_sprint");
            finish(w, before);
            c.assertTrue(before.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Inactive birth stays vanilla");
            s.activate(ID);
            var pending = spawn(c, w, EntityType.COW, cleanup);
            s.activate("no_sprint");
            finish(w, pending);
            noIssuedArmor(c, pending);
            pending.discard(); before.discard();
            var first = s.player();
            var second = s.player();
            first.getInventory().setStack(0, new ItemStack(Items.DIAMOND, 17));
            first.setHealth(17);
            for (int cycle = 0; cycle < 32; cycle++) {
                long serial = s.state.getActivationSerial();
                s.activate("double_challenge:netherite_mobs,netherite_mobs");
                c.assertTrue(s.state.getActivationSerial() > serial, "Fresh activation serial");
                var mob = spawn(c, w, EntityType.COW, cleanup);
                finish(w, mob);
                kit(c, mob);
                var chest = mob.getEquippedStack(EquipmentSlot.CHEST);
                chest.setDamage(13);
                mob.equipStack(EquipmentSlot.FEET, ItemStack.EMPTY);
                s.activate(ID); // Same ID must not refill an already completed birth.
                finish(w, mob);
                c.assertTrue(mob.getEquippedStack(EquipmentSlot.CHEST) == chest, "Same item after reactivation");
                c.assertEquals(13, chest.getDamage(), "No reactivation repair");
                c.assertTrue(mob.getEquippedStack(EquipmentSlot.FEET).isEmpty(), "No replacement for lost piece");
                s.activate("double_challenge:netherite_mobs,no_sprint");
                for (var player : List.of(first, second)) {
                    player.setSprinting(true);
                    c.assertFalse(player.isSprinting(), "Both players retain no_sprint");
                }
                s.activate("no_sprint");
                finish(w, mob);
                noIssuedArmor(c, mob);
                c.assertTrue(mob.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Ending removes issued gear");
                c.assertTrue(mob.dropStack(chest.copy()) == null, "Ending preserves no-drop");
                var fresh = spawn(c, w, EntityType.COW, cleanup);
                finish(w, fresh);
                c.assertTrue(fresh.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "No grants after ending");
                first.setSprinting(true);
                c.assertFalse(first.isSprinting(), "Companion survives netherite ending");
                s.activate("double_challenge:netherite_mobs,no_sprint");
                s.activate(ID);
                first.setSprinting(true);
                c.assertTrue(first.isSprinting(), "Removing companion restores sprint");
                first.setSprinting(false);
                c.assertTrue(NetheriteMobsChallenge.active(w), "World rule survives companion ending");
                c.assertEquals(17F, first.getHealth(), "Foreign HP preserved");
                c.assertEquals(17, first.getInventory().getStack(0).getCount(), "Foreign items preserved");
                mob.discard(); fresh.discard();
            }
            c.assertTrue(s.state.getChallengeData().isEmpty(), "No own activation state or growing cache");
        } finally { cleanup.forEach(Entity::discard); }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_mobs")
    public void dimensionTransferRejectedBirthAndConversionBeforeTick(TestContext c) {
        var cleanup = new ArrayList<Entity>();
        var w = c.getWorld();
        long originalTimeOfDay = w.getTimeOfDay();
        try (var s = new ChallengeScenario(c)) {
            w.setTimeOfDay(18000);
            w.calculateAmbientDarkness();
            var legacy = spawn(c, w, EntityType.COW, cleanup);
            finish(w, legacy);
            s.activate(ID);
            // A duplicate UUID is rejected by vanilla. A rejected spawn must not become eligible.
            var rejected = EntityType.COW.create(w);
            rejected.setUuid(legacy.getUuid());
            cleanup.add(rejected);
            c.assertFalse(w.spawnEntity(rejected), "Duplicate UUID rejected");
            var rejectedNbt = new NbtCompound(); rejected.saveNbt(rejectedNbt);
            c.assertFalse(rejectedNbt.getBoolean("cursecycle:mob_birth_recorded"), "Rejected birth not recorded");
            c.assertFalse(rejectedNbt.getBoolean("cursecycle:netherite_armor_pending"), "Rejected birth has no entitlement");
            var issued = spawn(c, w, EntityType.COW, cleanup);
            finish(w, issued);
            issued.getEquippedStack(EquipmentSlot.CHEST).setDamage(19);
            for (var dimension : List.of(World.NETHER, World.END, World.OVERWORLD)) {
                var destination = w.getServer().getWorld(dimension);
                var target = new TeleportTarget(destination, new Vec3d(2.5, 80, 2.5), Vec3d.ZERO, 0, 0, TeleportTarget.NO_OP);
                var oldUuid = legacy.getUuid();
                legacy = (net.minecraft.entity.passive.CowEntity) legacy.teleportTo(target);
                c.assertTrue(legacy != null, "Real entity dimension transfer");
                cleanup.add(legacy);
                finish(destination, legacy);
                c.assertEquals(oldUuid, legacy.getUuid(), "Transfer keeps UUID");
                c.assertTrue(legacy.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Transfer is not new birth");
                issued = (net.minecraft.entity.passive.CowEntity) issued.teleportTo(target);
                c.assertTrue(issued != null, "Issued owner transfers");
                cleanup.add(issued);
                finish(destination, issued);
                var chest = issued.getEquippedStack(EquipmentSlot.CHEST);
                c.assertTrue(NetheriteMobsChallenge.isIssued(chest), "Origin survives dimension NBT copy");
                c.assertEquals(19, chest.getDamage(), "Transfer never repairs armor");
            }
            var source = spawn(c, w, EntityType.ZOMBIE, cleanup);
            s.activate("no_sprint");
            // HEAD convertTo must complete the pending source before vanilla copies its equipment.
            var converted = source.convertTo(EntityType.DROWNED, true);
            cleanup.add(converted);
            finish(w, converted);
            noIssuedArmor(c, converted);
            c.assertTrue(source.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Conversion moves, never clones");
            noIssuedArmor(c, issued);
            var next = converted.convertTo(EntityType.ZOMBIE, false);
            cleanup.add(next);
            finish(w, next);
            c.assertTrue(converted.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "False conversion clears source too");
            noIssuedArmor(c, next);
            s.activate(ID);
            var stand = new net.minecraft.entity.decoration.ArmorStandEntity(w, 2, 80, 2);
            cleanup.add(stand);
            c.assertTrue(w.spawnEntity(stand), "Non-mob spawn succeeds");
            w.tickEntity(stand);
            c.assertTrue(stand.getEquippedStack(EquipmentSlot.CHEST).isEmpty(), "Armor stand excluded");
            var foreign = stand.dropStack(new ItemStack(Items.IRON_CHESTPLATE));
            cleanup.add(foreign);
            c.assertTrue(foreign != null, "Non-mob ordinary drop preserved");
        } finally {
            cleanup.stream().filter(Objects::nonNull).forEach(Entity::discard);
            w.setTimeOfDay(originalTimeOfDay);
            w.calculateAmbientDarkness();
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_mobs")
    public void actualRaidWaveAndIndependentPlayerEffects(TestContext c) throws Exception {
        var cleanup = new ArrayList<Entity>();
        var raids = new ArrayList<Raid>();
        var w = c.getWorld();
        var difficulty = w.getDifficulty();
        boolean disabled = w.getGameRules().getBoolean(net.minecraft.world.GameRules.DISABLE_RAIDS);
        try (var s = new ChallengeScenario(c)) {
            w.getServer().setDifficulty(net.minecraft.world.Difficulty.NORMAL, true);
            w.getGameRules().get(net.minecraft.world.GameRules.DISABLE_RAIDS).set(false, w.getServer());
            var player = s.player();
            s.activate("double_challenge:netherite_mobs,no_block_breaking");
            c.assertTrue(player.hasStatusEffect(StatusEffects.MINING_FATIGUE), "Companion actually applies fatigue");
            var wave = Raid.class.getDeclaredMethod("spawnNextWave", BlockPos.class);
            wave.setAccessible(true);
            // Invoke the real wave builder without waiting for village search/countdown.
            // This is the spawn/equipment boundary, not a review of raid ownership or scheduling.
            for (int phase = 0; phase < 3; phase++) {
                var raid = new Raid(9000 + phase, w, c.getAbsolutePos(new BlockPos(2, 2, 2)));
                raids.add(raid);
                wave.invoke(raid, raid.getCenter());
                c.assertFalse(raid.getAllRaiders().isEmpty(), "Vanilla wave creates actual raiders");
                cleanup.addAll(raid.getAllRaiders());
                for (var raider : raid.getAllRaiders()) {
                    raider.setAiDisabled(true);
                    finish(w, raider);
                    if (phase == 1) {
                        for (var slot : ARMOR)
                            c.assertFalse(NetheriteMobsChallenge.isIssued(raider.getEquippedStack(slot)), "Ended rule leaves new raiders vanilla");
                    } else kit(c, raider);
                }
                if (phase == 0) {
                    s.activate("no_block_breaking");
                    c.assertTrue(player.hasStatusEffect(StatusEffects.MINING_FATIGUE), "Companion survives netherite ending");
                    for (var raider : raid.getAllRaiders()) noIssuedArmor(c, raider);
                } else if (phase == 1) {
                    s.activate("double_challenge:netherite_mobs,no_block_breaking");
                    s.activate(ID);
                    c.assertFalse(player.hasStatusEffect(StatusEffects.MINING_FATIGUE), "Ending companion removes its fatigue");
                    c.assertTrue(NetheriteMobsChallenge.active(w), "Netherite remains active");
                }
            }
            s.activate("double_challenge:netherite_mobs,armor_disabled");
            player.equipStack(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
            c.assertEquals(0, player.getArmor(), "armor_disabled still affects player");
            var cow = spawn(c, w, EntityType.COW, cleanup);
            finish(w, cow);
            kit(c, cow);
            c.assertTrue(cow.getArmor() > 0, "Player armor challenge never disables mob armor");
            c.assertFalse(cow.hasStatusEffect(StatusEffects.MINING_FATIGUE), "Player effect not copied to mob");
        } finally {
            raids.forEach(Raid::invalidate);
            cleanup.forEach(Entity::discard);
            w.getServer().setDifficulty(difficulty, true);
            w.getGameRules().get(net.minecraft.world.GameRules.DISABLE_RAIDS).set(disabled, w.getServer());
        }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_mobs_empty_cleanup")
    public void endingCleansAllWorldsAndPreservesForeignEquipment(TestContext c) {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            s.activate(ID);
            var mobs = new ArrayList<MobEntity>();
            for (var world : c.getWorld().getServer().getWorlds()) {
                var mob = spawn(c, world, EntityType.COW, cleanup);
                finish(world, mob);
                kit(c, mob);
                mob.equipStack(EquipmentSlot.HEAD, new ItemStack(Items.DIAMOND_HELMET));
                mob.equipStack(EquipmentSlot.MAINHAND, new ItemStack(Items.DIAMOND_SWORD));
                mobs.add(mob);
            }
            // A passenger with pending equipment must also be cancelled without waiting for a tick.
            var pending = spawn(c, c.getWorld(), EntityType.COW, cleanup);
            pending.startRiding(mobs.getFirst(), true);
            s.activate("no_sprint");
            for (var mob : mobs) {
                // Vanilla's entity lookup excludes births in chunks not yet tracked in other dimensions.
                var world = (ServerWorld) mob.getWorld();
                if (world == c.getWorld()) noIssuedArmor(c, mob);
                finish(world, mob);
                noIssuedArmor(c, mob);
                c.assertTrue(mob.getEquippedStack(EquipmentSlot.HEAD).isOf(Items.DIAMOND_HELMET), "Foreign armor survives");
                c.assertTrue(mob.getMainHandStack().isOf(Items.DIAMOND_SWORD), "Weapon survives");
            }
            s.activate(ID);
            finish(c.getWorld(), pending);
            noIssuedArmor(c, pending);
            // Disabling via config uses the schedule reconciliation even without online players.
            var disabled = spawn(c, c.getWorld(), EntityType.COW, cleanup);
            finish(c.getWorld(), disabled);
            var challenge = ChallengeRegistry.get(ID);
            try {
                challenge.setEnabled(false);
                CycleManager.updateSchedule(c.getWorld().getServer(), CurseCycleMod.getConfig());
                noIssuedArmor(c, disabled);
            } finally { challenge.setEnabled(true); }
        } finally { cleanup.forEach(Entity::discard); }
        c.complete();
    }

    @GameTest(templateName = EMPTY_STRUCTURE, batchId = "netherite_persistence")
    public void savedArmorExpiresAcrossEndingAndReactivation(TestContext c) {
        var cleanup = new ArrayList<Entity>();
        try (var s = new ChallengeScenario(c)) {
            var w = c.getWorld();
            s.activate(ID);
            var mob = spawn(c, w, EntityType.COW, cleanup);
            finish(w, mob);
            // Upgrade a marked enchanted helmet from a save made by the previous implementation.
            var legacyHelmet = mob.getEquippedStack(EquipmentSlot.HEAD);
            var legacyData = new NbtCompound();
            legacyData.putBoolean(NetheriteMobsChallenge.ITEM_MARKER, true);
            legacyHelmet.set(DataComponentTypes.CUSTOM_DATA, NbtComponent.of(legacyData));
            legacyHelmet.addEnchantment(w.getRegistryManager().get(RegistryKeys.ENCHANTMENT)
                    .getEntry(Enchantments.PROTECTION).orElseThrow(), 4);
            var saved = new NbtCompound();
            mob.saveNbt(saved);
            mob.discard();
            // Simulate disk roundtrip of both world state and entity NBT while still active.
            var persistence = w.getPersistentStateManager();
            var stateNbt = s.state.writeNbt(new NbtCompound(), w.getRegistryManager());
            var restored = CurseCycleState.createFromNbt(stateNbt, w.getRegistryManager());
            persistence.set(CurseCycleState.STATE_KEY, restored);
            var sameSession = (MobEntity) EntityType.loadEntityWithPassengers(saved, w, e -> e);
            cleanup.add(sameSession);
            c.assertTrue(w.tryLoadEntity(sameSession), "Reload active entity");
            finish(w, sameSession);
            kit(c, sameSession);
            sameSession.saveNbt(saved); // Persist the migrated legacy helmet's interval marker.
            sameSession.discard();
            CycleManager.activateChallenge(w.getServer(), restored, "no_sprint");
            var ended = (MobEntity) EntityType.loadEntityWithPassengers(saved, w, e -> e);
            cleanup.add(ended);
            c.assertTrue(w.tryLoadEntity(ended), "Reload after ending");
            noIssuedArmor(c, ended); // Removed during NBT load, before the first tick.
            ended.discard();
            CycleManager.activateChallenge(w.getServer(), restored, ID);
            var nextSession = (MobEntity) EntityType.loadEntityWithPassengers(saved, w, e -> e);
            cleanup.add(nextSession);
            c.assertTrue(w.tryLoadEntity(nextSession), "Reload during next netherite interval");
            finish(w, nextSession);
            noIssuedArmor(c, nextSession);
            // Pending equipment from a previous interval must not reappear either.
            var pending = spawn(c, w, EntityType.COW, cleanup);
            var pendingNbt = new NbtCompound();
            pending.saveNbt(pendingNbt);
            pending.discard();
            CycleManager.activateChallenge(w.getServer(), restored, "no_sprint");
            CycleManager.activateChallenge(w.getServer(), restored, ID);
            var oldPending = (MobEntity) EntityType.loadEntityWithPassengers(pendingNbt, w, e -> e);
            cleanup.add(oldPending);
            c.assertTrue(w.tryLoadEntity(oldPending), "Reload expired pending birth");
            finish(w, oldPending);
            noIssuedArmor(c, oldPending);
            var fresh = spawn(c, w, EntityType.COW, cleanup);
            finish(w, fresh);
            kit(c, fresh);
        } finally { cleanup.forEach(Entity::discard); }
        c.complete();
    }

    private static <T extends MobEntity> T spawn(TestContext c, ServerWorld w, EntityType<T> type, List<Entity> cleanup) {
        var mob = type.create(w);
        mob.refreshPositionAndAngles(c.getAbsolutePos(new BlockPos(2, 3, 2)), 0, 0);
        mob.setAiDisabled(true);
        c.assertTrue(w.spawnEntity(mob), "Spawn " + type);
        cleanup.add(mob);
        return mob;
    }

    private static void finish(ServerWorld w, Entity mob) {
        mob.setNoGravity(true);
        w.tickEntity(mob); // Actual transformed universal tick entry point, not a direct helper call.
    }

    private static void kit(TestContext c, MobEntity mob) {
        var items = List.of(Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS);
        for (int i = 0; i < ARMOR.size(); i++) {
            var slot = ARMOR.get(i);
            var stack = mob.getEquippedStack(slot);
            c.assertTrue(stack.isOf(items.get(i)), "Netherite " + slot + " on " + mob.getType());
            c.assertTrue(NetheriteMobsChallenge.isIssued(stack), "Origin " + slot);
            c.assertEquals(0, stack.getDamage(), "Full initial durability " + slot + " on " + mob.getType());
            c.assertFalse(stack.hasEnchantments(), "No enchantments " + slot);
        }
    }

    private static void noIssuedArmor(TestContext c, MobEntity mob) {
        for (var slot : ARMOR)
            c.assertFalse(NetheriteMobsChallenge.isIssued(mob.getEquippedStack(slot)), "No issued armor in " + slot);
    }
}
