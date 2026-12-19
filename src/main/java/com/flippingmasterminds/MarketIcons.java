package com.flippingmasterminds;

import javax.swing.ImageIcon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/** The small buttons on a Market card, drawn rather than loaded so they stay sharp. */
final class MarketIcons
{
	static final int SIZE = 16;
	private static final Color GOLD = new Color(240, 196, 70);
	private static final Color MUTED = new Color(150, 150, 150);
	private static final Color GRAPH = new Color(120, 175, 245);

	/** An outlined star: not a favourite. */
	static final ImageIcon STAR_OFF = star(false);
	/** A filled gold star: a favourite. */
	static final ImageIcon STAR_ON = star(true);
	/** A rising line: open the graph. */
	static final ImageIcon GRAPH_OPEN = graph();
	/** A small card of lines: back to the card's figures. */
	static final ImageIcon GRAPH_CLOSE = card();
	/** The GE's eight slots, outlined: show everything. */
	static final ImageIcon SLOTS_OFF = slots(false);
	/** The GE's eight slots, filled gold: only what's in them. */
	static final ImageIcon SLOTS_ON = slots(true);
	/** An open eye: the Profit tab's stats are showing. */
	static final ImageIcon EYE_OPEN = eye(false);
	/** An eye struck through: the Profit tab's stats are hidden. */
	static final ImageIcon EYE_SHUT = eye(true);

	/** Two white bars: pause the Market list. */
	static final ImageIcon PAUSE = pause();
	/** A white triangle: let the Market list update again. */
	static final ImageIcon PLAY = play();

	/** A chevron pointing up: fold the card down to one line per offer. */
	static final ImageIcon COLLAPSE = chevron(true);
	/** A chevron pointing down: open the card out again. */
	static final ImageIcon EXPAND = chevron(false);

	private MarketIcons()
	{
	}

	private static Graphics2D canvas(BufferedImage img)
	{
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		return g;
	}

	private static ImageIcon star(boolean filled)
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		Path2D.Double p = new Path2D.Double();
		double cx = SIZE / 2.0, cy = SIZE / 2.0 + 0.5, outer = 7, inner = 3;
		for (int i = 0; i < 10; i++)
		{
			double r = i % 2 == 0 ? outer : inner;
			double a = Math.PI / 2 + i * Math.PI / 5;
			double x = cx + r * Math.cos(a);
			double y = cy - r * Math.sin(a);
			if (i == 0) p.moveTo(x, y);
			else p.lineTo(x, y);
		}
		p.closePath();
		if (filled)
		{
			g.setColor(GOLD);
			g.fill(p);
		}
		g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(filled ? GOLD.darker() : MUTED);
		g.draw(p);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon graph()
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setStroke(new BasicStroke(1.2f));
		g.setColor(MUTED);
		g.drawLine(2, 2, 2, 13);
		g.drawLine(2, 13, 14, 13);
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(GRAPH);
		Path2D.Double p = new Path2D.Double();
		p.moveTo(4, 11);
		p.lineTo(7, 7);
		p.lineTo(9.5, 9);
		p.lineTo(13.5, 3.5);
		g.draw(p);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon slots(boolean on)
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		for (int row = 0; row < 2; row++)
		{
			for (int col = 0; col < 4; col++)
			{
				int x = 1 + col * 4;
				int y = 3 + row * 6;
				if (on)
				{
					g.setColor(GOLD);
					g.fillRect(x, y, 3, 4);
				}
				else
				{
					g.setColor(MUTED);
					g.drawRect(x, y, 2, 3);
				}
			}
		}
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon eye(boolean struck)
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.setColor(MUTED);
		Path2D.Double lids = new Path2D.Double();
		lids.moveTo(1.5, 8);
		lids.quadTo(8, 1, 14.5, 8);
		lids.quadTo(8, 15, 1.5, 8);
		g.draw(lids);
		g.fillOval(6, 6, 4, 4);
		if (struck) g.drawLine(3, 13, 13, 3);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon pause()
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setColor(Color.WHITE);
		g.fillRoundRect(4, 3, 3, 10, 1, 1);
		g.fillRoundRect(9, 3, 3, 10, 1, 1);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon chevron(boolean up)
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setColor(MUTED);
		g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		Path2D.Double p = new Path2D.Double();
		double tip = up ? 5.5 : 10.5, ends = up ? 10.5 : 5.5;
		p.moveTo(3.5, ends);
		p.lineTo(8, tip);
		p.lineTo(12.5, ends);
		g.draw(p);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon play()
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setColor(Color.WHITE);
		Path2D.Double p = new Path2D.Double();
		p.moveTo(5, 3);
		p.lineTo(13, 8);
		p.lineTo(5, 13);
		p.closePath();
		g.fill(p);
		g.dispose();
		return new ImageIcon(img);
	}

	private static ImageIcon card()
	{
		BufferedImage img = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas(img);
		g.setStroke(new BasicStroke(1.2f));
		g.setColor(MUTED);
		g.drawRoundRect(2, 3, 12, 10, 3, 3);
		g.setColor(GRAPH);
		g.drawLine(5, 6, 11, 6);
		g.drawLine(5, 8, 11, 8);
		g.drawLine(5, 10, 9, 10);
		g.dispose();
		return new ImageIcon(img);
	}
}
