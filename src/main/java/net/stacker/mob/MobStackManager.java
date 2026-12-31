package net.stacker.mob;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.brigadier.Command;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.animal.AbstractGolem;
import net.minecraft.world.entity.animal.Chicken;
import net.minecraft.world.entity.animal.Cow;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class MobStackManager {
	public static final String NBT_KEY = "the_stacker";
	public static final String STACK_ID_KEY = "the_stacker_id";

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
	// เพิ่ม constants ใน class
	private static final String SHEARED_KEY = "Sheared";
	private static final int SHEEP_REGROW_MIN_TICKS = 1200;   // ~1 นาที
	private static final int SHEEP_REGROW_RANDOM_TICKS = 1200; // random เพิ่มอีกสูงสุด 1 นาที
	private static final String SHEARED_AT_KEY = "the_stacker_sheared_at";

	private static final Set<UUID> INTERNAL_REMOVALS = ConcurrentHashMap.newKeySet();
	private static final Set<UUID> EFFECT_LOCKED = ConcurrentHashMap.newKeySet();
	private static final Map<UUID, Long> NATURAL_QUEUE_LOCKS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> COMBAT_LOCKS = new ConcurrentHashMap<>();
	private static final List<PendingCapture> PENDING_CAPTURES = new ArrayList<>();
	private static final List<PendingRelease> PENDING_RELEASES = new ArrayList<>();
	private static final List<PendingLeaderReplacement> PENDING_LEADER_REPLACEMENTS = new ArrayList<>();
	private static final Set<ResourceKey<Level>> STARTUP_CLEANED_LEVELS = ConcurrentHashMap.newKeySet();
	private static boolean updatingGeneratedName;

	private MobStackManager() {
	}

	private static final class PendingCapture {
		private final UUID leaderId;
		private final UUID mobId;
		private final int leaderEntityId;
		private final int mobEntityId;
		private long tick;
		private int retries;

		private PendingCapture(Mob leader, Mob mob, long tick) {
			this.leaderEntityId = leader.getId();
			this.mobEntityId = mob.getId();
			this.leaderId = leader.getUUID();
			this.mobId = mob.getUUID();
			this.tick = tick;
		}
	}

	private static final class PendingRelease {
		private final UUID leaderId;
		private final int leaderEntityId;
		private final int targetVisible;
		private final boolean releaseAll;
		private final boolean copyEffects;
		private final boolean effectLock;
		private final boolean combatLock;
		private long nextTick;
		private int failures;

		private PendingRelease(Mob leader, int targetVisible, boolean releaseAll, boolean copyEffects, boolean effectLock, boolean combatLock, long nextTick) {
			this.leaderId = leader.getUUID();
			this.leaderEntityId = leader.getId();
			this.targetVisible = targetVisible;
			this.releaseAll = releaseAll;
			this.copyEffects = copyEffects;
			this.effectLock = effectLock;
			this.combatLock = combatLock;
			this.nextTick = nextTick;
		}
	}

	private static final class PendingLeaderReplacement {
		private final ServerLevel level;
		private final Mob anchor;
		private final MobStackGroup group;
		private long nextTick;
		private int failures;

		private PendingLeaderReplacement(ServerLevel level, Mob anchor, MobStackGroup group, long nextTick) {
			this.level = level;
			this.anchor = anchor;
			this.group = group;
			this.nextTick = nextTick;
		}
	}

	public static void register() {
		ServerLifecycleEvents.SERVER_STARTING.register(server -> STARTUP_CLEANED_LEVELS.clear());
		ServerTickEvents.END_WORLD_TICK.register(MobStackManager::tickLevel);
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> dispatcher.register(
				Commands.literal("stack")
						.requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
						.then(Commands.literal("cleanup")
								.executes(context -> cleanupCommand(context.getSource())))));
		ServerLivingEntityEvents.AFTER_DEATH.register((entity, damageSource) -> {
			if (entity instanceof Mob mob) {
				onEntityRemoved(mob, RemovalReason.KILLED);
			}
		});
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

		MobStackGroup group = stackGroup(mob);
		if (group != null && !group.isEmpty()) {
			if (reason == RemovalReason.KILLED) {
				removeStackGroup(mob);
				access(mob).theStacker$setGeneratedStackName(false);
				scheduleKilledLeaderReplacement(level, mob, group);
			} else if (reason == RemovalReason.DISCARDED) {
				persistStackGroup(mob);
				access(mob).theStacker$setStackGroup(null);
			} else if (reason.shouldDestroy()) {
				removeStackGroup(mob);
				clearGeneratedName(mob);
			} else {
				persistStackGroup(mob);
				access(mob).theStacker$setStackGroup(null);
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

		MobStackGroup group = stackGroup(mob);
		if (group != null && !group.isEmpty() && mob.level() instanceof ServerLevel level) {
			promoteHiddenMobAndDetachNamedLeader(level, mob, group);
		}
	}

	public static void onEffectAdded(Entity entity) {
		if (!(entity instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)) {
			return;
		}
		MobStackGroup group = stackGroup(mob);
		if (group != null && !group.isEmpty()) {
			releaseAll(level, mob, true, true);
		}
	}

	private static void tickLevel(ServerLevel level) {
		int tick = level.getServer().getTickCount();
		MobStackDebug.timing(level, tick, MERGE_INTERVAL_TICKS, NATURAL_STACK_DELAY_TICKS, MIN_COMBAT_RESTACK_DELAY_TICKS, MAX_COMBAT_RESTACK_DELAY_TICKS, MIN_STACK_STEP_TICKS, MAX_STACK_STEP_TICKS, PENDING_CAPTURES.size(), PENDING_RELEASES.size());
		processPendingCaptures(level, tick);
		processPendingReleases(level, tick);
		processPendingLeaderReplacements(level, tick);
		if (tick % MERGE_INTERVAL_TICKS != 0) {
			return;
		}

		List<Mob> mobs = collectTickingMobs(level);
		syncStoredGroups(level, mobs);
		if (!STARTUP_CLEANED_LEVELS.contains(level.dimension()) && canRunStartupCleanup(level)) {
			STARTUP_CLEANED_LEVELS.add(level.dimension());
			cleanupMissingStoredLeaders(level, mobs);
		}
		for (Mob mob : mobs) {
			if (mob.isRemoved()) {
				continue;
			}
			if (EFFECT_LOCKED.contains(mob.getUUID()) && mob.getActiveEffects().isEmpty()) {
				EFFECT_LOCKED.remove(mob.getUUID());
			}
			MobStackGroup group = stackGroup(mob);
			if (group != null && !group.isEmpty()) {
				if (hasRealCustomName(mob)) {
					promoteHiddenMobAndDetachNamedLeader(level, mob, group);
				} else if (!canRemainStackLeader(mob)) {
					releaseAll(level, mob, false, false);
				} else {
					advanceHiddenMobs(level, mob, group, tick);
					persistStackGroup(mob);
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

	private static List<Mob> collectTickingMobs(ServerLevel level) {
		return new ArrayList<>(level.getEntities(EntityTypeTest.forClass(Mob.class), mob -> !mob.isRemoved()));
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
		PENDING_CAPTURES.add(new PendingCapture(leader, mob, tick + delay));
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
			Entity leaderEntity = findPendingEntity(level, pending.leaderEntityId, pending.leaderId);
			Entity mobEntity = findPendingEntity(level, pending.mobEntityId, pending.mobId);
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
		MobStackGroup mobGroup = stackGroup(mob);

		clearGeneratedName(mob);
		CompoundTag mobTag = saveMob(mob);
		if (mobTag == null) {
			return;
		}
		stampHiddenMob(mobTag, level.getServer().getTickCount());
		leaderGroup.add(mobTag);
		if (mobGroup != null) {
			leaderGroup.addAll(mobGroup.hiddenMobs());
			removeStackGroup(mob);
		}

		if (smoke) {
			spawnSmoke(level, mob);
		}
		INTERNAL_REMOVALS.add(mob.getUUID());
		mob.discard();
		persistStackGroup(leader);
		updateDisplayName(leader);
		MobStackDebug.event(level, "stacked " + MobStackDebug.mob(mob) + " into " + MobStackDebug.mob(leader) + " total=" + leaderGroup.totalCount());
	}

	private static CompoundTag saveMob(Mob mob) {
		CompoundTag tag = new CompoundTag();
		if (!mob.save(tag)) {
			return null;
		}
		tag.remove("UUID");
		tag.remove(NBT_KEY);
		tag.remove(STACK_ID_KEY);
		sanitizeStoredMobTag(tag);
		return tag;
	}

	private static Mob spawnMob(ServerLevel level, CompoundTag sourceTag, Entity anchor, boolean copyAnchorEffects) {
		CompoundTag tag = sourceTag.copy();
		sanitizeStoredMobTag(tag);
		advanceHiddenMob(level, anchor, tag, level.getServer().getTickCount());
		tag.remove("UUID");
		tag.remove(STACKED_AT_TICK_KEY);
		Entity entity = EntityType.loadEntityRecursive(tag, level, loaded -> loaded);
		if (!(entity instanceof Mob mob)) {
			return null;
		}
		Vec3 spawnPosition = findSpawnPosition(level, mob, anchor);
		if (spawnPosition == null) {
			return null;
		}
		mob.moveTo(spawnPosition.x(), spawnPosition.y(), spawnPosition.z(), anchor.getYRot(), anchor.getXRot());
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
		List<CompoundTag> graduated = null;
		for (CompoundTag tag : group.hiddenMobs()) {
			boolean wasBaby = tag.contains(AGE_KEY) && tag.getInt(AGE_KEY) < 0;
			advanceHiddenMob(level, leader, tag, tick);
			boolean nowAdult = tag.contains(AGE_KEY) && tag.getInt(AGE_KEY) >= 0;
			if (wasBaby && nowAdult) {
				if (graduated == null) graduated = new ArrayList<>();
				graduated.add(tag);
			}
		}
		if (graduated != null) {
			for (CompoundTag tag : graduated) {
				group.hiddenMobs().remove(tag);
			}
			if (group.isEmpty()) {
				removeStackGroup(leader);
				clearGeneratedName(leader);
			} else {
				persistStackGroup(leader);
				updateDisplayName(leader);
			}
			// Spawn graduated mobs so they can merge with adult stacks
			for (CompoundTag tag : graduated) {
				Mob spawned = spawnMob(level, tag, leader, false);
				if (spawned != null) {
					lockNaturalQueue(spawned, (long) tick + NATURAL_STACK_DELAY_TICKS);
					MobStackDebug.event(level, "graduated baby->adult unstack " + MobStackDebug.mob(spawned));
				} else {
					// spawn failed, put back
					group.add(tag);
					persistStackGroup(leader);
				}
			}
		}

	}

	private static void advanceHiddenMob(ServerLevel level, Entity anchor, CompoundTag tag, int tick) {
		long stackedAt = tag.contains(STACKED_AT_TICK_KEY) ? tag.getLong(STACKED_AT_TICK_KEY) : tick;
		int elapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, (long) tick - stackedAt));
		if (elapsed <= 0) {
			return;
		}

		if (tag.contains(AGE_KEY)) {
			int age = tag.getInt(AGE_KEY);
			if (age < 0) {
				tag.putInt(AGE_KEY, Math.min(0, age + elapsed));
			} else if (age > 0) {
				tag.putInt(AGE_KEY, Math.max(0, age - elapsed));
			}
		}
		if (tag.contains(IN_LOVE_KEY)) {
			tag.putInt(IN_LOVE_KEY, Math.max(0, tag.getInt(IN_LOVE_KEY) - elapsed));
		}

		if (tag.contains(SHEARED_KEY) && tag.getBoolean(SHEARED_KEY)) {
			if (!tag.contains(SHEARED_AT_KEY)) {
				tag.putLong(SHEARED_AT_KEY, tick);
			}
			long shearedAt = tag.contains(SHEARED_AT_KEY) ? tag.getLong(SHEARED_AT_KEY) : tick;
			int shearedElapsed = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, (long) tick - shearedAt));
			int threshold = SHEEP_REGROW_MIN_TICKS + Math.abs(Long.hashCode(tag.contains("UUIDLeast") ? tag.getLong("UUIDLeast") : 0L) % (SHEEP_REGROW_RANDOM_TICKS + 1));
			if (shearedElapsed >= threshold) {
				tag.putBoolean(SHEARED_KEY, false);
				tag.remove(SHEARED_AT_KEY);
			}
		} else {
			tag.remove(SHEARED_AT_KEY);
		}

		stampHiddenMob(tag, tick);
	}


	private static void stampHiddenMob(CompoundTag tag, int tick) {
		tag.putLong(STACKED_AT_TICK_KEY, tick);
	}

	private static Vec3 findSpawnPosition(ServerLevel level, Mob mob, Entity anchor) {
		double[] radii = {0.75D, 1.1D, 1.55D, 2.0D, 2.5D, UNSTACK_RADIUS};
		int[] yOffsets = {0, 1, -1, 2, -2, 3, -3};
		double randomStart = random(level, anchor).nextDouble() * Math.PI * 2.0D;

		Vec3 anchorPos = anchor.position();
		Vec3 direct = validateSpawnPosition(level, mob, anchor, anchor.getX(), anchor.getY(), anchor.getZ(), true);
		if (direct != null) {
			return direct;
		}

		for (double radius : radii) {
			int samples = Math.max(6, (int) Math.ceil(radius * 6.0D));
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
			int samples = Math.max(6, (int) Math.ceil(radius * 6.0D));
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

		Vec3 emergency = findEmergencySpawnPosition(level, mob, anchor);
		if (emergency != null) {
			MobStackDebug.event(level, "spawn emergency position for " + MobStackDebug.mob(mob));
			return emergency;
		}
		MobStackDebug.event(level, "spawn postponed, no safe position for " + MobStackDebug.mob(mob));
		return null;
	}

	private static Vec3 findEmergencySpawnPosition(ServerLevel level, Mob mob, Entity anchor) {
		double randomStart = random(level, anchor).nextDouble() * Math.PI * 2.0D;
		for (double radius = 0.0D; radius <= 4.0D; radius += 1.0D) {
			int samples = radius == 0.0D ? 1 : 8;
			for (int i = 0; i < samples; i++) {
				double angle = randomStart + (Math.PI * 2.0D * i / samples);
				double x = anchor.getX() + Math.cos(angle) * radius;
				double z = anchor.getZ() + Math.sin(angle) * radius;
				for (int yOffset = -4; yOffset <= 8; yOffset++) {
					Vec3 found = validateSpawnPosition(level, mob, anchor, x, Math.floor(anchor.getY()) + yOffset, z, false);
					if (found != null) {
						return found;
					}
				}
			}
		}
		return null;
	}

	private static RandomSource random(ServerLevel level, Entity anchor) {
		return anchor instanceof net.minecraft.world.entity.LivingEntity living ? living.getRandom() : level.getRandom();
	}

	private static Vec3 validateSpawnPosition(ServerLevel level, Mob mob, Entity anchor, double x, double y, double z, boolean requireCorridor) {
		if (Math.abs(y - anchor.getY()) > 6.0D) {
			return null;
		}
		AABB box = spawnBox(mob, x, y, z);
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
		int steps = Math.max(2, (int) Math.ceil(from.distanceTo(to) / 0.75D));
		for (int i = 1; i <= steps; i++) {
			double t = (double) i / (double) steps;
			double x = from.x() + (to.x() - from.x()) * t;
			double y = from.y() + (to.y() - from.y()) * t;
			double z = from.z() + (to.z() - from.z()) * t;
			if (!level.noCollision(mob, spawnBox(mob, x, y, z))) {
				return false;
			}
		}
		return true;
	}

	private static AABB spawnBox(Mob mob, double x, double y, double z) {
		double halfWidth = mob.getBbWidth() / 2.0D;
		return new AABB(x - halfWidth, y, z - halfWidth, x + halfWidth, y + mob.getBbHeight(), z + halfWidth);
	}

	private static void onPlayerAttack(ServerLevel level, ServerPlayer player, Mob target) {
		Mob leader = leaderFor(level, target);
		if (leader == null) {
			return;
		}
		MobStackGroup group = stackGroup(leader);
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
		MobStackGroup group = stackGroup(leader);
		if (group == null || group.isEmpty()) {
			return InteractionResult.PASS;
		}

		ItemStack held = player.getItemInHand(hand);
		if (held.isEmpty()) {
			return InteractionResult.PASS;
		}

		if (held.getItem() == Items.LEAD && target == leader) {
			Mob spawned = releaseOne(level, leader, false, false, false);
			if (spawned != null && spawned.canBeLeashed(player)) {
				spawned.setLeashedTo(player, true);
				if (!player.isCreative()) {
					held.shrink(1);
				}
				return InteractionResult.SUCCESS;
			}
			return InteractionResult.PASS;
		}

		if (held.getItem() == Items.NAME_TAG) {
			return InteractionResult.PASS;
		}

		if (leader instanceof net.minecraft.world.entity.animal.Animal animal && animal.isFood(held)) {
			releaseAll(level, leader, false, false);
			return InteractionResult.PASS;
		}

		scheduleCombatActors(level, leader, combatCap(level, leader), false, false);
		lockCombatGroup(leader, group);
		return InteractionResult.PASS;
	}

	private static void scheduleCombatActors(ServerLevel level, Mob leader, int cap, boolean copyEffects, boolean effectLock) {
		MobStackGroup group = stackGroup(leader);
		if (group == null || group.isEmpty()) {
			return;
		}
		int visible = countVisibleCompatible(level, leader);
		if (visible < cap) {
			PENDING_RELEASES.add(new PendingRelease(leader, cap, false, copyEffects, effectLock, true, level.getServer().getTickCount()));
			MobStackDebug.event(level, "combat unstack queue " + MobStackDebug.mob(leader) + " visible=" + visible + "/" + cap);
		}
		lockVisibleCompatible(level, leader);
		updateDisplayName(leader);
	}

	private static void scheduleReleaseAll(ServerLevel level, Mob leader, boolean copyEffects, boolean effectLock) {
		MobStackGroup group = stackGroup(leader);
		if (group == null || group.isEmpty()) {
			return;
		}
		PENDING_RELEASES.add(new PendingRelease(leader, Integer.MAX_VALUE, true, copyEffects, effectLock, false, level.getServer().getTickCount()));
		MobStackDebug.event(level, "release-all queue " + MobStackDebug.mob(leader) + " hidden=" + group.hiddenCount());
	}

	private static void processPendingReleases(ServerLevel level, int tick) {
		Iterator<PendingRelease> iterator = PENDING_RELEASES.iterator();
		while (iterator.hasNext()) {
			PendingRelease pending = iterator.next();
			if (pending.nextTick > tick) {
				continue;
			}

			Entity leaderEntity = findPendingEntity(level, pending.leaderEntityId, pending.leaderId);
			if (!(leaderEntity instanceof Mob leader) || leader.isRemoved()) {
				iterator.remove();
				continue;
			}

			MobStackGroup group = stackGroup(leader);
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
		MobStackGroup group = stackGroup(leader);
		if (group == null || group.isEmpty()) {
			return null;
		}
		CompoundTag tag = group.removeRandom(leader.getRandom());
		Mob spawned = spawnMob(level, tag, leader, copyEffects);
		if (spawned == null) {
			group.add(tag);
			persistStackGroup(leader);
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
			removeStackGroup(leader);
			clearGeneratedName(leader);
		} else {
			persistStackGroup(leader);
			updateDisplayName(leader);
		}
		return spawned;
	}

	private static void releaseAll(ServerLevel level, Mob leader, boolean copyEffects, boolean effectLock) {
		scheduleReleaseAll(level, leader, copyEffects, effectLock);
	}

	private static void scheduleKilledLeaderReplacement(ServerLevel level, Mob deadLeader, MobStackGroup oldGroup) {
		PENDING_LEADER_REPLACEMENTS.add(new PendingLeaderReplacement(level, deadLeader, oldGroup, level.getServer().getTickCount() + 1L));
	}

	private static void processPendingLeaderReplacements(ServerLevel level, int tick) {
		Iterator<PendingLeaderReplacement> iterator = PENDING_LEADER_REPLACEMENTS.iterator();
		while (iterator.hasNext()) {
			PendingLeaderReplacement pending = iterator.next();
			if (pending.level != level || pending.nextTick > tick) {
				continue;
			}
			if (replaceKilledLeader(level, pending.anchor, pending.group)) {
				iterator.remove();
				continue;
			}
			pending.failures++;
			pending.nextTick = tick + Math.min(100, 5 + pending.failures * 5);
			MobStackDebug.event(level, "leader replacement retry fail=" + pending.failures + " hidden=" + pending.group.hiddenCount());
		}
	}

	private static boolean replaceKilledLeader(ServerLevel level, Mob deadLeader, MobStackGroup oldGroup) {
		CompoundTag replacementTag = oldGroup.removeRandom(deadLeader.getRandom());
		if (replacementTag == null) {
			return true;
		}
		Mob replacement = spawnMob(level, replacementTag, deadLeader, false);
		if (replacement == null) {
			oldGroup.add(replacementTag);
			return false;
		}
		if (!oldGroup.isEmpty()) {
			setStackGroup(replacement, oldGroup);
			scheduleCombatActors(level, replacement, DEFAULT_COMBAT_CAP, false, false);
			updateDisplayName(replacement);
		}
		return true;
	}

	private static void promoteHiddenMobAndDetachNamedLeader(ServerLevel level, Mob namedLeader, MobStackGroup group) {
		CompoundTag replacementTag = group.removeRandom(namedLeader.getRandom());
		removeStackGroup(namedLeader);
		access(namedLeader).theStacker$setGeneratedStackName(false);
		if (replacementTag == null) {
			return;
		}
		Mob replacement = spawnMob(level, replacementTag, namedLeader, false);
		if (replacement != null && !group.isEmpty()) {
			setStackGroup(replacement, group);
			updateDisplayName(replacement);
		} else if (replacement == null) {
			group.add(replacementTag);
			setStackGroup(namedLeader, group);
		}
	}

	private static java.util.Optional<Mob> findNearbyLeader(ServerLevel level, Mob mob) {
		StackKey key = StackKey.of(mob);
		AABB box = mob.getBoundingBox().inflate(NAME_LOCK_RADIUS);
		return level.getEntities(EntityTypeTest.forClass(Mob.class), box, other -> other != mob && !other.isRemoved())
			.stream()
			.filter(other -> key.equals(StackKey.of(other)))
			.filter(other -> stackGroup(other) != null)
			.findFirst();
	}

	private static Mob leaderFor(ServerLevel level, Mob target) {
		if (stackGroup(target) != null) {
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
		if (hasEntityRelationship(mob)) {
			return false;
		}
		if (mob instanceof TamableAnimal tamable && tamable.isTame()) {
			return false;
		}

		return mob instanceof Cow
				|| mob instanceof Sheep
				|| mob instanceof Chicken
				|| mob instanceof Pig;
	}

	private static boolean hasEntityRelationship(Mob mob) {
		if (mob.isPassenger() || mob.isVehicle() || !mob.getPassengers().isEmpty()) {
			return true;
		}
		return mob.isLeashed();
	}

	private static boolean canMergeNow(Mob mob, int tick) {
		if (!canRemainStackLeader(mob) || isNaturalQueued(mob, tick) || isCombatLocked(mob, tick)) {
			return false;
		}
		MobStackGroup group = stackGroup(mob);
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
		MobStackGroup group = stackGroup(mob);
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
		MobStackGroup group = stackGroup(mob);
		if (group == null) {
			group = new MobStackGroup();
			setStackGroup(mob, group);
		}
		return group;
	}

	private static void lockCombatGroup(Mob leader, MobStackGroup group) {
		int delay = randomCombatRestackDelay(leader);
		group.lockUntil(leader.level().getServer().getTickCount() + delay);
		persistStackGroup(leader);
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

	private static Entity findPendingEntity(ServerLevel level, int entityId, UUID uuid) {
		Entity byId = level.getEntity(entityId);
		if (byId != null && byId.getUUID().equals(uuid)) {
			return byId;
		}
		return null;
	}

	private static void sanitizeStoredMobTag(CompoundTag tag) {
		tag.remove("UUID");
		tag.remove("Passengers");
		tag.remove("RootVehicle");
		tag.remove("Leash");
		tag.remove("leash");
		tag.remove("ShoulderEntityLeft");
		tag.remove("ShoulderEntityRight");
	}

	private static void updateDisplayName(Mob mob) {
		MobStackGroup group = stackGroup(mob);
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

	private static void syncStoredGroups(ServerLevel level, List<Mob> mobs) {
		for (Mob mob : mobs) {
			if (!mob.isRemoved()) {
				stackGroup(mob);
			}
		}
	}

	private static int cleanupCommand(CommandSourceStack source) {
		int removed = 0;
		for (ServerLevel level : source.getServer().getAllLevels()) {
			List<Mob> mobs = collectTickingMobs(level);
			syncStoredGroups(level, mobs);
			removed += cleanupMissingStoredLeaders(level, mobs);
		}
		final int totalRemoved = removed;
		source.sendSuccess(() -> Component.literal("The Stacker cleanup removed " + totalRemoved + " stale stack entr" + (totalRemoved == 1 ? "y" : "ies") + " from loaded chunks."), true);
		return Command.SINGLE_SUCCESS;
	}

	private static boolean canRunStartupCleanup(ServerLevel level) {
		return !level.players().isEmpty();
	}

	private static int cleanupMissingStoredLeaders(ServerLevel level, List<Mob> mobs) {
		Set<UUID> liveStorageIds = new HashSet<>();
		for (Mob mob : mobs) {
			if (!mob.isRemoved() && stackGroup(mob) != null) {
				liveStorageIds.add(storageId(mob));
			}
		}
		return MobStackStorage.get(level).cleanupMissingLoadedLeaders(level, liveStorageIds);
	}

	private static MobStackGroup stackGroup(Mob mob) {
		StackedMobAccess access = access(mob);
		MobStackGroup group = access.theStacker$getStackGroup();
		if (group != null && !group.isEmpty()) {
			persistStackGroup(mob);
			return group;
		}
		if (mob.level() instanceof ServerLevel level) {
			group = MobStackStorage.get(level).getGroup(mob, access.theStacker$getStackStorageId());
			if (group != null && !group.isEmpty()) {
				ensureStorageId(mob);
				access.theStacker$setStackGroup(group);
				return group;
			}
		}
		return null;
	}

	private static void setStackGroup(Mob mob, MobStackGroup group) {
		if (group != null && !group.isEmpty()) {
			ensureStorageId(mob);
		}
		access(mob).theStacker$setStackGroup(group);
		persistStackGroup(mob);
	}

	private static void removeStackGroup(Mob mob) {
		UUID storageId = access(mob).theStacker$getStackStorageId();
		access(mob).theStacker$setStackGroup(null);
		access(mob).theStacker$setStackStorageId(null);
		if (mob.level() instanceof ServerLevel level) {
			MobStackStorage.get(level).removeGroup(mob, storageId);
		}
	}

	private static void persistStackGroup(Mob mob) {
		if (!(mob.level() instanceof ServerLevel level)) {
			return;
		}
		MobStackGroup group = access(mob).theStacker$getStackGroup();
		if (group == null || group.isEmpty()) {
			MobStackStorage.get(level).removeGroup(mob, access(mob).theStacker$getStackStorageId());
		} else {
			UUID storageId = ensureStorageId(mob);
			MobStackStorage.get(level).storeGroup(mob, storageId, group);
		}
	}

	private static UUID ensureStorageId(Mob mob) {
		StackedMobAccess access = access(mob);
		UUID storageId = access.theStacker$getStackStorageId();
		if (storageId == null) {
			storageId = mob.getUUID();
			access.theStacker$setStackStorageId(storageId);
		}
		return storageId;
	}

	private static UUID storageId(Mob mob) {
		UUID storageId = access(mob).theStacker$getStackStorageId();
		return storageId != null ? storageId : mob.getUUID();
	}

	private static StackedMobAccess access(Mob mob) {
		return (StackedMobAccess) mob;
	}
}
