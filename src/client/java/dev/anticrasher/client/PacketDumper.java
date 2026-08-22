package dev.anticrasher.client;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;

/** Writes a {@link PacketIncident} to {@code <gameDir>/debug/packets/<timestamp>.json}. */
public final class PacketDumper {
	private static final DateTimeFormatter FILE_TIMESTAMP =
			DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss-SSS").withZone(ZoneId.systemDefault());

	private static final Path DUMP_DIR = FabricLoader.getInstance().getGameDir().resolve("debug").resolve("packets");

	private PacketDumper() {
	}

	/** Writes the dump and returns the path it was written to. */
	public static Path dump(PacketIncident incident) {
		try {
			Files.createDirectories(DUMP_DIR);
			String fileName = FILE_TIMESTAMP.format(incident.timestamp) + ".json";
			Path path = DUMP_DIR.resolve(fileName);

			JsonObject root = new JsonObject();
			root.addProperty("timestamp", incident.timestamp.toString());
			root.addProperty("packetType", incident.packetType);
			root.addProperty("flow", incident.flow);
			if (incident.serverAddress != null) {
				root.addProperty("serverAddress", incident.serverAddress);
			}
			if (incident.serverBrand != null) {
				root.addProperty("serverBrand", incident.serverBrand);
			}

			if (incident.hasEntity()) {
				JsonObject entity = new JsonObject();
				entity.addProperty("id", incident.entityId);
				entity.addProperty("loaded", incident.entityLoaded);
				if (incident.entityType != null) {
					entity.addProperty("type", incident.entityType);
				}
				if (incident.playerName != null) {
					entity.addProperty("playerName", incident.playerName);
				}
				if (incident.hasPosition()) {
					entity.addProperty("x", incident.x);
					entity.addProperty("y", incident.y);
					entity.addProperty("z", incident.z);
				}
				root.add("entity", entity);
			}

			if (incident.rawBytes != null) {
				root.addProperty("rawBytesHex", HexFormat.of().formatHex(incident.rawBytes));
				root.addProperty("rawByteCount", incident.rawBytes.length);
			}

			String rootCause = deepestMessage(incident.exception);
			if (rootCause != null) {
				// The actually-useful line.
				root.addProperty("rootCauseMessage", rootCause);
			}

			if (incident.decodedPacket != null && !incident.decodedPacket.isEmpty()) {
				// Precise field-by-field walk of the packet's real wire layout — see
				// e.g. SetEquipmentDissector. Only present for packet types we know how
				// to parse structurally; takes priority over decodedJson below.
				root.add("decodedPacket", incident.decodedPacket);
			} else if (incident.decodedJson != null && !(incident.decodedJson instanceof JsonNull)) {
				// Best-effort: NBT and/or length-prefixed strings recovered independently of
				// the failed typed decode — see PacketJsonGuesser. Not guaranteed to be the
				// exact/complete packet payload, just whatever plausible values we could find
				// in the raw bytes.
				root.add("decodedJson", incident.decodedJson);
			}

			root.add("exceptionChain", exceptionChain(incident.exception));

			try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
				new GsonBuilder().setPrettyPrinting().create().toJson(root, writer);
			}

			return path;
		} catch (IOException e) {
			AntiCrasherClient.LOGGER.error("Failed to write packet incident dump", e);
			return null;
		}
	}

	private static String deepestMessage(Throwable throwable) {
		if (throwable == null) {
			return null;
		}
		Throwable current = throwable;
		int depth = 0;
		while (current.getCause() != null && depth < 16) {
			current = current.getCause();
			depth++;
		}
		return current.getMessage();
	}

	private static JsonArray exceptionChain(Throwable throwable) {
		JsonArray chain = new JsonArray();
		Throwable current = throwable;
		int depth = 0;
		while (current != null && depth < 16) {
			JsonObject entry = new JsonObject();
			entry.addProperty("class", current.getClass().getName());
			entry.addProperty("message", current.getMessage());
			entry.add("stackTrace", stackTrace(current));
			chain.add(entry);
			current = current.getCause();
			depth++;
		}
		return chain;
	}

	private static JsonArray stackTrace(Throwable throwable) {
		JsonArray frames = new JsonArray();
		for (StackTraceElement element : throwable.getStackTrace()) {
			frames.add("at " + element);
		}
		return frames;
	}
}
