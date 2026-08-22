package dev.anticrasher.client.dissect;

import com.google.gson.JsonArray;
import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * A structural fallback for one specific {@code DataComponentType}'s value, used only once its
 * own real {@code StreamCodec} has already thrown.
 */
@FunctionalInterface
interface ComponentValueDissector {
	/** Returns false if an unparseable/unverifiable value was hit and the caller should stop dissecting further fields. */
	boolean dissect(RegistryFriendlyByteBuf buf, JsonArray fields, String fieldPrefix);
}
