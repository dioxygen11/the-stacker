package net.stacker.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.stacker.mob.MobStackManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public class EntityStackerMixin {
	@Inject(method = "remove", at = @At("HEAD"))
	private void theStacker$onRemove(RemovalReason reason, CallbackInfo ci) {
		MobStackManager.onEntityRemoved((Entity) (Object) this, reason);
	}

	@Inject(method = "setCustomName", at = @At("TAIL"))
	private void theStacker$onCustomNameChanged(Component name, CallbackInfo ci) {
		MobStackManager.onCustomNameChanged((Entity) (Object) this);
	}
}
