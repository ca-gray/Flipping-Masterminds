package com.flippingmasterminds;

import javax.swing.*;
import java.awt.*;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * Profit adding up flip by flip over the period, so it ends on the headline figure. From
 * zero it is drawn above or below a zero line; from archived totals it starts at them and
 * fills to the bottom, as zero would flatten the flips listed since.
 */
class ProfitCurve extends JComponent
{
	private final long[] totals;
	private final boolean fromZero;

	/**
	 * @param start the profit already made before the first flip, from the archive
	 * @param profits each flip's profit, oldest first
	 */
	ProfitCurve(long start, long[] profits)
	{
		fromZero = start == 0;
		totals = new long[profits.length + 1];
		totals[0] = start;
		for (int i = 0; i < profits.length; i++)
		{
			totals[i + 1] = totals[i] + profits[i];
		}
		setAlignmentX(Component.LEFT_ALIGNMENT);
		setPreferredSize(new Dimension(10, 36));
		setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		long min = fromZero ? 0 : Long.MAX_VALUE;
		long max = fromZero ? 0 : Long.MIN_VALUE;
		for (long v : totals)
		{
			min = Math.min(min, v);
			max = Math.max(max, v);
		}
		if (max == min) return;

		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		int w = getWidth() - 4;
		int h = getHeight() - 5;
		double scale = h / (double) (max - min);
		int zero = fromZero ? 2 + (int) Math.round(max * scale) : getHeight();

		int n = totals.length;
		int[] xs = new int[n + 2];
		int[] ys = new int[n + 2];
		for (int i = 0; i < n; i++)
		{
			xs[i] = 1 + (int) Math.round(i * (double) w / (n - 1));
			ys[i] = 2 + (int) Math.round((max - totals[i]) * scale);
		}
		// Close the shape along the zero line to shade between the two
		xs[n] = xs[n - 1];
		ys[n] = zero;
		xs[n + 1] = xs[0];
		ys[n + 1] = zero;

		Color color = profitColor(totals[n - 1]);
		g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 45));
		g2.fillPolygon(xs, ys, n + 2);
		if (fromZero)
		{
			g2.setColor(shown.line());
			g2.drawLine(0, zero, getWidth(), zero);
		}
		g2.setColor(color);
		g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g2.drawPolyline(xs, ys, n);
		g2.fillOval(xs[n - 1] - 2, ys[n - 1] - 2, 5, 5);
		g2.dispose();
	}
}
