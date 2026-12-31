package net.stacker.mixin;

import java.util.Optional;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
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
	public boolean theStacker$hasGeneratedStackName() {
		return theStacker$generatedStackName;
	}

	@Override
	public void theStacker$setGeneratedStackName(boolean generatedStackName) {
		theStacker$generatedStackName = generatedStackName;
	}

	@Inject(method = "addAdditionalSaveData", at = @At("TAIL"))
	private void theStacker$saveStack(ValueOutput output, CallbackInfo ci) {
		if (theStacker$stackGroup != null && !theStacker$stackGroup.isEmpty()) {
			if (theStacker$generatedStackName) {
				output.discard("CustomName");
				output.discard("CustomNameVisible");
			}
			theStacker$stackGroup.write(output.child(MobStackManager.NBT_KEY));
		}
	}

	@Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
	private void theStacker$readStack(ValueInput input, CallbackInfo ci) {
		Optional<ValueInput> child = input.child(MobStackManager.NBT_KEY);
		theStacker$stackGroup = child.map(MobStackGroup::read).orElse(null);
	}
}
