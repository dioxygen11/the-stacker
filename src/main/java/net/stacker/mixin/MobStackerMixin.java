package net.stacker.mixin;

import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Mob;
import net.stacker.mob.MobStackGroup;
import net.stacker.mob.MobStackManager;
import net.stacker.mob.StackedMobAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Mob.class)
public class MobStackerMixin implements StackedMobAccess {
	@Unique
	private MobStackGroup theStacker$stackGroup;

	@Unique
	private UUID theStacker$stackStorageId;

	@Unique
	private boolean theStacker$generatedStackName;

	@Override
	public MobStackGroup theStacker$getStackGroup() {
		return theStacker$stackGroup;
	}

	@Override
	public void theStacker$setStackGroup(MobStackGroup group) {
		theStacker$stackGroup = group;
	}

	@Override
	public UUID theStacker$getStackStorageId() {
		return theStacker$stackStorageId;
	}

	@Override
	public void theStacker$setStackStorageId(UUID storageId) {
		theStacker$stackStorageId = storageId;
	}

	@Override
	public boolean theStacker$hasGeneratedStackName() {
		return theStacker$generatedStackName;
	}

	@Override
	public void theStacker$setGeneratedStackName(boolean generatedStackName) {
		theStacker$generatedStackName = generatedStackName;
	}

	@Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
	private void theStacker$saveStack(CompoundTag tag, CallbackInfo ci) {
		if (theStacker$generatedStackName) {
			tag.remove("CustomName");
			tag.remove("CustomNameVisible");
		}
		if (theStacker$stackStorageId != null && theStacker$stackGroup != null && !theStacker$stackGroup.isEmpty()) {
			tag.putString(MobStackManager.STACK_ID_KEY, theStacker$stackStorageId.toString());
		}
	}

	@Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
	private void theStacker$readStack(CompoundTag tag, CallbackInfo ci) {
		theStacker$stackGroup = tag.contains(MobStackManager.NBT_KEY, Tag.TAG_COMPOUND)
				? MobStackGroup.read(tag.getCompound(MobStackManager.NBT_KEY))
				: null;
		if (tag.contains(MobStackManager.STACK_ID_KEY, Tag.TAG_STRING)) {
			try {
				theStacker$stackStorageId = UUID.fromString(tag.getString(MobStackManager.STACK_ID_KEY));
			} catch (IllegalArgumentException ignored) {
				theStacker$stackStorageId = null;
			}
		}
	}
}
