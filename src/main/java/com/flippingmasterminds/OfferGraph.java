package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.Stroke;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;

/**
 * What the GE slots' graphs draw: the Market tab's graph symbol on the slot itself, and, while
 * it's hovered, a panel with the last 24 hours and the offer plotted on it. Beyond the two price
 * lines the panel shows what a plain graph doesn't: the spread between them, the stretches of
 * the day the offer's price would have filled, how busy the item was, and how the price compares
 * with the latest trade.
 */
final class OfferGraph
{
	/** The icon's width and height: the Market tab's, drawn as it is so it stays sharp. */
	static final int ICON_SIZE = MarketIcons.SIZE;
	static final int PANEL_WIDTH = 236;
	static final int PANEL_HEIGHT = 160;

	private static final Color PANEL_BG = new Color(24, 22, 19, 238);
	private static final Color PANEL_RIM = new Color(255, 255, 255, 38);
	private static final Color GRID = new Color(255, 255, 255, 22);
	private static final Color SPREAD = new Color(255, 255, 255, 20);
	private static final Color VOLUME = new Color(255, 255, 255, 26);
	private static final Color FILLS = new Color(60, 200, 90);
	private static final Color NO_FILLS = new Color(255, 255, 255, 24);
	private static final Color GOOD = new Color(80, 215, 110);
	private static final Color MIDDLING = new Color(240, 205, 60);
	private static final Color POOR = new Color(255, 140, 50);
	private static final Color MUTED = new Color(160, 160, 160);
	private static final long DAY = 24 * 3600;

	private OfferGraph()
	{
	}

	/** One offer and what's known of its item, for the panel. */
	static final class Offer
	{
		final String name;
		final boolean buy;
		final long price;
		final int traded;
		final int total;
		/** When it was placed, in seconds; 0 if not known. */
		final long placedSec;
		/** The latest trade on its side (insta-sell for a buy, insta-buy for a sale), or null. */
		final Long latest;

		Offer(String name, boolean buy, long price, int traded, int total, long placedSec, Long latest)
		{
			this.name = name;
			this.buy = buy;
			this.price = price;
			this.traded = traded;
			this.total = total;
			this.placedSec = placedSec;
			this.latest = latest;
		}
	}

	/** The icon: the same graph symbol as the Market tab's cards, so it's known at a glance. */
	static void drawIcon(Graphics2D g, int x, int y)
	{
		MarketIcons.GRAPH_OPEN.paintIcon(null, g, x, y);
	}

	/** Whether an offer at its price would have filled at this point; null if no trade on its side. */
	private static Boolean wouldFill(PriceGraphs.Point p, boolean buy, long price)
	{
		// A buy fills when sellers took a price at or under it; a sale when buyers paid at or over it
		Long side = buy ? p.low : p.high;
		if (side == null) return null;
		return buy ? price >= side : price <= side;
	}

	/** The share of the day's points with a trade on the offer's side at which it would have filled, 0 to 1; -1 if none. */
	static double fillShare(List<PriceGraphs.Point> points, boolean buy, long price)
	{
		int seen = 0, fills = 0;
		for (PriceGraphs.Point p : points)
		{
			Boolean f = wouldFill(p, buy, price);
			if (f == null) continue;
			seen++;
			if (f) fills++;
		}
		return seen == 0 ? -1 : (double) fills / seen;
	}

	/** The panel, with its top-left corner at x, y. {@code series} is null while it loads. */
	static void drawPanel(Graphics2D g, int x, int y, Offer offer, PriceGraphs.Series series, boolean failed, long nowSec)
	{
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		Color side = offer.buy ? PriceGraphView.LOW : PriceGraphView.HIGH;
		int w = PANEL_WIDTH, h = PANEL_HEIGHT, pad = 8;

		// A dark card with a thin rim and a line of the offer's side colour along its top
		RoundRectangle2D card = new RoundRectangle2D.Double(x, y, w, h, 8, 8);
		g.setColor(new Color(0, 0, 0, 90));
		g.fill(new RoundRectangle2D.Double(x + 2, y + 3, w, h, 8, 8));
		g.setColor(PANEL_BG);
		g.fill(card);
		Shape clip = g.getClip();
		g.clip(card);
		g.setColor(side);
		g.fillRect(x, y, w, 2);
		g.setClip(clip);
		g.setColor(PANEL_RIM);
		g.draw(new RoundRectangle2D.Double(x + 0.5, y + 0.5, w - 1, h - 1, 8, 8));

		g.setFont(FontManager.getRunescapeBoldFont());
		FontMetrics bold = g.getFontMetrics();
		String name = fit(offer.name, bold, w - 2 * pad - 30);
		shadowed(g, name, x + pad, y + 17, Color.WHITE);
		g.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g.getFontMetrics();
		shadowed(g, "24h", x + w - pad - fm.stringWidth("24h"), y + 16, MUTED);

		// "Buying 40 / 100 at 38,100", with the lines' key on the right
		String verb = offer.buy ? "Buying " : "Selling ";
		String done = QuantityFormatter.formatNumber(offer.traded) + " / " + QuantityFormatter.formatNumber(offer.total);
		int tx = x + pad;
		tx = shadowed(g, verb, tx, y + 31, side);
		tx = shadowed(g, done + " at ", tx, y + 31, MUTED);
		shadowed(g, QuantityFormatter.formatNumber(offer.price), tx, y + 31, Color.WHITE);
		int kx = x + w - pad - fm.stringWidth("Buy");
		shadowed(g, "Buy", kx, y + 31, PriceGraphView.LOW);
		kx -= fm.stringWidth("Sell") + 6;
		shadowed(g, "Sell", kx, y + 31, PriceGraphView.HIGH);

		int plotTop = y + 40, plotBottom = y + 106;
		List<PriceGraphs.Point> points = new ArrayList<>();
		if (series != null)
		{
			for (PriceGraphs.Point p : series.points)
			{
				if (p.time >= nowSec - DAY && (p.high != null || p.low != null)) points.add(p);
			}
		}
		if (points.size() < 2)
		{
			String text = series == null ? (failed ? "Couldn't load the graph" : "Loading graph...") : "No trades in the last 24h";
			shadowed(g, text, x + (w - fm.stringWidth(text)) / 2, (plotTop + plotBottom) / 2 + 4, MUTED);
			return;
		}

		// The scale takes in the offer's price, so its line is always on the graph
		long min = offer.price, max = offer.price;
		long maxVolume = 1;
		for (PriceGraphs.Point p : points)
		{
			if (p.high != null) { min = Math.min(min, p.high); max = Math.max(max, p.high); }
			if (p.low != null) { min = Math.min(min, p.low); max = Math.max(max, p.low); }
			maxVolume = Math.max(maxVolume, p.highVolume + p.lowVolume);
		}
		long room = Math.max(1, (max - min) / 12);
		max += room;
		min = Math.max(0, min - room);

		String topLabel = ProfitPanel.formatPrice(max);
		String bottomLabel = ProfitPanel.formatPrice(min);
		String priceLabel = ProfitPanel.formatPrice(offer.price);
		int labelWidth = Math.max(Math.max(fm.stringWidth(topLabel), fm.stringWidth(bottomLabel)), fm.stringWidth(priceLabel) + 6);
		int left = x + pad + labelWidth + 5;
		int right = x + w - pad;
		long t0 = nowSec - DAY;
		Scale sc = new Scale(left, right, plotTop, plotBottom, t0, nowSec, min, max);

		// The top and bottom of the scale, unless the offer's tag would sit over them
		double tagY = sc.y(offer.price);
		if (Math.abs(tagY - plotTop) > fm.getHeight()) shadowed(g, topLabel, x + pad, plotTop + 4, MUTED);
		if (Math.abs(tagY - plotBottom) > fm.getHeight()) shadowed(g, bottomLabel, x + pad, plotBottom + 3, MUTED);
		g.setColor(GRID);
		g.drawLine(left, plotTop, right, plotTop);
		g.drawLine(left, (plotTop + plotBottom) / 2, right, (plotTop + plotBottom) / 2);
		g.drawLine(left, plotBottom, right, plotBottom);

		// How busy it was: faint bars along the bottom
		double barWidth = Math.max(1, (right - left) / (double) Math.max(1, points.size()) - 0.5);
		g.setColor(VOLUME);
		for (PriceGraphs.Point p : points)
		{
			long v = p.highVolume + p.lowVolume;
			if (v <= 0) continue;
			double bh = 16.0 * v / maxVolume;
			g.fill(new java.awt.geom.Rectangle2D.Double(sc.x(p.time) - barWidth / 2, plotBottom - bh, barWidth, bh));
		}

		// The spread: the gap between what buyers paid and what sellers took, shaded
		Path2D.Double spread = new Path2D.Double();
		List<PriceGraphs.Point> both = new ArrayList<>();
		for (PriceGraphs.Point p : points)
		{
			if (p.high != null && p.low != null) both.add(p);
		}
		if (both.size() >= 2)
		{
			for (int i = 0; i < both.size(); i++)
			{
				PriceGraphs.Point p = both.get(i);
				if (i == 0) spread.moveTo(sc.x(p.time), sc.y(p.high));
				else spread.lineTo(sc.x(p.time), sc.y(p.high));
			}
			for (int i = both.size() - 1; i >= 0; i--)
			{
				PriceGraphs.Point p = both.get(i);
				spread.lineTo(sc.x(p.time), sc.y(p.low));
			}
			spread.closePath();
			g.setColor(SPREAD);
			g.fill(spread);
		}

		Stroke stroke = g.getStroke();
		g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		drawLine(g, points, false, sc, PriceGraphView.HIGH);
		drawLine(g, points, true, sc, PriceGraphView.LOW);

		// The offer's price across the graph, dashed
		double py = sc.y(offer.price);
		g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, new float[]{3f, 3f}, 0));
		g.setColor(new Color(255, 255, 255, 210));
		g.draw(new java.awt.geom.Line2D.Double(left, py, right, py));
		g.setStroke(stroke);

		// Where it was placed: a ring on its line, or an arrow at the left if before the day shown
		if (offer.placedSec > 0)
		{
			if (offer.placedSec >= t0)
			{
				double cx = sc.x(offer.placedSec);
				g.setColor(PANEL_BG);
				g.fill(new Ellipse2D.Double(cx - 3.5, py - 3.5, 7, 7));
				g.setColor(Color.WHITE);
				g.setStroke(new BasicStroke(1.5f));
				g.draw(new Ellipse2D.Double(cx - 3, py - 3, 6, 6));
				g.setStroke(stroke);
			}
			else
			{
				Path2D.Double arrow = new Path2D.Double();
				arrow.moveTo(left, py);
				arrow.lineTo(left + 5, py - 3.5);
				arrow.lineTo(left + 5, py + 3.5);
				arrow.closePath();
				g.setColor(Color.WHITE);
				g.fill(arrow);
			}
		}

		// The offer's price as a tag on the scale, level with its line, so nothing covers the graph
		int th = fm.getHeight() + 1;
		int tw = fm.stringWidth(priceLabel) + 6;
		int tagX = left - 4 - tw;
		int tagTop = (int) Math.round(py) - th / 2;
		g.setColor(new Color(side.getRed() / 4, side.getGreen() / 4, side.getBlue() / 4, 240));
		g.fillRoundRect(tagX, tagTop, tw, th, 5, 5);
		g.setColor(side);
		g.drawRoundRect(tagX, tagTop, tw - 1, th - 1, 5, 5);
		g.setColor(Color.WHITE);
		g.drawString(priceLabel, tagX + 3, tagTop + fm.getAscent());

		// Under the graph, a strip lit green where the offer's price would have filled
		int stripY = plotBottom + 4;
		g.setColor(NO_FILLS);
		g.fillRect(left, stripY, right - left, 4);
		g.setColor(FILLS);
		for (int i = 0; i < points.size(); i++)
		{
			PriceGraphs.Point p = points.get(i);
			if (!Boolean.TRUE.equals(wouldFill(p, offer.buy, offer.price))) continue;
			double from = i == 0 ? left : (sc.x(points.get(i - 1).time) + sc.x(p.time)) / 2;
			double to = i == points.size() - 1 ? right : (sc.x(p.time) + sc.x(points.get(i + 1).time)) / 2;
			g.fill(new java.awt.geom.Rectangle2D.Double(from, stripY, Math.max(1, to - from), 4));
		}
		shadowed(g, "24h ago", left, stripY + 14, MUTED);
		shadowed(g, "now", right - fm.stringWidth("now"), stripY + 14, MUTED);

		// What it adds up to
		double share = fillShare(points, offer.buy, offer.price);
		int line1 = y + h - 21, line2 = y + h - 8;
		if (share >= 0)
		{
			int pct = (int) Math.round(share * 100);
			Color c = pct >= 50 ? GOOD : pct >= 15 ? MIDDLING : POOR;
			int lx = shadowed(g, "Would have filled ", x + pad, line1, MUTED);
			lx = shadowed(g, pct + "%", lx, line1, c);
			shadowed(g, " of the last 24h", lx, line1, MUTED);
		}
		if (offer.latest != null)
		{
			long diff = offer.price - offer.latest;
			// Over the latest trade is ahead for a buy; under it is ahead for a sale
			boolean ahead = offer.buy ? diff >= 0 : diff <= 0;
			String amount = QuantityFormatter.formatNumber(Math.abs(diff));
			String text = diff == 0 ? "Level with the latest trade"
					: amount + (diff > 0 ? " above" : " below") + " the latest trade";
			int lx = shadowed(g, text, x + pad, line2, ahead ? GOOD : POOR);
			shadowed(g, " (" + QuantityFormatter.formatNumber(offer.latest) + ")", lx, line2, MUTED);
		}
	}

	private static void drawLine(Graphics2D g, List<PriceGraphs.Point> points, boolean low, Scale sc, Color color)
	{
		Path2D.Double path = new Path2D.Double();
		boolean started = false;
		for (PriceGraphs.Point p : points)
		{
			Long v = low ? p.low : p.high;
			if (v == null) continue;
			if (started) path.lineTo(sc.x(p.time), sc.y(v));
			else path.moveTo(sc.x(p.time), sc.y(v));
			started = true;
		}
		g.setColor(color);
		g.draw(path);
	}

	/** Text with the game's black shadow under it; returns where the text ends. */
	private static int shadowed(Graphics2D g, String text, int x, int y, Color color)
	{
		g.setColor(Color.BLACK);
		g.drawString(text, x + 1, y + 1);
		g.setColor(color);
		g.drawString(text, x, y);
		return x + g.getFontMetrics().stringWidth(text);
	}

	/** The text, cut short with "..." to fit the width. */
	private static String fit(String text, FontMetrics fm, int width)
	{
		if (fm.stringWidth(text) <= width) return text;
		while (text.length() > 1 && fm.stringWidth(text + "...") > width) text = text.substring(0, text.length() - 1);
		return text.trim() + "...";
	}

	/** From time and price to a point on the graph. */
	private static final class Scale
	{
		final int left, right, top, bottom;
		final long t0, t1, min, max;

		Scale(int left, int right, int top, int bottom, long t0, long t1, long min, long max)
		{
			this.left = left;
			this.right = right;
			this.top = top;
			this.bottom = bottom;
			this.t0 = t0;
			this.t1 = Math.max(t0 + 1, t1);
			this.min = min;
			this.max = Math.max(min + 1, max);
		}

		double x(long time)
		{
			return left + (time - t0) / (double) (t1 - t0) * (right - left);
		}

		double y(long price)
		{
			return top + (max - price) / (double) (max - min) * (bottom - top);
		}
	}
}
