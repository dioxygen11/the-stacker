package net.stacker.mob;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;

public final class MobStackDebug {
	public static final boolean ENABLED = false;

	private MobStackDebug() {
	}

	public static void event(ServerLevel level, String message) {
		if (!ENABLED) {
			return;
		}
		Component component = Component.literal("[StackDebug] " + message).withStyle(ChatFormatting.GRAY);
		for (ServerPlayer player : level.players()) {
			player.sendSystemMessage(component, false);
		}
	}

	public static void timing(ServerLevel level, int tick, int mergeInterval, int naturalDelay, int minCombatDelay, int maxCombatDelay, int minStep, int maxStep, int pendingCaptures, int pendingReleases) {
		if (!ENABLED || tick % 100 != 0) {
			return;
		}
		event(level, "timing scan=" + ticks(mergeInterval) + " natural=" + ticks(naturalDelay) + " combat=" + ticks(minCombatDelay) + "-" + ticks(maxCombatDelay) + " step=" + minStep + "-" + maxStep + "t queue=" + pendingCaptures + "/" + pendingReleases);
	}

	public static String mob(Mob mob) {
		return EntityType.getKey(mob.getType()) + "#" + mob.getId();
	}

	public static String ticks(int ticks) {
		return ticks + "t/" + (ticks / 20.0D) + "s";
	}
}
