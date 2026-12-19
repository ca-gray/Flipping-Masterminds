package com.flippingmasterminds;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** A set of completed flips added up, overall and by how long the items were held. */
final class DeskStats
{
	/** How long a trade was held, from a quick scalp to a long-term position. */
	enum Horizon
	{
		SCALP("Scalps", "Held under 1 hour", TimeUnit.HOURS.toMillis(1)),
		DAY("Day trades", "Held 1 to 24 hours", TimeUnit.DAYS.toMillis(1)),
		SWING("Swings", "Held 1 to 7 days", TimeUnit.DAYS.toMillis(7)),
		POSITION("Positions", "Held 1 to 4 weeks", TimeUnit.DAYS.toMillis(28)),
		LONG("Long holds", "Held over 4 weeks, or sold from a long-term hold", Long.MAX_VALUE);

		final String label;
		final String tip;
		private final long under;

		Horizon(String label, String tip, long under)
		{
			this.label = label;
			this.tip = tip;
			this.under = under;
		}

		static Horizon ofHeld(long heldMs)
		{
			for (Horizon h : values())
			{
				if (heldMs < h.under) return h;
			}
			return LONG;
		}

		/** The horizon of a flip, or null if it isn't known when the items were bought. */
		static Horizon of(FlipTracker.Flip flip)
		{
			if (flip.hold) return LONG;
			return flip.buyTime > 0 && flip.sellTime > 0 ? ofHeld(flip.sellTime - flip.buyTime) : null;
		}
	}

	/** Flips added up. */
	static class Tally
	{
		long profit;
		long cost;
		long tax;
		int flips;
		int wins;

		void add(FlipTracker.Flip f)
		{
			profit += f.profit();
			// A linked flip's other costs went in as well, so its return counts them
			cost += f.cost + f.fees();
			tax += f.tax;
			flips++;
			if (f.profit() > 0) wins++;
		}

		int winRate()
		{
			return flips > 0 ? wins * 100 / flips : 0;
		}
	}

	final Tally total = new Tally();
	final Map<Horizon, Tally> horizons = new EnumMap<>(Horizon.class);
	/** Most profitable first. */
	final List<FlipTracker.Flip> ranked = new ArrayList<>();

	/** @param flips newest first; those with an unknown cost are left out */
	DeskStats(List<FlipTracker.Flip> flips)
	{
		for (Horizon h : Horizon.values())
		{
			horizons.put(h, new Tally());
		}
		for (FlipTracker.Flip f : flips)
		{
			if (!f.matched()) continue;
			total.add(f);
			ranked.add(f);
			Horizon h = Horizon.of(f);
			if (h != null) horizons.get(h).add(f);
		}

		ranked.sort(Comparator.comparingLong((FlipTracker.Flip f) -> f.profit()).reversed());
	}

	/** The profit of each of the {@code days} days up to and including {@code lastDay}, oldest first. */
	static long[] dailyProfit(List<FlipTracker.Flip> flips, LocalDate lastDay, int days, ZoneId zone)
	{
		long[] out = new long[days];
		for (FlipTracker.Flip f : flips)
		{
			if (!f.matched() || f.sellTime <= 0) continue;
			LocalDate day = Instant.ofEpochMilli(f.sellTime).atZone(zone).toLocalDate();
			long back = ChronoUnit.DAYS.between(day, lastDay);
			if (back >= 0 && back < days) out[days - 1 - (int) back] += f.profit();
		}
		return out;
	}
}
