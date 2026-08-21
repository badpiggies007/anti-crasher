package dev.anticrasher.client;

import net.fabricmc.api.ClientModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AntiCrasherClient implements ClientModInitializer {
	public static final String MOD_ID = "anticrasher";
	public static final Logger LOGGER = LoggerFactory.getLogger("AntiCrasher");

	@Override
	public void onInitializeClient() {
		// All the real work happens in PacketDecoderMixin; nothing to wire up here.
		LOGGER.info("Anti Crasher loaded");
	}
}
