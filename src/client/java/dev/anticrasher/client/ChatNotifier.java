package dev.anticrasher.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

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

		MutableComponent message = Component.literal("[AntiCrasher] Dropped invalid packet '" + incident.packetType + "'");

		if (incident.hasEntity()) {
			message.append(" (entity #" + incident.entityId);
			if (incident.playerName != null) {
				message.append(" held by " + incident.playerName);
			} else if (incident.entityType != null) {
				message.append(" \"" + incident.entityType + "\"");
			}
			if (incident.entityLoaded && incident.hasPosition()) {
				message.append(" at ").append(teleportLink(incident.x, incident.y, incident.z));
			} else {
				message.append(" not currently loaded");
			}
			message.append(")");
		}

		if (dumpPath != null) {
			message.append(" — dumped to " + dumpPath.getFileName());
		}

		client.player.sendSystemMessage(message);
	}

	/**
	 * The coordinates as a clickable {@code /tp x y z} link. Since {@code /tp} needs operator
	 * permissions, vanilla shows its own "Confirm Command Execution" screen before running it.
	 */
	private static Component teleportLink(double x, double y, double z) {
		// Locale.ROOT: the command parser only accepts '.' as the decimal separator.
		String command = String.format(Locale.ROOT, "/tp %.2f %.2f %.2f", x, y, z);
		return Component.literal(String.format(Locale.ROOT, "[%.1f, %.1f, %.1f]", x, y, z))
				.withStyle(style -> style
						.withColor(ChatFormatting.AQUA)
						.withUnderlined(true)
						.withClickEvent(new ClickEvent.RunCommand(command))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to teleport: " + command))));
	}
}
