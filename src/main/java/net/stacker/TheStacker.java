package net.stacker;

import net.fabricmc.api.ModInitializer;
import net.stacker.mob.MobStackManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class TheStacker implements ModInitializer {
	public static final String MOD_ID = "the-stacker";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		MobStackManager.register();
		LOGGER.info("The Stacker mob stacking is active on the server.");
	}
}
