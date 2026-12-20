package com.flippingmasterminds;

import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import net.runelite.api.Client;
import net.runelite.api.WorldType;
import net.runelite.client.config.RuneScapeProfileType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A Grand Exchange economy: its own offers, its own trades and, for some, its own prices on the
 * OSRS Wiki prices API.
 *
 * Normal worlds and Hardcore worlds have wiki prices. Every other kind of world with its own GE
 * (Leagues, Deadman, Beta and so on, as RuneLite tells them apart by their profile type) is an
 * economy of its own with no wiki prices: trades there are tracked apart from the main game, and
 * no prices are shown.
 *
 * There is one instance per economy, so they can be compared with ==. Saved as its id, the same
 * text the two original economies were always saved as ("OSRS", "HARDCORE").
 */
@JsonAdapter(Market.Adapter.class)
final class Market
{
	private static final String API_ROOT = "https://prices.runescape.wiki/api/v2/";
	private static final Map<String, Market> BY_ID = new ConcurrentHashMap<>();

	static final Market OSRS = register(new Market("OSRS", "osrs", "Normal worlds"));
	static final Market HARDCORE = register(new Market("HARDCORE", "osrs-hc", "Hardcore worlds"));

	private final String id;
	/** The wiki prices API path, or null for an economy the wiki has no prices for. */
	private final String apiPath;
	private final String label;

	private Market(String id, String apiPath, String label)
	{
		this.id = id;
		this.apiPath = apiPath;
		this.label = label;
	}

	private static Market register(Market m)
	{
		BY_ID.put(m.id, m);
		return m;
	}

	/** The economy with this id, such as "OSRS" or "RAGING_ECHOES_LEAGUE"; null for none. */
	static Market of(String id)
	{
		if (id == null || id.trim().isEmpty()) return null;
		String key = id.trim().toUpperCase(Locale.ROOT);
		return BY_ID.computeIfAbsent(key, k -> new Market(k, null, labelFor(k)));
	}

	/**
	 * The economy of the world the player is on. Client thread only. Hardcore worlds share
	 * RuneLite's standard profile but have their own GE, so they are told apart by world type.
	 */
	static Market forWorld(Client client)
	{
		if (client.getWorldType().contains(WorldType.HARDCORE_MAIN)) return HARDCORE;
		return forProfile(RuneScapeProfileType.getCurrent(client));
	}

	/** The economy of a RuneLite profile type (not telling Hardcore worlds apart: see {@link #forWorld}). */
	static Market forProfile(RuneScapeProfileType type)
	{
		if (type == null || type == RuneScapeProfileType.STANDARD) return OSRS;
		return of(type.name());
	}

	/** Every economy known so far: the two with prices, and any other met in a file or in game. */
	static Collection<Market> known()
	{
		List<Market> out = new ArrayList<>(BY_ID.values());
		out.sort((a, b) -> a == OSRS ? -1 : b == OSRS ? 1 : a == HARDCORE ? -1 : b == HARDCORE ? 1
				: a.label.compareTo(b.label));
		return Collections.unmodifiableList(out);
	}

	/** Whether the wiki has prices for this economy. */
	boolean hasPrices()
	{
		return apiPath != null;
	}

	/**
	 * Full URL of one of this economy's wiki endpoints, e.g. {@code latest}, {@code mapping}, {@code 24h}.
	 *
	 * @throws IllegalStateException for an economy without wiki prices
	 */
	String url(String endpoint)
	{
		if (apiPath == null) throw new IllegalStateException("No wiki prices for " + id);
		return API_ROOT + apiPath + "/" + endpoint;
	}

	/** The id it is saved as. */
	String name()
	{
		return id;
	}

	/** A name to show, such as "Hardcore worlds" or "Raging Echoes League". */
	String label()
	{
		return label;
	}

	@Override
	public String toString()
	{
		return label;
	}

	/** "RAGING_ECHOES_LEAGUE" as "Raging Echoes League"; a few have names of their own. */
	static String labelFor(String id)
	{
		switch (id)
		{
			case "PVP_ARENA":
				return "PvP Arena";
			case "BETA":
				return "Beta worlds";
			case "DEADMAN":
				return "Deadman";
			default:
				StringBuilder sb = new StringBuilder();
				for (String word : id.toLowerCase(Locale.ROOT).split("_"))
				{
					if (word.isEmpty()) continue;
					if (sb.length() > 0) sb.append(' ');
					sb.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
				}
				return sb.toString();
		}
	}

	/** Saved as its id; an id not known before becomes an economy without prices. */
	static final class Adapter extends TypeAdapter<Market>
	{
		@Override
		public void write(JsonWriter out, Market value) throws IOException
		{
			if (value == null) out.nullValue();
			else out.value(value.id);
		}

		@Override
		public Market read(JsonReader in) throws IOException
		{
			if (in.peek() == JsonToken.NULL)
			{
				in.nextNull();
				return null;
			}
			return of(in.nextString());
		}
	}
}
