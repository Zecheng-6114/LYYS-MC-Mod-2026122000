package lyysmcmod2026122000.client;

import lyysmcmod2026122000.client.glass.GlassCommands;
import lyysmcmod2026122000.client.glass.GlassConfig;
import net.fabricmc.api.ClientModInitializer;

public class LYYSMCMod2026122000Client implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		GlassConfig.load();
		GlassCommands.register();
	}
}
