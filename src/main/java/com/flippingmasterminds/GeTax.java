package com.flippingmasterminds;

import com.google.common.collect.ImmutableSet;

import java.util.Set;

/**
 * The Grand Exchange tax taken from the seller: 2% of each item's price, rounded down,
 * capped at 5M per item. Items under 50 gp and a short list of basic items pay nothing.
 *
 * It wasn't always so: there was no tax before {@link #TAX_START}, and until {@link #TWO_PERCENT_START}
 * it was 1% (still capped at 5M) with only bonds and some tools exempt. The dated overload
 * works out the tax of a sale made then, for trades imported from before.
 */
final class GeTax
{
	static final long MAX_PER_ITEM = 5_000_000;

	/** When the tax began, about: 9 December 2021, as Flipping Utilities dates it. */
	static final long TAX_START = 1_639_072_800_000L;
	/** When it went up to 2% and more items were exempted, about: 29 May 2025, as Flipping Utilities dates it. */
	static final long TWO_PERCENT_START = 1_748_514_600_000L;

	/** Items exempt since the tax began (as Flipping Utilities lists them). */
	private static final Set<Integer> EXEMPT_SINCE_START = ImmutableSet.of(
			13190,                                  // Old school bond
			1755, 5325, 2347, 1733, 233,            // Chisel, gardening trowel, hammer, needle, pestle and mortar
			5341, 8794, 5329, 5343, 1735, 952, 5331 // Rake, saw, secateurs, seed dibber, shears, spade, watering can
	);

	/** Items the game exempts from the tax now (from the OSRS Wiki's Grand Exchange page). */
	private static final Set<Integer> EXEMPT = ImmutableSet.<Integer>builder()
			.addAll(EXEMPT_SINCE_START)
			.add(
					3008, 3010, 3012, 3014,                 // Energy potion (4) to (1)
					882, 884, 886,                          // Bronze, iron, steel arrow
					806, 807, 808,                          // Bronze, iron, steel dart
					558,                                    // Mind rune
					365, 2309, 1891, 2140, 2142, 347, 379,  // Bass, bread, cake, cooked chicken, cooked meat, herring, lobster
					355, 2327, 351, 329, 315, 361,          // Mackerel, meat pie, pike, salmon, shrimps, tuna
					8011, 8010, 28824, 8009, 28790, 8008,   // Ardougne, Camelot, Civitas illa fortis, Falador, Kourend castle, Lumbridge teleport
					8013, 8007,                             // Teleport to house, Varrock teleport
					3853, 2552,                             // Games necklace(8), Ring of dueling(8)
					1785                                    // Glassblowing pipe
			)
			.build();

	private GeTax()
	{
	}

	/** Tax on one item sold at {@code price} now. */
	static long perItem(int itemId, long price)
	{
		if (price <= 0 || EXEMPT.contains(itemId)) return 0;
		return Math.min(price / 50, MAX_PER_ITEM);
	}

	/**
	 * Tax on one item sold at {@code price} at {@code timeMillis}, by the rules of the day.
	 * A time of 0 or less (unknown) is taken as now.
	 */
	static long perItem(int itemId, long price, long timeMillis)
	{
		if (timeMillis <= 0 || timeMillis >= TWO_PERCENT_START) return perItem(itemId, price);
		if (timeMillis < TAX_START || price <= 0 || EXEMPT_SINCE_START.contains(itemId)) return 0;
		// 1%, so items under 100 gp paid nothing
		return Math.min(price / 100, MAX_PER_ITEM);
	}

	/** The lowest sale price that leaves at least {@code net} per item once the tax is taken off. */
	static long priceForNet(int itemId, long net)
	{
		// Untaxed items (exempt, or under 50 gp) get what they sell for.
		if (perItem(itemId, net) == 0) return net;
		long price = Math.max(net, net + Math.min(net / 50, MAX_PER_ITEM) - 2);
		while (price - perItem(itemId, price) < net) price++;
		return price;
	}

	/** As {@link #priceForNet(int, long)}, by the rules at {@code timeMillis} (0 or less is now). */
	static long priceForNet(int itemId, long net, long timeMillis)
	{
		if (perItem(itemId, net, timeMillis) == 0) return net;
		// Step up by what's still short, then back down to the lowest price that's enough
		long price = net;
		long left;
		while ((left = price - perItem(itemId, price, timeMillis)) < net) price += net - left;
		while (price > net && price - 1 - perItem(itemId, price - 1, timeMillis) >= net) price--;
		return price;
	}

	/** What one item makes when bought at {@code buy} and sold at {@code sell}, after the tax. */
	static long margin(int itemId, long buy, long sell)
	{
		return sell - perItem(itemId, sell) - buy;
	}
}
