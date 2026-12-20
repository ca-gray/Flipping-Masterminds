package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * A rank as a glossy pill in its colour with the rank's name. The top rank of each kind gets a
 * gold edge. Without a rank it is a quiet grey outline.
 */
class RankBadge extends JComponent
{
	private static final Color GOLD = new Color(236, 196, 90);
	/** Room around the pill for its glow. */
	private static final int GLOW = 2;
	private static final int HEIGHT = 20;

	/** How often a shimmering badge glints, and how long the glint takes to cross it. */
	private static final int SHIMMER_EVERY_MS = 4000;
	private static final int SHIMMER_SWEEP_MS = 900;

	private final String text;
	private final Color fill;
	private final boolean prestige;
	/** Runs only while a shimmering badge is on screen; null for any other badge. */
	private final javax.swing.Timer shimmerTimer;
	/** Whether the last frame drawn had the glint on it, so one more clears it. */
	private boolean glinting;

	RankBadge(String text, Color fill, boolean prestige, boolean shimmer, String tip)
	{
		this.text = text;
		this.fill = fill;
		this.prestige = prestige;
		shimmerTimer = shimmer ? new javax.swing.Timer(40, e ->
		{
			if (!isShowing()) return;
			// Only redrawn while the glint crosses, and once after
			boolean now = glintAt() >= 0;
			if (now || glinting) repaint();
		}) : null;
		if (shimmerTimer != null)
		{
			// Runs only while the badge is on screen, not while the tab is hidden
			addHierarchyListener(e ->
			{
				if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0) syncTimer();
			});
		}
		setFont(FontManager.getRunescapeSmallFont());
		int width = getFontMetrics(getFont()).stringWidth(text) + 20;
		Dimension size = new Dimension(width + 2 * GLOW, HEIGHT + 2 * GLOW);
		setPreferredSize(size);
		setMinimumSize(size);
		setMaximumSize(size);
		setToolTipText(tip);
	}

	void syncTimer()
	{
		if (shimmerTimer == null) return;
		if (isShowing() && animated) shimmerTimer.start();
		else shimmerTimer.stop();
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
		// Rebuilt badges replace this one, so its timer mustn't run on
		if (shimmerTimer != null) shimmerTimer.stop();
		super.removeNotify();
	}

	/** How far the glint is across the badge, 0 to 1, or -1 between glints. */
	private float glintAt()
	{
		if (!animated) return -1;
		long t = System.currentTimeMillis() % SHIMMER_EVERY_MS;
		return t < SHIMMER_SWEEP_MS ? (float) t / SHIMMER_SWEEP_MS : -1;
	}

	@Override
	protected void paintComponent(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		g2.setFont(getFont());
		FontMetrics fm = g2.getFontMetrics();
		int x = GLOW, y = GLOW, w = getWidth() - 2 * GLOW, h = getHeight() - 2 * GLOW;
		boolean shimmer = shimmerTimer != null && fill != null;
		int baseline = y + (h + fm.getAscent()) / 2 - 2;

		if (fill == null)
		{
			g2.setColor(ColorScheme.DARKER_GRAY_COLOR);
			g2.fillRoundRect(x, y, w, h, h, h);
			g2.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
			g2.drawRoundRect(x, y, w - 1, h - 1, h, h);
			g2.setColor(Color.GRAY);
			g2.drawString(text, x + (w - fm.stringWidth(text)) / 2, baseline);
			g2.dispose();
			return;
		}

		Color edge = prestige ? GOLD : mix(fill, Color.BLACK, 0.45f);
		boolean dark = fill.getRed() + fill.getGreen() + fill.getBlue() < 100;
		boolean light = fill.getRed() * 299 + fill.getGreen() * 587 + fill.getBlue() * 114 > 160_000;
		Color ink = dark ? GOLD : light ? new Color(45, 32, 0) : Color.WHITE;

		// A soft glow in the badge's colour; brighter on a shimmering badge
		Color glow = prestige || dark ? GOLD : fill;
		g2.setColor(new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), shimmer ? 120 : 70));
		g2.setStroke(new BasicStroke(3f));
		g2.drawRoundRect(x, y, w - 1, h - 1, h, h);
		g2.setStroke(new BasicStroke(1f));

		// Lit from above, with a shine across the top half
		Shape pill = new java.awt.geom.RoundRectangle2D.Float(x, y, w, h, h, h);
		// A shimmering badge is lit gold from above, so even between glints it reads as black and gold
		g2.setPaint(new GradientPaint(0, y, shimmer ? mix(GOLD, Color.BLACK, 0.55f) : mix(fill, Color.WHITE, dark ? 0.28f : 0.22f),
				0, y + h, mix(fill, Color.BLACK, 0.3f)));
		g2.fill(pill);
		Shape clip = g2.getClip();
		g2.clip(pill);
		g2.setColor(new Color(255, 255, 255, 50));
		g2.fillRoundRect(x + 2, y + 1, w - 4, h / 2, h / 2, h / 2);
		float at = shimmer ? glintAt() : -1;
		glinting = at >= 0;
		if (glinting)
		{
			// A slanted streak of light from left to right, gold-white at its centre
			int band = h + 6;
			float cx = x - band + at * (w + 2 * band);
			g2.setPaint(new LinearGradientPaint(cx - band / 2f, y, cx + band / 2f, y + h,
					new float[]{0f, 0.5f, 1f},
					new Color[]{new Color(255, 236, 170, 0), new Color(255, 244, 200, 190), new Color(255, 236, 170, 0)}));
			g2.fill(pill);
		}
		g2.setClip(clip);
		g2.setColor(edge);
		g2.setStroke(new BasicStroke(prestige ? 1.6f : 1f));
		g2.drawRoundRect(x, y, w - 1, h - 1, h, h);
		g2.setStroke(new BasicStroke(1f));

		int tx = x + (w - fm.stringWidth(text)) / 2;
		if (!light)
		{
			g2.setColor(new Color(0, 0, 0, 130));
			g2.drawString(text, tx + 1, baseline + 1);
		}
		g2.setColor(ink);
		g2.drawString(text, tx, baseline);
		g2.dispose();
	}

	private static Color mix(Color a, Color b, float amount)
	{
		return new Color(
				Math.round(a.getRed() + (b.getRed() - a.getRed()) * amount),
				Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * amount),
				Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * amount));
	}
}
