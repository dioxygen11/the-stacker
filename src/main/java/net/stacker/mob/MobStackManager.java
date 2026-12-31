package net.stacker.mob;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.armadillo.Armadillo;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.animal.frog.Frog;
import net.minecraft.world.entity.animal.golem.AbstractGolem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class MobStackManager {
	public static final String NBT_KEY = "the_stacker";

	private static final int MERGE_INTERVAL_TICKS = 20;
	private static final int NATURAL_STACK_DELAY_TICKS = 20;
	private static final int MIN_COMBAT_RESTACK_DELAY_TICKS = 200;
	private static final int MAX_COMBAT_RESTACK_DELAY_TICKS = 220;
	private static final int MIN_STACK_STEP_TICKS = 7;
	private static final int MAX_STACK_STEP_TICKS = 25;
	private static final int MAX_SPAWN_FAILURES = 30;
	private static final int PER_PLAYER_COMBAT_CAP = 20;
	private static final int DEFAULT_COMBAT_CAP = 20;
	private static final double MERGE_RADIUS = 8.0D;
	private static final double UNSTACK_RADIUS = 3.0D;
	private static final double COMBAT_RADIUS = 10.0D;
	private static final double PLAYER_CAP_RADIUS = 18.0D;
	private static final double NAME_LOCK_RADIUS = 10.0D;
	private static final String STACKED_AT_TICK_KEY = "the_stacker_stacked_at";
	private static final String AGE_KEY = "Age";
	private static final String IN_LOVE_KEY = "InLove";
	private static final String ARMADILLO_SCUTE_TIME_KEY = "scute_time";
	private static final int ARMADILLO_SCUTE_MIN_TICKS = 6000;
	private static final int ARMADILLO_SCUTE_RANDOM_TICKS = 6000;

	private static final Set<UUID> INTERNAL_REMOVALS = ConcurrentHashMap.newKeySet();
	private static final Set<UUID> EFFECT_LOCKED = ConcurrentHashMap.newKeySet();
	private static final Map<UUID, Long> NATURAL_QUEUE_LOCKS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> COMBAT_LOCKS = new ConcurrentHashMap<>();
	private static final List<PendingCapture> PENDING_CAPTURES = new ArrayList<>();
	private static final List<PendingRelease> PENDING_RELEASES = new ArrayList<>();
	private static boolean updatingGeneratedName;

	private MobStackManager() {
	}

	private static final class PendingCapture {
		private final UUID leaderId;
		private final UUID mobId;
		private long tick;
		private int retries;

		private PendingCapture(UUID leaderId, UUID mobId, long tick) {
			this.leaderId = leaderId;
			this.mobId = mobId;
			this.tick = tick;
		}
	}

	private static final class PendingRelease {
		private final UUID leaderId;
		private final int targetVisible;
		private final boolean releaseAll;
		private final boolean copyEffects;
		private final boolean effectLock;
		private final boolean combatLock;
		private long nextTick;
		private int failures;

		private PendingRelease(UUID leaderId, int targetVisible, boolean releaseAll, boolean copyEffects, boolean effectLock, boolean combatLock, long nextTick) {
			this.leaderId = leaderId;
			this.targetVisible = targetVisible;
			this.releaseAll = releaseAll;
			this.copyEffects = copyEffects;
			this.effectLock = effectLock;
			this.combatLock = combatLock;
			this.nextTick = nextTick;
		}
	}

	public static void register() {
		ServerTickEvents.END_LEVEL_TICK.register(MobStackManager::tickLevel);
		AttackEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
			if (!level.isClientSide() && level instanceof ServerLevel serverLevel && entity instanceof Mob mob && player instanceof ServerPlayer serverPlayer) {
				onPlayerAttack(serverLevel, serverPlayer, mob);
			}
			return InteractionResult.PASS;
		});
		UseEntityCallback.EVENT.register((player, level, hand, entity, hitResult) -> {
			if (!level.isClientSide() && level instanceof ServerLevel serverLevel && entity instanceof Mob mob && player instanceof ServerPlayer serverPlayer) {
				return onPlayerInteract(serverLevel, serverPlayer, hand, mob);
			}
			return InteractionResult.PASS;
		});
	}

	public static void onEntityRemoved(Entity entity, RemovalReason reason) {
		if (!(entity instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) {
			return;
		}
		if (INTERNAL_REMOVALS.remove(mob.getUUID())) {
			return;
		}

		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group != null && !group.isEmpty()) {
			access(mob).theStacker$setStackGroup(null);
			clearGeneratedName(mob);
			if (reason == RemovalReason.KILLED) {
				replaceKilledLeader(level, mob, group);
			}
			return;
		}

		if (reason == RemovalReason.KILLED) {
			findNearbyLeader(level, mob).ifPresent(leader -> scheduleCombatActors(level, leader, DEFAULT_COMBAT_CAP, false, false));
		}
	}

	public static void onCustomNameChanged(Entity entity) {
		if (updatingGeneratedName || !(entity instanceof Mob mob) || mob.level().isClientSide()) {
			return;
		}
		StackedMobAccess access = access(mob);
		if (!mob.hasCustomName()) {
			return;
		}
		access.theStacker$setGeneratedStackName(false);

		MobStackGroup group = access.theStacker$getStackGroup();
		if (group != null && !group.isEmpty() && mob.level() instanceof ServerLevel level) {
			promoteHiddenMobAndDetachNamedLeader(level, mob, group);
		}
	}

	public static void onEffectAdded(Entity entity) {
		if (!(entity instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) {
			return;
		}
		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group != null && !group.isEmpty()) {
			releaseAll(level, mob, true, true);
		}
	}

	private static void tickLevel(ServerLevel level) {
		int tick = level.getServer().getTickCount();
		MobStackDebug.timing(level, tick, MERGE_INTERVAL_TICKS, NATURAL_STACK_DELAY_TICKS, MIN_COMBAT_RESTACK_DELAY_TICKS, MAX_COMBAT_RESTACK_DELAY_TICKS, MIN_STACK_STEP_TICKS, MAX_STACK_STEP_TICKS, PENDING_CAPTURES.size(), PENDING_RELEASES.size());
		processPendingCaptures(level, tick);
		processPendingReleases(level, tick);
		if (tick % MERGE_INTERVAL_TICKS != 0) {
			return;
		}

		List<? extends Mob> mobs = level.getEntities(EntityTypeTest.forClass(Mob.class), mob -> true);
		for (Mob mob : mobs) {
			if (mob.isRemoved()) {
				continue;
			}
			if (EFFECT_LOCKED.contains(mob.getUUID()) && mob.getActiveEffects().isEmpty()) {
				EFFECT_LOCKED.remove(mob.getUUID());
			}
			MobStackGroup group = access(mob).theStacker$getStackGroup();
			if (group != null && !group.isEmpty()) {
				advanceHiddenMobs(level, mob, group, tick);
				if (!canRemainStackLeader(mob)) {
					releaseAll(level, mob, false, false);
				} else {
					updateDisplayName(mob);
				}
			}
		}

		for (Mob leader : mobs) {
			if (leader.isRemoved() || !canMergeNow(leader, tick)) {
				continue;
			}
			mergeNearby(level, leader, tick);
		}
	}

	private static void mergeNearby(ServerLevel level, Mob leader, int tick) {
		AABB box = leader.getBoundingBox().inflate(MERGE_RADIUS);
		StackKey key = StackKey.of(leader);
		List<Mob> nearby = level.getEntities(EntityTypeTest.forClass(Mob.class), box, other -> other != leader && !other.isRemoved());
		for (Mob other : nearby) {
			if (other.isRemoved() || !canMergeNow(other, tick) || !key.equals(StackKey.of(other)) || leader.distanceToSqr(other) > MERGE_RADIUS * MERGE_RADIUS) {
				continue;
			}
			scheduleCapture(leader, other, tick);
		}
		updateDisplayName(leader);
	}

	private static void scheduleCapture(Mob leader, Mob mob, int tick) {
		int queuedForLeader = 0;
		for (PendingCapture pending : PENDING_CAPTURES) {
			if (pending.mobId.equals(mob.getUUID())) {
				return;
			}
			if (pending.leaderId.equals(leader.getUUID())) {
				queuedForLeader++;
			}
		}
		int delay = randomStepDelay(leader) + Math.min(queuedForLeader, 10) * randomStepDelay(leader);
		PENDING_CAPTURES.add(new PendingCapture(leader.getUUID(), mob.getUUID(), tick + delay));
		lockNaturalQueue(mob, tick + delay + NATURAL_STACK_DELAY_TICKS);
		MobStackDebug.event((ServerLevel) leader.level(), "natural queue " + MobStackDebug.mob(mob) + " -> " + MobStackDebug.mob(leader) + " in " + MobStackDebug.ticks(delay) + ", lock " + MobStackDebug.ticks(NATURAL_STACK_DELAY_TICKS));
	}

	private static void processPendingCaptures(ServerLevel level, int tick) {
		Iterator<PendingCapture> iterator = PENDING_CAPTURES.iterator();
		while (iterator.hasNext()) {
			PendingCapture pending = iterator.next();
			if (pending.tick > tick) {
				continue;
			}
			Entity leaderEntity = findEntity(level, pending.leaderId);
			Entity mobEntity = findEntity(level, pending.mobId);
			if (!(leaderEntity instanceof Mob leader) || !(mobEntity instanceof Mob mob)) {
				iterator.remove();
				continue;
			}
			if (leader.isRemoved() || mob.isRemoved() || !StackKey.of(leader).equals(StackKey.of(mob))) {
				iterator.remove();
				continue;
			}
			if (!canPendingCaptureNow(leader, tick) || !canPendingCaptureNow(mob, tick)) {
				pending.retries++;
				pending.tick = tick + 20;
				if (pending.retries > 20) {
					unlockNaturalQueue(mob);
					iterator.remove();
				}
				continue;
			}
			if (leader.distanceToSqr(mob) <= MERGE_RADIUS * MERGE_RADIUS) {
				unlockNaturalQueue(mob);
				iterator.remove();
				captureMob(level, leader, mob, true);
			} else {
				unlockNaturalQueue(mob);
				iterator.remove();
				MobStackDebug.event(level, "natural cancel too far " + MobStackDebug.mob(mob));
			}
		}
	}

	private static void captureMob(ServerLevel level, Mob leader, Mob mob, boolean smoke) {
		MobStackGroup leaderGroup = groupFor(leader);
		MobStackGroup mobGroup = access(mob).theStacker$getStackGroup();

		clearGeneratedName(mob);
		CompoundTag mobTag = saveMob(mob);
		if (mobTag == null) {
			return;
		}
		stampHiddenMob(mobTag, level.getServer().getTickCount());
		leaderGroup.add(mobTag);
		if (mobGroup != null) {
			leaderGroup.addAll(mobGroup.hiddenMobs());
			access(mob).theStacker$setStackGroup(null);
		}

		if (smoke) {
			spawnSmoke(level, mob);
		}
		INTERNAL_REMOVALS.add(mob.getUUID());
		mob.discard();
		updateDisplayName(leader);
		MobStackDebug.event(level, "stacked " + MobStackDebug.mob(mob) + " into " + MobStackDebug.mob(leader) + " total=" + leaderGroup.totalCount());
	}

	private static CompoundTag saveMob(Mob mob) {
		TagValueOutput output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, mob.registryAccess());
		if (!mob.save(output)) {
			return null;
		}
		CompoundTag tag = output.buildResult();
		tag.remove("UUID");
		tag.remove(NBT_KEY);
		return tag;
	}

	private static Mob spawnMob(ServerLevel level, CompoundTag sourceTag, Entity anchor, boolean copyAnchorEffects) {
		CompoundTag tag = sourceTag.copy();
		advanceHiddenMob(level, anchor, tag, level.getServer().getTickCount());
		tag.remove("UUID");
		tag.remove(STACKED_AT_TICK_KEY);
		Entity entity = EntityType.loadEntityRecursive(tag, level, EntitySpawnReason.LOAD, loaded -> loaded);
		if (!(entity instanceof Mob mob)) {
			return null;
		}
		Vec3 spawnPosition = findSpawnPosition(level, mob, anchor);
		if (spawnPosition == null) {
			return null;
		}
		mob.snapTo(spawnPosition.x(), spawnPosition.y(), spawnPosition.z(), anchor.getYRot(), anchor.getXRot());
		mob.setDeltaMovement(Vec3.ZERO);
		if (copyAnchorEffects && anchor instanceof Mob sourceMob) {
			for (MobEffectInstance effect : sourceMob.getActiveEffects()) {
				mob.addEffect(new MobEffectInstance(effect));
			}
		}
		if (!level.addFreshEntity(mob)) {
			return null;
		}
		return mob;
	}

	private static void advanceHiddenMobs(ServerLevel level, Mob leader, MobStackGroup group, int tick) {
		for (CompoundTag tag : group.hiddenMobs()) {
			advanceHiddenMob(level, leader, tag, tick);
		}
	}

	private static void advanceHiddenMob(ServerLevel level, Entity anchor, CompoundTag tag, int tick) {
		long stackedAt = tag.getLongOr(STACKED_AT_TICK_KEY, tick);
		int elapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, (long) tick - stackedAt));
		if (elapsed <= 0) {
			return;
		}

		if (tag.contains(AGE_KEY)) {
			int age = tag.getIntOr(AGE_KEY, 0);
			if (age < 0) {
				tag.putInt(AGE_KEY, Math.min(0, age + elapsed));
			} else if (age > 0) {
				tag.putInt(AGE_KEY, Math.max(0, age - elapsed));
			}
		}
		if (tag.contains(IN_LOVE_KEY)) {
			tag.putInt(IN_LOVE_KEY, Math.max(0, tag.getIntOr(IN_LOVE_KEY, 0) - elapsed));
		}

		stampHiddenMob(tag, tick);
	}


	private static int nextVirtualScuteTime(Entity anchor) {
		return ARMADILLO_SCUTE_MIN_TICKS + anchor.getRandom().nextInt(ARMADILLO_SCUTE_RANDOM_TICKS);
	}

	private static void stampHiddenMob(CompoundTag tag, int tick) {
		tag.putLong(STACKED_AT_TICK_KEY, tick);
	}

	private static Vec3 findSpawnPosition(ServerLevel level, Mob mob, Entity anchor) {
		double[] radii = {0.75D, 1.0D, 1.35D, 1.75D, 2.15D, 2.6D, UNSTACK_RADIUS};
		int[] yOffsets = {0, 1, -1, 2, -2, 3, -3, 4, 5, 6};
		double randomStart = anchor.getRandom().nextDouble() * Math.PI * 2.0D;

		Vec3 anchorPos = anchor.position();
		Vec3 direct = validateSpawnPosition(level, mob, anchor, anchor.getX(), anchor.getY(), anchor.getZ(), true);
		if (direct != null) {
			return direct;
		}

		for (double radius : radii) {
			int samples = Math.max(8, (int) Math.ceil(radius * 10.0D));
			for (int i = 0; i < samples; i++) {
				double angle = randomStart + (Math.PI * 2.0D * i / samples);
				double x = anchor.getX() + Math.cos(angle) * radius;
				double z = anchor.getZ() + Math.sin(angle) * radius;
				for (int yOffset : yOffsets) {
					Vec3 found = validateSpawnPosition(level, mob, anchor, x, Math.floor(anchor.getY()) + yOffset, z, true);
					if (found != null && found.distanceToSqr(anchorPos) <= UNSTACK_RADIUS * UNSTACK_RADIUS + 4.0D) {
						return found;
					}
				}
			}
		}

		for (double radius : radii) {
			int samples = Math.max(8, (int) Math.ceil(radius * 10.0D));
			for (int i = 0; i < samples; i++) {
				double angle = randomStart + (Math.PI * 2.0D * i / samples);
				double x = anchor.getX() + Math.cos(angle) * radius;
				double z = anchor.getZ() + Math.sin(angle) * radius;
				for (int yOffset : yOffsets) {
					Vec3 found = validateSpawnPosition(level, mob, anchor, x, Math.floor(anchor.getY()) + yOffset, z, false);
					if (found != null) {
						return found;
					}
				}
			}
		}

		MobStackDebug.event(level, "spawn fallback at leader block for " + MobStackDebug.mob(mob));
		return anchor.position();
	}

	private static Vec3 validateSpawnPosition(ServerLevel level, Mob mob, Entity anchor, double x, double y, double z, boolean requireCorridor) {
		if (Math.abs(y - anchor.getY()) > 6.0D) {
			return null;
		}
		mob.snapTo(x, y, z, anchor.getYRot(), anchor.getXRot());
		AABB box = mob.getBoundingBox();
		if (!level.noCollision(mob, box)) {
			return null;
		}

		BlockPos feet = BlockPos.containing(x, y, z);
		BlockState feetState = level.getBlockState(feet);
		BlockState headState = level.getBlockState(feet.above());
		if (!isSpawnPassable(level, feet, feetState) || !isSpawnPassable(level, feet.above(), headState)) {
			return null;
		}
		if (!isWaterSpawn(feetState, headState) && !level.loadedAndEntityCanStandOn(feet.below(), mob)) {
			return null;
		}
		if (requireCorridor && !hasCollisionCorridor(level, mob, anchor.position(), new Vec3(x, y, z))) {
			return null;
		}
		return new Vec3(x, y, z);
	}

	private static boolean isSpawnPassable(ServerLevel level, BlockPos pos, BlockState state) {
		return state.getCollisionShape(level, pos).isEmpty() || !state.getFluidState().isEmpty();
	}

	private static boolean isWaterSpawn(BlockState feetState, BlockState headState) {
		return !feetState.getFluidState().isEmpty() || !headState.getFluidState().isEmpty();
	}

	private static boolean hasCollisionCorridor(ServerLevel level, Mob mob, Vec3 from, Vec3 to) {
		int steps = Math.max(2, (int) Math.ceil(from.distanceTo(to) / 0.35D));
		for (int i = 1; i <= steps; i++) {
			double t = (double) i / (double) steps;
			double x = from.x() + (to.x() - from.x()) * t;
			double y = from.y() + (to.y() - from.y()) * t;
			double z = from.z() + (to.z() - from.z()) * t;
			mob.snapTo(x, y, z, mob.getYRot(), mob.getXRot());
			if (!level.noCollision(mob, mob.getBoundingBox())) {
				return false;
			}
		}
		return true;
	}

	private static void onPlayerAttack(ServerLevel level, ServerPlayer player, Mob target) {
		Mob leader = leaderFor(level, target);
		if (leader == null) {
			return;
		}
		MobStackGroup group = access(leader).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			return;
		}
		scheduleCombatActors(level, leader, combatCap(level, leader), false, false);
			lockCombatGroup(leader, group);
	}

	private static InteractionResult onPlayerInteract(ServerLevel level, ServerPlayer player, InteractionHand hand, Mob target) {
		Mob leader = leaderFor(level, target);
		if (leader == null) {
			return InteractionResult.PASS;
		}
		MobStackGroup group = access(leader).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			return InteractionResult.PASS;
		}

		ItemStack held = player.getItemInHand(hand);
		if (held.isEmpty()) {
			return InteractionResult.PASS;
		}

		if (held.getItem() == Items.LEAD && target == leader) {
			Mob spawned = releaseOne(level, leader, false, false, false);
			if (spawned instanceof net.minecraft.world.entity.Leashable leashable && leashable.canHaveALeashAttachedTo(player)) {
				leashable.setLeashedTo(player, true);
				if (!player.isCreative()) {
					held.shrink(1);
				}
				return InteractionResult.SUCCESS_SERVER;
			}
			return InteractionResult.PASS;
		}

		if (held.getItem() == Items.NAME_TAG) {
			return InteractionResult.PASS;
		}

		scheduleCombatActors(level, leader, combatCap(level, leader), false, false);
		lockCombatGroup(leader, group);
		return InteractionResult.PASS;
	}

	private static void scheduleCombatActors(ServerLevel level, Mob leader, int cap, boolean copyEffects, boolean effectLock) {
		MobStackGroup group = access(leader).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			return;
		}
		int visible = countVisibleCompatible(level, leader);
		if (visible < cap) {
			PENDING_RELEASES.add(new PendingRelease(leader.getUUID(), cap, false, copyEffects, effectLock, true, level.getServer().getTickCount()));
			MobStackDebug.event(level, "combat unstack queue " + MobStackDebug.mob(leader) + " visible=" + visible + "/" + cap);
		}
		lockVisibleCompatible(level, leader);
		updateDisplayName(leader);
	}

	private static void scheduleReleaseAll(ServerLevel level, Mob leader, boolean copyEffects, boolean effectLock) {
		MobStackGroup group = access(leader).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			return;
		}
		PENDING_RELEASES.add(new PendingRelease(leader.getUUID(), Integer.MAX_VALUE, true, copyEffects, effectLock, false, level.getServer().getTickCount()));
		MobStackDebug.event(level, "release-all queue " + MobStackDebug.mob(leader) + " hidden=" + group.hiddenCount());
	}

	private static void processPendingReleases(ServerLevel level, int tick) {
		Iterator<PendingRelease> iterator = PENDING_RELEASES.iterator();
		while (iterator.hasNext()) {
			PendingRelease pending = iterator.next();
			if (pending.nextTick > tick) {
				continue;
			}

			Entity leaderEntity = findEntity(level, pending.leaderId);
			if (!(leaderEntity instanceof Mob leader) || leader.isRemoved()) {
				iterator.remove();
				continue;
			}

			MobStackGroup group = access(leader).theStacker$getStackGroup();
			if (group == null || group.isEmpty()) {
				iterator.remove();
				continue;
			}

			int visible = countVisibleCompatible(level, leader);
			if (!pending.releaseAll && visible >= pending.targetVisible) {
				iterator.remove();
				continue;
			}

			Mob spawned = releaseOne(level, leader, pending.copyEffects, pending.effectLock, pending.combatLock);
			if (spawned == null) {
				pending.failures++;
				MobStackDebug.event(level, "unstack retry " + MobStackDebug.mob(leader) + " fail=" + pending.failures + "/" + MAX_SPAWN_FAILURES);
				if (pending.failures >= MAX_SPAWN_FAILURES) {
					iterator.remove();
				} else {
					pending.nextTick = tick + randomStepDelay(leader);
				}
				continue;
			}

			pending.failures = 0;
			MobStackDebug.event(level, "unstacked " + MobStackDebug.mob(spawned) + " from " + MobStackDebug.mob(leader));
			if (pending.effectLock) {
				EFFECT_LOCKED.add(leader.getUUID());
			}
			if (pending.releaseAll || countVisibleCompatible(level, leader) < pending.targetVisible) {
				pending.nextTick = tick + randomStepDelay(leader);
			} else {
				iterator.remove();
			}
		}
	}

	private static Mob releaseOne(ServerLevel level, Mob leader, boolean copyEffects, boolean effectLock, boolean combatLock) {
		MobStackGroup group = access(leader).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			return null;
		}
		CompoundTag tag = group.removeRandom(leader.getRandom());
		Mob spawned = spawnMob(level, tag, leader, copyEffects);
		if (spawned == null) {
			group.add(tag);
			return null;
		}
		if (spawned != null) {
			if (effectLock) {
				EFFECT_LOCKED.add(spawned.getUUID());
			}
			if (combatLock) {
				lockCombatEntity(spawned);
			} else {
				lockNaturalQueue(spawned, level.getServer().getTickCount() + NATURAL_STACK_DELAY_TICKS);
			}
		}
		if (group.isEmpty()) {
			access(leader).theStacker$setStackGroup(null);
			clearGeneratedName(leader);
		} else {
			updateDisplayName(leader);
		}
		return spawned;
	}

	private static void releaseAll(ServerLevel level, Mob leader, boolean copyEffects, boolean effectLock) {
		scheduleReleaseAll(level, leader, copyEffects, effectLock);
	}

	private static void replaceKilledLeader(ServerLevel level, Mob deadLeader, MobStackGroup oldGroup) {
		CompoundTag replacementTag = oldGroup.removeRandom(deadLeader.getRandom());
		if (replacementTag == null) {
			return;
		}
		Mob replacement = spawnMob(level, replacementTag, deadLeader, false);
		if (replacement == null) {
			return;
		}
		if (!oldGroup.isEmpty()) {
			access(replacement).theStacker$setStackGroup(oldGroup);
			scheduleCombatActors(level, replacement, DEFAULT_COMBAT_CAP, false, false);
			updateDisplayName(replacement);
		}
	}

	private static void promoteHiddenMobAndDetachNamedLeader(ServerLevel level, Mob namedLeader, MobStackGroup group) {
		CompoundTag replacementTag = group.removeRandom(namedLeader.getRandom());
		access(namedLeader).theStacker$setStackGroup(null);
		access(namedLeader).theStacker$setGeneratedStackName(false);
		if (replacementTag == null) {
			return;
		}
		Mob replacement = spawnMob(level, replacementTag, namedLeader, false);
		if (replacement != null && !group.isEmpty()) {
			access(replacement).theStacker$setStackGroup(group);
			updateDisplayName(replacement);
		}
	}

	private static java.util.Optional<Mob> findNearbyLeader(ServerLevel level, Mob mob) {
		StackKey key = StackKey.of(mob);
		AABB box = mob.getBoundingBox().inflate(NAME_LOCK_RADIUS);
		return level.getEntities(EntityTypeTest.forClass(Mob.class), box, other -> other != mob && !other.isRemoved())
			.stream()
			.filter(other -> key.equals(StackKey.of(other)))
			.filter(other -> access(other).theStacker$getStackGroup() != null)
			.findFirst();
	}

	private static Mob leaderFor(ServerLevel level, Mob target) {
		if (access(target).theStacker$getStackGroup() != null) {
			return target;
		}
		return findNearbyLeader(level, target).orElse(null);
	}

	private static int countVisibleCompatible(ServerLevel level, Mob leader) {
		StackKey key = StackKey.of(leader);
		AABB box = leader.getBoundingBox().inflate(COMBAT_RADIUS);
		return level.getEntities(EntityTypeTest.forClass(Mob.class), box, mob -> !mob.isRemoved() && key.equals(StackKey.of(mob))).size();
	}

	private static int combatCap(ServerLevel level, Mob leader) {
		int players = level.getPlayers(player -> player.distanceToSqr(leader) <= PLAYER_CAP_RADIUS * PLAYER_CAP_RADIUS).size();
		return Math.max(DEFAULT_COMBAT_CAP, players * PER_PLAYER_COMBAT_CAP);
	}

	private static boolean canRemainStackLeader(Mob mob) {
		if (!mob.isAlive() || mob.isRemoved() || hasRealCustomName(mob) || EFFECT_LOCKED.contains(mob.getUUID())) {
			return false;
		}
		if (mob instanceof TamableAnimal tamable && tamable.isTame()) {
			return false;
		}
		if (mob instanceof AbstractVillager || mob instanceof ZombieVillager || mob instanceof Bee || mob instanceof Frog || mob instanceof AbstractHorse || mob instanceof Slime || mob instanceof WitherBoss || mob instanceof Warden || mob instanceof Armadillo) {
			return false;
		}
		return true;
	}

	private static boolean canMergeNow(Mob mob, int tick) {
		if (!canRemainStackLeader(mob) || isNaturalQueued(mob, tick) || isCombatLocked(mob, tick)) {
			return false;
		}
		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group != null && group.lockedUntilTick() > tick) {
			return false;
		}
		if (mob.getTarget() != null) {
			return false;
		}
		int lastHurtTick = mob.getLastHurtByMobTimestamp();
		return lastHurtTick <= 0 || lastHurtTick + MIN_COMBAT_RESTACK_DELAY_TICKS <= tick;
	}

	private static boolean canPendingCaptureNow(Mob mob, int tick) {
		if (!canRemainStackLeader(mob) || isCombatLocked(mob, tick)) {
			return false;
		}
		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group != null && group.lockedUntilTick() > tick) {
			return false;
		}
		if (mob.getTarget() != null) {
			return false;
		}
		int lastHurtTick = mob.getLastHurtByMobTimestamp();
		return lastHurtTick <= 0 || lastHurtTick + MIN_COMBAT_RESTACK_DELAY_TICKS <= tick;
	}

	private static boolean hasRealCustomName(Mob mob) {
		return mob.hasCustomName() && !access(mob).theStacker$hasGeneratedStackName();
	}

	private static MobStackGroup groupFor(Mob mob) {
		StackedMobAccess access = access(mob);
		MobStackGroup group = access.theStacker$getStackGroup();
		if (group == null) {
			group = new MobStackGroup();
			access.theStacker$setStackGroup(group);
		}
		return group;
	}

	private static void lockCombatGroup(Mob leader, MobStackGroup group) {
		int delay = randomCombatRestackDelay(leader);
		group.lockUntil(leader.level().getServer().getTickCount() + delay);
		MobStackDebug.event((ServerLevel) leader.level(), "combat restack lock " + MobStackDebug.mob(leader) + " for " + MobStackDebug.ticks(delay));
	}

	private static void lockCombatEntity(Mob mob) {
		COMBAT_LOCKS.put(mob.getUUID(), (long) mob.level().getServer().getTickCount() + randomCombatRestackDelay(mob));
	}

	private static void lockNaturalQueue(Mob mob, long tick) {
		NATURAL_QUEUE_LOCKS.put(mob.getUUID(), tick);
	}

	private static void unlockNaturalQueue(Mob mob) {
		NATURAL_QUEUE_LOCKS.remove(mob.getUUID());
	}

	private static boolean isNaturalQueued(Mob mob, int tick) {
		return isLocked(NATURAL_QUEUE_LOCKS, mob, tick);
	}

	private static boolean isCombatLocked(Mob mob, int tick) {
		return isLocked(COMBAT_LOCKS, mob, tick);
	}

	private static boolean isLocked(Map<UUID, Long> locks, Mob mob, int tick) {
		Long lockedUntil = locks.get(mob.getUUID());
		if (lockedUntil == null) {
			return false;
		}
		if (lockedUntil <= tick) {
			locks.remove(mob.getUUID());
			return false;
		}
		return true;
	}

	private static void lockVisibleCompatible(ServerLevel level, Mob leader) {
		StackKey key = StackKey.of(leader);
		AABB box = leader.getBoundingBox().inflate(COMBAT_RADIUS);
		for (Mob mob : level.getEntities(EntityTypeTest.forClass(Mob.class), box, other -> !other.isRemoved() && key.equals(StackKey.of(other)))) {
			lockCombatEntity(mob);
		}
	}

	private static int randomCombatRestackDelay(Mob mob) {
		return MIN_COMBAT_RESTACK_DELAY_TICKS + mob.getRandom().nextInt(MAX_COMBAT_RESTACK_DELAY_TICKS - MIN_COMBAT_RESTACK_DELAY_TICKS + 1);
	}

	private static int randomStepDelay(Mob mob) {
		return MIN_STACK_STEP_TICKS + mob.getRandom().nextInt(MAX_STACK_STEP_TICKS - MIN_STACK_STEP_TICKS + 1);
	}

	private static Entity findEntity(ServerLevel level, UUID uuid) {
		for (Entity entity : level.getAllEntities()) {
			if (entity.getUUID().equals(uuid)) {
				return entity;
			}
		}
		return null;
	}

	private static void updateDisplayName(Mob mob) {
		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			clearGeneratedName(mob);
			return;
		}

		ChatFormatting color = stackColor(mob);
		Component name = Component.literal("")
				.append(mob.getType().getDescription()).withStyle(color)
				.append(Component.literal(" x" + group.totalCount())
						.withStyle(ChatFormatting.GOLD,ChatFormatting.BOLD,ChatFormatting.ITALIC));
		updatingGeneratedName = true;
		try {
			access(mob).theStacker$setGeneratedStackName(true);
			mob.setCustomName(name);
			mob.setCustomNameVisible(true);
		} finally {
			updatingGeneratedName = false;
		}
	}

	private static void clearGeneratedName(Mob mob) {
		if (!access(mob).theStacker$hasGeneratedStackName()) {
			return;
		}
		updatingGeneratedName = true;
		try {
			access(mob).theStacker$setGeneratedStackName(false);
			mob.setCustomName(null);
			mob.setCustomNameVisible(false);
		} finally {
			updatingGeneratedName = false;
		}
	}

	private static ChatFormatting stackColor(Mob mob) {
		MobCategory category = mob.getType().getCategory();
		if (category == MobCategory.MONSTER) {
			return ChatFormatting.RED;
		}
		if (category == MobCategory.MISC || mob instanceof AbstractGolem) {
			return ChatFormatting.YELLOW;
		}
		return ChatFormatting.GREEN;
	}

	private static void spawnSmoke(ServerLevel level, Mob mob) {
		level.sendParticles(ParticleTypes.POOF, mob.getX(), mob.getY(0.5D), mob.getZ(), 8, 0.25D, 0.25D, 0.25D, 0.02D);
	}

	private static StackedMobAccess access(Mob mob) {
		return (StackedMobAccess) mob;
	}
}
