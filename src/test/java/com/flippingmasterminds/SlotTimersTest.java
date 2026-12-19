package com.flippingmasterminds;

import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

public class SlotTimersTest
{
	private static final int SCALES = 12934;

	@Test
	public void aFillSetsTheTimerBackToZero()
	{
		SlotTimers t = new SlotTimers(null);
		t.onOfferUpdate(0, false, true, SCALES, 30_000, 150, 0, false, 1_000);
		assertEquals(1_000, t.lastActivity(0, true, SCALES, 30_000, 150, 0));

		// Nothing traded: the timer keeps running
		t.onOfferUpdate(0, false, true, SCALES, 30_000, 150, 0, false, 5_000);
		assertEquals(1_000, t.lastActivity(0, true, SCALES, 30_000, 150, 0));

		// Some traded: back to zero
		t.onOfferUpdate(0, false, true, SCALES, 30_000, 150, 400, false, 9_000);
		assertEquals(9_000, t.lastActivity(0, true, SCALES, 30_000, 150, 400));
	}

	@Test
	public void aNewOfferStartsItsOwnTimer()
	{
		SlotTimers t = new SlotTimers(null);
		t.onOfferUpdate(0, false, true, SCALES, 30_000, 150, 30_000, false, 1_000);
		t.onOfferUpdate(0, false, false, SCALES, 30_000, 170, 0, false, 4_000);
		assertEquals(4_000, t.lastActivity(0, false, SCALES, 30_000, 170, 0));
		assertEquals("the old offer is gone", 0, t.lastActivity(0, true, SCALES, 30_000, 150, 30_000));
	}

	@Test
	public void theLoginReplayDoesNotClearATimer()
	{
		SlotTimers t = new SlotTimers(null);
		t.onOfferUpdate(3, false, true, SCALES, 100, 150, 10, false, 1_000);
		t.onOfferUpdate(3, true, false, 0, 0, 0, 0, true, 2_000);
		assertEquals(1_000, t.lastActivity(3, true, SCALES, 100, 150, 10));
		t.onOfferUpdate(3, true, false, 0, 0, 0, 0, false, 3_000);
		assertEquals(0, t.lastActivity(3, true, SCALES, 100, 150, 10));
	}

	@Test
	public void timersAreSavedAndReadBack()
	{
		SlotTimers t = new SlotTimers(null);
		t.onOfferUpdate(2, false, false, SCALES, 15_000, 170, 5_000, false, 123_456);
		Map<Integer, SlotTimers.Timer> read = SlotTimers.parse(SlotTimers.format(java.util.Collections.singletonMap(2,
				new SlotTimers.Timer(false, SCALES, 15_000, 170, 5_000, 123_456))));
		SlotTimers.Timer back = read.get(2);
		assertFalse(back.buy);
		assertEquals(5_000, back.traded);
		assertEquals(123_456, back.lastActivity);
	}

	@Test
	public void theClockExplainsItself()
	{
		assertEquals("Last traded 12m ago</br><col=ffff00>Recent</col>: this item usually trades every 3m"
						+ "</br>The stopwatch fills in 1h 25m if nothing trades. Full means check your price",
				GrandExchangeOverlay.clockTip(true, 12 * 60, 194, 30 * 194, PriceAge.Freshness.RECENT));
		assertEquals("Placed under a minute ago, nothing traded yet</br><col=00ff00>Fresh</col>: this item usually trades every 1h"
						+ "</br>The stopwatch fills in 1h 59m if nothing trades. Full means check your price",
				GrandExchangeOverlay.clockTip(false, 20, 3600, 7200, PriceAge.Freshness.FRESH));
		assertEquals("Last traded 2h ago</br><col=ff3030>Stale</col>: this item usually trades every 1h"
						+ "</br>Stopwatch full: far longer than usual with no trade. Check your price",
				GrandExchangeOverlay.clockTip(true, 7200, 3600, 7200, PriceAge.Freshness.STALE));
	}

	@Test
	public void eachMarketHasItsOwnSavedTimers()
	{
		assertEquals("slotTimers", SlotTimers.configKey(Market.OSRS));
		assertEquals("slotTimers", SlotTimers.configKey(null));
		assertEquals("slotTimers_HARDCORE", SlotTimers.configKey(Market.HARDCORE));
		assertEquals("slotTimers_DEADMAN", SlotTimers.configKey(Market.of("DEADMAN")));
	}
}
