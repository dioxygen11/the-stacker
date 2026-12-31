package net.stacker.mob;

public interface StackedMobAccess {
	MobStackGroup theStacker$getStackGroup();

	void theStacker$setStackGroup(MobStackGroup group);

	boolean theStacker$hasGeneratedStackName();

	void theStacker$setGeneratedStackName(boolean generatedStackName);
}
