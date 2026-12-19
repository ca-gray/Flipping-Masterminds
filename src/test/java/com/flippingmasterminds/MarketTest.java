package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.runelite.client.config.RuneScapeProfileType;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class MarketTest
{
	private final Gson gson = new Gson();

	@Test
	public void theSameIdIsTheSameMarket()
	{
		assertSame(Market.OSRS, Market.of("OSRS"));
		assertSame(Market.HARDCORE, Market.of("hardcore"));
		assertSame(Market.HARDCORE, Market.of(" HARDCORE "));
		Market league = Market.of("RAGING_ECHOES_LEAGUE");
		assertSame(league, Market.of("raging_echoes_league"));
		assertTrue(Market.known().contains(league));
		assertNull(Market.of(null));
		assertNull(Market.of("  "));
	}

	@Test
	public void profilesMapToTheirOwnMarkets()
	{
		assertSame(Market.OSRS, Market.forProfile(null));
		assertSame(Market.OSRS, Market.forProfile(RuneScapeProfileType.STANDARD));
		Market beta = Market.forProfile(RuneScapeProfileType.BETA);
		assertEquals("BETA", beta.name());
		assertFalse(beta.hasPrices());
	}

	@Test
	public void labels()
	{
		assertEquals("Normal worlds", Market.OSRS.label());
		assertEquals("Hardcore worlds", Market.HARDCORE.label());
		assertEquals("Raging Echoes League", Market.labelFor("RAGING_ECHOES_LEAGUE"));
		assertEquals("PvP Arena", Market.labelFor("PVP_ARENA"));
		assertEquals("Beta worlds", Market.labelFor("BETA"));
		assertEquals("Deadman", Market.labelFor("DEADMAN"));
		assertEquals("Quest Speedrunning", Market.of("QUEST_SPEEDRUNNING").label());
		assertEquals("Hardcore worlds", Market.HARDCORE.toString());
	}

	@Test
	public void onlyTheTwoMainMarketsHavePrices()
	{
		assertTrue(Market.OSRS.hasPrices());
		assertTrue(Market.HARDCORE.hasPrices());
		assertFalse(Market.of("DEADMAN").hasPrices());
		assertEquals("https://prices.runescape.wiki/api/v2/osrs/latest", Market.OSRS.url("latest"));
		assertEquals("https://prices.runescape.wiki/api/v2/osrs-hc/mapping", Market.HARDCORE.url("mapping"));
	}

	@Test(expected = IllegalStateException.class)
	public void noUrlForAMarketWithoutPrices()
	{
		Market.of("DEADMAN").url("latest");
	}

	@Test
	public void savedAsItsId()
	{
		assertEquals("\"OSRS\"", gson.toJson(Market.OSRS));
		assertEquals("\"HARDCORE\"", gson.toJson(Market.HARDCORE));
		assertEquals("null", gson.toJson(null, Market.class));
	}

	@Test
	public void readsBackOldAndNewIds()
	{
		// As the two original markets were always saved
		assertSame(Market.OSRS, gson.fromJson("\"OSRS\"", Market.class));
		assertSame(Market.HARDCORE, gson.fromJson("\"HARDCORE\"", Market.class));
		assertNull(gson.fromJson("null", Market.class));

		// An id not met before becomes a market of its own, without prices
		Market unknown = gson.fromJson("\"SOME_FUTURE_MODE\"", Market.class);
		assertEquals("SOME_FUTURE_MODE", unknown.name());
		assertEquals("Some Future Mode", unknown.label());
		assertFalse(unknown.hasPrices());
		assertSame(unknown, Market.of("SOME_FUTURE_MODE"));

		List<Market> list = gson.fromJson("[\"OSRS\",\"HARDCORE\",\"SOME_FUTURE_MODE\"]",
				new TypeToken<List<Market>>(){}.getType());
		assertSame(Market.OSRS, list.get(0));
		assertSame(Market.HARDCORE, list.get(1));
		assertSame(unknown, list.get(2));
		assertEquals("[\"OSRS\",\"HARDCORE\",\"SOME_FUTURE_MODE\"]", gson.toJson(list));
	}

	@Test
	public void theNormalMarketIsListedFirst()
	{
		Market.of("DEADMAN");
		List<Market> known = new java.util.ArrayList<>(Market.known());
		assertSame(Market.OSRS, known.get(0));
		assertSame(Market.HARDCORE, known.get(1));
	}

	@Test
	public void gameModeAutoFollowsAPricedWorldAndKeepsTheLastOtherwise()
	{
		Market deadman = Market.of("DEADMAN");
		assertSame(Market.HARDCORE, GameMode.AUTO.market(Market.HARDCORE, Market.OSRS));
		assertSame(Market.OSRS, GameMode.AUTO.market(Market.OSRS, Market.HARDCORE));
		assertSame(Market.HARDCORE, GameMode.AUTO.market(deadman, Market.HARDCORE));
		assertSame(Market.OSRS, GameMode.AUTO.market(null, null));
		assertSame(Market.OSRS, GameMode.AUTO.market(deadman, deadman));
		assertSame(Market.OSRS, GameMode.OSRS.market(Market.HARDCORE, Market.HARDCORE));
		assertSame(Market.HARDCORE, GameMode.HARDCORE.market(deadman, Market.OSRS));
	}
}
