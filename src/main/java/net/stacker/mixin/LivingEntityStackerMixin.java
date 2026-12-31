package net.stacker.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.stacker.mob.MobStackManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public class LivingEntityStackerMixin {
	@Inject(method = "onEffectAdded", at = @At("TAIL"))
	private void theStacker$onEffectAdded(MobEffectInstance effect, Entity source, CallbackInfo ci) {
		MobStackManager.onEffectAdded((Entity) (Object) this);
	}
}
