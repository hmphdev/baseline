package com.baseline.client.modules;

import java.lang.reflect.Constructor;
import java.util.HashMap;
import java.util.Map;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import com.baseline.client.event.Events;
import com.baseline.client.module.Category;
import com.baseline.client.module.Module;
import com.baseline.client.setting.Toggle;

/**
 * Fakes the mod-list report the ClientID plugin expects, so servers using
 * it to snitch on client mods see a boring vanilla-ish setup instead.
 *
 * <p>ClientID is a mod/plugin pair: the server plugin demands a report
 * from every player (requireMod), and the client mod sends the real mod
 * and resource pack lists over plugin channels in the {@code clientid}
 * namespace. The report must name at least 5 mods including "clientid"
 * itself. This module sends forged reports itself and — if the real
 * ClientID mod is also installed — swaps its outgoing mod/pack list
 * packets for the fake one, so the true list never leaves the client.
 *
 * <p>Ported from Wurst's ClientIdSpoof (GPL-3.0, Wurst-Imperium), which
 * found that the payload classes are trivial string records; when the
 * real mod is present, its own payload records are reconstructed via
 * reflection so the packets can still be encoded by its codec, and if
 * that fails the report is cancelled outright (kick, but no leak).
 */
public final class ClientIDSpoof extends Module
{
	// The server requires at least 5 entries and one of them must be
	// "clientid". Everything else just has to dodge the server's ban
	// lists, so report a minimal set of boring, trusted mods.
	private static final String FAKE_MODS =
		"fabric-api,fabricloader,modmenu,cloth-config,clientid";
	private static final String FAKE_PACKS = "Default";
	private static final String FAKE_VERSION = "1.1.4";

	private final Toggle spoof = add(new Toggle("Spoof",
		"Send fake mod lists to servers running the ClientID plugin.", true));

	private static final boolean REAL_CLIENTID =
		FabricLoader.getInstance().isModLoaded("clientid");

	// Canonical (String) constructors of the real ClientID mod's payload
	// records, used to build forged packets its codec can encode. Empty
	// when the real mod is absent or incompatible.
	private static final Map<String, Constructor<?>> REAL_PAYLOADS =
		resolveRealPayloads();

	static
	{
		// The real ClientID mod registers these same channels; a double
		// registration crashes the game, so skip it when it's present.
		// Our packets still get encoded through its registration
		// (see makePayload).
		//
		// The registry itself is looked up reflectively: baseline builds
		// one jar per MC version from this shared source, and 26.x's
		// Fabric networking API renamed PayloadTypeRegistry.playC2S —
		// a compile-time reference would break those builds. The spoof
		// is 1.21.11-only, so a lookup failure just disables it.
		if(!REAL_CLIENTID)
			for(Object[] p : new Object[][]{
				{"modcheck", ModCheckPayload.ID, ModCheckPayload.CODEC},
				{"modlist", ModListPayload.ID, ModListPayload.CODEC},
				{"packlist", PackListPayload.ID, PackListPayload.CODEC},
				{"clientversion", VersionPayload.ID, VersionPayload.CODEC}})
				registerChannel(p[1], p[2]);
	}
	
	/** One playC2S channel registration, by reflection (see above). */
	private static void registerChannel(Object id, Object codec)
	{
		try
		{
			Class<?> registry = Class.forName(
				"net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry");
			Object playC2S = registry.getMethod("playC2S").invoke(null);
			playC2S.getClass().getMethod("register",
					Class.forName("net.minecraft.network.protocol.common"
						+ ".custom.CustomPacketPayload$Type"),
					Class.forName("net.minecraft.network.codec.StreamCodec"))
				.invoke(playC2S, id, codec);
		}catch(ReflectiveOperationException | RuntimeException | LinkageError e)
		{
			// Version without the registry: no forged reports can be sent.
		}
	}

	private static Map<String, Constructor<?>> resolveRealPayloads()
	{
		Map<String, Constructor<?>> map = new HashMap<>();
		if(!REAL_CLIENTID)
			return map;
		try
		{
			map.put("modcheck", realCtor("ModCheckC2SPayload"));
			map.put("modlist", realCtor("ModListC2SPayload"));
			map.put("packlist", realCtor("PackListC2SPayload"));
			map.put("clientversion", realCtor("VersionC2SPayload"));
		}catch(ReflectiveOperationException | RuntimeException | LinkageError e)
		{
			// Incompatible ClientID version: leave the map empty so we
			// never send packets that can't be encoded (which would
			// disconnect us). The real mod's reports get blocked instead
			// of replaced: the server kicks us for a missing report but
			// never sees the real mod list.
			map.clear();
		}
		return map;
	}

	private static Constructor<?> realCtor(String name)
		throws ReflectiveOperationException
	{
		return Class
			.forName("com.novinitygames.clientid.client.records." + name)
			.asSubclass(CustomPacketPayload.class).getConstructor(String.class);
	}

	/**
	 * Builds a packet payload carrying the given forged text. Uses the real
	 * ClientID mod's own payload classes when it is installed, since its
	 * codec can only encode those. Returns null when no encodable payload
	 * can be built (callers must then skip sending).
	 */
	private static CustomPacketPayload makePayload(String channel, String text)
	{
		if(REAL_CLIENTID)
		{
			Constructor<?> ctor = REAL_PAYLOADS.get(channel);
			if(ctor == null)
				return null;
			try
			{
				return (CustomPacketPayload)ctor.newInstance(text);
			}catch(ReflectiveOperationException e)
			{
				return null;
			}
		}
		switch(channel)
		{
			case "modcheck":
				return new ModCheckPayload(text);
			case "modlist":
				return new ModListPayload(text);
			case "packlist":
				return new PackListPayload(text);
			case "clientversion":
				return new VersionPayload(text);
			default:
				return null;
		}
	}

	private static void sendPayload(String channel, String text)
	{
		CustomPacketPayload payload = makePayload(channel, text);
		if(payload != null)
			ClientPlayNetworking.send(payload);
	}

	public ClientIDSpoof()
	{
		super("ClientIDSpoof",
			"Reports a fake mod list to servers using the ClientID plugin,"
				+ " so they can't see your real mods.", Category.CLIENT);
	}

	@Override
	protected void onEnable()
	{
		listen(Events.PacketOut.class, this::onSentConnectionPacket);

		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			if(!spoof.on())
				return;
			// No ClientID plugin listening in singleplayer.
			if(mc.getCurrentServer() == null)
				return;
			String uuid = mc.getGameProfile().id().toString();
			sendPayload("modcheck", uuid);
			sendPayload("modlist", FAKE_MODS);
			sendPayload("packlist", FAKE_PACKS);
			sendPayload("clientversion", FAKE_VERSION);
		});
	}

	private void onSentConnectionPacket(Events.PacketOut event)
	{
		if(!spoof.on())
			return;
		if(!(event.packet() instanceof ServerboundCustomPayloadPacket packet))
			return;
		Identifier channel = packet.payload().type().id();
		if(!channel.getNamespace().equals("clientid"))
			return;
		// If the real ClientID mod (or anything else) tries to snitch the
		// real mod/pack list, replace it with the spoofed list instead.
		// The modcheck and version packets carry no mod info, so they
		// pass through untouched.
		switch(channel.getPath())
		{
			case "modlist":
				replacePacket(event, "modlist", FAKE_MODS);
				break;
			case "packlist":
				replacePacket(event, "packlist", FAKE_PACKS);
				break;
			default:
				break;
		}
	}

	private static void replacePacket(Events.PacketOut event,
		String channel, String text)
	{
		CustomPacketPayload forged = makePayload(channel, text);
		if(forged != null)
		{
			event.setPacket(new ServerboundCustomPayloadPacket(forged));
			return;
		}
		if(REAL_CLIENTID)
			// Real mod present but incompatible: block its report rather
			// than leak the real mod list. The server will kick us for a
			// missing report, which is preferable to snitching.
			event.cancel();
	}

	private record ModCheckPayload(String text) implements CustomPacketPayload
	{
		private static final Type<ModCheckPayload> ID = new Type<>(
			Identifier.fromNamespaceAndPath("clientid", "modcheck"));
		private static final StreamCodec<RegistryFriendlyByteBuf, ModCheckPayload> CODEC =
			StreamCodec.composite(ByteBufCodecs.STRING_UTF8,
				ModCheckPayload::text, ModCheckPayload::new);

		@Override
		public Type<ModCheckPayload> type()
		{
			return ID;
		}
	}

	private record ModListPayload(String text) implements CustomPacketPayload
	{
		private static final Type<ModListPayload> ID = new Type<>(
			Identifier.fromNamespaceAndPath("clientid", "modlist"));
		private static final StreamCodec<RegistryFriendlyByteBuf, ModListPayload> CODEC =
			StreamCodec.composite(ByteBufCodecs.STRING_UTF8,
				ModListPayload::text, ModListPayload::new);

		@Override
		public Type<ModListPayload> type()
		{
			return ID;
		}
	}

	private record PackListPayload(String text) implements CustomPacketPayload
	{
		private static final Type<PackListPayload> ID = new Type<>(
			Identifier.fromNamespaceAndPath("clientid", "packlist"));
		private static final StreamCodec<RegistryFriendlyByteBuf, PackListPayload> CODEC =
			StreamCodec.composite(ByteBufCodecs.STRING_UTF8,
				PackListPayload::text, PackListPayload::new);

		@Override
		public Type<PackListPayload> type()
		{
			return ID;
		}
	}

	private record VersionPayload(String text) implements CustomPacketPayload
	{
		private static final Type<VersionPayload> ID = new Type<>(
			Identifier.fromNamespaceAndPath("clientid", "clientversion"));
		private static final StreamCodec<RegistryFriendlyByteBuf, VersionPayload> CODEC =
			StreamCodec.composite(ByteBufCodecs.STRING_UTF8,
				VersionPayload::text, VersionPayload::new);

		@Override
		public Type<VersionPayload> type()
		{
			return ID;
		}
	}
}
