package com.flippingmasterminds;

import java.awt.Color;

/**
 * How fresh an item's latest buy or sell price is. An age means different things for different
 * items: ten minutes without a trade is normal for a Twisted bow but a long time for Nature
 * runes. So the age is judged against how long that item usually goes between trades, worked
 * out from its 24-hour volume and its buy limit.
 */
final class PriceAge
{
	private static final long MINUTE = 60;
	private static final long DAY = 24 * 60 * MINUTE;
	/** The trade size assumed for an item with no known buy limit. */
	private static final int DEFAULT_LOT = 10;

	enum Freshness
	{
		FRESH("fresh", new Color(90, 200, 110)),
		RECENT("recent", new Color(235, 200, 70)),
		AGING("getting old", new Color(240, 140, 50)),
		STALE("stale", new Color(225, 95, 80));

		final String label;
		final Color color;

		Freshness(String label, Color color)
		{
			this.label = label;
			this.color = color;
		}
	}

	private PriceAge()
	{
	}

	/**
	 * About how many seconds one side of the market (buys or sells) goes between trades. A
	 * trade is taken to be a quarter of the buy limit, so cheap items that move in big lots
	 * count fewer trades for their volume than expensive ones bought a few at a time.
	 */
	static long expectedGap(long dayVolume, int limit)
	{
		if (dayVolume <= 0) return DAY;
		long lot = limit > 0 ? Math.max(1, limit / 4) : DEFAULT_LOT;
		double tradesPerSide = Math.max(1.0, dayVolume / (double) lot) / 2;
		return Math.max(1, Math.min(DAY, Math.round(DAY / tradesPerSide)));
	}

	/**
	 * Fresh within 3 usual gaps, recent within 10, getting old within 30, stale after that.
	 * Each limit is kept between bounds so a busy item isn't stale after a few minutes and a
	 * rare one isn't fresh for hours: fresh 2-30 minutes, recent 5-60, getting old 15-120.
	 */
	static Freshness of(long ageSec, long dayVolume, int limit)
	{
		long gap = expectedGap(dayVolume, limit);
		if (ageSec <= clamp(3 * gap, 2 * MINUTE, 30 * MINUTE)) return Freshness.FRESH;
		if (ageSec <= clamp(10 * gap, 5 * MINUTE, 60 * MINUTE)) return Freshness.RECENT;
		if (ageSec <= staleAfter(dayVolume, limit)) return Freshness.AGING;
		return Freshness.STALE;
	}

	/** Seconds after which a price (or an offer's wait) is stale for the item: 30 usual gaps, 15 to 120 minutes. */
	static long staleAfter(long dayVolume, int limit)
	{
		return clamp(30 * expectedGap(dayVolume, limit), 15 * MINUTE, 120 * MINUTE);
	}

	private static long clamp(long v, long min, long max)
	{
		return Math.max(min, Math.min(max, v));
	}
}
