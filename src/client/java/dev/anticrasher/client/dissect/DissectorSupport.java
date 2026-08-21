package dev.anticrasher.client.dissect;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import net.minecraft.core.Registry;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Shared building blocks for the packet-type dissectors (see e.g. {@code ItemStackDissector},
 * {@code SetEquipmentDissector}). Each dissector replays one packet type's real wire layout, so
 * that most fields are labeled precisely (entity id, item id, component type, etc.) instead of
 * relying on {@code PacketJsonGuesser}'s blind offset-by-offset scan.
 * <p>
 * The one thing a dissector still can't just read normally is the value that's actually invalid
 * — that's the field whose real codec is throwing, which is the entire reason we're here. For
 * that spot, {@link #tryDecodeValue} first tries the value's real {@link StreamCodec} (accurate,
 * and succeeds for the vast majority of values — only the genuinely broken one fails), and only
 * falls back to a heuristic NBT-or-length-prefixed-string guess when that throws.
 */
public final class DissectorSupport {
	private static final int MIN_STRING_LENGTH = 1;
	private static final int MAX_STRING_LENGTH = 256;

	private DissectorSupport() {
	}

	public static final class ValueResult {
		public final String kind;
		public final JsonElement value;

		ValueResult(String kind, JsonElement value) {
			this.kind = kind;
			this.value = value;
		}
	}

	/**
	 * Builds one {@code decodedPacket} entry for a field that spanned {@code [start, buf.readerIndex())}
	 * in the packet's raw bytes, tagging it with the offset and hex of exactly those bytes so it
	 * can be matched up against {@code rawBytesHex} in the dump.
	 */
	public static JsonObject field(ByteBuf buf, int start, String name, JsonElement value) {
		JsonObject entry = new JsonObject();
		entry.addProperty("field", name);
		entry.add("value", value);
		addRange(entry, buf, start);
		return entry;
	}

	public static JsonObject valueField(ByteBuf buf, int start, String name, ValueResult result) {
		JsonObject entry = new JsonObject();
		entry.addProperty("field", name);
		entry.addProperty("kind", result.kind);
		entry.add("value", result.value);
		addRange(entry, buf, start);
		return entry;
	}

	public static JsonObject unparseableField(ByteBuf buf, int start, String name) {
		JsonObject entry = new JsonObject();
		entry.addProperty("field", name);
		entry.addProperty("unparseable", true);
		addRange(entry, buf, start);
		return entry;
	}

	private static void addRange(JsonObject entry, ByteBuf buf, int start) {
		int end = buf.readerIndex();
		entry.addProperty("offset", start);
		if (end > start) {
			entry.addProperty("hex", ByteBufUtil.hexDump(buf, start, end - start));
		}
	}

	/**
	 * Tries the value's real codec first (accurate — succeeds unless this is the one broken
	 * value), then falls back to a best-effort NBT-or-string guess, then gives up. Always
	 * leaves {@code buf}'s reader index consistent with whichever branch actually consumed
	 * bytes; returns null (reader index reset to the checkpoint) if nothing worked, meaning
	 * the caller can't know how many bytes this value occupies and must stop.
	 */
	public static ValueResult tryDecodeValue(RegistryFriendlyByteBuf buf, StreamCodec<? super RegistryFriendlyByteBuf, ?> realCodec) {
		ValueResult real = tryRealCodecOnly(buf, realCodec);
		if (real != null) {
			return real;
		}
		return tryHeuristicGuess(buf);
	}

	/** Just the "try the value's real codec" half of {@link #tryDecodeValue} — leaves the reader index at the checkpoint on failure. */
	public static ValueResult tryRealCodecOnly(RegistryFriendlyByteBuf buf, StreamCodec<? super RegistryFriendlyByteBuf, ?> realCodec) {
		if (realCodec == null) {
			return null;
		}
		int checkpoint = buf.readerIndex();
		try {
			Object value = realCodec.decode(buf);
			return new ValueResult("decoded", new JsonPrimitive(String.valueOf(value)));
		} catch (Exception ignored) {
			buf.readerIndex(checkpoint);
			return null;
		}
	}

	/**
	 * Just the NBT-or-string heuristic half of {@link #tryDecodeValue}. Only safe to use for
	 * values that are genuinely NBT-or-string shaped on the wire — for anything with its own
	 * multi-field structure (like an {@code ItemStack}), a stray byte can easily misparse as a
	 * spuriously "valid" one-byte NBT tag, desyncing every field read after it. Prefer a
	 * dedicated structural dissector (e.g. {@code ItemStackDissector}) for those instead.
	 */
	public static ValueResult tryHeuristicGuess(ByteBuf buf) {
		int checkpoint = buf.readerIndex();

		JsonElement nbt = tryReadNbtValue(buf);
		if (nbt != null) {
			return new ValueResult("nbt", nbt);
		}
		buf.readerIndex(checkpoint);

		JsonElement string = tryReadStringValue(buf);
		if (string != null) {
			return new ValueResult("string", string);
		}
		buf.readerIndex(checkpoint);

		return null;
	}

	private static JsonElement tryReadNbtValue(ByteBuf buf) {
		try {
			Tag tag = FriendlyByteBuf.readNbt(buf, NbtAccounter.unlimitedHeap());
			return NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag);
		} catch (Exception ignored) {
			return null;
		}
	}

	/** Mirrors {@code net.minecraft.network.Utf8String#read}: a VarInt byte-length prefix followed by that many UTF-8 bytes. */
	private static JsonElement tryReadStringValue(ByteBuf buf) {
		try {
			int length = VarInt.read(buf);
			if (length < MIN_STRING_LENGTH || length > MAX_STRING_LENGTH || buf.readableBytes() < length) {
				return null;
			}

			byte[] bytes = new byte[length];
			buf.readBytes(bytes);

			String decoded = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes))
					.toString();

			return isMostlyPrintable(decoded) ? new JsonPrimitive(decoded) : null;
		} catch (CharacterCodingException | RuntimeException e) {
			return null;
		}
	}

	private static boolean isMostlyPrintable(String s) {
		if (s.isEmpty()) {
			return false;
		}
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			if (c < 0x20 && c != '\t' || c == 0x7F) {
				return false;
			}
		}
		return true;
	}

	public static <T> void addRegistryName(JsonObject target, Registry<T> registry, int id) {
		if (registry == null) {
			return;
		}
		T value;
		try {
			value = registry.byId(id);
		} catch (Exception e) {
			return;
		}
		if (value == null) {
			return;
		}
		Identifier key = registry.getKey(value);
		if (key != null) {
			target.addProperty("name", key.toString());
		}
	}

	public static <T> Registry<T> lookup(net.minecraft.core.RegistryAccess registryAccess, net.minecraft.resources.ResourceKey<? extends Registry<? extends T>> key) {
		if (registryAccess == null) {
			return null;
		}
		try {
			return registryAccess.lookupOrThrow(key);
		} catch (Exception e) {
			return null;
		}
	}
}
