package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

import javax.swing.JComponent;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * An item's price over the Market tab's time range, drawn in place of its card's figures: the
 * average insta-buy price (what sales get) and insta-sell price (what buys pay) as two lines,
 * with the highest and lowest price at the side. The mouse shows the prices at that moment.
 */
class PriceGraphView extends JComponent
{
	static final Color HIGH = new Color(240, 160, 70);
	static final Color LOW = new Color(95, 165, 245);
	private static final int HEIGHT = 96;
	private static final int TOP = 14;
	private static final int BOTTOM = 14;
	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

	private final String rangeLabel;
	private PriceGraphs.Series series;
	/** "Loading graph", "Couldn't load the graph"; null once there are points to draw. */
	private String message = "Loading graph...";
	private int hoverX = -1;

	PriceGraphView(String rangeLabel)
	{
		this.rangeLabel = rangeLabel;
		setOpaque(false);
		setPreferredSize(new Dimension(10, HEIGHT));
		setMinimumSize(new Dimension(10, HEIGHT));
		setMaximumSize(new Dimension(Integer.MAX_VALUE, HEIGHT));
		MouseAdapter mouse = new MouseAdapter()
		{
			@Override
			public void mouseMoved(MouseEvent e)
			{
				hoverX = e.getX();
				repaint();
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				hoverX = -1;
				repaint();
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
	}

	/** Show a fetched graph, or null if it couldn't be fetched. */
	void setSeries(PriceGraphs.Series series)
	{
		this.series = series;
		message = series == null ? "Couldn't load the graph" : hasPrices(series) ? null : "No trades in this range";
		repaint();
	}

	private static boolean hasPrices(PriceGraphs.Series s)
	{
		for (PriceGraphs.Point p : s.points)
		{
			if (p.high != null || p.low != null) return true;
		}
		return false;
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		// The RuneScape fonts are pixel fonts: smoothing makes them blurry
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g2.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g2.getFontMetrics();
		int w = getWidth();
		int h = getHeight();

		if (message != null)
		{
			g2.setColor(Color.GRAY);
			g2.drawString(message, (w - fm.stringWidth(message)) / 2, h / 2 + fm.getAscent() / 2 - 1);
			g2.dispose();
			return;
		}

		List<PriceGraphs.Point> pts = series.points;
		long min = Long.MAX_VALUE;
		long max = Long.MIN_VALUE;
		for (PriceGraphs.Point p : pts)
		{
			if (p.high != null) { min = Math.min(min, p.high); max = Math.max(max, p.high); }
			if (p.low != null) { min = Math.min(min, p.low); max = Math.max(max, p.low); }
		}
		if (max == min) { max++; min--; }
		long t0 = pts.get(0).time;
		long t1 = Math.max(t0 + 1, pts.get(pts.size() - 1).time);

		// The price scale on the left, the lines to its right
		String top = ProfitPanel.formatPrice(max);
		String bottom = ProfitPanel.formatPrice(min);
		int left = Math.max(fm.stringWidth(top), fm.stringWidth(bottom)) + 4;
		int plotW = Math.max(1, w - left);
		int plotH = Math.max(1, h - TOP - BOTTOM);

		g2.setColor(Color.GRAY);
		g2.drawString(top, 0, TOP + fm.getAscent() / 2);
		g2.drawString(bottom, 0, TOP + plotH + fm.getAscent() / 2);
		g2.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
		g2.drawLine(left, TOP, w, TOP);
		g2.drawLine(left, TOP + plotH, w, TOP + plotH);

		g2.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		drawLine(g2, pts, true, t0, t1, min, max, left, plotW, plotH, LOW);
		drawLine(g2, pts, false, t0, t1, min, max, left, plotW, plotH, HIGH);

		// The legend, and the span covered, along the bottom
		int baseline = h - 2;
		g2.setColor(HIGH);
		g2.drawString("Sell", left, baseline);
		int x = left + fm.stringWidth("Sell") + 6;
		g2.setColor(LOW);
		g2.drawString("Buy", x, baseline);
		g2.setColor(Color.GRAY);
		g2.drawString(rangeLabel, w - fm.stringWidth(rangeLabel), baseline);

		if (hoverX >= left)
		{
			PriceGraphs.Point p = nearest(pts, t0 + (long) ((hoverX - left) / (double) plotW * (t1 - t0)));
			int px = left + (int) Math.round((p.time - t0) / (double) (t1 - t0) * plotW);
			g2.setColor(new Color(255, 255, 255, 70));
			g2.drawLine(px, TOP, px, TOP + plotH);
			String when = (t1 - t0 <= 2 * 86400 ? CLOCK : DATE).format(Instant.ofEpochSecond(p.time).atZone(ZoneId.systemDefault()));
			String text = when + "  " + (p.high != null ? ProfitPanel.formatPrice(p.high) : "-") + " / "
					+ (p.low != null ? ProfitPanel.formatPrice(p.low) : "-");
			int tw = fm.stringWidth(text) + 6;
			int tx = Math.max(left, Math.min(w - tw, px - tw / 2));
			g2.setColor(new Color(0, 0, 0, 190));
			g2.fillRoundRect(tx, 0, tw, fm.getHeight(), 4, 4);
			g2.setColor(Color.WHITE);
			g2.drawString(text, tx + 3, fm.getAscent());
		}
		g2.dispose();
	}

	private static void drawLine(Graphics2D g2, List<PriceGraphs.Point> pts, boolean low, long t0, long t1,
								 long min, long max, int left, int plotW, int plotH, Color color)
	{
		Path2D.Double path = new Path2D.Double();
		boolean started = false;
		for (PriceGraphs.Point p : pts)
		{
			Long v = low ? p.low : p.high;
			if (v == null) continue;
			double x = left + (p.time - t0) / (double) (t1 - t0) * plotW;
			double y = TOP + (max - v) / (double) (max - min) * plotH;
			if (started) path.lineTo(x, y);
			else path.moveTo(x, y);
			started = true;
		}
		g2.setColor(color);
		g2.draw(path);
	}

	private static PriceGraphs.Point nearest(List<PriceGraphs.Point> pts, long time)
	{
		PriceGraphs.Point best = pts.get(0);
		for (PriceGraphs.Point p : pts)
		{
			if (Math.abs(p.time - time) < Math.abs(best.time - time)) best = p;
		}
		return best;
	}
}
