package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.awt.event.*;
import com.flippingmasterminds.ProfitWidgets.EvenLabel;
import com.flippingmasterminds.ProfitWidgets.FitHeightPanel;

import static com.flippingmasterminds.ProfitFormat.*;

/**
 * The Profit tab's look: its colours, the theme shown, and the small labels, buttons and
 * pictures its cards are built from. Swing thread only, except for reading the theme.
 */
final class ProfitStyle
{
	private ProfitStyle()
	{
	}

	static final int ICON_SIZE = 32;

	static final Color PROFIT_COLOR = new Color(90, 200, 110);
	static final Color LOSS_COLOR   = new Color(225, 95, 80);
	static final Color INFO_COLOR   = new Color(150, 160, 190);

	/** The captions in a card's details: lighter than grey, so they read easily, yet behind the values. */
	static final Color CAPTION_COLOR = new Color(172, 172, 172);

	/** Activity cards' left edges: green for a buy, red for a sale, like the GE's own icons. */
	static final Color BUY_COLOR = new Color(80, 185, 85);
	static final Color SELL_COLOR = new Color(215, 70, 60);

	/**
	 * The theme shown. Shared by the cards' painting; a new panel (the plugin turned off and on)
	 * styles itself from it as soon as it's made.
	 */
	static volatile ProfitTheme shown = ProfitTheme.DEFAULT;

	/** Whether the themes move (falling coins and snow, glints); set from the settings. */
	static volatile boolean animated = true;
	/** The moment still themes are drawn at, as if time had stopped there. */
	private static final long FROZEN_AT = 1_700_000_000_000L;

	/** The time a theme's movement is drawn at: now, or a fixed moment while animation is off. */
	static long animationTime()
	{
		return animated ? System.currentTimeMillis() : FROZEN_AT;
	}

	/** Dark lettering, for text on Kingpin's solid gold. */
	static final Color GILDED_INK = new Color(40, 28, 4);

	/** Marks a {@link #pillButton}, so a card's buttons can be found and turned off. */
	static final String PILL_BUTTON = "profit.pillButton";

	/** How big a flip or By item card's profit is drawn: larger than the rest, as it's what the card is for. */
	static final float ITEM_PROFIT_SIZE = 24f;

	/** The colour of the tab's buttons, chosen period and highlights, from the theme shown. */
	static Color accent()
	{
		return shown.accent();
	}

	static Color profitColor(long profit)
	{
		return profit > 0 ? PROFIT_COLOR : profit < 0 ? LOSS_COLOR : Color.LIGHT_GRAY;
	}

	static void paintCard(JComponent c, Graphics g, boolean hovered)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		Color fill = hovered ? shown.surfaceHover() : shown.surface();
		if (shown == ProfitTheme.DEFAULT) g2.setColor(fill);
		else g2.setPaint(new GradientPaint(0, 0, ProfitTheme.mix(fill, Color.WHITE, 0.05), 0, c.getHeight(), fill));
		g2.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 10, 10);
		if (shown.glowingOutlines())
		{
			paintGlowingRim(g2, c, hovered);
			g2.dispose();
			return;
		}
		if (shown.gilded())
		{
			// A gold-foil rim, light along the top and deeper along the bottom
			int a = hovered ? 255 : 190;
			g2.setPaint(new GradientPaint(0, 0, ProfitTheme.alpha(ProfitTheme.GOLD_LIGHT, a),
					0, c.getHeight(), ProfitTheme.alpha(ProfitTheme.GOLD_DEEP, a)));
		}
		else g2.setColor(hovered && shown != ProfitTheme.DEFAULT ? ProfitTheme.alpha(shown.accent(), 170) : shown.edge());
		g2.drawRoundRect(0, 0, c.getWidth() - 1, c.getHeight() - 1, 10, 10);
		g2.dispose();
	}

		/** How far into the card Kingpin's fine inner line and corner brackets sit. */
	private static final int FRAME_INSET = 3;
	/** How long each arm of a corner bracket is. */
	private static final int BRACKET = 7;

	/**
	 * A card's outline of its own. Kingpin's is an engraved gold frame: the foil rim, a fine line
	 * just inside it and gold corner brackets. Rainbow's has the colours of the rainbow along it,
	 * with a soft glow just inside. Neither moves, so the cards are only drawn when they change.
	 */
	private static void paintGlowingRim(Graphics2D g2, JComponent c, boolean hovered)
	{
		int w = c.getWidth();
		int h = c.getHeight();
		if (w < 4 || h < 4) return;
		Composite before = g2.getComposite();
		if (shown == ProfitTheme.RAINBOW)
		{
			g2.setPaint(rainbow(w, h));
			// The glow fades inwards from the rim
			float[] strength = {hovered ? 1f : 0.85f, 0.32f, 0.12f};
			for (int i = 0; i < strength.length; i++)
			{
				g2.setComposite(AlphaComposite.SrcOver.derive(strength[i]));
				g2.drawRoundRect(i, i, w - 1 - 2 * i, h - 1 - 2 * i, Math.max(2, 10 - 2 * i), Math.max(2, 10 - 2 * i));
			}
			g2.setComposite(before);
			return;
		}

		// Kingpin: the gold-foil rim, light along the top and deeper along the bottom
		int a = hovered ? 255 : 200;
		g2.setPaint(new GradientPaint(0, 0, ProfitTheme.alpha(ProfitTheme.GOLD_LIGHT, a),
				0, h, ProfitTheme.alpha(ProfitTheme.GOLD_DEEP, a)));
		g2.drawRoundRect(0, 0, w - 1, h - 1, 10, 10);
		boolean framed = w > 4 * FRAME_INSET + 2 * BRACKET && h > 4 * FRAME_INSET + 2 * BRACKET;
		if (framed)
		{
			// A fine line just inside, as on an engraved frame
			g2.setColor(ProfitTheme.alpha(ProfitTheme.GOLD_DEEP, 150));
			g2.drawRoundRect(FRAME_INSET, FRAME_INSET, w - 1 - 2 * FRAME_INSET, h - 1 - 2 * FRAME_INSET, 6, 6);
			g2.setColor(ProfitTheme.GOLD_LIGHT);
			paintBrackets(g2, w, h);
		}

	}

	/** Corner brackets just inside a card's four corners, in the paint already set. */
	private static void paintBrackets(Graphics2D g2, int w, int h)
	{
		int in = FRAME_INSET;
		int r = w - 1 - in;
		int b = h - 1 - in;
		// Each arm starts a little in from the corner, leaving the rounded corner itself clear
		g2.drawLine(in, in + 4, in, in + BRACKET);
		g2.drawLine(in + 4, in, in + BRACKET, in);
		g2.drawLine(r, in + 4, r, in + BRACKET);
		g2.drawLine(r - 4, in, r - BRACKET, in);
		g2.drawLine(in, b - 4, in, b - BRACKET);
		g2.drawLine(in + 4, b, in + BRACKET, b);
		g2.drawLine(r, b - 4, r, b - BRACKET);
		g2.drawLine(r - 4, b, r - BRACKET, b);
	}

	/** The colours of the rainbow repeating across the card at a slant, so they run round its outline. */
	static Paint rainbow(int w, int h)
	{
		float span = Math.max(40, (w + h) / 2f);
		float shift = 0;
		float[] stops = new float[8];
		Color[] colors = new Color[8];
		for (int i = 0; i < 8; i++)
		{
			stops[i] = i / 7f;
			// The last is the first again, so the repeats join without a seam
			colors[i] = Color.getHSBColor((i % 7) / 7f, 0.65f, 1f);
		}
		return new LinearGradientPaint(shift, 0, shift + span, span * 0.35f, stops, colors,
				MultipleGradientPaint.CycleMethod.REPEAT);
	}

	/** Kingpin's solid gold for a selection, lit from above, for a shape {@code height} tall from y 0. */
	static GradientPaint goldFoil(int height)
	{
		return new GradientPaint(0, 0, ProfitTheme.GOLD_LIGHT, 0, height, ProfitTheme.GOLD_DEEP);
	}

	static final Cursor HAND = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR);

	/** A copy of {@code g} drawing smooth shapes and the RuneScape fonts' crisp, unsmoothed text. */
	static Graphics2D smooth(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		return g2;
	}

	/** A rounded card filled with its background colour and edged in {@code edge}. */
	static JPanel roundCard(LayoutManager layout, Color edge, int arc)
	{
		JPanel card = new JPanel(layout)
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D g2 = smooth(g);
				g2.setColor(getBackground());
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc);
				g2.setColor(edge);
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
				g2.dispose();
			}
		};
		card.setOpaque(false);
		return card;
	}

	/** What an empty list says instead. */
	static JPanel emptyMessage(String text)
	{
		JPanel empty = new JPanel(new GridBagLayout());
		empty.setBorder(BorderFactory.createEmptyBorder(30, 10, 30, 10));
		// HTML with a fixed width lets longer messages wrap instead of running off the panel.
		JLabel emptyLabel = new JLabel("<html><div style='text-align:center;width:150px'>" + text + "</div></html>");
		emptyLabel.setForeground(Color.GRAY);
		empty.add(emptyLabel);
		return empty;
	}

	/** A text box that says "Search items" in grey while it's empty. */
	static JTextField searchBox()
	{
		return new JTextField()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				super.paintComponent(g);
				if (!getText().isEmpty()) return;
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				g2.setColor(Color.GRAY);
				g2.setFont(getFont());
				Insets in = getInsets();
				g2.drawString("Search items", in.left + 2,
						(getHeight() + g2.getFontMetrics().getAscent() - g2.getFontMetrics().getDescent()) / 2);
				g2.dispose();
			}
		};
	}

	/** Runs {@code onChange} whenever the field's text changes. */
	static void onChange(JTextField field, Runnable onChange)
	{
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e)  { onChange.run(); }
			public void removeUpdate(DocumentEvent e)  { onChange.run(); }
			public void changedUpdate(DocumentEvent e) { onChange.run(); }
		});
	}

	/** A scroll pane with no border, no sideways scrolling and the tabs' thin scroll bar. */
	static JScrollPane slimScroll(JScrollPane scroll)
	{
		scroll.setBorder(null);
		scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		JScrollBar vsb = scroll.getVerticalScrollBar();
		vsb.setPreferredSize(new Dimension(8, 0));
		vsb.setUnitIncrement(16);
		return scroll;
	}

	/** A button that draws only its icon or text, with the hand cursor. */
	static void flat(AbstractButton button)
	{
		button.setFocusPainted(false);
		button.setContentAreaFilled(false);
		button.setBorderPainted(false);
		button.setOpaque(false);
		button.setCursor(HAND);
	}

	static JLabel smallLabel(String text, Color color)
	{
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(color);
		return label;
	}

	static JLabel boldLabel(String text, Color color)
	{
		JLabel label = new JLabel(text);
		label.setFont(FontManager.getRunescapeBoldFont());
		label.setForeground(color);
		return label;
	}

	/** A card's figure, drawn large. */
	static JLabel bigFigure(String text, Color color)
	{
		// Plain numbers: "-76", not "-76 gp", as the K, M and B are left off too
		JLabel label = new EvenLabel(text.endsWith(" gp") ? text.substring(0, text.length() - 3) : text);
		label.setFont(FontManager.getRunescapeBoldFont().deriveFont(ITEM_PROFIT_SIZE));
		label.setForeground(color);
		return label;
	}

	/** A small outlined button in the given colour, white under the mouse. */
	static JLabel pillButton(String text, Color color, Runnable action)
	{
		JLabel button = pill(text, color);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		button.putClientProperty(PILL_BUTTON, Boolean.TRUE);
		button.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseReleased(MouseEvent e)
			{
				if (button.isEnabled() && button.contains(e.getPoint())) action.run();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				if (button.isEnabled()) button.setForeground(Color.WHITE);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				if (button.isEnabled()) button.setForeground(color);
			}
		});
		return button;
	}

	/** Turn off every pill button in {@code c}: greyed out, and clicks do nothing. */
	static void disablePills(Container c)
	{
		for (Component k : c.getComponents())
		{
			if (k instanceof JComponent && ((JComponent) k).getClientProperty(PILL_BUTTON) != null)
			{
				k.setEnabled(false);
				k.setForeground(Color.GRAY);
				((JComponent) k).setCursor(Cursor.getDefaultCursor());
				((JComponent) k).setToolTipText("Waiting for the last change to go through");
			}
			if (k instanceof Container) disablePills((Container) k);
		}
	}

	/** A label in a rounded outline of its colour, the look of {@link #pillButton} without the clicking. */
	static JLabel pill(String text, Color color)
	{
		JLabel button = new JLabel(text, SwingConstants.CENTER)
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				g2.setColor(getForeground());
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
				g2.dispose();
				super.paintComponent(g);
			}
		};
		button.setFont(FontManager.getRunescapeSmallFont());
		button.setForeground(color);
		button.setBorder(BorderFactory.createEmptyBorder(2, 9, 2, 9));
		return button;
	}

	/** A pill button big enough to hit easily, for going a page back or forward. */
	static JLabel pagerArrow(String text, Runnable action)
	{
		JLabel arrow = pillButton(text, accent(), action);
		arrow.setFont(FontManager.getRunescapeBoldFont());
		arrow.setBorder(BorderFactory.createEmptyBorder(1, 14, 1, 14));
		return arrow;
	}

	/** A component centred in a full-width row. */
	static JPanel centered(JComponent c)
	{
		JPanel row = new FitHeightPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
		row.add(c);
		return row;
	}

	/** A caption with its figure underneath. */
	static JPanel statCell(String caption, String value, Color color)
	{
		JPanel cell = new JPanel();
		cell.setLayout(new BoxLayout(cell, BoxLayout.Y_AXIS));
		cell.setOpaque(false);
		JLabel captionLabel = smallLabel(caption, Color.GRAY);
		captionLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
		cell.add(captionLabel);
		JLabel label = new JLabel(value);
		label.setFont(FontManager.getRunescapeBoldFont());
		label.setForeground(color);
		label.setAlignmentX(Component.CENTER_ALIGNMENT);
		cell.add(label);
		return cell;
	}

	static JPanel detailLine(String left, String right, Color leftColor)
	{
		JLabel leftLabel = smallLabel(left, leftColor);
		leftLabel.setMinimumSize(new Dimension(0, 0));
		JPanel line = new JPanel(new BorderLayout(6, 0));
		line.setOpaque(false);
		line.add(leftLabel, BorderLayout.CENTER);
		line.add(smallLabel(right, Color.GRAY), BorderLayout.EAST);
		return line;
	}

	/** The small symbol a card's tag is shown as after its name, with the tag's meaning on hover. */
	static JLabel tagSymbol(String tag)
	{
		JLabel symbol = new JLabel(clockIcon());
		symbol.setToolTipText("Long-term".equals(tag) ? "Sold from your long-term hold" : tag);
		return symbol;
	}

	/** A small clock, for a sale from a long-term hold. */
	static ImageIcon clockIcon()
	{
		int size = 11;
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(accent());
		g.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.drawOval(1, 1, size - 3, size - 3);
		int c = size / 2;
		g.drawLine(c, c, c, 3);
		g.drawLine(c, c, c + 2, c + 1);
		g.dispose();
		return new ImageIcon(img);
	}

	/** A small round badge with four arrows: out to its corners for a breakdown, in to its middle for a combination. */
	static ImageIcon arrowBadge(boolean outwards)
	{
		int size = 17;
		BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(new Color(20, 20, 20, 225));
		g.fillOval(0, 0, size - 1, size - 1);
		g.setColor(INFO_COLOR);
		g.drawOval(0, 0, size - 1, size - 1);
		g.setColor(Color.WHITE);
		g.setStroke(new BasicStroke(1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		// Four arrows on the diagonals: out to the corners for a breakdown, in to the middle for a
		// combination, as on an expand and a shrink button
		double centre = size / 2.0;
		double near = 1.6;
		double far = 4.6;
		double tip = outwards ? far : near;
		double tail = outwards ? near : far;
		double back = outwards ? -2.0 : 2.0;
		for (int corner = 0; corner < 4; corner++)
		{
			double ux = corner == 0 || corner == 3 ? -1 : 1;
			double uy = corner < 2 ? -1 : 1;
			double tx = centre + ux * tip;
			double ty = centre + uy * tip;
			g.draw(new Line2D.Double(centre + ux * tail, centre + uy * tail, tx, ty));
			// The head: two short strokes back from the tip, along the badge's sides
			g.draw(new Line2D.Double(tx, ty, tx + ux * back, ty));
			g.draw(new Line2D.Double(tx, ty, tx, ty + uy * back));
		}
		g.dispose();
		return new ImageIcon(img);
	}

	/** Let the tab's background show behind everything in the list; cards paint their own. */
	static void seeThrough(Container c)
	{
		for (Component k : c.getComponents())
		{
			if (k instanceof JPanel) ((JPanel) k).setOpaque(false);
			if (k instanceof Container && !(k instanceof JComboBox)) seeThrough((Container) k);
		}
	}
}
