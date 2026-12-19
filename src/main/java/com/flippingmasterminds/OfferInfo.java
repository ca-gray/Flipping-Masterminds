package com.flippingmasterminds;

import net.runelite.client.util.QuantityFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * The lines shown in place of the item's examine text on the GE offer screens: the latest wiki
 * prices, the break-even price, the tax (or the buy limit) and the profit after tax.
 */
final class OfferInfo
{
	private static final String GREEN = "00ff00";
	private static final String RED = "ff3030";

	/** Each line, or null when it can't be worked out. */
	String wiki;
	String breakEven;
	String tax;
	String limit;
	String profit;

	private OfferInfo()
	{
	}

	/**
	 * A sale: the price that gets back what the items cost, the tax on it, and the profit.
	 *
	 * @param price       each item's price before tax: the offer's, or what it has sold for
	 * @param quantity    the items it covers
	 * @param costEach    what each item cost; null if not known
	 * @param profit      the profit already recorded for it, used in place of working it out; null if none
	 * @param profitLabel "Profit", or "Profit if sold" while the offer is still selling
	 */
	static OfferInfo sale(String wiki, int itemId, long price, int quantity, Long costEach, Long profit, String profitLabel)
	{
		if (price <= 0 || quantity <= 0) return saleTotals(wiki, itemId, 0, 0, costEach, null, profitLabel);
		long taxEach = GeTax.perItem(itemId, price);
		if (profit == null && costEach != null && costEach > 0) profit = (price - taxEach - costEach) * quantity;
		return saleTotals(wiki, itemId, quantity, taxEach * quantity, costEach, profit, profitLabel);
	}

	/**
	 * A sale from totals worked out elsewhere, for an offer whose items sell at more than one price.
	 *
	 * @param tax    the tax on all {@code quantity} items
	 * @param profit the profit on all of them after tax; null if not known
	 */
	static OfferInfo saleTotals(String wiki, int itemId, int quantity, long tax, Long costEach, Long profit, String profitLabel)
	{
		OfferInfo info = new OfferInfo();
		info.wiki = wiki;
		if (quantity <= 0) return info;
		if (costEach != null && costEach > 0)
		{
			info.breakEven = "Break-even at your cost: " + QuantityFormatter.formatNumber(GeTax.priceForNet(itemId, costEach));
		}
		info.tax = taxLine("Tax", tax / quantity, tax);
		if (profit != null) info.profit = profitLine(profitLabel, profit, quantity);
		return info;
	}

	/**
	 * A buy: the tax, break-even sale price and profit if the items were sold at the wiki's
	 * latest insta-buy price.
	 *
	 * @param price each item's price: the offer's, or what it has bought for
	 * @param limit the buy limit line, shown in place of the tax; null to show the tax
	 */
	static OfferInfo buy(String wiki, int itemId, long price, int quantity, Long instaBuy, String limit)
	{
		OfferInfo info = new OfferInfo();
		info.wiki = wiki;
		info.limit = limit;
		if (price <= 0 || quantity <= 0) return info;
		info.breakEven = "Break-even at offer price: " + QuantityFormatter.formatNumber(GeTax.priceForNet(itemId, price));
		if (instaBuy != null && instaBuy > 0)
		{
			long taxEach = GeTax.perItem(itemId, instaBuy);
			if (limit == null) info.tax = taxLine("Tax at INB", taxEach, taxEach * quantity);
			info.profit = profitLine("Profit at INB", (instaBuy - taxEach - price) * quantity, quantity);
		}
		return info;
	}

	/**
	 * The lines joined for the widget, at most {@code maxLines} of them. When they don't all
	 * fit, the break-even goes first, then the wiki prices.
	 */
	String text(int maxLines)
	{
		List<String> lines = new ArrayList<>();
		for (String l : new String[]{wiki, breakEven, tax, limit, profit})
		{
			if (l != null) lines.add(l);
		}
		if (lines.size() > maxLines) lines.remove(breakEven);
		if (lines.size() > maxLines) lines.remove(wiki);
		while (lines.size() > Math.max(1, maxLines)) lines.remove(0);
		return String.join("<br>", lines);
	}

	/** "Tax: 32,970 (1,099 each)", or that the item pays none. */
	private static String taxLine(String label, long taxEach, long total)
	{
		if (total <= 0) return label + ": none on this item";
		return label + ": " + QuantityFormatter.formatNumber(total)
				+ " (" + QuantityFormatter.formatNumber(taxEach) + " each)";
	}

	/**
	 * "Limit: 40/70 left, resets 2h 13m", or "Limit: 70/70 left" when nothing has been bought
	 * in the window. Null if the item's limit isn't known.
	 *
	 * @param msLeft time until the window resets; ignored when nothing has been bought
	 */
	static String limitLine(int limit, int bought, long msLeft)
	{
		if (limit <= 0) return null;
		String line = "Limit: " + QuantityFormatter.formatNumber(Math.max(0, limit - bought))
				+ "/" + QuantityFormatter.formatNumber(limit) + " left";
		return bought > 0 ? line + ", resets " + BuyLimitPanel.formatTimeLeft(msLeft) : line;
	}

	/** "Profit: +365,490 (+12,183 each)", green or red. */
	private static String profitLine(String label, long profit, int quantity)
	{
		String colour = profit < 0 ? RED : GREEN;
		return label + ": <col=" + colour + ">" + signed(profit) + "</col> (" + signed(profit / quantity) + " each)";
	}

	private static String signed(long gp)
	{
		return (gp > 0 ? "+" : "") + QuantityFormatter.formatNumber(gp);
	}
}
