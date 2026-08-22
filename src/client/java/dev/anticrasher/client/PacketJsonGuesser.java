package dev.anticrasher.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.VarInt;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Best-effort recovery of a JSON view of whatever the failing packet was carrying.
 * <p>
 * Two shapes are recognized, matching how Minecraft actually encodes packet data:
 * <ul>
 *     <li>NBT-wrapped fields — something like {@code DataComponentPatch}'s codec first reads a
 *     plain NBT {@link Tag} off the buffer (which always succeeds — NBT itself doesn't know or
 *     care what a valid item id looks like), and only then converts that tag into a typed value
 *     via a {@code Codec}, which is where the actual validation (and failure) happens. The raw
 *     tag it read just before failing is often still recoverable by independently re-reading NBT.</li>
 *     <li>Plain VarInt-length-prefixed UTF-8 strings — some fields (e.g. {@code item_model}, or
 *     any other identifier-typed component) are read directly via
 *     {@code net.minecraft.network.Utf8String#read}, with no NBT wrapper at all, so the NBT scan
 *     above is structurally blind to them.</li>
 * </ul>
 * Since we don't know each packet type's exact field layout once its own codec has bailed out,
 * both scans just brute-force every offset in our snapshot of the packet bytes.
 */
public final class PacketJsonGuesser {
	private static final int MAX_SCAN_BYTES = 8192;
	private static final int MIN_STRING_LENGTH = 2;
	private static final int MAX_STRING_LENGTH = 256;

	private PacketJsonGuesser() {
	}

	/**
	 * Returns a JSON rendering of whatever plausible NBT compounds / length-prefixed strings
	 * were found from {@code fromOffset} onward, or null if nothing was recognized. A single
	 * finding is returned as its bare value (a compound object, or a JSON string); multiple
	 * findings are returned as an array of {@code {offset, kind, value}} entries in the order
	 * they appear in the buffer.
	 */
	public static JsonElement tryGuess(byte[] raw, int fromOffset) {
		if (raw == null || raw.length > MAX_SCAN_BYTES) {
			return null;
		}

		JsonArray findings = new JsonArray();
		int offset = Math.max(0, fromOffset);
		while (offset < raw.length) {
			NbtFind nbt = tryReadNbt(raw, offset);
			if (nbt != null) {
				findings.add(finding(offset, "nbt", NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, nbt.tag)));
				// Skip past the bytes just consumed by that NBT read instead of rescanning
				// byte-by-byte through data we already have
				offset += Math.max(1, nbt.consumedBytes);
				continue;
			}

			String string = tryReadString(raw, offset);
			if (string != null) {
				findings.add(finding(offset, "string", new JsonPrimitive(string)));
				int stringBytes = string.getBytes(StandardCharsets.UTF_8).length;
				// Skip past the prefix + string bytes just consumed so the same run isn't
				// rediscovered (and misparsed) starting one byte later.
				offset += VarInt.getByteSize(stringBytes) + stringBytes;
				continue;
			}

			offset++;
		}

		if (findings.isEmpty()) {
			return null;
		}
		if (findings.size() == 1) {
			return findings.get(0).getAsJsonObject().get("value");
		}
		return findings;
	}

	private static JsonObject finding(int offset, String kind, JsonElement value) {
		JsonObject entry = new JsonObject();
		entry.addProperty("offset", offset);
		entry.addProperty("kind", kind);
		entry.add("value", value);
		return entry;
	}

	private static final class NbtFind {
		final CompoundTag tag;
		final int consumedBytes;

		NbtFind(CompoundTag tag, int consumedBytes) {
			this.tag = tag;
			this.consumedBytes = consumedBytes;
		}
	}

	private static NbtFind tryReadNbt(byte[] raw, int offset) {
		try {
			ByteBuf slice = Unpooled.wrappedBuffer(raw, offset, raw.length - offset);
			Tag tag = FriendlyByteBuf.readNbt(slice, NbtAccounter.unlimitedHeap());
			// Only compound tags are trusted as a real match: a bare-primitive root (e.g. a lone
			// TAG_Double) is essentially always a stray byte spuriously matching a valid one-byte
			// NBT type id, since 1-6 are also common plain byte values. Accepting one would
			// consume the wrong number of bytes and desync the rest of the scan.
			if (tag instanceof CompoundTag compound && !compound.isEmpty()) {
				return new NbtFind(compound, slice.readerIndex());
			}
		} catch (Exception ignored) {
			// Not NBT at this offset (or not valid NBT at all) — try the next one.
		}
		return null;
	}

	/** Mirrors {@code net.minecraft.network.Utf8String#read}: a VarInt byte-length prefix followed by that many UTF-8 bytes. */
	private static String tryReadString(byte[] raw, int offset) {
		try {
			ByteBuf slice = Unpooled.wrappedBuffer(raw, offset, raw.length - offset);
			int length = VarInt.read(slice);
			if (length < MIN_STRING_LENGTH || length > MAX_STRING_LENGTH || slice.readableBytes() < length) {
				return null;
			}

			byte[] bytes = new byte[length];
			slice.readBytes(bytes);

			String decoded = StandardCharsets.UTF_8.newDecoder()
					.onMalformedInput(CodingErrorAction.REPORT)
					.onUnmappableCharacter(CodingErrorAction.REPORT)
					.decode(ByteBuffer.wrap(bytes))
					.toString();

			return isMostlyPrintable(decoded) ? decoded : null;
		} catch (CharacterCodingException | RuntimeException e) {
			// Not a length-prefixed string at this offset (or garbage that happened to look
			// like one) — try the next offset.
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
}
