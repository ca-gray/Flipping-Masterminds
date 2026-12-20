package com.flippingmasterminds;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * The tab's title. In Kingpin's theme it's drawn in gold, lit from above, with a glint of light
 * sweeping across it every few seconds like the Kingpin badge; otherwise it's a plain label.
 */
final class GildedTitle extends JLabel
{
	private final javax.swing.Timer timer;
	private boolean glinting;

	GildedTitle(String text)
	{
		super(text, SwingConstants.CENTER);
		timer = new javax.swing.Timer(40, e ->
		{
			if (!isShowing() || !shown.gilded()) return;
			// Only redrawn while the glint crosses, and once after
			if (glintAt() >= 0 || glinting) repaint();
		});
		// Hidden with the tab (another tab picked, or the side panel closed): the glint stops
		addHierarchyListener(e ->
		{
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) syncTimer();
		});
	}

	/** The glint runs only while the title is on screen in Kingpin's theme. */
	void syncTimer()
	{
		if (isShowing() && shown.gilded() && animated) timer.start();
		else
		{
			timer.stop();
			if (glinting) repaint();
		}
	}

	@Override
	public void addNotify()
	{
		super.addNotify();
		syncTimer();
	}

	@Override
	public void removeNotify()
	{
		timer.stop();
		super.removeNotify();
	}

	/** Like the badge's glint, but a little after it, so the two don't flash together. */
	private static float glintAt()
	{
		if (!animated) return -1;
		long t = (System.currentTimeMillis() + 2000) % 4000;
		return t < 1100 ? t / 1100f : -1;
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		if (!shown.gilded())
		{
			glinting = false;
			super.paintComponent(g);
			return;
		}
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g2.setFont(getFont());
		FontMetrics fm = g2.getFontMetrics();
		String text = getText();
		int tw = fm.stringWidth(text);
		int x = (getWidth() - tw) / 2;
		int top = (getHeight() - fm.getHeight()) / 2;
		int baseline = top + fm.getAscent();
		g2.setColor(new Color(0, 0, 0, 150));
		g2.drawString(text, x + 1, baseline + 1);
		g2.setPaint(new GradientPaint(0, top + 2, ProfitTheme.GOLD_LIGHT, 0, baseline, ProfitTheme.GOLD_DEEP));
		g2.drawString(text, x, baseline);
		float at = glintAt();
		glinting = at >= 0;
		if (glinting)
		{
			// Light crossing the letters only, left to right
			int band = 18;
			float cx = x - band + at * (tw + 2 * band);
			g2.setPaint(new LinearGradientPaint(cx - band / 2f, top, cx + band / 2f, top + fm.getHeight(),
					new float[]{0f, 0.5f, 1f},
					new Color[]{new Color(255, 250, 225, 0), new Color(255, 252, 235, 235), new Color(255, 250, 225, 0)}));
			g2.drawString(text, x, baseline);
		}
		g2.dispose();
	}
}
