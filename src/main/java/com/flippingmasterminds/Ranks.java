package com.flippingmasterminds;

import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Flipping Masterminds ranks a player has earned from their own flips. A play rank comes
 * from the profit of single plays: one flip, or the flips of one item an account held all at
 * the same moment, as one investment. A profit rank comes from all the profit logged. Each flip
 * counts towards one play, and each play one requirement, so Midas needs four plays in all.
 */
final class Ranks
{
	private static final long M = 1_000_000L;
	private static final long B = 1_000_000_000L;

	static final Color BLUE   = new Color(70, 135, 235);
	static final Color ORANGE = new Color(240, 140, 40);
	static final Color YELLOW = new Color(240, 205, 50);
	static final Color GREEN  = new Color(60, 180, 90);
	static final Color PINK   = new Color(235, 100, 170);
	static final Color BLACK  = new Color(12, 12, 12);
	static final Color BROWN  = new Color(140, 92, 52);

	/** The smallest single-flip profit that counts towards a play rank; bigger flips are kept when archived. */
	static final long MIN_PLAY_PROFIT = 20 * M;

	/** Ranks earned from single flips, lowest first. */
	enum Play
	{
		EXIT_LIQ("Exit Liq", BROWN, "Every flipper starts here"),
		MERCHER("Mercher", BLUE, "20M profit from one flip"),
		ELITE("Elite", ORANGE, "100M profit from one flip"),
		MIDAS("Midas", YELLOW, "One flip of 500M profit and three more of 100M"),
		MASTERMIND("Mastermind", GREEN, "One flip of 3B profit and three more of 500M");

		final String label;
		final Color color;
		final String requirement;

		Play(String label, Color color, String requirement)
		{
			this.label = label;
			this.color = color;
			this.requirement = requirement;
		}

		Play next()
		{
			return ordinal() + 1 < values().length ? values()[ordinal() + 1] : null;
		}
	}

	/** Ranks earned from all the profit logged, lowest first. */
	enum Total
	{
		PENNIES("Pennies", "Under 500M", Long.MIN_VALUE, BROWN),
		TRADER("Trader", "500M", 500 * M, BLUE),
		BROKER("Broker", "2B", 2 * B, ORANGE),
		TYCOON("Tycoon", "5B", 5 * B, YELLOW),
		MAGNATE("Magnate", "10B", 10 * B, GREEN),
		MOGUL("Mogul", "50B", 50 * B, PINK),
		KINGPIN("Kingpin", "100B", 100 * B, BLACK);

		final String label;
		final String amount;
		final long needed;
		final Color color;

		Total(String label, String amount, long needed, Color color)
		{
			this.label = label;
			this.amount = amount;
			this.needed = needed;
			this.color = color;
		}

		Total next()
		{
			return ordinal() + 1 < values().length ? values()[ordinal() + 1] : null;
		}
	}

	private Ranks()
	{
	}

	/**
	 * The profit of each play the flips make. Flips of one item on one account that were all held
	 * at the same moment (each bought before, and sold after, that moment) are one play. The
	 * moment holding the most profit is taken first, then the next from the flips left, so each
	 * flip is in one play only. A flip whose buy time isn't known is a play of its own.
	 */
	static List<Long> playProfits(List<FlipTracker.Flip> flips)
	{
		Map<String, List<FlipTracker.Flip>> byItem = new HashMap<>();
		List<Long> out = new ArrayList<>();
		for (FlipTracker.Flip f : flips)
		{
			if (!f.matched()) continue;
			if (f.buyTime <= 0 || f.sellTime <= 0 || f.linked != null)
			{
				out.add(f.profit());
				continue;
			}
			byItem.computeIfAbsent(f.account + ":" + f.market() + ":" + f.itemId, k -> new ArrayList<>()).add(f);
		}
		for (List<FlipTracker.Flip> item : byItem.values())
		{
			// Runs of flips whose holding times overlap; flips in different runs were never held together
			item.sort(Comparator.comparingLong(f -> f.buyTime));
			List<FlipTracker.Flip> run = new ArrayList<>();
			long runEnd = Long.MIN_VALUE;
			for (FlipTracker.Flip f : item)
			{
				if (!run.isEmpty() && f.buyTime > runEnd)
				{
					addPlays(run, out);
					run = new ArrayList<>();
				}
				run.add(f);
				runEnd = run.size() == 1 ? sold(f) : Math.max(runEnd, sold(f));
			}
			addPlays(run, out);
		}
		return out;
	}

	/** When a flip was sold, never before it was bought. */
	private static long sold(FlipTracker.Flip f)
	{
		return Math.max(f.buyTime, f.sellTime);
	}

	/** Split a run of overlapping flips into plays, the most profitable moment first. */
	private static void addPlays(List<FlipTracker.Flip> run, List<Long> out)
	{
		List<FlipTracker.Flip> left = new ArrayList<>(run);
		while (!left.isEmpty())
		{
			// Sweep the buys and sales in time order. The most profit is held just after some buy;
			// at the same time, buys come before sales, as a flip is held on the moment it sells.
			int n = left.size();
			long[][] events = new long[n * 2][];
			for (int i = 0; i < n; i++)
			{
				FlipTracker.Flip f = left.get(i);
				events[i * 2] = new long[]{f.buyTime, 0, f.profit()};
				events[i * 2 + 1] = new long[]{sold(f), 1, -f.profit()};
			}
			java.util.Arrays.sort(events, Comparator.<long[]>comparingLong(e -> e[0]).thenComparingLong(e -> e[1]));
			long sum = 0;
			long bestAt = 0;
			long bestSum = Long.MIN_VALUE;
			for (long[] e : events)
			{
				sum += e[2];
				if (e[1] == 0 && sum > bestSum)
				{
					bestSum = sum;
					bestAt = e[0];
				}
			}
			long moment = bestAt;
			left.removeIf(f -> f.buyTime <= moment && sold(f) >= moment);
			out.add(bestSum);
		}
	}

	/** The highest play rank the plays earn; Exit Liq until one makes 20M. */
	static Play play(List<Long> profits)
	{
		List<Long> best = new ArrayList<>(profits);
		best.sort(Collections.reverseOrder());
		// The biggest flip meets the top requirement; the next three the other
		long first = at(best, 0);
		long fourth = at(best, 3);
		if (first >= 3 * B && fourth >= 500 * M) return Play.MASTERMIND;
		if (first >= 500 * M && fourth >= 100 * M) return Play.MIDAS;
		if (first >= 100 * M) return Play.ELITE;
		if (first >= MIN_PLAY_PROFIT) return Play.MERCHER;
		return Play.EXIT_LIQ;
	}

	/** The highest profit rank the total earns; Pennies under 500M. */
	static Total total(long profit)
	{
		Total rank = Total.PENNIES;
		for (Total t : Total.values())
		{
			if (profit >= t.needed) rank = t;
		}
		return rank;
	}

	private static long at(List<Long> sorted, int i)
	{
		return i < sorted.size() ? sorted.get(i) : Long.MIN_VALUE;
	}
}
