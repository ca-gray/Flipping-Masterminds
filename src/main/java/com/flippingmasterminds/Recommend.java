package com.flippingmasterminds;

import java.util.concurrent.TimeUnit;

/**
 * The Market tab's Recommended order: items with a margin that pays and a market busy enough to
 * fill it. Each item is judged on what one player could make from it in one 4-hour buy-limit
 * window. Items that fail any check are left out, however few that leaves: a weak item is never
 * listed to fill the page.
 *
 * So players aren't all sent to the same item, the picks are shuffled a little by a number of the
 * player's own, kept in their settings. The shuffle stays the same through a buy limit's 4 hours
 * and changes with the next. It moves a score by at most a quarter, so strong picks stay near
 * the top, and it never brings in an item that failed a check.
 */
final class Recommend
{
	/** The share of an item's 4-hour volume one player can count on buying and selling. */
	static final double MARKET_SHARE = 0.10;
	/** The least expected profit from one 4-hour window for an item to be worth listing. */
	static final long MIN_PROFIT = 100_000;
	/** An item must usually trade at least this often (seconds between trades on a side). */
	static final long MAX_GAP_S = TimeUnit.HOURS.toSeconds(1);
	/** Above this margin (as a share of the buy price) the spread is left out as stale or bait. */
	static final double MAX_MARGIN = 0.25;
	/** Above this margin the spread starts to be trusted less. */
	static final double WIDE_MARGIN = 0.10;
	/** Price moves bigger than this (percent over the last day) count against an item. */
	static final double CALM_MOVE = 10;
	/** At this margin or more, the gp tied up is paid back well enough to count in full. */
	static final double GOOD_RETURN = 0.02;
	/** How far the shuffle moves a score up or down, as a share of it. */
	static final double NUDGE = 0.25;
	/** How long the shuffle stays the same: one buy limit. */
	static final long WINDOW_MS = TimeUnit.HOURS.toMillis(4);

	private Recommend()
	{
	}

	/**
	 * How good a flip an item looks right now: its expected profit from one 4-hour window, marked
	 * down for prices going stale, a suspiciously wide margin, a big price move and a poor return
	 * on the gp tied up. 0 if it fails any check: no margin after tax, a stale price on either
	 * side, trading less than about once an hour, a margin over {@link #MAX_MARGIN}, or under
	 * {@link #MIN_PROFIT} expected.
	 *
	 * @param margin    profit per item after tax, or null if unknown
	 * @param buyTime   when the buy (insta-sell) price last traded, epoch seconds; null counts as recent
	 * @param sellTime  the same for the sell (insta-buy) price
	 * @param dayVolume items traded in the last 24 hours
	 * @param limit     the 4-hour buy limit, or 0 if unknown
	 * @param dayMove   the price's move over the last day, in percent
	 */
	static double score(long buy, Long margin, Long buyTime, Long sellTime, long dayVolume, int limit,
						double dayMove, long nowSec)
	{
		if (margin == null || margin <= 0 || buy <= 0) return 0;
		if (PriceAge.expectedGap(dayVolume, limit) > MAX_GAP_S) return 0;

		double fresh = Math.min(freshness(buyTime, nowSec, dayVolume, limit), freshness(sellTime, nowSec, dayVolume, limit));
		if (fresh <= 0) return 0;

		double spread = margin / (double) buy;
		if (spread > MAX_MARGIN) return 0;

		long quantity = quantity(dayVolume, limit);
		if (quantity < 1) return 0;
		double profit = margin * (double) quantity;
		if (profit < MIN_PROFIT) return 0;

		double factor = fresh;
		// A wide spread on an item this busy is less likely to last: down to 0.4 at the most allowed
		if (spread > WIDE_MARGIN) factor *= 1 - 0.6 * (spread - WIDE_MARGIN) / (MAX_MARGIN - WIDE_MARGIN);
		// A big swing over the day makes the margin less dependable: down to half
		double move = Math.abs(dayMove);
		if (move > CALM_MOVE) factor *= Math.max(0.5, 1 - (move - CALM_MOVE) / 40);
		// A little for the gp it ties up: a thin return on a lot of gp counts for less
		factor *= 0.6 + 0.4 * Math.min(1, spread / GOOD_RETURN);
		return profit * factor;
	}

	/**
	 * How many one player could flip in 4 hours: their share of the 4-hour volume, and no more
	 * than the buy limit.
	 */
	static long quantity(long dayVolume, int limit)
	{
		long share = (long) Math.floor(dayVolume / 6.0 * MARKET_SHARE);
		return limit > 0 ? Math.min(limit, share) : share;
	}

	/** 1 for a fresh price, less as it ages for the item, 0 once it's stale. */
	private static double freshness(Long tradedSec, long nowSec, long dayVolume, int limit)
	{
		if (tradedSec == null) return 1;
		switch (PriceAge.of(Math.max(0, nowSec - tradedSec), dayVolume, limit))
		{
			case FRESH:  return 1;
			case RECENT: return 0.8;
			case AGING:  return 0.4;
			default:     return 0;
		}
	}

	/**
	 * Where to list each item: its score shuffled by the player's own number; 0 for an item that
	 * isn't a pick.
	 *
	 * @param scores each item's {@link #score}
	 * @param ids    the items, in the same order
	 * @param seed   the player's own number
	 */
	static double[] order(double[] scores, int[] ids, long seed, long nowMs)
	{
		double[] out = new double[scores.length];
		long window = Math.floorDiv(nowMs, WINDOW_MS);
		for (int i = 0; i < scores.length; i++)
		{
			if (scores[i] <= 0) continue;
			out[i] = scores[i] * (1 + NUDGE * (2 * unit(seed, ids[i], window) - 1));
		}
		return out;
	}

	/** A number from 0 to 1 that looks random but is always the same for the same seed, item and window. */
	static double unit(long seed, int itemId, long window)
	{
		long h = seed ^ (itemId * 0x9E3779B97F4A7C15L) ^ (window * 0xC2B2AE3D27D4EB4FL);
		h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
		h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
		h ^= h >>> 31;
		return (h >>> 11) * 0x1.0p-53;
	}
}
