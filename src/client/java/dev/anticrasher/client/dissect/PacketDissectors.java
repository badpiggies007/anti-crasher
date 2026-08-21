package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import net.minecraft.core.RegistryAccess;

import java.util.Map;
import java.util.function.BiFunction;

/**
 * Dispatches to a packet-type-specific dissector by the {@code minecraft:<name>} suffix of the
 * failing packet's type string. Only packet types known to carry an {@code ItemStack} (the
 * vehicle for the data-component validation bug this mod exists for) are modeled — anything
 * else falls back to {@code PacketJsonGuesser}'s generic scan, since hand-replicating every
 * packet type's codec isn't practical or necessary for this bug class.
 */
public final class PacketDissectors {
	private static final Map<String, BiFunction<byte[], RegistryAccess, JsonArray>> DISSECTORS = Map.of(
			"minecraft:set_equipment", SetEquipmentDissector::tryDissect,
			"minecraft:container_set_slot", ContainerSetSlotDissector::tryDissect,
			"minecraft:container_set_content", ContainerSetContentDissector::tryDissect,
			"minecraft:set_entity_data", SetEntityDataDissector::tryDissect
	);

	private PacketDissectors() {
	}

	/** Returns null if {@code packetType} has no known dissector, or if the known one didn't match the buffer. */
	public static JsonArray tryDissect(String packetType, byte[] raw, RegistryAccess registryAccess) {
		if (packetType == null) {
			return null;
		}
		String suffix = packetType.contains("/") ? packetType.substring(packetType.indexOf('/') + 1) : packetType;
		BiFunction<byte[], RegistryAccess, JsonArray> dissector = DISSECTORS.get(suffix);
		return dissector != null ? dissector.apply(raw, registryAccess) : null;
	}
}
