package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * Every day from the first flip to today, as a bar of that day's profit, with a range picked
 * out by two handles. Dragging a handle moves that end, dragging between them moves the whole
 * range, and clicking elsewhere brings the nearer handle there. The range is applied when the
 * mouse is let go.
 */
class ProfitTimeline extends JComponent
{
	private static final int PAD = 6;
	private static final int LABEL_HEIGHT = 14;
	private static final int BARS_HEIGHT = 30;
	private static final int TRACK_Y = LABEL_HEIGHT + BARS_HEIGHT + 8;
	private static final int HEIGHT = TRACK_Y + 8;
	/** The timeline shows at least this many days, however recent the first flip. */
	static final int MIN_DAYS = 14;

	private LocalDate first = LocalDate.now();
	private long[] daily = new long[MIN_DAYS];
	private long largest = 1;
	/** The range as day indexes, inclusive. */
	private int from;
	private int to;
	private int dragging;
	private int grabOffset;
	/** The window watched for losing focus mid-drag; null when none is. */
	private Window watched;
	private final java.awt.event.WindowFocusListener focusWatch = new java.awt.event.WindowAdapter()
	{
		@Override
		public void windowLostFocus(java.awt.event.WindowEvent e)
		{
			cancelDrag();
		}
	};

	private static final int NONE = 0, FROM = 1, TO = 2, BOTH = 3;

	/** The tab whose custom range it sets. */
	private final ProfitPanel panel;

	ProfitTimeline(ProfitPanel panel)
	{
		this.panel = panel;
		setAlignmentX(Component.LEFT_ALIGNMENT);
		setPreferredSize(new Dimension(10, HEIGHT));
		setMinimumSize(new Dimension(10, HEIGHT));
		setMaximumSize(new Dimension(Integer.MAX_VALUE, HEIGHT));
		setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		setToolTipText("");
		MouseAdapter mouse = new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				int x = e.getX();
				int day = dayAt(x);
				int fromX = xOf(from);
				int toX = xOf(to);
				if (dragging == NONE) watchFocus();
				if (Math.abs(x - fromX) <= 7 && Math.abs(x - fromX) <= Math.abs(x - toX)) dragging = FROM;
				else if (Math.abs(x - toX) <= 7) dragging = TO;
				else if (x > fromX && x < toX)
				{
					dragging = BOTH;
					grabOffset = day - from;
				}
				else
				{
					// Bring the nearer handle to where the timeline was clicked
					dragging = Math.abs(x - fromX) < Math.abs(x - toX) ? FROM : TO;
					mouseDragged(e);
				}
			}

			@Override
			public void mouseDragged(MouseEvent e)
			{
				int day = dayAt(e.getX());
				if (dragging == FROM) from = Math.min(day, to);
				else if (dragging == TO) to = Math.max(day, from);
				else if (dragging == BOTH)
				{
					int length = to - from;
					from = Math.max(0, Math.min(daily.length - 1 - length, day - grabOffset));
					to = from + length;
				}
				repaint();
			}

			@Override
			public void mouseReleased(MouseEvent e)
			{
				endDrag();
			}

			// The mouse was let go where the timeline didn't hear it, such as outside the window
			@Override
			public void mouseMoved(MouseEvent e)
			{
				endDrag();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				if ((e.getModifiersEx() & MouseEvent.BUTTON1_DOWN_MASK) == 0) endDrag();
			}
		};
		addMouseListener(mouse);
		addMouseMotionListener(mouse);
		// Hidden or the window left mid-drag: the drag is dropped, so the tab rebuilds again
		addHierarchyListener(e ->
		{
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) cancelDrag();
		});
	}

	/** Drop the drag if the window loses focus before the mouse is let go. */
	private void watchFocus()
	{
		unwatchFocus();
		Window w = SwingUtilities.getWindowAncestor(this);
		if (w == null) return;
		w.addWindowFocusListener(focusWatch);
		watched = w;
	}

	private void unwatchFocus()
	{
		if (watched != null) watched.removeWindowFocusListener(focusWatch);
		watched = null;
	}

	/** Drop the drag without applying it. */
	private void cancelDrag()
	{
		dragging = NONE;
		unwatchFocus();
	}

	/** Apply the range dragged out, and rebuild with it. */
	private void endDrag()
	{
		if (dragging == NONE) return;
		cancelDrag();
		panel.customFrom = first.plusDays(from);
		panel.customTo = first.plusDays(to);
		// The timeline's last day is today
		panel.customEndsToday = to == daily.length - 1;
		panel.flipPage = 0;
		panel.rebuild();
	}

	/** Take each day's profit from the flips, and the range from the custom period. */
	void setFlips(List<FlipTracker.Flip> flips)
	{
		panel.rollCustomRange();
		ZoneId zone = ZoneId.systemDefault();
		LocalDate today = LocalDate.now(zone);
		LocalDate oldest = today.minusDays(MIN_DAYS - 1);
		for (FlipTracker.Flip f : flips)
		{
			if (!f.matched() || f.sellTime <= 0) continue;
			LocalDate day = Instant.ofEpochMilli(f.sellTime).atZone(zone).toLocalDate();
			if (day.isBefore(oldest)) oldest = day;
		}
		first = oldest;
		int days = (int) java.time.temporal.ChronoUnit.DAYS.between(first, today) + 1;
		daily = DeskStats.dailyProfit(flips, today, days, zone);
		largest = 1;
		for (long p : daily)
		{
			largest = Math.max(largest, Math.abs(p));
		}
		if (dragging == NONE)
		{
			from = clampDay(panel.customFrom);
			to = Math.max(from, clampDay(panel.customTo));
		}
		else
		{
			// Rebuilt mid-drag by a change to the flips: the handles stay where the mouse has them
			to = Math.min(to, daily.length - 1);
			from = Math.min(from, to);
		}
	}

	/** A handle or the range is being dragged; letting go rebuilds the tab. */
	boolean isDragging()
	{
		return dragging != NONE;
	}

	private int clampDay(LocalDate day)
	{
		long i = java.time.temporal.ChronoUnit.DAYS.between(first, day);
		return (int) Math.max(0, Math.min(daily.length - 1, i));
	}

	private int xOf(int day)
	{
		double span = getWidth() - 2.0 * PAD;
		return PAD + (int) Math.round((day + 0.5) * span / daily.length);
	}

	private int dayAt(int x)
	{
		double span = getWidth() - 2.0 * PAD;
		int day = (int) Math.floor((x - PAD) * daily.length / span);
		return Math.max(0, Math.min(daily.length - 1, day));
	}

	@Override
	public String getToolTipText(MouseEvent e)
	{
		int day = dayAt(e.getX());
		return DAY_FMT.format(first.plusDays(day)) + ": "
				+ (daily[day] == 0 ? "no profit recorded" : signedGp(daily[day]));
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		int w = getWidth();
		g2.setFont(FontManager.getRunescapeSmallFont());
		FontMetrics fm = g2.getFontMetrics();

		// What the range covers, live while dragging
		long sum = 0;
		for (int i = from; i <= to; i++)
		{
			sum += daily[i];
		}
		int days = to - from + 1;
		String range = SHORT_DATE_FMT.format(first.plusDays(from))
				+ (days > 1 ? " - " + SHORT_DATE_FMT.format(first.plusDays(to)) : "");
		g2.setColor(Color.LIGHT_GRAY);
		g2.drawString(range, PAD, 10);
		String total = days + (days == 1 ? " day" : " days");
		g2.setColor(Color.GRAY);
		g2.drawString(total, w - PAD - fm.stringWidth(total), 10);

		// Each day's profit up from the middle line, each loss down from it
		int mid = LABEL_HEIGHT + BARS_HEIGHT / 2;
		double span = w - 2.0 * PAD;
		double each = span / daily.length;
		int barWidth = Math.max(1, (int) Math.floor(each) - (each >= 3 ? 1 : 0));
		for (int i = 0; i < daily.length; i++)
		{
			if (daily[i] == 0) continue;
			int h = Math.max(1, (int) Math.round(Math.sqrt(Math.abs(daily[i]) / (double) largest) * (BARS_HEIGHT / 2 - 1)));
			int x = PAD + (int) Math.floor(i * each);
			Color c = daily[i] > 0 ? PROFIT_COLOR : LOSS_COLOR;
			boolean in = i >= from && i <= to;
			g2.setColor(in ? c : new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
			if (daily[i] > 0) g2.fillRect(x, mid - h, barWidth, h);
			else g2.fillRect(x, mid + 1, barWidth, h);
		}
		g2.setColor(shown.line());
		g2.drawLine(PAD, mid, w - PAD, mid);

		// The track, the chosen part of it and the two handles
		int fromX = xOf(from);
		int toX = xOf(to);
		g2.setColor(new Color(255, 255, 255, 18));
		g2.fillRect(fromX, LABEL_HEIGHT, Math.max(1, toX - fromX), BARS_HEIGHT);
		g2.setColor(shown.line());
		g2.fillRoundRect(PAD, TRACK_Y - 1, w - 2 * PAD, 3, 3, 3);
		g2.setColor(accent());
		g2.fillRoundRect(fromX, TRACK_Y - 1, Math.max(3, toX - fromX), 3, 3, 3);
		for (int x : new int[]{fromX, toX})
		{
			g2.setColor(accent());
			g2.drawLine(x, LABEL_HEIGHT, x, TRACK_Y);
			g2.fillOval(x - 5, TRACK_Y - 5, 11, 11);
			g2.setColor(Color.WHITE);
			g2.fillOval(x - 2, TRACK_Y - 2, 5, 5);
		}

		// The months along the bottom of the bars
		g2.setColor(new Color(150, 150, 150, 120));
		for (int i = 1; i < daily.length; i++)
		{
			if (first.plusDays(i).getDayOfMonth() == 1)
			{
				int x = PAD + (int) Math.floor(i * each);
				g2.drawLine(x, LABEL_HEIGHT, x, LABEL_HEIGHT + 3);
				g2.drawLine(x, LABEL_HEIGHT + BARS_HEIGHT - 3, x, LABEL_HEIGHT + BARS_HEIGHT);
			}
		}
		g2.dispose();
	}
}
