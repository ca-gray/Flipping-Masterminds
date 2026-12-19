package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * The last five weeks, Monday to Sunday, each day shaded by how much it made or lost and
 * numbered with its date, with each week's total down the right.
 */
class ProfitCalendar extends JComponent
{
	private static final int WEEKS = 5;
	private static final int DAYS = WEEKS * 7;
	private static final int TOP = 14;
	private static final int CELL_HEIGHT = 20;
	/** Width of the column of weekly totals. */
	private static final int WEEK_COLUMN = 42;
	private static final String[] WEEKDAYS = {"M", "T", "W", "T", "F", "S", "S"};

	private final LocalDate today = LocalDate.now();
	private final LocalDate first;
	private final long[] profit;
	private final long[] weekProfit = new long[WEEKS];
	/** The profit of all five weeks. */
	final long total;
	private long largest = 1;

	ProfitCalendar(List<FlipTracker.Flip> flips)
	{
		LocalDate lastSunday = today.plusDays(DayOfWeek.SUNDAY.getValue() - today.getDayOfWeek().getValue());
		first = lastSunday.minusDays(DAYS - 1);
		profit = DeskStats.dailyProfit(flips, lastSunday, DAYS, ZoneId.systemDefault());
		long sum = 0;
		for (int i = 0; i < DAYS; i++)
		{
			largest = Math.max(largest, Math.abs(profit[i]));
			weekProfit[i / 7] += profit[i];
			sum += profit[i];
		}
		total = sum;
		int height = TOP + WEEKS * CELL_HEIGHT + 2;
		setPreferredSize(new Dimension(10, height));
		setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
		// Tooltips are only asked for once one has been set
		setToolTipText("");
	}

	private int cellWidth()
	{
		return (getWidth() - WEEK_COLUMN) / 7;
	}

	/** The day under a point: 0 to DAYS - 1, -(week + 1) over a week's total, or null for neither. */
	private Integer dayAt(int x, int y)
	{
		int cell = cellWidth();
		if (cell <= 0 || y < TOP) return null;
		int row = (y - TOP) / CELL_HEIGHT;
		if (row >= WEEKS) return null;
		if (x >= cell * 7) return -(row + 1);
		return row * 7 + x / cell;
	}

	@Override
	public String getToolTipText(MouseEvent e)
	{
		Integer i = dayAt(e.getX(), e.getY());
		if (i == null) return null;
		if (i < 0)
		{
			int week = -i - 1;
			return "Week of " + SHORT_DATE_FMT.format(first.plusDays(week * 7)) + ": "
					+ (weekProfit[week] == 0 ? "no profit recorded" : signedGp(weekProfit[week]));
		}
		LocalDate day = first.plusDays(i);
		if (day.isAfter(today)) return null;
		return DAY_FMT.format(day) + ": " + (profit[i] == 0 ? "no profit recorded" : signedGp(profit[i]));
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		int cell = cellWidth();
		g2.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g2.getFontMetrics();
		g2.setColor(Color.GRAY);
		for (int c = 0; c < 7; c++)
		{
			g2.drawString(WEEKDAYS[c], c * cell + (cell - fm.stringWidth(WEEKDAYS[c])) / 2, 10);
		}
		String week = "Week";
		g2.drawString(week, getWidth() - fm.stringWidth(week), 10);

		int textY = (CELL_HEIGHT + fm.getAscent()) / 2 - 1;
		for (int i = 0; i < DAYS; i++)
		{
			LocalDate day = first.plusDays(i);
			if (day.isAfter(today)) continue;
			int x = (i % 7) * cell;
			int y = TOP + (i / 7) * CELL_HEIGHT;
			g2.setColor(shade(profit[i]));
			g2.fillRoundRect(x + 1, y + 1, cell - 2, CELL_HEIGHT - 2, 5, 5);
			if (day.equals(today))
			{
				g2.setColor(accent());
				g2.drawRoundRect(x + 1, y + 1, cell - 3, CELL_HEIGHT - 3, 5, 5);
			}
			String date = String.valueOf(day.getDayOfMonth());
			g2.setColor(profit[i] == 0 ? Color.GRAY : Color.WHITE);
			g2.drawString(date, x + (cell - fm.stringWidth(date)) / 2, y + textY);
		}

		for (int w = 0; w < WEEKS; w++)
		{
			if (first.plusDays(w * 7).isAfter(today)) continue;
			long p = weekProfit[w];
			String figure = p == 0 ? "-" : (p > 0 ? "+" : "") + gp(p).replace(" gp", "");
			g2.setColor(p == 0 ? Color.GRAY : profitColor(p));
			g2.drawString(figure, getWidth() - fm.stringWidth(figure), TOP + w * CELL_HEIGHT + textY);
		}
		g2.dispose();
	}

	private Color shade(long p)
	{
		if (p == 0) return shown.surface();
		// Square root, so that one huge day doesn't leave every other day looking empty
		float strength = 0.3f + 0.7f * (float) Math.sqrt(Math.abs(p) / (double) largest);
		Color c = p > 0 ? PROFIT_COLOR : LOSS_COLOR;
		Color base = shown.surface();
		return new Color(
				(int) (base.getRed() + (c.getRed() - base.getRed()) * strength),
				(int) (base.getGreen() + (c.getGreen() - base.getGreen()) * strength),
				(int) (base.getBlue() + (c.getBlue() - base.getBlue()) * strength));
	}
}
