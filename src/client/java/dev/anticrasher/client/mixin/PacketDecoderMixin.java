package dev.anticrasher.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.anticrasher.client.AntiCrasherClient;
import dev.anticrasher.client.ChatNotifier;
import dev.anticrasher.client.EntityLookup;
import dev.anticrasher.client.PacketDumper;
import dev.anticrasher.client.PacketIncident;
import dev.anticrasher.client.PacketJsonGuesser;
import dev.anticrasher.client.dissect.PacketDissectors;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.network.PacketDecoder;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.SkipPacketDecoderException;
import net.minecraft.network.SkipPacketException;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.file.Path;

/**
 * Every packet (any protocol phase, either flow) is decoded via a single call to
 * {@code ProtocolInfo#codec()} (an {@code IdDispatchCodec}) inside {@link PacketDecoder#decode}.
 * Normally, if that throws, {@code PacketDecoder#decode}'s own catch block just rethrows,
 * which reaches {@code Connection#exceptionCaught} and tears down the whole connection —
 * that's the vanilla "Failed to decode packet '...'" disconnect players hit on servers that
 * don't validate item data as strictly as vanilla/Paper (e.g. Hypixel).
 * <p>
 * Vanilla already has a graceful path for this: if the thrown exception is a
 * {@link SkipPacketException}, {@code PacketDecoder#decode} skips the remaining bytes of just
 * that packet instead of leaving the buffer in a bad state, and {@code Connection#exceptionCaught}
 * only logs it at debug level rather than disconnecting. Nothing in vanilla actually throws that
 * for a plain component/NBT decode failure — this mixin captures the failure for our own
 * dump/chat-log purposes and then re-throws it as {@link SkipPacketDecoderException} so the
 * existing vanilla machinery takes it from there.
 * <p>
 * This handler runs on the Netty IO thread, not the client's main/render thread. Anything that
 * touches {@code ClientLevel}/entity state or chat (which bakes font glyph textures, hitting
 * {@code RenderSystem.assertOnRenderThread()}) has to be deferred via {@link Minecraft#execute}
 * — doing it inline throws a fresh, unrelated exception that is <em>not</em> a
 * {@link SkipPacketException}, which defeats the whole point by disconnecting us anyway.
 */
@Mixin(PacketDecoder.class)
public abstract class PacketDecoderMixin {
	@Shadow
	@Final
	private ProtocolInfo<?> protocolInfo;

	@WrapOperation(
			method = "decode(Lio/netty/channel/ChannelHandlerContext;Lio/netty/buffer/ByteBuf;Ljava/util/List;)V",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/network/codec/StreamCodec;decode(Ljava/lang/Object;)Ljava/lang/Object;")
	)
	private Object anticrasher$guardDecode(StreamCodec<Object, Object> codec, Object rawInput, Operation<Object> original,
			@Local(argsOnly = true) ChannelHandlerContext ctx) {
		// Only clientbound traffic is in scope — this is about surviving bad data from a
		// remote server, not about masking bugs in the client's own outgoing packets or
		// the integrated singleplayer server.
		if (this.protocolInfo.flow() != PacketFlow.CLIENTBOUND) {
			return original.call(codec, rawInput);
		}

		ByteBuf buf = (ByteBuf) rawInput;
		int start = buf.readerIndex();
		int end = buf.writerIndex();

		try {
			return original.call(codec, rawInput);
		} catch (Exception e) {
			if (e instanceof SkipPacketException) {
				// Already something vanilla (or another mod) has decided to handle this way.
				throw e;
			}

			byte[] raw = new byte[end - start];
			buf.getBytes(start, raw);

			PacketIncident incident = new PacketIncident();
			incident.flow = this.protocolInfo.flow().name();
			incident.packetType = EntityLookup.packetTypeFromMessage(e.getMessage());
			incident.rawBytes = raw;
			incident.exception = e;
			if (ctx.channel().remoteAddress() != null) {
				incident.serverAddress = ctx.channel().remoteAddress().toString();
			}

			AntiCrasherClient.LOGGER.warn("Dropping invalid packet '{}'", incident.packetType, e);

			// Entity/level lookup, the dump file, and the chat message all need the main
			// thread (see class javadoc) — schedule them and let the throw below proceed
			// immediately so the network thread isn't blocked waiting on it.
			Minecraft.getInstance().execute(() -> {
				EntityLookup.tryResolve(incident, raw);

				var level = Minecraft.getInstance().level;
				incident.decodedPacket = PacketDissectors.tryDissect(incident.packetType, raw, level != null ? level.registryAccess() : null);
				if (incident.decodedPacket == null || incident.decodedPacket.isEmpty()) {
					incident.decodedJson = PacketJsonGuesser.tryGuess(raw, EntityLookup.prefixLength(raw, incident.packetType));
				}

				Path dumpPath = PacketDumper.dump(incident);
				ChatNotifier.notify(incident, dumpPath);
			});

			throw new SkipPacketDecoderException(e);
		}
	}
}
