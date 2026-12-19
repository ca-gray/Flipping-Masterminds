package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import com.flippingmasterminds.ProfitPanel.Period;
import com.flippingmasterminds.ProfitWidgets.CrispLabel;
import com.flippingmasterminds.ProfitWidgets.FitHeightPanel;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * The Profit tab's headline card: the period chooser, the profit over the period with its
 * curve, and the stats under it.
 */
final class ProfitSummaryView
{
	private final ProfitPanel panel;

	ProfitSummaryView(ProfitPanel panel)
	{
		this.panel = panel;
	}

	void rebuildSummary(FlipTracker.Snapshot s, List<FlipTracker.Flip> flips,
						List<FlipTracker.Position> positions)
	{
		panel.summaryPanel.removeAll();

		// Period chooser, and the timeline for a custom range
		// Two rows of three, so every name fits at the panel's width
		JPanel chips = new FitHeightPanel(new GridLayout(2, 3, 2, 2));
		for (Period p : Period.values())
		{
			chips.add(new Chip(p));
		}
		panel.summaryPanel.add(chips);
		panel.summaryPanel.add(Box.createVerticalStrut(6));
		if (panel.period == Period.CUSTOM)
		{
			panel.timeline.setFlips(s.flips);
			panel.summaryPanel.add(panel.timeline);
			panel.summaryPanel.add(Box.createVerticalStrut(6));
		}

		// Profit over the period
		long profit = 0;
		long cost = 0;
		long tax = 0;
		int count = 0;
		int wins = 0;
		for (FlipTracker.Flip f : flips)
		{
			if (!f.matched()) continue;
			profit += f.profit();
			// A linked flip's other costs went in as well
			cost += f.cost + f.fees();
			tax += f.tax;
			count++;
			if (f.profit() > 0) wins++;
		}
		// Flips folded into the archive keep only their totals, so the return and the
		// win rate are worked out from the flips still listed.
		int listed = count;
		long listedProfit = profit;
		long archivedProfit = 0;
		if (panel.period == Period.ALL || panel.customFromStart(s))
		{
			archivedProfit = s.archived.profit;
			profit += s.archived.profit;
			tax += s.archived.tax;
			count += s.archived.flips;
		}

		JLabel big = new CrispLabel(count == 0 ? "0 gp" : signedGp(profit));
		big.setFont(FontManager.getRunescapeBoldFont().deriveFont(32f));
		big.setForeground(count == 0 ? Color.GRAY : profitColor(profit));
		panel.summaryPanel.add(centered(big));

		boolean anyEver = count > 0 || ProfitPanel.anyCompleted(s);
		String detail = count == 0 ? (anyEver ? "No flips in this period" : "No flips yet")
				: QuantityFormatter.formatNumber(count) + (count == 1 ? " flip" : " flips");
		if (cost > 0) detail += ", " + percent(listedProfit, cost) + " return";
		JLabel detailLabel = smallLabel(detail, Color.GRAY);
		panel.summaryPanel.add(centered(detailLabel));
		if (!anyEver)
		{
			// A new player: what this card is for. A set width lets it wrap
			JLabel hint = smallLabel("<html><div style='text-align:center;width:170px'>Your profit, return and "
					+ "win rate show here once your first flip sells.</div></html>", Color.GRAY);
			panel.summaryPanel.add(Box.createVerticalStrut(2));
			panel.summaryPanel.add(centered(hint));
		}
		if (panel.period == Period.SESSION)
		{
			panel.summaryPanel.add(Box.createVerticalStrut(2));
			panel.summaryPanel.add(sessionRow(s));
		}
		else if (panel.period != Period.CUSTOM)
		{
			// A custom range's dates are on its timeline
			panel.summaryPanel.add(centered(smallLabel(periodDates(s), Color.GRAY)));
		}

		if (listed >= 2)
		{
			long[] profits = new long[listed];
			int i = listed;
			for (FlipTracker.Flip f : flips)
			{
				// Listed newest first; the curve runs oldest first
				if (f.matched()) profits[--i] = f.profit();
			}
			panel.summaryPanel.add(Box.createVerticalStrut(6));
			panel.summaryPanel.add(new ProfitCurve(archivedProfit, profits));
		}

		JPanel stats = new JPanel(new GridLayout(0, 2, 8, 6));
		stats.setOpaque(false);
		stats.setAlignmentX(Component.LEFT_ALIGNMENT);
		if (count > 0)
		{
			stats.add(statCell("Per flip", signedGp(profit / count), profitColor(profit / count)));
			stats.add(statCell("Win rate", listed > 0 ? (wins * 100 / listed) + "%" : "-", Color.WHITE));
		}

		// What is tied up in stock, and what the long-term holds would make today. Flipping stock
		// counts nothing until it sells. Not a session's business.
		if (!positions.isEmpty() && panel.period != Period.SESSION)
		{
			long stockCost = 0;
			long pricedCost = 0;
			long value = 0;
			boolean anyHeld = false;
			boolean anyPriced = false;
			for (FlipTracker.Position p : positions)
			{
				stockCost += p.cost;
				if (!p.hold) continue;
				anyHeld = true;
				long each = panel.sellPrice(p.itemId);
				if (each <= 0) continue;
				anyPriced = true;
				pricedCost += p.cost;
				value += (each - GeTax.perItem(p.itemId, each)) * p.quantity;
			}
			stats.add(statCell("In stock", gp(stockCost), Color.WHITE));
			// The wiki has no prices for this market's world, so it isn't shown at all
			if (anyHeld && panel.market.hasPrices())
			{
				stats.add(statCell("Long-term if sold", anyPriced ? signedGp(value - pricedCost) : "-",
						anyPriced ? profitColor(value - pricedCost) : Color.GRAY));
			}
		}

		if (stats.getComponentCount() > 0)
		{
			panel.summaryPanel.add(Box.createVerticalStrut(4));
			panel.summaryPanel.add(statsRule());
			if (!panel.statsHidden)
			{
				panel.summaryPanel.add(Box.createVerticalStrut(4));
				panel.summaryPanel.add(stats);
			}
		}

		panel.summaryPanel.revalidate();
		panel.summaryPanel.repaint();
	}

	/** The line above the stats, with the eye at its end that hides or shows them. */
	private JPanel statsRule()
	{
		JPanel row = new JPanel(new BorderLayout(6, 0));
		row.setOpaque(false);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, MarketIcons.SIZE));

		Color lineColor = shown.line();
		JComponent line = new JComponent()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				g.setColor(lineColor);
				g.fillRect(0, getHeight() / 2, getWidth(), 1);
			}
		};
		row.add(line, BorderLayout.CENTER);

		JLabel eye = new JLabel(panel.statsHidden ? MarketIcons.EYE_SHUT : MarketIcons.EYE_OPEN);
		eye.setToolTipText(panel.statsHidden ? "Show Per flip, Win rate, In stock and Long-term if sold"
				: "Hide Per flip, Win rate, In stock and Long-term if sold");
		eye.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		eye.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				panel.statsHidden = !panel.statsHidden;
				panel.saveStatsHidden.accept(panel.statsHidden);
				panel.refresh();
			}
		});
		row.add(eye, BorderLayout.EAST);
		return row;
	}

	/** When the session started and how long it has run, with a button to start a new one. */
	private JPanel sessionRow(FlipTracker.Snapshot s)
	{
		JLabel since = smallLabel(periodDates(s), Color.GRAY);
		JLabel reset = pillButton("Reset", accent(), () ->
		{
			if (panel.tracker == null) return;
			panel.tracker.resetSession();
			panel.rebuild();
		});
		JPanel row = new FitHeightPanel(new FlowLayout(FlowLayout.CENTER, 6, 0));
		row.add(since);
		row.add(reset);
		return row;
	}

	/** The dates the chosen period covers: "Thu 19 Nov 2026", "12 Nov - 19 Nov", "Since 14:02". */
	private String periodDates(FlipTracker.Snapshot s)
	{
		ZoneId zone = ZoneId.systemDefault();
		LocalDate today = LocalDate.now(zone);
		switch (panel.period)
		{
			case SESSION:
				Instant start = Instant.ofEpochMilli(panel.tracker != null ? panel.tracker.sessionStart() : System.currentTimeMillis());
				LocalDate startDay = start.atZone(zone).toLocalDate();
				return "Since " + (startDay.equals(today) ? "" : SHORT_DATE_FMT.format(startDay) + " ")
						+ CLOCK_FMT.format(start.atZone(zone))
						+ ", " + formatDuration(System.currentTimeMillis() - start.toEpochMilli());
			case TODAY:
				return DAY_FMT.format(today) + " " + today.getYear();
			case WEEK:
			case MONTH:
				LocalDate from = Instant.ofEpochMilli(panel.periodStart()).atZone(zone).toLocalDate();
				return SHORT_DATE_FMT.format(from) + " - " + SHORT_DATE_FMT.format(today);
			case CUSTOM:
				return panel.customFrom.equals(panel.customTo) ? DAY_FMT.format(panel.customFrom) + " " + panel.customFrom.getYear()
						: SHORT_DATE_FMT.format(panel.customFrom) + " - " + SHORT_DATE_FMT.format(panel.customTo)
						+ (panel.customTo.getYear() != today.getYear() ? " " + panel.customTo.getYear() : "");
			default:
				long oldest = Long.MAX_VALUE;
				for (FlipTracker.Flip f : s.flips)
				{
					if (f.sellTime > 0) oldest = Math.min(oldest, f.sellTime);
				}
				return oldest == Long.MAX_VALUE ? "All time"
						: "Since " + DATE_FMT.format(Instant.ofEpochMilli(oldest).atZone(zone));
		}
	}

	/** One of the period choices above the headline profit. */
	private class Chip extends JLabel
	{
		private final boolean active;

		Chip(Period p)
		{
			super(p.label, SwingConstants.CENTER);
			active = p == panel.period;
			setFont(FontManager.getRunescapeSmallFont());
			setForeground(active ? (shown.gilded() ? GILDED_INK : p == Period.CUSTOM ? accent() : Color.WHITE) : Color.GRAY);
			setBorder(BorderFactory.createEmptyBorder(3, 0, 3, 0));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					if (p == Period.CUSTOM && panel.customFrom == null)
					{
						// Opens on the last 30 days
						panel.customTo = LocalDate.now();
						panel.customFrom = panel.customTo.minusDays(29);
						panel.customEndsToday = true;
					}
					panel.period = p;
					panel.flipPage = 0;
					panel.rebuild();
				}

				@Override
				public void mouseEntered(MouseEvent e)
				{
					if (!active) setForeground(Color.LIGHT_GRAY);
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					if (!active) setForeground(Color.GRAY);
				}
			});
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			if (active)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				if (shown.gilded()) g2.setPaint(goldFoil(getHeight()));
				else g2.setColor(shown == ProfitTheme.DEFAULT ? ColorScheme.MEDIUM_GRAY_COLOR : shown.selected());
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
				g2.dispose();
			}
			super.paintComponent(g);
		}
	}
}
