package dev.anticrasher.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;

import java.time.Instant;

/**
 * Everything known about one packet that failed to decode, gathered at the point
 * of failure (before the buffer/connection state is touched any further).
 */
public final class PacketIncident {
	public final Instant timestamp = Instant.now();
	public String packetType;
	public String flow;
	public String serverAddress;
	public String serverBrand;
	public byte[] rawBytes;
	public Throwable exception;

	// Populated only when the packet type is a known "entity id right after
	// packet id" shape. entityLoaded distinguishes "id parsed but the entity
	// isn't tracked client-side (yet, or ever)" from "found it, here's where it is".
	public Integer entityId;
	public boolean entityLoaded;
	public String entityType;
	public Double x;
	public Double y;
	public Double z;
	// Set only when the resolved entity is a player.
	public String playerName;

	// Best-effort JSON rendering of NBT/strings recovered from the raw bytes; see
	// PacketJsonGuesser. Only used as a fallback when no dissector below applies.
	public JsonElement decodedJson;

	// Precise, field-labeled walk of the packet's actual wire layout; see e.g.
	// SetEquipmentDissector. Only populated for packet types we know how to parse structurally.
	public JsonArray decodedPacket;

	public boolean hasEntity() {
		return entityId != null;
	}

	public boolean hasPosition() {
		return x != null && y != null && z != null;
	}
}
