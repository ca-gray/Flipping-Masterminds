package com.flippingmasterminds;

import net.runelite.client.util.QuantityFormatter;

import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Search query for the GE history:
 *
 * <pre>
 *   whip            name contains "whip"
 *   >100m           total over 100m          (also &lt;, &gt;=, &lt;=, =)
 *   1m-5m           total between 1m and 5m
 *   each>1m         price per item over 1m   (also per / i / individual)
 *   whip >1m <3m    combine freely
 *   #123            the trades of flip 123 in the Profit tab
 * </pre>
 */
class GeHistoryFilter
{
	private static final Pattern FLIP = Pattern.compile("(?<![\\w#])#(\\d+)(?!\\w)");
	/** Before the flip was bought, and after it sold, that its trades can still have been collected. */
	private static final long BEFORE_MS = 60_000;
	private static final long AFTER_MS = 60 * 60_000;

	/**
	 * Which trades a flip was made of: its item (or a linked flip's items), traded from when it was
	 * bought until an hour after it sold (a trade's time is when it was collected, which can be a
	 * little later).
	 */
	static final class FlipWindow
	{
		final java.util.Set<Integer> items;
		final long from;
		final long to;

		FlipWindow(int itemId, long buyTime, long sellTime)
		{
			this(java.util.Collections.singleton(itemId), buyTime, sellTime);
		}

		FlipWindow(java.util.Set<Integer> items, long buyTime, long sellTime)
		{
			this.items = items;
			this.from = (buyTime > 0 ? buyTime : sellTime) - BEFORE_MS;
			this.to = sellTime + AFTER_MS;
		}

		boolean test(GeHistoryEntry e)
		{
			return items.contains(e.itemId) && e.timestamp >= from && e.timestamp <= to;
		}
	}
	private static final String NUMBER = "[0-9]+(?:\\.[0-9]+)?[kmb]?";
	private static final Pattern VALUE = Pattern.compile(
			"(?:(?<![\\w.])(?<mode>each|per|individual|iv|i)\\s*)?"
					+ "(?:(?<op>>=|<=|[<>=])\\s*(?<num>" + NUMBER + ")"
					+ "|(?<![\\w.])(?<num1>" + NUMBER + ")\\s*-\\s*(?<num2>" + NUMBER + "))(?![\\w.])",
			Pattern.CASE_INSENSITIVE);

	private static class Condition
	{
		boolean each;
		String op;
		long a;
		long b;

		boolean test(GeHistoryEntry e)
		{
			long v = each ? e.each : e.total;
			if (op == null) return v >= a && v <= b;
			switch (op)
			{
				case ">":  return v > a;
				case "<":  return v < a;
				case ">=": return v >= a;
				case "<=": return v <= a;
				default:   return v == a;
			}
		}
	}

	private final String name;
	private final List<Condition> conditions;
	/** Flips searched for by number; null in the list for one that doesn't exist, which matches nothing. */
	private final List<FlipWindow> flips;

	private GeHistoryFilter(String name, List<Condition> conditions, List<FlipWindow> flips)
	{
		this.name       = name;
		this.conditions = conditions;
		this.flips      = flips;
	}

	/** @return the parsed filter, or null if the query is blank */
	static GeHistoryFilter parse(String query)
	{
		return parse(query, id -> null);
	}

	/**
	 * @param flipLookup the flip with a number, or null if there is none
	 * @return the parsed filter, or null if the query is blank
	 */
	static GeHistoryFilter parse(String query, LongFunction<FlipWindow> flipLookup)
	{
		if (query == null || query.trim().isEmpty()) return null;

		List<FlipWindow> flips = new ArrayList<>();
		StringBuffer noFlips = new StringBuffer();
		Matcher f = FLIP.matcher(query);
		while (f.find())
		{
			FlipWindow w;
			try
			{
				w = flipLookup.apply(Long.parseLong(f.group(1)));
			}
			catch (NumberFormatException e)
			{
				w = null;
			}
			flips.add(w);
			f.appendReplacement(noFlips, " ");
		}
		f.appendTail(noFlips);
		query = noFlips.toString();

		List<Condition> conditions = new ArrayList<>();
		StringBuffer rest = new StringBuffer();
		Matcher m = VALUE.matcher(query);
		while (m.find())
		{
			Condition c = new Condition();
			c.each = m.group("mode") != null;
			try
			{
				if (m.group("op") != null)
				{
					c.op = m.group("op");
					c.a  = QuantityFormatter.parseQuantity(m.group("num").toLowerCase(Locale.ROOT));
				}
				else
				{
					long x = QuantityFormatter.parseQuantity(m.group("num1").toLowerCase(Locale.ROOT));
					long y = QuantityFormatter.parseQuantity(m.group("num2").toLowerCase(Locale.ROOT));
					c.a = Math.min(x, y);
					c.b = Math.max(x, y);
				}
			}
			catch (ParseException e)
			{
				continue; // leave it in the name text
			}
			conditions.add(c);
			m.appendReplacement(rest, " ");
		}
		m.appendTail(rest);

		String name = rest.toString().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
		return new GeHistoryFilter(name, conditions, flips);
	}

	boolean matches(GeHistoryEntry entry, String itemName)
	{
		if (!name.isEmpty()
				&& (itemName == null || !itemName.toLowerCase(Locale.ROOT).contains(name)))
		{
			return false;
		}
		for (Condition c : conditions)
		{
			if (!c.test(entry)) return false;
		}
		for (FlipWindow w : flips)
		{
			if (w == null || !w.test(entry)) return false;
		}
		return true;
	}
}
