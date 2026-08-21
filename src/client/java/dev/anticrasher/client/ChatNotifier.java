package dev.anticrasher.client;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.Locale;

/** Posts a local (client-side only, never sent to the server) chat message about a dropped packet. */
public final class ChatNotifier {
	private ChatNotifier() {
	}

	public static void notify(PacketIncident incident, Path dumpPath) {
		Minecraft client = Minecraft.getInstance();
		if (client.player == null) {
			return;
		}

		StringBuilder message = new StringBuilder("[AntiCrasher] Dropped invalid packet '")
				.append(incident.packetType)
				.append('\'');

		if (incident.hasEntity()) {
			message.append(" (entity #").append(incident.entityId);
			if (incident.playerName != null) {
				message.append(" held by ").append(incident.playerName);
			} else if (incident.entityType != null) {
				message.append(" \"").append(incident.entityType).append('"');
			}
			if (incident.entityLoaded && incident.hasPosition()) {
				message.append(String.format(Locale.ROOT, " at %.1f, %.1f, %.1f", incident.x, incident.y, incident.z));
			} else {
				message.append(" not currently loaded");
			}
			message.append(')');
		}

		if (dumpPath != null) {
			message.append(" — dumped to ").append(dumpPath.getFileName());
		}

		client.player.sendSystemMessage(Component.literal(message.toString()));
	}
}
