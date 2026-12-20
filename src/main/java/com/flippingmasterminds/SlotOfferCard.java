package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import java.awt.*;

/**
 * Under a Market card in the GE slots list, your own offer for that item and how it sits against
 * the wiki prices above it: the side and price with how far over or under the market it is, how
 * much has filled, when it last traded, and what it would make.
 */
final class SlotOfferCard
{
	private static final Color TEXT = new Color(220, 220, 220);
	private static final Color CAPTION = Color.GRAY;
	private static final Color GAIN = new Color(90, 200, 110);
	private static final Color LOSS = new Color(225, 95, 80);
	private static final Color BUY_EDGE = new Color(80, 185, 85);
	private static final Color SELL_EDGE = new Color(215, 70, 60);

	private SlotOfferCard()
	{
	}

	/**
	 * @param latestLow  the latest insta-sell price, which a buy competes with; 0 if none
	 * @param latestHigh the latest insta-buy price, which a sale competes with; 0 if none
	 */
	static JPanel build(SlotOffer o, long latestLow, long latestHigh, long dayVolume, int limit, long nowMs)
	{
		JPanel box = new JPanel();
		box.setLayout(new BoxLayout(box, BoxLayout.Y_AXIS));
		box.setOpaque(false);
		// A strip down the left in the GE's buy or sell colour, under a line from the figures above
		box.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createMatteBorder(1, 0, 0, 0, ColorScheme.DARK_GRAY_COLOR),
				BorderFactory.createCompoundBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0),
						BorderFactory.createCompoundBorder(
								BorderFactory.createMatteBorder(0, 2, 0, 0, o.buy ? BUY_EDGE : SELL_EDGE),
								BorderFactory.createEmptyBorder(0, 6, 0, 0)))));

		long market = o.buy ? latestLow : latestHigh;
		JLabel compare = o.status == SlotOffer.Status.OPEN && market > 0
				? label(GrandExchangeOverlay.marginText(o.price, market), GrandExchangeOverlay.marginColor(o.buy, o.price, market))
				: label("", CAPTION);
		if (market > 0 && o.status == SlotOffer.Status.OPEN)
		{
			compare.setToolTipText("Your price " + QuantityFormatter.formatNumber(o.price) + " against the latest "
					+ (o.buy ? "insta-sell" : "insta-buy") + " " + QuantityFormatter.formatNumber(market));
		}
		// Each on a line of its own, as the side panel is narrow
		box.add(line(boldLabel(headline(o), TEXT), null));
		if (!compare.getText().isEmpty()) box.add(line(compare, null));

		box.add(Box.createVerticalStrut(3));
		box.add(new Progress(o));
		box.add(Box.createVerticalStrut(2));
		box.add(line(label(progressText(o), CAPTION), null));

		if (o.status == SlotOffer.Status.OPEN && o.lastActivity > 0)
		{
			long age = Math.max(0, nowMs - o.lastActivity) / 1000;
			Color c = PriceAge.of(age, dayVolume, limit).color;
			box.add(line(label(activityText(o.traded > 0, age), c), null));
		}

		// A finished or cancelled sale has left the Profit tab's stock (its flip shows what it made),
		// so what it cost is only worked out while it's still selling
		boolean worth = o.buy || o.status == SlotOffer.Status.OPEN;
		Long each = worth ? profitEach(o, latestHigh) : null;
		if (each != null)
		{
			Color c = each > 0 ? GAIN : each < 0 ? LOSS : TEXT;
			JLabel profit = label(ProfitFormat.signedGp(each) + " each", c);
			JLabel all = label(ProfitFormat.signedGp(each * o.total) + " in all", c);
			String tip = o.buy
					? "Bought at your price and sold at the latest insta-buy " + QuantityFormatter.formatNumber(latestHigh)
					+ ", after GE tax, for all " + QuantityFormatter.formatNumber(o.total)
					: "Sold at your price, after GE tax, against what your stock cost each in the Profit tab ("
					+ QuantityFormatter.formatNumber(o.costEach) + "), for all " + QuantityFormatter.formatNumber(o.total);
			profit.setToolTipText(tip);
			all.setToolTipText(tip);
			box.add(Box.createVerticalStrut(2));
			box.add(line(label(o.buy ? "If sold now" : "Against what you paid", CAPTION), profit));
			box.add(line(new JLabel(), all));
		}
		else if (!o.buy && worth)
		{
			box.add(line(label("What you paid isn't known", CAPTION), null));
		}
		return box;
	}

	/**
	 * A folded card's one line for the offer: what it is, how it sits against the market while
	 * it's open, and how far it has got. "Buying 1.46M · Overcut 11K · 3/10", "Sold 1.46M · Collect",
	 * "Buy cancelled · 3/10".
	 *
	 * @return HTML, with the comparison in its colour
	 */
	static String summary(SlotOffer o, long latestLow, long latestHigh)
	{
		String compare = compareShort(o, latestLow, latestHigh);
		return what(o) + (compare != null ? " · " + compare : "") + " · " + progressShort(o);
	}

	/** {@link #summary} without the comparison, for when the line is split in two. */
	static String summaryWithoutCompare(SlotOffer o)
	{
		return what(o) + " · " + progressShort(o);
	}

	/** "Buying 1.46M", "Sold 1.46M", "Buy cancelled". */
	private static String what(SlotOffer o)
	{
		String price = ProfitFormat.formatPrice(o.price);
		switch (o.status)
		{
			case DONE:      return (o.buy ? "Bought " : "Sold ") + price;
			case CANCELLED: return o.buy ? "Buy cancelled" : "Sale cancelled";
			default:        return (o.buy ? "Buying " : "Selling ") + price;
		}
	}

	/** "3/10", "12K/25K", or "Collect" once it's done. */
	private static String progressShort(SlotOffer o)
	{
		return o.status == SlotOffer.Status.DONE ? "Collect" : count(o.traded) + "/" + count(o.total);
	}

	/**
	 * "Overcut 11K", "Undercut 2.2K" or "At market" in its colour, as HTML; null unless the offer
	 * is open and the market price is known.
	 */
	static String compareShort(SlotOffer o, long latestLow, long latestHigh)
	{
		long market = o.buy ? latestLow : latestHigh;
		if (o.status != SlotOffer.Status.OPEN || market <= 0) return null;
		String compare = o.price == market ? "At market"
				: (o.price > market ? "Overcut " : "Undercut ") + ProfitFormat.gp(Math.abs(o.price - market));
		Color c = GrandExchangeOverlay.marginColor(o.buy, o.price, market);
		return "<font color='" + String.format("#%06x", c.getRGB() & 0xFFFFFF) + "'>" + compare + "</font>";
	}

	/** "950", "9,999", "12K": short enough for a folded card's one line. */
	private static String count(int n)
	{
		return n >= 10_000 ? ProfitFormat.gp(n) : QuantityFormatter.formatNumber(n);
	}

	/** "Buying at 1.45M", "Sold at 1.45M", "Buy cancelled at 1.45M". */
	static String headline(SlotOffer o)
	{
		String price = ProfitFormat.formatPrice(o.price);
		switch (o.status)
		{
			case DONE:      return (o.buy ? "Bought at " : "Sold at ") + price;
			case CANCELLED: return (o.buy ? "Buy cancelled at " : "Sale cancelled at ") + price;
			default:        return (o.buy ? "Buying at " : "Selling at ") + price;
		}
	}

	/** "3 / 10 bought", "All 10 sold, collect it", "Cancelled at 3 / 10 bought". */
	static String progressText(SlotOffer o)
	{
		String done = o.buy ? "bought" : "sold";
		String of = QuantityFormatter.formatNumber(o.traded) + " / " + QuantityFormatter.formatNumber(o.total) + " " + done;
		switch (o.status)
		{
			case DONE:      return "All " + QuantityFormatter.formatNumber(o.total) + " " + done + ", ready to collect";
			case CANCELLED: return "Cancelled at " + of;
			default:        return of;
		}
	}

	/** "Last traded 12m ago", or "Placed 5m ago, none traded": short, as the side panel is narrow. */
	static String activityText(boolean tradedYet, long ageSec)
	{
		String ago = ageSec < 60 ? "<1m" : ProfitFormat.formatDuration(ageSec * 1000);
		return tradedYet ? "Last traded " + ago + " ago" : "Placed " + ago + " ago, none traded";
	}

	/**
	 * What each item makes after GE tax: for a buy, bought at its price and sold at the latest
	 * insta-buy; for a sale, sold at its price against what the stock cost. Null if it can't be
	 * worked out.
	 */
	static Long profitEach(SlotOffer o, long latestHigh)
	{
		if (o.buy) return latestHigh > 0 ? GeTax.margin(o.itemId, o.price, latestHigh) : null;
		return o.costEach != null ? GeTax.margin(o.itemId, o.costEach, o.price) : null;
	}

	private static JPanel line(JComponent left, JComponent right)
	{
		JPanel p = new JPanel(new BorderLayout(6, 0));
		p.setOpaque(false);
		p.setAlignmentX(Component.LEFT_ALIGNMENT);
		p.add(left, BorderLayout.WEST);
		if (right != null) p.add(right, BorderLayout.EAST);
		p.setMaximumSize(new Dimension(Integer.MAX_VALUE, p.getPreferredSize().height));
		return p;
	}

	private static JLabel label(String text, Color color)
	{
		JLabel l = new JLabel(text);
		l.setFont(FontManager.getRunescapeSmallFont());
		l.setForeground(color);
		return l;
	}

	private static JLabel boldLabel(String text, Color color)
	{
		JLabel l = new JLabel(text);
		l.setFont(FontManager.getRunescapeBoldFont());
		l.setForeground(color);
		return l;
	}

	/** A thin bar filled as far as the offer has got, in the GE's own progress colours. */
	private static final class Progress extends JComponent
	{
		private static final Color TRACK = new Color(40, 40, 40);
		private static final Color OPEN = new Color(216, 128, 32);
		private static final Color DONE = new Color(0, 155, 0);
		private static final Color CANCELLED = new Color(140, 0, 0);
		private final SlotOffer offer;

		Progress(SlotOffer offer)
		{
			this.offer = offer;
			setAlignmentX(Component.LEFT_ALIGNMENT);
			setPreferredSize(new Dimension(10, 5));
			setMaximumSize(new Dimension(Integer.MAX_VALUE, 5));
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			int w = getWidth();
			int h = getHeight();
			g.setColor(TRACK);
			g.fillRect(0, 0, w, h);
			double share = offer.status == SlotOffer.Status.DONE ? 1
					: offer.total > 0 ? Math.min(1, offer.traded / (double) offer.total) : 0;
			g.setColor(offer.status == SlotOffer.Status.DONE ? DONE : offer.status == SlotOffer.Status.CANCELLED ? CANCELLED : OPEN);
			g.fillRect(0, 0, (int) Math.round(w * share), h);
		}
	}
}
