package com.flippingmasterminds;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;

import java.util.Collections;

import static org.junit.Assert.*;

public class PriceGraphsTest
{
	@Test
	public void aGraphIsForgottenWhenTheWikisNextPointIsDue()
	{
		// Fetched 2 minutes into a 5-minute interval: 3 minutes to go, plus the leeway
		assertEquals(180 + PriceGraphs.BUFFER_SECONDS, PriceGraphs.expirySeconds(1_000_320, 300));
		// Fetched right on a boundary: a whole interval
		assertEquals(300 + PriceGraphs.BUFFER_SECONDS, PriceGraphs.expirySeconds(1_000_200, 300));

		PriceGraphs.Series s = new PriceGraphs.Series(Collections.emptyList(), 1_000_320, 300);
		assertFalse(s.stale(1_000_320 + 190));
		assertTrue(s.stale(1_000_320 + 200));
	}

	@Test
	public void readsTheWikisTimeseries()
	{
		String json = "{\"data\":["
				+ "{\"timestamp\":1795557900,\"avgHighPrice\":630000,\"avgLowPrice\":627283.44,\"highPriceVolume\":7,\"lowPriceVolume\":9},"
				+ "{\"timestamp\":1795557600,\"avgHighPrice\":645000,\"avgLowPrice\":null,\"highPriceVolume\":5,\"lowPriceVolume\":0}"
				+ "],\"itemId\":4151,\"timestep\":300}";
		PriceGraphs.Series s = PriceGraphs.parse(json, 1_795_558_000, 3600);
		assertEquals(2, s.points.size());
		assertEquals("oldest first", 1795557600, s.points.get(0).time);
		assertNull("a missing price stays missing", s.points.get(0).low);
		assertEquals("decimals are dropped", Long.valueOf(627283), s.points.get(1).low);
		// The response's own spacing wins over the fallback
		assertEquals(1_795_558_000 + PriceGraphs.expirySeconds(1_795_558_000, 300), s.expiresAt);
		assertNull(PriceGraphs.parse("{\"error\":\"bad\"}", 0, 300));
	}

	@Test
	public void theMarketTabsAndTheGeSlotsGraphsAreKept()
	{
		PriceGraphs graphs = new PriceGraphs(null);
		long now = System.currentTimeMillis() / 1000;
		for (int i = 0; i < PriceGraphs.KEPT_IN_MEMORY + 2; i++)
		{
			graphs.keep(Market.OSRS, 1000 + i, PriceGraphs.Range.YEAR,
					new PriceGraphs.Series(Collections.emptyList(), now, 86400));
		}
		assertEquals(PriceGraphs.KEPT_IN_MEMORY, graphs.size());
		assertNull("the least recently used went first", graphs.cached(Market.OSRS, 1000, PriceGraphs.Range.YEAR));
		assertNotNull(graphs.cached(Market.OSRS, 1000 + PriceGraphs.KEPT_IN_MEMORY + 1, PriceGraphs.Range.YEAR));
	}

	@Test
	public void outOfDateGraphsLeaveMemory()
	{
		PriceGraphs graphs = new PriceGraphs(null);
		long now = System.currentTimeMillis() / 1000;
		graphs.keep(Market.OSRS, 4151, PriceGraphs.Range.DAY, new PriceGraphs.Series(Collections.emptyList(), now - 3600, 300));
		graphs.forgetStale();
		assertEquals(0, graphs.size());
	}

	@Test
	public void aMarketWithoutPricesGetsNoGraph() throws Exception
	{
		// No HTTP client: fetching would fail
		PriceGraphs graphs = new PriceGraphs(null);
		AtomicBoolean answered = new AtomicBoolean();
		AtomicReference<PriceGraphs.Series> got = new AtomicReference<>();
		graphs.load(Market.of("BETA"), 4151, PriceGraphs.Range.DAY, s ->
		{
			got.set(s);
			answered.set(true);
		});
		SwingUtilities.invokeAndWait(() -> { });
		assertTrue(answered.get());
		assertNull(got.get());
	}
}
