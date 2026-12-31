package net.stacker.mob;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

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
		hiddenMobs.add(tag.copy());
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

	public void write(ValueOutput output) {
		output.putLong(LOCKED_UNTIL_KEY, lockedUntilTick);
		ValueOutput.ValueOutputList list = output.childrenList(HIDDEN_MOBS_KEY);
		for (CompoundTag mobTag : hiddenMobs) {
			list.addChild().store(ENTITY_KEY, CompoundTag.CODEC, mobTag);
		}
	}

	public static MobStackGroup read(ValueInput input) {
		MobStackGroup group = new MobStackGroup();
		group.lockUntil(input.getLongOr(LOCKED_UNTIL_KEY, 0L));
		Optional<ValueInput.ValueInputList> list = input.childrenList(HIDDEN_MOBS_KEY);
		if (list.isPresent()) {
			for (ValueInput child : list.get()) {
				child.read(ENTITY_KEY, CompoundTag.CODEC).ifPresent(group::add);
			}
		}
		return group.isEmpty() ? null : group;
	}
}
