package net.stacker.mob;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

public record StackKey(String entityTypeId, boolean baby) {
	public static StackKey of(Mob mob) {
		return new StackKey(EntityType.getKey(mob.getType()).toString(), mob.isBaby());
	}
}
