package com.flippingmasterminds;

import org.junit.Test;

import static com.flippingmasterminds.PriceAge.Freshness.*;
import static org.junit.Assert.*;

public class PriceAgeTest
{
	private static final long MIN = 60;

	@Test
	public void busyItemsGoStaleQuickly()
	{
		// Nature runes: 4M a day in lots of 4,500 is about a trade every 3 minutes a side
		assertEquals(194, PriceAge.expectedGap(4_000_000, 18_000));
		assertEquals(FRESH, PriceAge.of(9 * MIN, 4_000_000, 18_000));
		assertEquals(RECENT, PriceAge.of(20 * MIN, 4_000_000, 18_000));
		assertEquals(AGING, PriceAge.of(60 * MIN, 4_000_000, 18_000));
		assertEquals(STALE, PriceAge.of(100 * MIN, 4_000_000, 18_000));
	}

	@Test
	public void rareItemsStayFreshLonger()
	{
		// Twisted bow: 100 a day, a couple at a time, is about one trade an hour a side
		assertEquals(FRESH, PriceAge.of(25 * MIN, 100, 8));
		assertEquals(RECENT, PriceAge.of(50 * MIN, 100, 8));
		assertEquals(AGING, PriceAge.of(100 * MIN, 100, 8));
	}

	@Test
	public void theVeryBusiestItemsAreFreshForTwoMinutes()
	{
		assertEquals(FRESH, PriceAge.of(2 * MIN, 500_000_000, 25_000));
		assertEquals(RECENT, PriceAge.of(3 * MIN, 500_000_000, 25_000));
	}

	@Test
	public void theClockIsFullWhenThePriceGoesStale()
	{
		// Nature runes: 30 usual gaps of 194 seconds
		assertEquals(30 * 194, PriceAge.staleAfter(4_000_000, 18_000));
		// Never under 15 minutes or over 2 hours
		assertEquals(15 * MIN, PriceAge.staleAfter(500_000_000, 25_000));
		assertEquals(120 * MIN, PriceAge.staleAfter(100, 8));
	}

	@Test
	public void unknownVolumeOrLimitIsHandled()
	{
		assertEquals(24 * 60 * MIN, PriceAge.expectedGap(0, 100));
		assertEquals(FRESH, PriceAge.of(10 * MIN, 0, 100));
		assertTrue(PriceAge.expectedGap(10_000, 0) > 0);
	}
}
