package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class SnowfallHatTest
{
	private static final long NOW = 1_700_000_000_000L;

	private static FlipTracker.Flip flip(long id, long profit, long sellTime, boolean linked)
	{
		FlipTracker.Flip f = new FlipTracker.Flip();
		f.id = id;
		f.cost = 100_000;
		f.revenue = 100_000 + profit;
		f.sellTime = sellTime;
		if (linked) f.linked = new FlipTracker.Linked();
		return f;
	}

	@Test
	public void aSaleOf10kOrMoreJustMadeCounts()
	{
		assertTrue(SnowfallHat.counts(flip(1, 10_000, NOW - 1000, false), Long.MAX_VALUE, NOW));
		assertFalse(SnowfallHat.counts(flip(1, 9_999, NOW - 1000, false), Long.MAX_VALUE, NOW));
	}

	@Test
	public void anOldSaleDoesNot()
	{
		assertFalse(SnowfallHat.counts(flip(1, 50_000, NOW - 60_000, false), 0, NOW));
	}

	@Test
	public void aSaleOfUnknownCostDoesNot()
	{
		FlipTracker.Flip f = flip(1, 50_000, NOW, false);
		f.cost = -1;
		assertFalse(SnowfallHat.counts(f, 0, NOW));
	}

	@Test
	public void onlyALinkedFlipMadeSinceTheLastLookCounts()
	{
		long dayAgo = NOW - 86_400_000L;
		// Numbered from 6 on: made since the last look, however long ago its trades were
		assertTrue(SnowfallHat.counts(flip(6, 12_000, dayAgo, true), 6, NOW));
		assertFalse(SnowfallHat.counts(flip(5, 80_000, dayAgo, true), 6, NOW));
		// Before the first look nothing linked counts
		assertFalse(SnowfallHat.counts(flip(6, 80_000, NOW, true), Long.MAX_VALUE, NOW));
	}

	@Test
	public void aSaleCaughtUpAtLoginDoesNot()
	{
		// Recorded a second ago, but before the login settled: it filled while logged out
		assertFalse(SnowfallHat.counts(flip(1, 50_000, NOW - 1000, false), Long.MAX_VALUE, NOW - 500, NOW));
		assertTrue(SnowfallHat.counts(flip(1, 50_000, NOW - 1000, false), Long.MAX_VALUE, NOW - 2000, NOW));
	}
}
