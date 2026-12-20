package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

import com.flippingmasterminds.ProfitPanel.View;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/** The Profit tab's Desk: results by time horizon, the last five weeks, and the best and worst plays. */
final class ProfitDeskView
{
	private final ProfitPanel panel;

	ProfitDeskView(ProfitPanel panel)
	{
		this.panel = panel;
	}

	void addDesk(FlipTracker.Snapshot s, List<FlipTracker.Flip> flips)
	{
		// Nothing to show yet: what it will show, rather than empty bars and a blank calendar
		if (!ProfitPanel.anyCompleted(s))
		{
			panel.addEmptyMessage("<b>Your desk fills in as you flip</b><br><br>Once flips sell, it shows how you "
					+ "do by how long you held, from scalps under an hour to long holds, your last five weeks "
					+ "day by day, and your best and worst plays.");
			return;
		}
		DeskStats stats = new DeskStats(flips);

		panel.addHeader(smallLabel("By time horizon", Color.LIGHT_GRAY), smallLabel("click to list", Color.GRAY));
		long largest = 1;
		for (DeskStats.Tally t : stats.horizons.values())
		{
			largest = Math.max(largest, Math.abs(t.profit));
		}
		for (DeskStats.Horizon h : DeskStats.Horizon.values())
		{
			panel.listPanel.add(new HorizonRow(h, stats.horizons.get(h), largest));
			panel.listPanel.add(Box.createVerticalStrut(3));
		}

		ProfitCalendar calendar = new ProfitCalendar(s.flips);
		panel.addHeader(smallLabel("Last 5 weeks", Color.LIGHT_GRAY), calendar.total == 0
				? smallLabel("no flips", Color.GRAY)
				: smallLabel(signedGp(calendar.total), profitColor(calendar.total)));
		panel.listPanel.add(calendar);

		if (stats.ranked.isEmpty()) return;
		FlipTracker.Flip best = stats.ranked.get(0);
		FlipTracker.Flip worst = stats.ranked.get(stats.ranked.size() - 1);
		if (best.profit() > 0)
		{
			panel.addHeader(smallLabel("Best play", Color.LIGHT_GRAY), new JLabel());
			panel.listPanel.add(panel.flipsView.makeFlipRow(best));
		}
		if (worst.profit() < 0)
		{
			panel.addHeader(smallLabel("Worst play", Color.LIGHT_GRAY), new JLabel());
			panel.listPanel.add(panel.flipsView.makeFlipRow(worst));
		}
	}

	/** One time horizon's results, with a bar for its share of the largest. Lists its flips when clicked. */
	private class HorizonRow extends JComponent
	{
		private final DeskStats.Horizon horizon;
		private final DeskStats.Tally tally;
		private final long largest;
		private boolean hovered;

		HorizonRow(DeskStats.Horizon horizon, DeskStats.Tally tally, long largest)
		{
			this.horizon = horizon;
			this.tally = tally;
			this.largest = largest;
			setPreferredSize(new Dimension(10, 36));
			setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
			if (tally.flips == 0) return;
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			addMouseListener(new MouseAdapter()
			{
				@Override
				public void mousePressed(MouseEvent e)
				{
					panel.horizonFilter = horizon;
					// Every item's flips of that horizon, not one card's left from before
					panel.flipItemFilter = null;
					panel.showView(View.FLIPS);
				}

				@Override
				public void mouseEntered(MouseEvent e)
				{
					hovered = true;
					repaint();
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					hovered = false;
					repaint();
				}
			});
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			paintCard(this, g, hovered);
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			int w = getWidth();
			boolean empty = tally.flips == 0;

			g2.setFont(FontManager.getRunescapeFont());
			g2.setColor(empty ? Color.GRAY : Color.WHITE);
			g2.drawString(horizon.label, 8, 15);
			if (!empty)
			{
				String figure = signedGp(tally.profit);
				g2.setFont(FontManager.getRunescapeBoldFont());
				g2.setColor(profitColor(tally.profit));
				g2.drawString(figure, w - 8 - g2.getFontMetrics().stringWidth(figure), 15);

				String detail = tally.flips + (tally.flips == 1 ? " flip" : " flips") + ", " + tally.winRate() + "% won";
				g2.setFont(FontManager.getRunescapeSmallFont());
				g2.setColor(Color.GRAY);
				g2.drawString(detail, 8, 27);
				if (tally.cost > 0)
				{
					String ret = percent(tally.profit, tally.cost);
					g2.drawString(ret, w - 8 - g2.getFontMetrics().stringWidth(ret), 27);
				}
			}

			int track = w - 16;
			g2.setColor(shown.line());
			g2.fillRect(8, 31, track, 2);
			if (!empty)
			{
				g2.setColor(profitColor(tally.profit));
				g2.fillRect(8, 31, Math.max(2, (int) (track * (double) Math.abs(tally.profit) / largest)), 2);
			}
			g2.dispose();
		}
	}
}
