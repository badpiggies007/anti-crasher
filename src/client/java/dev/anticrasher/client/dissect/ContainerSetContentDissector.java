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
 * Replays {@code ClientboundContainerSetContentPacket}'s real wire layout: container id
 * (VarInt), state id (VarInt), an item list (count VarInt + that many
 * {@link ItemStackDissector} fields), then one more {@link ItemStackDissector} field for the
 * cursor's carried item — a full chest/inventory contents sync, the "container contents" case
 * flagged as a known gap from the very start of this mod.
 */
public final class ContainerSetContentDissector {
	private static final int MAX_ITEMS = 4096;

	private ContainerSetContentDissector() {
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

			int itemCountStart = buf.readerIndex();
			int itemCount = VarInt.read(buf);
			fields.add(DissectorSupport.field(buf, itemCountStart, "items.count", new JsonPrimitive(itemCount)));

			if (itemCount < 0 || itemCount > MAX_ITEMS) {
				return fields;
			}

			for (int i = 0; i < itemCount; i++) {
				if (!ItemStackDissector.dissect(buf, fields, "items[" + i + "]", items, componentTypes)) {
					return fields;
				}
			}

			ItemStackDissector.dissect(buf, fields, "carriedItem", items, componentTypes);

			return fields;
		} catch (Exception e) {
			return null;
		}
	}
}
