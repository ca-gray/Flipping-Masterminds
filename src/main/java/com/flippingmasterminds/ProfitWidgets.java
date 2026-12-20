package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.font.FontRenderContext;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.HashMap;
import java.util.Map;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/** Plain Swing parts of the Profit tab: rows that fit the panel, its view buttons and crisp labels. */
final class ProfitWidgets
{
	private ProfitWidgets()
	{
	}

	/** A full-width row that is only as tall as its contents, for stacking in a BoxLayout. */
	static class FitHeightPanel extends JPanel
	{
		FitHeightPanel(LayoutManager layout)
		{
			super(layout);
			setOpaque(false);
			setAlignmentX(Component.LEFT_ALIGNMENT);
		}

		@Override
		public Dimension getMaximumSize()
		{
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}
	}

	/** Scrolls vertically only: rows are cut to the panel's width rather than running past it. */
	static class FitWidthPanel extends JPanel implements Scrollable
	{
		FitWidthPanel()
		{
			super(new BorderLayout());
		}

		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return visibleRect.height;
		}

		@Override
		public boolean getScrollableTracksViewportWidth()
		{
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight()
		{
			return false;
		}
	}

	/**
	 * A FlowLayout whose preferred height counts every line it wraps onto, so a row of buttons
	 * too wide for the panel goes onto a second line rather than being cut off.
	 */
	static final class WrapLayout extends FlowLayout
	{
		WrapLayout(int align, int hgap, int vgap)
		{
			super(align, hgap, vgap);
		}

		@Override
		public Dimension preferredLayoutSize(Container target)
		{
			return size(target, true);
		}

		@Override
		public Dimension minimumLayoutSize(Container target)
		{
			Dimension d = size(target, false);
			d.width -= getHgap() + 1;
			return d;
		}

		@Override
		public void layoutContainer(Container target)
		{
			super.layoutContainer(target);
			// The width is only known once laid out: ask for the height it really needs
			if (target.getHeight() != size(target, true).height) SwingUtilities.invokeLater(target::revalidate);
		}

		private Dimension size(Container target, boolean preferred)
		{
			synchronized (target.getTreeLock())
			{
				// Until it has a width of its own, the nearest one above it that has one
				Container c = target;
				while (c.getWidth() == 0 && c.getParent() != null) c = c.getParent();
				int targetWidth = c.getWidth() > 0 ? c.getWidth() : Integer.MAX_VALUE;
				Insets in = target.getInsets();
				int hgap = getHgap();
				int vgap = getVgap();
				int maxWidth = targetWidth - in.left - in.right - hgap * 2;
				Dimension dim = new Dimension(0, 0);
				int rowWidth = 0;
				int rowHeight = 0;
				for (Component m : target.getComponents())
				{
					if (!m.isVisible()) continue;
					Dimension d = preferred ? m.getPreferredSize() : m.getMinimumSize();
					if (rowWidth > 0 && rowWidth + hgap + d.width > maxWidth)
					{
						addRow(dim, rowWidth, rowHeight);
						rowWidth = 0;
						rowHeight = 0;
					}
					if (rowWidth > 0) rowWidth += hgap;
					rowWidth += d.width;
					rowHeight = Math.max(rowHeight, d.height);
				}
				addRow(dim, rowWidth, rowHeight);
				dim.width += in.left + in.right + hgap * 2;
				dim.height += in.top + in.bottom + vgap * 2;
				return dim;
			}
		}

		private void addRow(Dimension dim, int rowWidth, int rowHeight)
		{
			dim.width = Math.max(dim.width, rowWidth);
			if (dim.height > 0) dim.height += getVgap();
			dim.height += rowHeight;
		}
	}

	/** One of the two buttons that choose the list; the open one is highlighted and underlined. */
	static class ViewButton extends JButton
	{
		private boolean active;
		private boolean hovered;

		ViewButton(String text)
		{
			super(text);
			setFont(FontManager.getRunescapeBoldFont());
			setFocusPainted(false);
			setContentAreaFilled(false);
			setBorderPainted(false);
			setOpaque(false);
			setMargin(new Insets(0, 0, 0, 0));
			// The look-and-feel's border pads the text enough to cut "Holding 12" short
			setBorder(BorderFactory.createEmptyBorder());
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			setPreferredSize(new Dimension(0, 28));
			addMouseListener(new MouseAdapter()
			{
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

		void setActive(boolean active)
		{
			this.active = active;
			setForeground(active ? (shown.gilded() ? GILDED_INK : Color.WHITE) : Color.GRAY);
			repaint();
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			int w = getWidth(), h = getHeight();
			boolean gold = active && shown.gilded();
			if (gold) g2.setPaint(goldFoil(h));
			else g2.setColor(active ? shown.selected() : hovered ? shown.surfaceHover() : shown.surface());
			g2.fillRoundRect(0, 0, w, h, 10, 10);
			if (shown != ProfitTheme.DEFAULT && !gold)
			{
				g2.setColor(active ? ProfitTheme.alpha(shown.accent(), 150) : shown.edge());
				g2.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);
			}
			// Solid gold needs no underline to show it's the one open
			if (active && !gold)
			{
				g2.setColor(accent());
				g2.fillRoundRect(w / 4, h - 3, w / 2, 3, 2, 2);
			}
			g2.dispose();
			super.paintComponent(g);
		}
	}

	/**
	 * A label drawn without text smoothing. The RuneScape fonts are pixel fonts: smoothed, and
	 * above all when scaled up like the headline figure, they turn soft and blurry.
	 */
	static final class CrispLabel extends JLabel
	{
		CrispLabel(String text)
		{
			super(text);
			unsmoothed();
		}

		@Override
		public void updateUI()
		{
			super.updateUI();
			// A look and feel puts the desktop's text smoothing back on the label; take it off again
			unsmoothed();
		}

		/**
		 * Swing draws a label's text with the smoothing kept on the label (the desktop's, such as
		 * ClearType), whatever the Graphics says, so it is set on the label itself.
		 */
		private void unsmoothed()
		{
			putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			super.paintComponent(g2);
			g2.dispose();
		}
	}

	/**
	 * A crisp label whose characters sit the same distance apart. The RuneScape bold font gives some
	 * digits much wider sides than others, so drawn large "+62.7M" read "+6 2.7M": here each one is
	 * placed by its drawn pixels instead, with an even gap between them.
	 */
	static final class EvenLabel extends JLabel
	{
		/**
		 * Each character's drawn columns, per font: {left of its origin, width}. Found by drawing it
		 * once on its own, unscaled, so the screen's scaling can't change the answer.
		 */
		private static final Map<Font, Map<Character, int[]>> INK = new HashMap<>();

		EvenLabel(String text)
		{
			super(text);
		}

		/** The gap between characters, in pixels: about a twelfth of the font's size. */
		private int gap()
		{
			return Math.max(1, Math.round(getFont().getSize2D() / 12f));
		}

		private static int[] ink(Font font, char c)
		{
			Map<Character, int[]> chars = INK.computeIfAbsent(font, f -> new HashMap<>());
			int[] known = chars.get(c);
			if (known != null) return known;
			FontRenderContext frc = new FontRenderContext(null, false, false);
			int advance = (int) Math.ceil(font.getStringBounds(String.valueOf(c), frc).getWidth());
			int size = (int) Math.ceil(font.getSize2D());
			int pad = size;
			BufferedImage img = new BufferedImage(advance + pad * 2, size * 3, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = img.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g.setFont(font);
			g.setColor(Color.WHITE);
			g.drawString(String.valueOf(c), pad, size * 2);
			g.dispose();
			int first = -1;
			int last = -1;
			for (int x = 0; x < img.getWidth(); x++)
			{
				for (int y = 0; y < img.getHeight(); y++)
				{
					if ((img.getRGB(x, y) >>> 24) != 0)
					{
						if (first < 0) first = x;
						last = x;
						break;
					}
				}
			}
			// A space draws nothing: it keeps its own width
			int[] out = first < 0 ? new int[]{0, Math.max(0, advance - 1)} : new int[]{first - pad, last - first + 1};
			chars.put(c, out);
			return out;
		}

		private String text()
		{
			return getText() == null ? "" : getText();
		}

		/**
		 * The space before character i: the even gap, doubled before the K, M or B after a number,
		 * as the font draws B much like an 8 and "1.1B" would otherwise read "1.18".
		 */
		private int gapBefore(String text, int i)
		{
			if (i == 0) return 0;
			return Character.isLetter(text.charAt(i)) && Character.isDigit(text.charAt(i - 1)) ? gap() * 2 : gap();
		}

		private int textWidth()
		{
			String text = text();
			if (text.isEmpty()) return 0;
			int w = 0;
			for (int i = 0; i < text.length(); i++) w += gapBefore(text, i) + ink(getFont(), text.charAt(i))[1];
			// A pixel spare on the right, so scaling the screen can't shave off the last one's edge
			return w + 1;
		}

		@Override
		public Dimension getPreferredSize()
		{
			if (isPreferredSizeSet()) return super.getPreferredSize();
			Insets in = getInsets();
			FontMetrics fm = getFontMetrics(getFont());
			return new Dimension(textWidth() + in.left + in.right, fm.getHeight() + in.top + in.bottom);
		}

		@Override
		public Dimension getMinimumSize()
		{
			return isMinimumSizeSet() ? super.getMinimumSize() : getPreferredSize();
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setFont(getFont());
			g2.setColor(getForeground());
			Insets in = getInsets();
			FontMetrics fm = g2.getFontMetrics();
			int baseline = in.top + (getHeight() - in.top - in.bottom - fm.getHeight()) / 2 + fm.getAscent();
			String text = text();
			int x = in.left;
			for (int i = 0; i < text.length(); i++)
			{
				// Each character on its own, so the font's spacing between them doesn't come into it
				int[] ink = ink(getFont(), text.charAt(i));
				x += gapBefore(text, i);
				g2.drawString(String.valueOf(text.charAt(i)), x - ink[0], baseline);
				x += ink[1];
			}
			g2.dispose();
		}
	}
}
