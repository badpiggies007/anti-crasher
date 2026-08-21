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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;

/**
 * Replays {@code ClientboundSetEquipmentPacket}'s real wire layout: an entity id, then a run of
 * [slot byte (top bit = "more slots follow")][{@link ItemStackDissector}] pairs.
 */
public final class SetEquipmentDissector {
	private static final int MAX_SLOTS = 16;

	private SetEquipmentDissector() {
	}

	/** Returns a labeled field-by-field breakdown, or null if the buffer didn't match this packet's expected layout at all. */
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

			boolean continues = true;
			for (int slot = 0; continues && slot < MAX_SLOTS && buf.isReadable(); slot++) {
				int slotStart = buf.readerIndex();
				int slotByte = buf.readUnsignedByte();
				continues = (slotByte & 0x80) != 0;
				int slotOrdinal = slotByte & 0x7F;

				JsonObject slotField = DissectorSupport.field(buf, slotStart, "equipmentSlot[" + slot + "]", new JsonPrimitive(slotOrdinal));
				if (slotOrdinal < EquipmentSlot.VALUES.size()) {
					slotField.addProperty("name", EquipmentSlot.VALUES.get(slotOrdinal).getName());
				}
				slotField.addProperty("continues", continues);
				fields.add(slotField);

				if (!ItemStackDissector.dissect(buf, fields, "item[" + slot + "]", items, componentTypes)) {
					break;
				}
			}

			return fields;
		} catch (Exception e) {
			// Buffer didn't match ClientboundSetEquipmentPacket's expected layout at all —
			// let the caller fall back to the generic free-scan guesser instead.
			return null;
		}
	}
}
