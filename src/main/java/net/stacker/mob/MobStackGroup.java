package net.stacker.mob;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

public final class MobStackGroup {
	private static final String HIDDEN_MOBS_KEY = "HiddenMobs";
	private static final String ENTITY_KEY = "Entity";
	private static final String LOCKED_UNTIL_KEY = "LockedUntil";

	private final List<CompoundTag> hiddenMobs = new ArrayList<>();
	private long lockedUntilTick;

	public int hiddenCount() {
		return hiddenMobs.size();
	}

	public int totalCount() {
		return 1 + hiddenMobs.size();
	}

	public boolean isEmpty() {
		return hiddenMobs.isEmpty();
	}

	public long lockedUntilTick() {
		return lockedUntilTick;
	}

	public void lockUntil(long tick) {
		lockedUntilTick = Math.max(lockedUntilTick, tick);
	}

	public List<CompoundTag> hiddenMobs() {
		return hiddenMobs;
	}

	public void add(CompoundTag tag) {
		CompoundTag copy = tag.copy();
		sanitizeStoredEntity(copy);
		hiddenMobs.add(copy);
	}

	public void addAll(List<CompoundTag> tags) {
		for (CompoundTag tag : tags) {
			add(tag);
		}
	}

	public CompoundTag removeRandom(net.minecraft.util.RandomSource random) {
		if (hiddenMobs.isEmpty()) {
			return null;
		}
		return hiddenMobs.remove(random.nextInt(hiddenMobs.size()));
	}

	public CompoundTag toTag() {
		CompoundTag tag = new CompoundTag();
		tag.putLong(LOCKED_UNTIL_KEY, lockedUntilTick);
		ListTag list = new ListTag();
		for (CompoundTag mobTag : hiddenMobs) {
			CompoundTag child = new CompoundTag();
			child.put(ENTITY_KEY, mobTag.copy());
			list.add(child);
		}
		tag.put(HIDDEN_MOBS_KEY, list);
		return tag;
	}

	public static MobStackGroup read(CompoundTag tag) {
		MobStackGroup group = new MobStackGroup();
		group.lockUntil(tag.getLong(LOCKED_UNTIL_KEY));
		ListTag list = tag.getList(HIDDEN_MOBS_KEY, Tag.TAG_COMPOUND);
		for (int i = 0; i < list.size(); i++) {
			CompoundTag child = list.getCompound(i);
			if (child.contains(ENTITY_KEY, Tag.TAG_COMPOUND)) {
				group.add(child.getCompound(ENTITY_KEY));
			}
		}
		return group.isEmpty() ? null : group;
	}

	private static void sanitizeStoredEntity(CompoundTag tag) {
		tag.remove("UUID");
		tag.remove("Passengers");
		tag.remove("RootVehicle");
		tag.remove("Leash");
		tag.remove("leash");
		tag.remove("ShoulderEntityLeft");
		tag.remove("ShoulderEntityRight");
	}
}
