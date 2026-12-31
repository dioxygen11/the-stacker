package net.stacker.mob;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;

public final class MobStackStorage extends SavedData {
	private static final String DATA_ID = "the_stacker_stacks";
	private static final String GROUPS_KEY = "Groups";
	private static final String LEADER_KEY = "Leader";
	private static final String LAST_CHUNK_KEY = "LastChunk";
	private static final String GROUP_KEY = "Group";
	private static final long UNKNOWN_CHUNK = Long.MIN_VALUE;

	private final Map<UUID, Entry> groups = new HashMap<>();

	public static MobStackStorage get(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(MobStackStorage::read, MobStackStorage::new, DATA_ID);
	}

	public MobStackGroup getGroup(Mob leader, UUID storageId) {
		UUID key = storageKey(leader, storageId);
		Entry entry = groups.get(key);
		if (entry == null && storageId != null) {
			entry = groups.remove(leader.getUUID());
			if (entry != null) {
				groups.put(key, entry);
				setDirty();
			}
		}
		if (entry == null || entry.group == null || entry.group.isEmpty()) {
			if (groups.remove(key) != null) {
				setDirty();
			}
			return null;
		}
		long lastChunk = leader.chunkPosition().toLong();
		if (entry.lastChunk != lastChunk) {
			entry.lastChunk = lastChunk;
			setDirty();
		}
		return entry.group;
	}

	public void storeGroup(Mob leader, UUID storageId, MobStackGroup group) {
		if (group == null || group.isEmpty()) {
			removeGroup(leader, storageId);
			return;
		}
		UUID key = storageKey(leader, storageId);
		Entry entry = groups.get(key);
		long lastChunk = leader.chunkPosition().toLong();
		if (entry == null || entry.group != group || entry.lastChunk != lastChunk) {
			groups.put(key, new Entry(group, lastChunk));
			setDirty();
		}
	}

	public void removeGroup(Mob leader, UUID storageId) {
		UUID key = storageKey(leader, storageId);
		if (groups.remove(key) != null) {
			setDirty();
		}
	}

	public int cleanupMissingLoadedLeaders(ServerLevel level, Set<UUID> liveStorageIds) {
		int removed = 0;
		Iterator<Map.Entry<UUID, Entry>> iterator = groups.entrySet().iterator();
		while (iterator.hasNext()) {
			Map.Entry<UUID, Entry> entry = iterator.next();
			UUID storageId = entry.getKey();
			Entry stored = entry.getValue();
			if (stored.group == null || stored.group.isEmpty()) {
				iterator.remove();
				removed++;
				continue;
			}
			if (liveStorageIds.contains(storageId)) {
				continue;
			}
			if (stored.lastChunk != UNKNOWN_CHUNK && level.isPositionEntityTicking(new ChunkPos(stored.lastChunk).getWorldPosition())) {
				iterator.remove();
				removed++;
			}
		}
		if (removed > 0) {
			setDirty();
		}
		return removed;
	}

	private static UUID storageKey(Mob leader, UUID storageId) {
		return storageId != null ? storageId : leader.getUUID();
	}

	private static MobStackStorage read(CompoundTag tag) {
		MobStackStorage storage = new MobStackStorage();
		ListTag list = tag.getList(GROUPS_KEY, Tag.TAG_COMPOUND);
		for (int i = 0; i < list.size(); i++) {
			CompoundTag child = list.getCompound(i);
			String leader = child.getString(LEADER_KEY);
			if (leader.isEmpty()) {
				continue;
			}
			try {
				UUID leaderId = UUID.fromString(leader);
				MobStackGroup group = MobStackGroup.read(child.getCompound(GROUP_KEY));
				if (group != null && !group.isEmpty()) {
					storage.groups.put(leaderId, new Entry(group, child.contains(LAST_CHUNK_KEY) ? child.getLong(LAST_CHUNK_KEY) : UNKNOWN_CHUNK));
				}
			} catch (IllegalArgumentException ignored) {
				// Ignore corrupt legacy entries instead of blocking world load.
			}
		}
		return storage;
	}

	@Override
	public CompoundTag save(CompoundTag tag) {
		return write(this, tag);
	}

	private static CompoundTag write(MobStackStorage storage, CompoundTag tag) {
		ListTag list = new ListTag();
		for (Map.Entry<UUID, Entry> entry : storage.groups.entrySet()) {
			Entry stored = entry.getValue();
			if (stored.group == null || stored.group.isEmpty()) {
				continue;
			}
			CompoundTag child = new CompoundTag();
			child.putString(LEADER_KEY, entry.getKey().toString());
			child.putLong(LAST_CHUNK_KEY, stored.lastChunk);
			child.put(GROUP_KEY, stored.group.toTag());
			list.add(child);
		}
		tag.put(GROUPS_KEY, list);
		return tag;
	}

	private static final class Entry {
		private final MobStackGroup group;
		private long lastChunk;

		private Entry(MobStackGroup group, long lastChunk) {
			this.group = group;
			this.lastChunk = lastChunk;
		}
	}
}
