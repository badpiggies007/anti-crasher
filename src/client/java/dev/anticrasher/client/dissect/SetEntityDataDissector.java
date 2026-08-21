package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.netty.buffer.Unpooled;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.world.item.Item;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

/**
 * Replays {@code ClientboundSetEntityDataPacket}'s real wire layout: an entity id, then a run of
 * [index byte][serializer id VarInt][value] entries terminated by an index byte of 255. This is
 * the packet type behind the very first crash this mod was built for — an item frame's contained
 * item is synced this way, and any {@code EntityDataSerializer} whose value contains an item
 * (or, for the {@code COMPONENT}/{@code OPTIONAL_COMPONENT} serializers, malformed text) can hit
 * the same class of bug set_equipment does.
 */
public final class SetEntityDataDissector {
	private static final int MAX_ENTRIES = 1024;
	private static final int EOF_MARKER = 255;

	private static final Map<EntityDataSerializer<?>, String> SERIALIZER_NAMES = discoverSerializerNames();

	private SetEntityDataDissector() {
	}

	public static JsonArray tryDissect(byte[] raw, RegistryAccess registryAccess) {
		if (raw == null || raw.length == 0) {
			return null;
		}

		Registry<Item> items = DissectorSupport.lookup(registryAccess, Registries.ITEM);
		Registry<DataComponentType<?>> componentTypes = DissectorSupport.lookup(registryAccess, Registries.DATA_COMPONENT_TYPE);

		try {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(raw), registryAccess);
			JsonArray fields = new JsonArray();

			VarInt.read(buf); // packet id — already known from the exception message

			int entityIdStart = buf.readerIndex();
			int entityId = VarInt.read(buf);
			fields.add(DissectorSupport.field(buf, entityIdStart, "entityId", new JsonPrimitive(entityId)));

			for (int i = 0; i < MAX_ENTRIES && buf.isReadable(); i++) {
				int indexStart = buf.readerIndex();
				int index = buf.readUnsignedByte();
				if (index == EOF_MARKER) {
					fields.add(DissectorSupport.field(buf, indexStart, "entityData[" + i + "].eof", new JsonPrimitive(true)));
					break;
				}

				String prefix = "entityData[" + i + "]";
				fields.add(DissectorSupport.field(buf, indexStart, prefix + ".index", new JsonPrimitive(index)));

				int serializerIdStart = buf.readerIndex();
				int serializerId = VarInt.read(buf);
				EntityDataSerializer<?> serializer = EntityDataSerializers.getSerializer(serializerId);
				JsonObject serializerField = DissectorSupport.field(buf, serializerIdStart, prefix + ".serializerId", new JsonPrimitive(serializerId));
				String name = SERIALIZER_NAMES.get(serializer);
				if (name != null) {
					serializerField.addProperty("name", name);
				}
				fields.add(serializerField);

				if (!addValue(buf, fields, prefix + ".value", serializer, items, componentTypes)) {
					break;
				}
			}

			return fields;
		} catch (Exception e) {
			// Buffer didn't match ClientboundSetEntityDataPacket's expected layout at all —
			// let the caller fall back to the generic free-scan guesser instead.
			return null;
		}
	}

	private static boolean addValue(RegistryFriendlyByteBuf buf, JsonArray fields, String fieldName,
			EntityDataSerializer<?> serializer, Registry<Item> items, Registry<DataComponentType<?>> componentTypes) {
		int valueStart = buf.readerIndex();

		if (serializer == null) {
			// Unknown serializer id — no codec to even try, and no safe way to know the
			// value's length, so we can't parse anything after this point either.
			fields.add(DissectorSupport.unparseableField(buf, valueStart, fieldName));
			return false;
		}

		DissectorSupport.ValueResult real = DissectorSupport.tryRealCodecOnly(buf, serializer.codec());
		if (real != null) {
			fields.add(DissectorSupport.valueField(buf, valueStart, fieldName, real));
			return true;
		}

		if (serializer == EntityDataSerializers.ITEM_STACK) {
			// Deliberately skip the generic NBT/string heuristic here: an ItemStack's own
			// multi-field layout (count, item id, component patch...) makes it easy for a
			// stray leading byte to misparse as a spuriously "valid" one-byte NBT tag, which
			// desyncs every field read after it. Walk it structurally instead — the item's
			// own DataComponentPatch is almost always the actual broken part anyway.
			return ItemStackDissector.dissect(buf, fields, fieldName, items, componentTypes);
		}

		DissectorSupport.ValueResult guess = DissectorSupport.tryHeuristicGuess(buf);
		if (guess != null) {
			fields.add(DissectorSupport.valueField(buf, valueStart, fieldName, guess));
			return true;
		}

		fields.add(DissectorSupport.unparseableField(buf, valueStart, fieldName));
		return false;
	}

	private static Map<EntityDataSerializer<?>, String> discoverSerializerNames() {
		Map<EntityDataSerializer<?>, String> names = new HashMap<>();
		for (Field field : EntityDataSerializers.class.getFields()) {
			if (!Modifier.isStatic(field.getModifiers()) || !EntityDataSerializer.class.isAssignableFrom(field.getType())) {
				continue;
			}
			try {
				Object value = field.get(null);
				if (value instanceof EntityDataSerializer<?> serializer) {
					names.put(serializer, field.getName());
				}
			} catch (IllegalAccessException ignored) {
				// Skip — field name just won't be labeled.
			}
		}
		return names;
	}
}
