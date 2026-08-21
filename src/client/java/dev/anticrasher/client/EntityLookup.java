package dev.anticrasher.client;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.VarInt;
import net.minecraft.world.entity.Entity;

import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Best-effort: for the handful of clientbound packet types whose second field
 * (right after the packet id) is the target entity's network id, try to resolve
 * that entity client-side so we can report where the bad packet was about. Not
 * every failing packet is entity-related (e.g. container contents), so this is
 * allowed to come up empty.
 */
public final class EntityLookup {
	private static final Pattern PACKET_TYPE = Pattern.compile("Failed to decode packet '([^']+)'");

	// minecraft:<name> suffix of packet types known to start with [packet id][entity id VarInt]...
	private static final Set<String> ENTITY_ID_FIRST = Set.of(
			"minecraft:set_entity_data",
			"minecraft:teleport_entity",
			"minecraft:move_entity_pos",
			"minecraft:move_entity_rot",
			"minecraft:move_entity_pos_rot",
			"minecraft:animate",
			"minecraft:set_equipment",
			"minecraft:entity_event",
			"minecraft:set_entity_motion"
	);

	private EntityLookup() {
	}

	/**
	 * Only vanilla's own {@code IdDispatchCodec} wrapping ("Failed to decode packet '...'")
	 * matches; anything else (e.g. an unrelated exception thrown incidentally while we were
	 * handling the first one) isn't a packet type at all, so don't misreport it as one — the
	 * full message is preserved separately in the exception chain regardless.
	 */
	public static String packetTypeFromMessage(String exceptionMessage) {
		if (exceptionMessage == null) {
			return "unknown";
		}
		Matcher matcher = PACKET_TYPE.matcher(exceptionMessage);
		return matcher.find() ? matcher.group(1) : "unknown";
	}

	/** Populates {@code incident}'s entity fields in place if resolution succeeds. */
	public static void tryResolve(PacketIncident incident, byte[] rawPacketBytes) {
		String type = incident.packetType;
		if (type == null) {
			return;
		}
		String suffix = type.contains("/") ? type.substring(type.indexOf('/') + 1) : type;
		if (!ENTITY_ID_FIRST.contains(suffix)) {
			return;
		}

		Integer entityId = readEntityId(rawPacketBytes);
		if (entityId == null) {
			return;
		}

		Minecraft client = Minecraft.getInstance();
		if (client.level == null) {
			return;
		}
		Entity entity = client.level.getEntity(entityId);
		incident.entityId = entityId;
		if (entity == null) {
			// Entity not tracked client-side (e.g. this was the packet that would have spawned it).
			incident.entityLoaded = false;
			return;
		}

		incident.entityLoaded = true;
		var key = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
		incident.entityType = key != null ? key.toString() : entity.getType().toString();
		incident.x = entity.getX();
		incident.y = entity.getY();
		incident.z = entity.getZ();
	}

	private static Integer readEntityId(byte[] rawPacketBytes) {
		if (rawPacketBytes == null || rawPacketBytes.length == 0) {
			return null;
		}
		try {
			ByteBuf replay = Unpooled.wrappedBuffer(rawPacketBytes);
			VarInt.read(replay); // packet id, discarded — already encoded in the exception message
			return VarInt.read(replay);
		} catch (Exception e) {
			return null;
		}
	}
}
