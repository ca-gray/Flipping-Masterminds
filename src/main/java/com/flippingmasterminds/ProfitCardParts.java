package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.util.Locale;

import com.flippingmasterminds.ProfitWidgets.FitHeightPanel;
import com.flippingmasterminds.ProfitWidgets.WrapLayout;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/** The pieces a Profit tab card is made of: the card itself, its icon, name, figure and details. */
final class ProfitCardParts
{
	private ProfitCardParts()
	{
	}

	/** A card that lights up under the mouse, with a strip of colour down its left edge. */
	static class Row extends JPanel
	{
		private final Color accent;
		private boolean hovered;

		Row(Color accent)
		{
			super(new BorderLayout(6, 6));
			this.accent = accent;
			setOpaque(false);
			setBorder(BorderFactory.createEmptyBorder(7, 9, 7, 4));
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		}

		@Override
		public Dimension getMaximumSize()
		{
			// As tall as it needs, open or closed
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		void setHovered(boolean hovered)
		{
			if (this.hovered == hovered) return;
			this.hovered = hovered;
			repaint();
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			paintCard(this, g, hovered);
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			// Narrows the clip rather than replacing it: a card scrolled up under the header must
			// not paint its strip over the header, which doesn't repaint as the list scrolls
			g2.clip(new java.awt.geom.RoundRectangle2D.Float(0, 0, getWidth(), getHeight(), 10, 10));
			g2.setColor(accent);
			g2.fillRect(0, 0, 3, getHeight());
			g2.dispose();
		}
	}

	/** An arrow on a card's right edge: down while closed, up while open. */
	static class Chevron extends JComponent
	{
		private final Row row;
		private boolean open;

		Chevron(Row row)
		{
			this.row = row;
			setPreferredSize(new Dimension(8, ICON_SIZE));
		}

		void setOpen(boolean open)
		{
			this.open = open;
			repaint();
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setColor(row.hovered ? Color.WHITE : Color.GRAY);
			g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			int cx = getWidth() / 2;
			int cy = getHeight() / 2;
			int d = open ? -2 : 2;
			g2.drawPolyline(new int[]{cx - 3, cx, cx + 3}, new int[]{cy - d, cy + d, cy - d}, 3);
			g2.dispose();
		}
	}

	/** An item's icon with the quantity over its top-left corner, as the game draws a stack. */
	static class StackIcon extends JLabel
	{
		private final String text;
		private final Color color;

		StackIcon(int quantity)
		{
			// The game's colours for stack sizes. It shortens to K from 100,000, but five digits
			// are wider than the icon here, so this does it from 10,000.
			if (quantity < 10_000)
			{
				text = quantity > 1 ? String.valueOf(quantity) : null;
				color = Color.YELLOW;
			}
			else if (quantity < 10_000_000)
			{
				text = quantity / 1_000 + "K";
				color = Color.WHITE;
			}
			else
			{
				text = quantity / 1_000_000 + "M";
				color = new Color(0, 255, 128);
			}
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			super.paintComponent(g);
			if (text == null) return;
			g.setFont(FontManager.getRunescapeSmallFont());
			int y = (getHeight() - ICON_SIZE) / 2 + g.getFontMetrics().getAscent() - 2;
			g.setColor(Color.BLACK);
			g.drawString(text, 1, y + 1);
			g.setColor(color);
			g.drawString(text, 0, y);
		}
	}

	/** An item's icon with its stack size, and a small badge on its bottom-right corner. */
	static class BadgedIcon extends StackIcon
	{
		private final ImageIcon badge;

		BadgedIcon(int quantity, ImageIcon badge)
		{
			super(quantity);
			this.badge = badge;
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			super.paintComponent(g);
			if (badge == null) return;
			int x = ICON_SIZE - badge.getIconWidth() + 3;
			int y = (getHeight() + ICON_SIZE) / 2 - badge.getIconHeight() + 3;
			badge.paintIcon(this, g, x, y);
		}

		@Override
		public Dimension getPreferredSize()
		{
			// Room for the badge to sit over the corner
			Dimension d = super.getPreferredSize();
			return new Dimension(d.width + 3, d.height + 3);
		}
	}

	/** A word in small text inside a thin rounded outline of its colour, such as "Long-term". */
	static class Tag extends JLabel
	{
		private final Color color;

		Tag(String text, Color color)
		{
			super(text);
			this.color = color;
			setFont(FontManager.getRunescapeSmallFont());
			setForeground(color);
			setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 4));
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 40));
			g2.fillRoundRect(0, 1, getWidth() - 1, getHeight() - 2, 6, 6);
			g2.setColor(color);
			g2.drawRoundRect(0, 1, getWidth() - 1, getHeight() - 3, 6, 6);
			g2.dispose();
			super.paintComponent(g);
		}
	}

	/**
	 * A card's name with a small symbol just after it. A name too long for both is cut short with
	 * "...", so the symbol is always seen.
	 */
	static final class NameLine extends JPanel
	{
		private final JLabel name;
		private final JComponent symbol;

		NameLine(JLabel name, JComponent symbol)
		{
			super(null);
			setOpaque(false);
			this.name = name;
			this.symbol = symbol;
			add(name);
			add(symbol);
		}

		@Override
		public Dimension getPreferredSize()
		{
			Dimension n = name.getPreferredSize();
			Dimension s = symbol.getPreferredSize();
			return new Dimension(n.width + 4 + s.width, Math.max(n.height, s.height));
		}

		@Override
		public Dimension getMinimumSize()
		{
			return new Dimension(symbol.getPreferredSize().width, getPreferredSize().height);
		}

		@Override
		public void doLayout()
		{
			int h = getHeight();
			Dimension s = symbol.getPreferredSize();
			int w = Math.max(0, Math.min(name.getPreferredSize().width, getWidth() - 4 - s.width));
			name.setBounds(0, 0, w, h);
			symbol.setBounds(w + 4, (h - s.height) / 2, s.width, s.height);
		}
	}

	/**
	 * A card's big figure on the left, and at the right an optional tag and a short text such as
	 * "+8.8% return": its first word level with the figure's top half and the rest under it, both
	 * kept to the right, so the figure has the width it needs and every card reads the same.
	 */
	static final class FigureRow extends JPanel
	{
		private static final int GAP = 6;
		private final JComponent figure;
		private final JComponent tag;
		private final JLabel first;
		private final JLabel rest;

		FigureRow(JComponent figure, JComponent tag, String text, Color color)
		{
			super(null);
			setOpaque(false);
			this.figure = figure;
			this.tag = tag;
			int space = text.indexOf(' ');
			first = smallLabel(space > 0 ? text.substring(0, space) : text, color);
			rest = space > 0 ? smallLabel(text.substring(space + 1), color) : null;
			add(figure);
			if (tag != null) add(tag);
			if (!text.isEmpty()) add(first);
			if (rest != null) add(rest);
		}

		/** How wide the text is, its two parts stacked. */
		private int textWidth()
		{
			if (first.getParent() == null) return 0;
			return Math.max(first.getPreferredSize().width, rest != null ? rest.getPreferredSize().width : 0);
		}

		private int textHeight()
		{
			if (first.getParent() == null) return 0;
			return first.getPreferredSize().height + (rest != null ? rest.getPreferredSize().height : 0);
		}

		@Override
		public Dimension getPreferredSize()
		{
			int h = Math.max(figure.getPreferredSize().height, textHeight());
			int w = figure.getPreferredSize().width + GAP + textWidth();
			if (tag != null)
			{
				h = Math.max(h, tag.getPreferredSize().height);
				w += tag.getPreferredSize().width + 4;
			}
			return new Dimension(w, h);
		}

		@Override
		public Dimension getMinimumSize()
		{
			return new Dimension(0, getPreferredSize().height);
		}

		@Override
		public void doLayout()
		{
			int w = getWidth();
			int h = getHeight();
			Dimension fd = figure.getPreferredSize();
			figure.setBounds(0, (h - fd.height) / 2, Math.min(fd.width, w), fd.height);
			int x = w;
			if (first.getParent() != null)
			{
				Dimension a = first.getPreferredSize();
				int top = (h - textHeight()) / 2;
				first.setBounds(w - a.width, top, a.width, a.height);
				if (rest != null)
				{
					Dimension b = rest.getPreferredSize();
					rest.setBounds(w - b.width, top + a.height, b.width, b.height);
				}
				x = w - textWidth() - 4;
			}
			if (tag != null)
			{
				Dimension t = tag.getPreferredSize();
				x -= t.width;
				tag.setBounds(x, (h - t.height) / 2, t.width, t.height);
			}
		}
	}

	/** The open part of a card: each detail on its own line, then the card's actions. */
	static final class Details
	{
		final JPanel panel = new JPanel();

		Details()
		{
			panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
			panel.setOpaque(false);
			panel.setBorder(BorderFactory.createCompoundBorder(
					BorderFactory.createMatteBorder(1, 0, 0, 0, shown.line()),
					BorderFactory.createEmptyBorder(6, 2, 0, 4)));
		}

		Details add(String caption, String value)
		{
			return add(caption, value, Color.WHITE);
		}

		Details add(String caption, String value, Color color)
		{
			JPanel line = new FitHeightPanel(new BorderLayout(6, 0));
			line.add(smallLabel(caption, CAPTION_COLOR), BorderLayout.WEST);
			line.add(smallLabel(value, color), BorderLayout.EAST);
			panel.add(line);
			panel.add(Box.createVerticalStrut(2));
			return this;
		}

		/** A small heading over the rows that follow, spaced from any rows above it. */
		Details heading(String text)
		{
			if (panel.getComponentCount() > 0) panel.add(Box.createVerticalStrut(5));
			JLabel label = smallLabel(text.toUpperCase(Locale.ROOT), shown.heading());
			JPanel line = new FitHeightPanel(new BorderLayout());
			line.add(label, BorderLayout.WEST);
			panel.add(line);
			panel.add(Box.createVerticalStrut(3));
			return this;
		}

		Details note(String text)
		{
			JLabel label = smallLabel(text, INFO_COLOR);
			label.setMinimumSize(new Dimension(0, 0));
			JPanel line = new FitHeightPanel(new BorderLayout());
			line.add(label, BorderLayout.CENTER);
			panel.add(line);
			panel.add(Box.createVerticalStrut(2));
			return this;
		}

		Details actions(JComponent... buttons)
		{
			// Wraps onto a second line when the buttons don't fit the panel's width
			JPanel row = new FitHeightPanel(new WrapLayout(FlowLayout.CENTER, 6, 4));
			row.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
			for (JComponent b : buttons)
			{
				row.add(b);
			}
			panel.add(row);
			return this;
		}
	}
}
