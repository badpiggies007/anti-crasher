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
	// packet id" shape. entityLoaded distinguishes "id parsed but the entity
	// isn't tracked client-side (yet, or ever)" from "found it, here's where it is".
	public Integer entityId;
	public boolean entityLoaded;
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
