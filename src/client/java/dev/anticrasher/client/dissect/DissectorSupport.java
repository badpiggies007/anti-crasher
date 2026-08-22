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
 * Each dissector replays one packet type's real wire layout, so that most fields are labeled precisely (entity id, item id, component type, etc.) instead of
 * relying on {@code PacketJsonGuesser}'s blind offset-by-offset scan.
 */
public final class DissectorSupport {
	private static final int MIN_STRING_LENGTH = 2;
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

	/** Tries the value's real codec — leaves the reader index at the checkpoint on failure. */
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
	 * Best-effort NBT-or-string heuristic, used only once both the real codec and any dedicated
	 * structural dissector have been ruled out. Only safe to use for values that are genuinely
	 * NBT-or-string shaped on the wire.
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

	/**
	 * Real component values that are actually NBT-wrapped on the wire (a {@code Component}, a
	 * nested compound like {@code WrittenBookContent}'s pages, ...) always root at a compound or
	 * list tag. A bare-primitive root (e.g. a lone {@code TAG_Double}) is essentially always a
	 * stray byte from an unrelated field spuriously matching a valid one-byte NBT type id — every
	 * numeric type id 1-6 is also a common plain byte value. Accepting it would silently consume
	 * the wrong number of bytes and desync every field read afterward, so it's rejected here
	 * rather than trusted just because {@code readNbt} didn't throw.
	 */
	private static JsonElement tryReadNbtValue(ByteBuf buf) {
		int checkpoint = buf.readerIndex();
		try {
			Tag tag = FriendlyByteBuf.readNbt(buf, NbtAccounter.unlimitedHeap());
			if (tag.getId() != Tag.TAG_COMPOUND && tag.getId() != Tag.TAG_LIST) {
				buf.readerIndex(checkpoint);
				return null;
			}
			return NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag);
		} catch (Exception ignored) {
			buf.readerIndex(checkpoint);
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
		String name = registryName(registry, id);
		if (name != null) {
			target.addProperty("name", name);
		}
	}

	public static <T> String registryName(Registry<T> registry, int id) {
		if (registry == null) {
			return null;
		}
		T value;
		try {
			value = registry.byId(id);
		} catch (Exception e) {
			return null;
		}
		if (value == null) {
			return null;
		}
		Identifier key = registry.getKey(value);
		return key != null ? key.toString() : null;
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
