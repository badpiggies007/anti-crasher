package dev.anticrasher.client;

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
	// packet id" shape and the entity is currently tracked client-side.
	public Integer entityId;
	public String entityType;
	public Double x;
	public Double y;
	public Double z;

	public boolean hasEntity() {
		return entityId != null;
	}

	public boolean hasPosition() {
		return x != null && y != null && z != null;
	}
}
