package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import io.netty.buffer.ByteBufUtil;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Dissects one {@code ItemStack} field, matching {@code ItemStack#createOptionalStreamCodec}'s
 * real layout: a count VarInt (0 means empty, nothing else follows), then an item id, then a
 * {@code DataComponentPatch} (added/removed counts, then that many [component type id]
 * [component value] / [component type id] entries).
 * <p>
 * The real {@code ItemStack.OPTIONAL_STREAM_CODEC} is tried first — this succeeds for every item
 * except the one actually carrying the invalid component, so in practice this only falls through
 * to the manual field-by-field walk below for the single broken stack in a packet.
 */
public final class ItemStackDissector {
	private static final int MAX_COMPONENTS = 256;

	private ItemStackDissector() {
	}

	/** Returns false if an unparseable value was hit and the caller should stop dissecting further fields. */
	public static boolean dissect(RegistryFriendlyByteBuf buf, JsonArray fields, String fieldPrefix, Registry<Item> items, Registry<DataComponentType<?>> componentTypes) {
		int stackStart = buf.readerIndex();
		try {
			ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
			JsonObject entry = new JsonObject();
			entry.addProperty("field", fieldPrefix);
			entry.addProperty("kind", "decoded");
			entry.addProperty("value", String.valueOf(stack));
			entry.addProperty("offset", stackStart);
			entry.addProperty("hex", ByteBufUtil.hexDump(buf, stackStart, buf.readerIndex() - stackStart));
			fields.add(entry);
			return true;
		} catch (Exception e) {
			buf.readerIndex(stackStart);
		}

		int countStart = buf.readerIndex();
		int count;
		try {
			count = VarInt.read(buf);
		} catch (Exception e) {
			return false;
		}
		fields.add(DissectorSupport.field(buf, countStart, fieldPrefix + ".count", new JsonPrimitive(count)));
		if (count <= 0) {
			return true;
		}

		int itemIdStart = buf.readerIndex();
		int itemId;
		try {
			itemId = VarInt.read(buf);
		} catch (Exception e) {
			return false;
		}
		JsonObject itemField = DissectorSupport.field(buf, itemIdStart, fieldPrefix + ".itemId", new JsonPrimitive(itemId));
		DissectorSupport.addRegistryName(itemField, items, itemId);
		fields.add(itemField);

		return dissectComponentPatch(buf, componentTypes, fieldPrefix, fields);
	}

	private static boolean dissectComponentPatch(RegistryFriendlyByteBuf buf, Registry<DataComponentType<?>> componentTypes, String fieldPrefix, JsonArray fields) {
		int addedCountStart = buf.readerIndex();
		int addedCount;
		try {
			addedCount = VarInt.read(buf);
		} catch (Exception e) {
			return false;
		}
		fields.add(DissectorSupport.field(buf, addedCountStart, fieldPrefix + ".componentPatch.addedCount", new JsonPrimitive(addedCount)));

		int removedCountStart = buf.readerIndex();
		int removedCount;
		try {
			removedCount = VarInt.read(buf);
		} catch (Exception e) {
			return false;
		}
		fields.add(DissectorSupport.field(buf, removedCountStart, fieldPrefix + ".componentPatch.removedCount", new JsonPrimitive(removedCount)));

		if (addedCount < 0 || addedCount > MAX_COMPONENTS || removedCount < 0 || removedCount > MAX_COMPONENTS) {
			return false;
		}

		for (int i = 0; i < addedCount; i++) {
			String prefix = fieldPrefix + ".componentPatch.added[" + i + "]";
			int typeStart = buf.readerIndex();
			int typeId;
			try {
				typeId = VarInt.read(buf);
			} catch (Exception e) {
				return false;
			}

			DataComponentType<?> type = safeById(componentTypes, typeId);
			String typeName = DissectorSupport.registryName(componentTypes, typeId);
			JsonObject typeField = DissectorSupport.field(buf, typeStart, prefix + ".type", new JsonPrimitive(typeId));
			if (typeName != null) {
				typeField.addProperty("name", typeName);
			}
			fields.add(typeField);

			int valueStart = buf.readerIndex();
			DissectorSupport.ValueResult real = DissectorSupport.tryRealCodecOnly(buf, type != null ? type.streamCodec() : null);
			if (real != null) {
				fields.add(DissectorSupport.valueField(buf, valueStart, prefix + ".value", real));
				continue;
			}

			// For component types known to be composite (more fields than a single NBT tag or string — see ComponentValueDissectors), replay the exact field layout instead of guessing;
            // this is what recovers e.g. written_book_content's title/author/generation/pages/resolved instead of stopping after the first recognizable fragment.
			ComponentValueDissector dedicated = ComponentValueDissectors.lookup(typeName);
			if (dedicated != null) {
				if (!dedicated.dissect(buf, fields, prefix + ".value")) {
					return false;
				}
				continue;
			}

			DissectorSupport.ValueResult guess = DissectorSupport.tryHeuristicGuess(buf);
			if (guess == null) {
				fields.add(DissectorSupport.unparseableField(buf, valueStart, prefix + ".value"));
				return false;
			}
			fields.add(DissectorSupport.valueField(buf, valueStart, prefix + ".value", guess));
			if (!"decoded".equals(guess.kind)) {
				// No dedicated dissector for this component type, Stop here instead of guessing further.
				return false;
			}
		}

		for (int i = 0; i < removedCount; i++) {
			String prefix = fieldPrefix + ".componentPatch.removed[" + i + "]";
			int typeStart = buf.readerIndex();
			int typeId;
			try {
				typeId = VarInt.read(buf);
			} catch (Exception e) {
				return false;
			}
			JsonObject typeField = DissectorSupport.field(buf, typeStart, prefix + ".type", new JsonPrimitive(typeId));
			DissectorSupport.addRegistryName(typeField, componentTypes, typeId);
			fields.add(typeField);
		}

		return true;
	}

	private static DataComponentType<?> safeById(Registry<DataComponentType<?>> registry, int id) {
		if (registry == null) {
			return null;
		}
		try {
			return registry.byId(id);
		} catch (Exception e) {
			return null;
		}
	}
}
