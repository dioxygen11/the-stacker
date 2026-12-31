package net.stacker.mob;

import java.util.UUID;

public interface StackedMobAccess {
	MobStackGroup theStacker$getStackGroup();

	void theStacker$setStackGroup(MobStackGroup group);

	UUID theStacker$getStackStorageId();

	void theStacker$setStackStorageId(UUID storageId);

	boolean theStacker$hasGeneratedStackName();

	void theStacker$setGeneratedStackName(boolean generatedStackName);
}
