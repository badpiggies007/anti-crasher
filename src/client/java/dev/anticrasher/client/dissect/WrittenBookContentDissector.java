package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.Utf8String;
import net.minecraft.network.VarInt;
import net.minecraft.network.chat.ComponentSerialization;

/**
 * Replays {@code WrittenBookContent.STREAM_CODEC}'s real field order (confirmed directly from
 * decompiled source): {@code title} (a {@code Filterable<String>} — raw string, then a
 * present-flag boolean, then a filtered string if that flag is set), {@code author} (plain
 * string), {@code generation} (VarInt), {@code pages} (VarInt count, then that many
 * {@code Filterable<Component>} — same raw/flag/filtered shape as title, but each value is a
 * whole NBT-encoded chat {@code Component} instead of a plain string), then {@code resolved}
 * (boolean).
 * <p>
 * {@code ItemStackDissector} only reaches this once the component's own real codec has already
 * thrown for the packet as a whole — which in practice means exactly one page's {@code Component}
 * carries the actual invalid data. Each Component read below tries its own real codec first
 * and only falls back to an independent raw-NBT re-read for the one broken page — the
 * NBT tag itself always reads fine even when it's semantically invalid; only the NBT-to-Component
 * conversion fails, so re-reading just the tag still recovers the page's exact original data.
 */
final class WrittenBookContentDissector {
	private static final int MAX_PAGES = 256;
	private static final int MAX_STRING_LENGTH = 32767;

	private WrittenBookContentDissector() {
	}

	static boolean dissect(RegistryFriendlyByteBuf buf, JsonArray fields, String prefix) {
		try {
			if (!readFilterableString(buf, fields, prefix + ".title")) {
				return false;
			}

			int authorStart = buf.readerIndex();
			String author = Utf8String.read(buf, MAX_STRING_LENGTH);
			fields.add(DissectorSupport.field(buf, authorStart, prefix + ".author", new JsonPrimitive(author)));

			int generationStart = buf.readerIndex();
			int generation = VarInt.read(buf);
			fields.add(DissectorSupport.field(buf, generationStart, prefix + ".generation", new JsonPrimitive(generation)));

			int pageCountStart = buf.readerIndex();
			int pageCount = VarInt.read(buf);
			fields.add(DissectorSupport.field(buf, pageCountStart, prefix + ".pages.count", new JsonPrimitive(pageCount)));
			if (pageCount < 0 || pageCount > MAX_PAGES) {
				return false;
			}

			for (int i = 0; i < pageCount; i++) {
				if (!readFilterableComponent(buf, fields, prefix + ".pages[" + i + "]")) {
					return false;
				}
			}

			int resolvedStart = buf.readerIndex();
			boolean resolved = buf.readBoolean();
			fields.add(DissectorSupport.field(buf, resolvedStart, prefix + ".resolved", new JsonPrimitive(resolved)));

			return true;
		} catch (Exception e) {
			// Buffer didn't match WrittenBookContent's expected layout at all (e.g. this wasn't
			// really the field that's broken) — the caller stops rather than guessing further.
			return false;
		}
	}

	private static boolean readFilterableString(RegistryFriendlyByteBuf buf, JsonArray fields, String prefix) {
		int rawStart = buf.readerIndex();
		String raw = Utf8String.read(buf, MAX_STRING_LENGTH);
		fields.add(DissectorSupport.field(buf, rawStart, prefix + ".raw", new JsonPrimitive(raw)));
		return readFilteredFlag(buf, fields, prefix, () -> {
			int filteredStart = buf.readerIndex();
			String filtered = Utf8String.read(buf, MAX_STRING_LENGTH);
			fields.add(DissectorSupport.field(buf, filteredStart, prefix + ".filtered", new JsonPrimitive(filtered)));
			return true;
		});
	}

	private static boolean readFilterableComponent(RegistryFriendlyByteBuf buf, JsonArray fields, String prefix) {
		if (!readComponentValue(buf, fields, prefix + ".raw")) {
			return false;
		}
		return readFilteredFlag(buf, fields, prefix, () -> readComponentValue(buf, fields, prefix + ".filtered"));
	}

	private static boolean readFilteredFlag(RegistryFriendlyByteBuf buf, JsonArray fields, String prefix, FilteredReader onPresent) {
		int flagStart = buf.readerIndex();
		boolean hasFiltered = buf.readBoolean();
		fields.add(DissectorSupport.field(buf, flagStart, prefix + ".hasFiltered", new JsonPrimitive(hasFiltered)));
		if (hasFiltered) {
			return onPresent.read();
		}
		return true;
	}

	@FunctionalInterface
	private interface FilteredReader {
		boolean read();
	}

	private static boolean readComponentValue(RegistryFriendlyByteBuf buf, JsonArray fields, String fieldName) {
		int valueStart = buf.readerIndex();
		DissectorSupport.ValueResult real = DissectorSupport.tryRealCodecOnly(buf, ComponentSerialization.STREAM_CODEC);
		if (real != null) {
			fields.add(DissectorSupport.valueField(buf, valueStart, fieldName, real));
			return true;
		}

		try {
			Tag tag = FriendlyByteBuf.readNbt(buf, NbtAccounter.unlimitedHeap());
			DissectorSupport.ValueResult nbt = new DissectorSupport.ValueResult("nbt", NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag));
			fields.add(DissectorSupport.valueField(buf, valueStart, fieldName, nbt));
			return true;
		} catch (Exception e) {
			fields.add(DissectorSupport.unparseableField(buf, valueStart, fieldName));
			return false;
		}
	}
}
