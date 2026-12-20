package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;

/**
 * What's new in this version of the plugin: a few lines shown in a small window from the scroll
 * beside the wiki button. The scroll carries a red dot until the window has been opened once
 * for this version. The text is built in; nothing is fetched.
 */
final class WhatsNew
{
	/** Raise by one with each release that has something new to tell; the dot comes back for it. */
	static final int VERSION = 1;

	static final String TITLE = "What's new";
	/** The release these lines are for, as shown in the window's heading. */
	static final String RELEASE = "4.0";

	/** One short line each, most important first. */
	static final String[] LINES = {
			"<b>Profit tab:</b> every flip you make is tracked, with your profit, return, win rate and rank. "
					+ "It's kept on your computer and never sent anywhere.",
			"<b>Import from Flipping Utilities</b> under Import in the plugin settings.",
			"<b>Fix a sale with no buy:</b> open it in Profit, Activity and press Fix to enter what it cost, "
					+ "or match it to stock another of your characters holds.",
			"<b>Recommended</b> in the Market tab's sort lists margins worth flipping on items busy enough to fill them.",
			"<b>GE slots</b> list shows your own offer under each item, and your slots say how far you've "
					+ "overcut or undercut the market.",
	};

	private static final int ICON = 24;
	/** Drawn this big, then scaled down like the other icons along the top. */
	private static final int DRAWN = 64;
	/** The amber of the Discord, GitHub and wiki icons beside it. */
	private static final Color AMBER = new Color(250, 176, 5);
	private static final Color DOT = new Color(230, 60, 45);

	private WhatsNew()
	{
	}

	/**
	 * The scroll for the button beside the wiki one: one flat amber shape with its lines cut out,
	 * like the icons beside it, with a red dot if {@code unread}.
	 */
	static ImageIcon icon(boolean unread)
	{
		BufferedImage big = new BufferedImage(DRAWN, DRAWN, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = big.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setColor(AMBER);
		// A roll across the top and bottom, the sheet between
		g.fill(new RoundRectangle2D.Float(6, 6, 52, 13, 13, 13));
		g.fillRect(13, 12, 38, 40);
		g.fill(new RoundRectangle2D.Float(6, 45, 52, 13, 13, 13));

		// Cut out: where the sheet meets each roll, and the lines of writing
		g.setComposite(AlphaComposite.Clear);
		g.fillRect(13, 19, 38, 3);
		g.fillRect(13, 42, 38, 3);
		g.fillRect(19, 26, 26, 3);
		g.fillRect(19, 31, 26, 3);
		g.fillRect(19, 36, 16, 3);
		// The rolls' ends, curled
		g.fill(new Ellipse2D.Float(9, 10, 5, 5));
		g.fill(new Ellipse2D.Float(50, 49, 5, 5));

		if (unread)
		{
			// A ring cut round the dot so it stands apart from the scroll
			g.fill(new Ellipse2D.Float(36, -2, 30, 30));
			g.setComposite(AlphaComposite.SrcOver);
			g.setColor(DOT);
			g.fill(new Ellipse2D.Float(41, 3, 20, 20));
		}
		g.dispose();

		BufferedImage img = new BufferedImage(ICON, ICON, BufferedImage.TYPE_INT_ARGB);
		Graphics2D s = img.createGraphics();
		s.drawImage(big.getScaledInstance(ICON, ICON, Image.SCALE_SMOOTH), 0, 0, null);
		s.dispose();
		return new ImageIcon(img);
	}

	/** Open the window over {@code parent}; Got it closes it. */
	static void show(Component parent)
	{
		Window owner = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
		JDialog dialog = new JDialog(owner, TITLE, Dialog.ModalityType.MODELESS);
		dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		JButton gotIt = new JButton("Got it");
		gotIt.addActionListener(e -> dialog.dispose());
		dialog.setContentPane(content(gotIt));
		dialog.getRootPane().setDefaultButton(gotIt);
		dialog.pack();
		dialog.setLocationRelativeTo(parent);
		dialog.setVisible(true);
	}

	/** The window's heading and lines, with {@code gotIt} at the bottom. */
	static JPanel content(JButton gotIt)
	{
		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));

		JLabel heading = new JLabel("What's new in Flipping Masterminds " + RELEASE);
		heading.setFont(FontManager.getRunescapeBoldFont());
		heading.setForeground(new Color(214, 178, 100));
		heading.setAlignmentX(Component.LEFT_ALIGNMENT);
		content.add(heading);
		content.add(Box.createVerticalStrut(8));

		for (String line : LINES)
		{
			JLabel l = new JLabel("<html><div style='width:250px'>&bull;&nbsp;" + line + "</div></html>");
			l.setFont(FontManager.getRunescapeSmallFont());
			l.setForeground(new Color(220, 220, 220));
			l.setAlignmentX(Component.LEFT_ALIGNMENT);
			content.add(l);
			content.add(Box.createVerticalStrut(6));
		}

		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
		bottom.setOpaque(false);
		bottom.setAlignmentX(Component.LEFT_ALIGNMENT);
		bottom.add(gotIt);
		content.add(Box.createVerticalStrut(4));
		content.add(bottom);
		return content;
	}
}
