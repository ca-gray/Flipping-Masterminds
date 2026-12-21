package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Test;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class PriceDataFetcherTest
{
	@Test
	public void parsesWikiMapping()
	{
		String json = "["
				+ "{\"examine\":\"A weapon from the abyss.\",\"id\":4151,\"members\":true,\"limit\":70,"
				+ "\"value\":120001,\"icon\":\"Abyssal whip.png\",\"name\":\"Abyssal whip\"},"
				+ "{\"id\":560,\"name\":\"Death rune\"},"
				+ "{\"id\":2},"
				+ "{\"name\":\"no id\"}"
				+ "]";
		Map<Integer, ItemMeta> meta = PriceDataFetcher.parseMapping(new Gson().fromJson(json, JsonArray.class));

		assertEquals(3, meta.size());
		assertEquals("Abyssal whip", meta.get(4151).name);
		assertEquals("Death rune", meta.get(560).name);
		assertEquals("Item 2", meta.get(2).name);
		assertEquals(70, meta.get(4151).limit);
		assertEquals(0, meta.get(560).limit);
	}

	@Test
	public void latestKeepsOneSidedPricesAndIgnoresStaleSidesForTheBaseline()
	{
		long now = 1_000_000;
		long old = now - PriceDataFetcher.MAX_PRICE_AGE_S - 1;
		String json = "{"
				+ "\"1\":{\"high\":110,\"highTime\":" + now + ",\"low\":90,\"lowTime\":" + now + "},"
				+ "\"2\":{\"high\":500,\"highTime\":" + now + ",\"low\":null,\"lowTime\":null},"
				+ "\"3\":{\"high\":800,\"highTime\":" + old + ",\"low\":200,\"lowTime\":" + now + "},"
				+ "\"4\":{\"high\":70,\"highTime\":" + old + ",\"low\":60,\"lowTime\":" + old + "}"
				+ "}";
		PriceDataFetcher.LatestPriceResult r =
				PriceDataFetcher.parseLatest(new Gson().fromJson(json, JsonObject.class), now);

		assertEquals(Long.valueOf(100), r.baseline.get(1));
		// Only a high: kept, and used on its own as the current price.
		assertEquals(Long.valueOf(500), r.high.get(2));
		assertNull(r.low.get(2));
		assertEquals(Long.valueOf(500), r.baseline.get(2));
		// Stale high: the fresh low alone is the current price.
		assertEquals(Long.valueOf(200), r.baseline.get(3));
		// Nothing traded recently: prices are known but there is no current price.
		assertEquals(Long.valueOf(70), r.high.get(4));
		assertEquals(Long.valueOf(60), r.low.get(4));
		assertNull(r.baseline.get(4));
		// Trade times are kept for the sides that have them
		assertEquals(Long.valueOf(old), r.highTime.get(3));
		assertEquals(Long.valueOf(now), r.lowTime.get(3));
		assertNull(r.lowTime.get(2));
	}

	@Test
	public void nullMappingIsEmpty()
	{
		assertTrue(PriceDataFetcher.parseMapping(null).isEmpty());
	}

	/** Answers from memory instead of the wiki, failing the price history or the item names. */
	private static PriceDataFetcher offline(boolean historyFails, boolean namesFail)
	{
		return new PriceDataFetcher(null, null)
		{
			@Override
			LatestPriceResult fetchLatestPrices(String url)
			{
				Map<Integer, Long> empty = Collections.emptyMap();
				return new LatestPriceResult(new HashMap<>(), empty, empty, empty, empty);
			}

			@Override
			PriceAndVolume fetchPricesAndVolume(String url) throws IOException
			{
				if (historyFails) throw new IOException("history down");
				return new PriceAndVolume(new HashMap<>(), new HashMap<>());
			}

			@Override
			Map<Integer, ItemMeta> fetchItemMeta(String url) throws IOException
			{
				if (namesFail) throw new IOException("names down");
				Map<Integer, ItemMeta> m = new HashMap<>();
				m.put(4151, new ItemMeta(4151, "Abyssal whip", 70));
				return m;
			}
		};
	}

	@Test
	public void itemNamesStillRefreshWhenHistoryFails() throws IOException
	{
		PriceDataFetcher.FetchResult r = offline(true, false).fetchAll(Market.OSRS);
		assertFalse(r.complete);
		assertNull(r.day);
		assertNotNull(r.itemMeta);
		assertEquals("Abyssal whip", r.itemMeta.get(4151).name);
	}

	@Test
	public void historyStillRefreshesWhenItemNamesFail() throws IOException
	{
		PriceDataFetcher.FetchResult r = offline(false, true).fetchAll(Market.OSRS);
		assertFalse(r.complete);
		assertNotNull(r.day);
		assertNull(r.itemMeta);
	}

	@Test
	public void completeWhenBothRefresh() throws IOException
	{
		assertTrue(offline(false, false).fetchAll(Market.OSRS).complete);
	}

	/** Counts the wiki calls, failing the price history and item names until told to stop. */
	private static final class Flaky extends PriceDataFetcher
	{
		boolean down = true;
		int historyCalls, nameCalls, latestCalls;

		Flaky()
		{
			super(null, null);
		}

		@Override
		LatestPriceResult fetchLatestPrices(String url)
		{
			latestCalls++;
			Map<Integer, Long> empty = Collections.emptyMap();
			return new LatestPriceResult(new HashMap<>(), empty, empty, empty, empty);
		}

		@Override
		PriceAndVolume fetchPricesAndVolume(String url) throws IOException
		{
			historyCalls++;
			if (down) throw new IOException("history down");
			return new PriceAndVolume(new HashMap<>(), new HashMap<>());
		}

		@Override
		Map<Integer, ItemMeta> fetchItemMeta(String url) throws IOException
		{
			nameCalls++;
			if (down) throw new IOException("names down");
			return new HashMap<>();
		}
	}

	@Test
	public void failedRefreshesWaitBeforeTryingAgain() throws IOException
	{
		Flaky f = new Flaky();
		long t = 1_700_000_000_000L;
		assertFalse(f.fetchAll(Market.OSRS, t).complete);
		assertEquals(1, f.historyCalls);
		assertEquals(1, f.nameCalls);

		// A minute later: the latest prices are fetched, the failed parts aren't tried yet
		f.down = false;
		assertFalse(f.fetchAll(Market.OSRS, t + 60_000).complete);
		assertEquals(2, f.latestCalls);
		assertEquals(1, f.historyCalls);
		assertEquals(1, f.nameCalls);

		// Five minutes on, both are tried again
		assertTrue(f.fetchAll(Market.OSRS, t + PriceDataFetcher.RETRY_MS).complete);
		assertEquals(1 + 5, f.historyCalls);
		assertEquals(2, f.nameCalls);
	}

	@Test
	public void aMarketWithoutPricesIsNeverFetched() throws IOException
	{
		Flaky f = new Flaky();
		PriceDataFetcher.FetchResult r = f.fetchAll(Market.of("DEADMAN"));
		assertFalse(r.complete);
		assertTrue(r.latest.baseline.isEmpty());
		assertNull(r.itemMeta);
		assertEquals(0, f.latestCalls + f.historyCalls + f.nameCalls);
	}

	@Test
	public void canRetryOnlyAfterTheWait()
	{
		assertTrue(PriceDataFetcher.canRetry(0, 1000));
		assertFalse(PriceDataFetcher.canRetry(1000, 1000 + PriceDataFetcher.RETRY_MS - 1));
		assertTrue(PriceDataFetcher.canRetry(1000, 1000 + PriceDataFetcher.RETRY_MS));
	}

	@Test
	public void theVolumeIsTheLastDays() throws IOException
	{
		PriceDataFetcher f = new PriceDataFetcher(null, null)
		{
			@Override
			LatestPriceResult fetchLatestPrices(String url)
			{
				return parseLatest(null, 0);
			}

			@Override
			PriceAndVolume fetchPricesAndVolume(String url)
			{
				long n = url.equals(Market.OSRS.url("24h")) ? 24 : 1;
				return new PriceAndVolume(Collections.singletonMap(4151, n), Collections.singletonMap(4151, n));
			}

			@Override
			Map<Integer, ItemMeta> fetchItemMeta(String url)
			{
				return new HashMap<>();
			}
		};
		PriceDataFetcher.FetchResult r = f.fetchAll(Market.OSRS);
		assertEquals(Long.valueOf(24), r.volume.get(4151));
		assertEquals(Long.valueOf(1), r.year.get(4151));
	}
}
