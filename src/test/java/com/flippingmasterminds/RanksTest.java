package com.flippingmasterminds;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class RanksTest
{
	private static final long M = 1_000_000L;
	private static final long B = 1_000_000_000L;

	@Test
	public void playRanksComeFromSingleFlips()
	{
		assertEquals(Ranks.Play.EXIT_LIQ, Ranks.play(Collections.emptyList()));
		assertEquals(Ranks.Play.EXIT_LIQ, Ranks.play(Arrays.asList(19 * M, 19 * M, 19 * M)));
		assertEquals(Ranks.Play.MERCHER, Ranks.play(Arrays.asList(5 * M, 20 * M)));
		assertEquals(Ranks.Play.ELITE, Ranks.play(Collections.singletonList(100 * M)));
	}

	@Test
	public void midasNeedsA500mFlipAndThreeMoreOf100m()
	{
		assertEquals("the 500M flip doesn't count twice", Ranks.Play.ELITE,
				Ranks.play(Arrays.asList(500 * M, 100 * M, 100 * M)));
		assertEquals(Ranks.Play.MIDAS, Ranks.play(Arrays.asList(100 * M, 500 * M, 100 * M, 100 * M)));
	}

	@Test
	public void mastermindNeedsA3bFlipAndThreeMoreOf500m()
	{
		assertEquals(Ranks.Play.MIDAS, Ranks.play(Arrays.asList(3 * B, 500 * M, 500 * M, 100 * M)));
		assertEquals(Ranks.Play.MASTERMIND, Ranks.play(Arrays.asList(500 * M, 3 * B, 500 * M, 600 * M)));
	}

	@Test
	public void profitRanksComeFromTheTotal()
	{
		assertEquals(Ranks.Total.PENNIES, Ranks.total(-5 * M));
		assertEquals(Ranks.Total.PENNIES, Ranks.total(499 * M));
		assertEquals(Ranks.Total.TRADER, Ranks.total(500 * M));
		assertEquals(Ranks.Total.BROKER, Ranks.total(2 * B));
		assertEquals(Ranks.Total.MAGNATE, Ranks.total(49 * B));
		assertEquals(Ranks.Total.KINGPIN, Ranks.total(250 * B));
	}

	private static final long DAY = 86_400_000L;

	private static FlipTracker.Flip flip(long account, int itemId, long boughtDay, long soldDay, long profit)
	{
		FlipTracker.Flip f = new FlipTracker.Flip();
		f.account = account;
		f.market = Market.OSRS;
		f.itemId = itemId;
		f.quantity = 1;
		f.cost = 100 * M;
		f.revenue = 100 * M + profit;
		f.buyTime = boughtDay * DAY;
		f.sellTime = soldDay * DAY;
		return f;
	}

	private static List<Long> sorted(List<Long> plays)
	{
		List<Long> out = new ArrayList<>(plays);
		out.sort(Collections.reverseOrder());
		return out;
	}

	@Test
	public void flipsOfAnItemHeldAtTheSameTimeAreOnePlay()
	{
		// The 3rd age druidic cloaks: one held throughout, two with it from the 12th, one bought after another sold
		List<Long> plays = Ranks.playProfits(Arrays.asList(
				flip(1, 23345, 10, 19, 250 * M),
				flip(1, 23345, 12, 19, 246 * M),
				flip(1, 23345, 13, 14, 268 * M),
				flip(1, 23345, 16, 16, 334 * M)));
		// The 16th holds three (830M); the 268M one sold on the 14th is a play of its own
		assertEquals(Arrays.asList(830 * M, 268 * M), sorted(plays));
	}

	@Test
	public void flipsHeldAtDifferentTimesOrOnOtherAccountsStayApart()
	{
		List<Long> plays = Ranks.playProfits(Arrays.asList(
				flip(1, 23345, 1, 2, 100 * M),
				flip(1, 23345, 3, 4, 100 * M),
				flip(2, 23345, 1, 4, 100 * M),
				flip(1, 4151, 1, 4, 100 * M)));
		assertEquals(Arrays.asList(100 * M, 100 * M, 100 * M, 100 * M), plays);
	}

	@Test
	public void aLossHeldAlongsideCountsAgainstThePlay()
	{
		List<Long> plays = Ranks.playProfits(Arrays.asList(
				flip(1, 21003, 1, 5, 300 * M),
				flip(1, 21003, 2, 3, -50 * M)));
		// The moment holding only the winner (day 1) is worth more than both together
		assertEquals(Arrays.asList(300 * M, -50 * M), sorted(plays));
	}
}
