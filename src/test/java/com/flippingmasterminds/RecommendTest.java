package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class RecommendTest
{
	private static final long NOW = 1_800_000_000L;
	private static final int ITEM = 4151;

	/** A busy item: 120K traded a day, a 70 buy limit, both prices traded a minute ago. */
	private static double busy(long buy, long margin)
	{
		return Recommend.score(buy, margin, NOW - 60, NOW - 60, 120_000, 70, 0, NOW);
	}

	@Test
	public void aBusyItemWithAGoodMarginScoresItsExpectedProfit()
	{
		// 70 a buy limit (the limit is below 10% of the 4-hour volume) at 30K each: 2.1M, a 1.5% return
		double s = busy(2_000_000, 30_000);
		assertEquals(70 * 30_000 * (0.6 + 0.4 * 0.75), s, 1);
	}

	@Test
	public void theQuantityIsTheBuyLimitOrTenPercentOfFourHoursWhicheverIsLess()
	{
		assertEquals(70, Recommend.quantity(120_000, 70));
		// 6,000 a day is 1,000 in 4 hours, so 100
		assertEquals(100, Recommend.quantity(6_000, 25_000));
		assertEquals("no known limit: the share alone", 100, Recommend.quantity(6_000, 0));
	}

	@Test
	public void underAHundredThousandExpectedIsNotAPick()
	{
		// 70 x 1,400 = 98K
		assertEquals(0, busy(100_000, 1_400), 0);
		assertTrue(busy(100_000, 1_500) > 0);
	}

	@Test
	public void noMarginOrANegativeOneIsNotAPick()
	{
		assertEquals(0, busy(2_000_000, 0), 0);
		assertEquals(0, busy(2_000_000, -5_000), 0);
		assertEquals(0, Recommend.score(2_000_000, null, NOW, NOW, 120_000, 70, 0, NOW), 0);
	}

	@Test
	public void aQuietItemIsNotAPickWhateverItsMargin()
	{
		// 40 a day with a buy limit of 8: trades about every 3 hours a side
		assertEquals(0, Recommend.score(500_000_000, 20_000_000L, NOW - 60, NOW - 60, 40, 8, 0, NOW), 0);
	}

	@Test
	public void aStalePriceOnEitherSideIsNotAPickAndAnAgeingOneCountsForLess()
	{
		assertEquals(0, Recommend.score(2_000_000, 30_000L, NOW - 3 * 3600, NOW - 60, 120_000, 70, 0, NOW), 0);
		assertEquals(0, Recommend.score(2_000_000, 30_000L, NOW - 60, NOW - 3 * 3600, 120_000, 70, 0, NOW), 0);
		double fresh = busy(2_000_000, 30_000);
		double older = Recommend.score(2_000_000, 30_000L, NOW - 4 * 60, NOW - 60, 120_000, 70, 0, NOW);
		assertTrue(older > 0 && older < fresh);
	}

	@Test
	public void aSuspiciouslyWideMarginIsLeftOutAndAWideOneCountsForLess()
	{
		// Over 25% of the buy price
		assertEquals(0, busy(1_000_000, 260_000), 0);
		// 20%: counted, but for less than its raw profit
		double wide = busy(1_000_000, 200_000);
		assertTrue(wide > 0);
		assertTrue(wide < 70 * 200_000.0 * 0.7);
	}

	@Test
	public void aBigSwingCountsAgainstAnItem()
	{
		double calm = Recommend.score(2_000_000, 30_000L, NOW, NOW, 120_000, 70, 4, NOW);
		double swinging = Recommend.score(2_000_000, 30_000L, NOW, NOW, 120_000, 70, -30, NOW);
		assertEquals(calm / 2, swinging, 1);
	}

	@Test
	public void aThinReturnOnALotOfGpCountsForLessThanTheSameProfitOnLess()
	{
		// Both make 2.1M a buy limit: one ties up 1.4B for it, the other 70M
		double heavy = busy(20_000_000, 30_000);
		double light = busy(1_000_000, 30_000);
		assertTrue(light > heavy);
	}

	@Test
	public void everyPickIsShuffledByAtMostAQuarterAndNonPicksStayOut()
	{
		double[] scores = {27_000_000, 1_000_000, 450_000, 0};
		int[] ids = {1, 2, 3, 4};
		double[] order = Recommend.order(scores, ids, 42, 0);
		for (int i = 0; i < 3; i++)
		{
			assertTrue("an outlier doesn't push the rest out", order[i] > 0);
			assertTrue(order[i] >= scores[i] * 0.75 && order[i] <= scores[i] * 1.25);
		}
		assertEquals(0, order[3], 0);
	}

	@Test
	public void theShuffleHoldsThroughABuyLimitAndDiffersBetweenPlayers()
	{
		double[] scores = new double[40];
		int[] ids = new int[40];
		for (int i = 0; i < 40; i++)
		{
			scores[i] = 1_000_000;
			ids[i] = 1000 + i;
		}
		long start = 10 * Recommend.WINDOW_MS;
		assertArrayEquals(Recommend.order(scores, ids, 7, start), Recommend.order(scores, ids, 7, start + Recommend.WINDOW_MS - 1), 0);
		assertFalse(java.util.Arrays.equals(Recommend.order(scores, ids, 7, start), Recommend.order(scores, ids, 7, start + Recommend.WINDOW_MS)));
		assertFalse(java.util.Arrays.equals(Recommend.order(scores, ids, 7, start), Recommend.order(scores, ids, 8, start)));
	}

	@Test
	public void nothingToRecommendGivesNothing()
	{
		double[] order = Recommend.order(new double[]{0, 0}, new int[]{1, 2}, 1, 0);
		assertEquals(0, order[0], 0);
		assertEquals(0, order[1], 0);
	}

	@Test
	public void theShuffleNumberIsBetweenZeroAndOne()
	{
		for (int i = 0; i < 1000; i++)
		{
			double u = Recommend.unit(i * 31L, ITEM + i, i);
			assertTrue(u >= 0 && u < 1);
		}
	}
}
