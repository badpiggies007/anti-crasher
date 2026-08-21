package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import com.google.gson.JsonPrimitive;
import io.netty.buffer.Unpooled;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.world.item.Item;

/**
 * Replays {@code ClientboundContainerSetSlotPacket}'s real wire layout: container id (VarInt),
 * state id (VarInt), slot index (signed short), then one {@link ItemStackDissector} field —
 * a single-slot inventory/chest update (e.g. picking an item up, or a server correction).
 */
public final class ContainerSetSlotDissector {
	private ContainerSetSlotDissector() {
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

			int containerIdStart = buf.readerIndex();
			int containerId = FriendlyByteBuf.readContainerId(buf);
			fields.add(DissectorSupport.field(buf, containerIdStart, "containerId", new JsonPrimitive(containerId)));

			int stateIdStart = buf.readerIndex();
			int stateId = VarInt.read(buf);
			fields.add(DissectorSupport.field(buf, stateIdStart, "stateId", new JsonPrimitive(stateId)));

			int slotStart = buf.readerIndex();
			short slot = buf.readShort();
			fields.add(DissectorSupport.field(buf, slotStart, "slot", new JsonPrimitive(slot)));

			ItemStackDissector.dissect(buf, fields, "item", items, componentTypes);

			return fields;
		} catch (Exception e) {
			return null;
		}
	}
}
