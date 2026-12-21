package com.flippingmasterminds;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class BuyLimitTrackerTest
{
	@Test
	public void countsOnlyNewFillsOfTheSameOffer()
	{
		int[] last = {4151, 40};
		assertEquals(10, BuyLimitTracker.newlyFilled(last, 4151, 50, 0, 0));
		assertEquals(0, BuyLimitTracker.newlyFilled(last, 4151, 40, 0, 0));
	}

	@Test
	public void fillsWhileLoggedOutAreCountedAgainstTheSavedState()
	{
		// 40 bought before logout; offer finished at 100 while offline.
		assertEquals(60, BuyLimitTracker.newlyFilled(new int[]{4151, 40}, 4151, 100, 0, 0));
	}

	@Test
	public void newOfferInTheSlotCountsInFull()
	{
		assertEquals(25, BuyLimitTracker.newlyFilled(null, 4151, 25, 0, 0));
		// Different item in the slot.
		assertEquals(25, BuyLimitTracker.newlyFilled(new int[]{560, 900}, 4151, 25, 0, 0));
		// Same item but the fill went backwards: the old offer was collected, this is a new one.
		assertEquals(5, BuyLimitTracker.newlyFilled(new int[]{4151, 100}, 4151, 5, 0, 0));
	}

	@Test
	public void parsesSavedSlots()
	{
		Map<Integer, int[]> slots = BuyLimitTracker.parseSlots("0,4151,40;3,560,900;bad;7,x,1");
		assertEquals(2, slots.size());
		assertArrayEquals(new int[]{4151, 40}, slots.get(0));
		assertArrayEquals(new int[]{560, 900}, slots.get(3));
		assertTrue(BuyLimitTracker.parseSlots(null).isEmpty());
	}

	@Test
	public void replacedOfferOfTheSameItemCountsInFull()
	{
		int[] last = {4151, 40, 100, 1_500_000};
		// Same offer: only the new fill counts
		assertEquals(10, BuyLimitTracker.newlyFilled(last, 4151, 50, 100, 1_500_000));
		// Collected elsewhere and replaced by a bigger or differently priced offer
		assertEquals(60, BuyLimitTracker.newlyFilled(last, 4151, 60, 200, 1_500_000));
		assertEquals(60, BuyLimitTracker.newlyFilled(last, 4151, 60, 100, 1_400_000));
	}

	@Test
	public void unknownOfferSizeKeepsTheOldBehaviour()
	{
		// Nothing saved about the offer's size and price
		assertEquals(10, BuyLimitTracker.newlyFilled(new int[]{4151, 40}, 4151, 50, 200, 1_400_000));
		// The update doesn't say
		assertEquals(10, BuyLimitTracker.newlyFilled(new int[]{4151, 40, 100, 1_500_000}, 4151, 50, 0, 0));
	}

	@Test
	public void parsesSavedSlotsWithOfferSizeAndPrice()
	{
		Map<Integer, int[]> slots = BuyLimitTracker.parseSlots("0,4151,40,100,1500000;1,560,9");
		assertArrayEquals(new int[]{4151, 40, 100, 1_500_000}, slots.get(0));
		assertArrayEquals(new int[]{560, 9}, slots.get(1));
	}

	@Test
	public void hardcoreWorldsAreSavedApartFromNormalWorlds()
	{
		// Normal worlds keep the keys saved data already uses
		assertEquals("buyLimitRecords", BuyLimitTracker.recordsKey(Market.OSRS));
		assertEquals("buyLimitSlots", BuyLimitTracker.slotsKey(Market.OSRS));
		// Other markets have profiles of their own, so the same keys are apart already
		assertEquals("buyLimitRecords", BuyLimitTracker.recordsKey(Market.of("DEADMAN")));
		// Hardcore worlds share the standard profile
		assertNotEquals(BuyLimitTracker.recordsKey(Market.OSRS), BuyLimitTracker.recordsKey(Market.HARDCORE));
		assertNotEquals(BuyLimitTracker.slotsKey(Market.OSRS), BuyLimitTracker.slotsKey(Market.HARDCORE));
	}

	@Test
	public void hardcoreLimitsAreListedAsTheirOwnAccount()
	{
		String osrs = BuyLimitTracker.AccountLimits.id("profile", Market.OSRS);
		String hc = BuyLimitTracker.AccountLimits.id("profile", Market.HARDCORE);
		assertEquals("profile", osrs);
		assertNotEquals(osrs, hc);
		assertEquals("Zezima", BuyLimitTracker.accountName("Zezima", Market.OSRS));
		assertEquals("Zezima (Hardcore worlds)", BuyLimitTracker.accountName("Zezima", Market.HARDCORE));
	}

	@Test
	public void movingTheOldSharedListDropsResetWindows()
	{
		long now = System.currentTimeMillis();
		String raw = "4151," + now + ",10;560," + (now - BuyLimitTracker.WINDOW_MS - 60_000) + ",900";

		Map<Integer, BuyLimitTracker.BuyRecord> active = new HashMap<>();
		Map<Integer, BuyLimitTracker.BuyRecord> expired = new HashMap<>();
		BuyLimitTracker.sortSaved(raw, true, active, expired);
		assertEquals(1, active.size());
		assertTrue(active.containsKey(4151));
		assertTrue("not announced as a reset", expired.isEmpty());

		// The account's own saved list: a window that reset while away is announced once
		active.clear();
		BuyLimitTracker.sortSaved(raw, false, active, expired);
		assertTrue(active.containsKey(4151));
		assertTrue(expired.containsKey(560));
	}
}
