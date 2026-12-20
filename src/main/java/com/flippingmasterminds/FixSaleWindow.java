package com.flippingmasterminds;

import net.runelite.client.ui.*;
import net.runelite.client.util.QuantityFormatter;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.util.List;
import java.util.Collections;
import com.flippingmasterminds.FlipTracker.StockHeld;

import static com.flippingmasterminds.ProfitStyle.*;

/**
 * A small window to fix a sale whose buy wasn't found, so it counts as a flip: either type what
 * the items cost each, or match the sale to stock another of the player's characters holds.
 */
final class FixSaleWindow
{
	static final String TITLE = "Fix a sale";
	private static final Color GAIN = new Color(90, 200, 110);
	private static final Color LOSS = new Color(225, 95, 80);
	/** The soft gold of the Profit tab's headings. */
	private static final Color HEADING = new Color(214, 178, 100);

	private final ProfitPanel panel;
	private final FlipTracker.Flip sale;
	private final String card;
	private final JDialog dialog;
	private final JTextField costField = new JTextField(10);
	private final JLabel costResult = smallLabel(" ", Color.LIGHT_GRAY);
	private final JButton saveCost = new JButton("Save cost");
	private final JPanel others = new JPanel();

	/**
	 * @param card the Activity card it was opened from, whose buttons are held while the change is made
	 */
	FixSaleWindow(ProfitPanel panel, FlipTracker.Flip sale, String card)
	{
		this.panel = panel;
		this.sale = sale;
		this.card = card;

		Window owner = SwingUtilities.getWindowAncestor(panel);
		dialog = new JDialog(owner, TITLE, Dialog.ModalityType.MODELESS);
		dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);

		JPanel content = new JPanel();
		content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

		String qty = QuantityFormatter.formatNumber(sale.quantity);
		String each = QuantityFormatter.formatNumber(sale.revenue / sale.quantity);
		content.add(left(boldLabel(qty + " x " + panel.nameOf(sale.itemId), Color.WHITE)));
		content.add(left(smallLabel("Sold at " + each + " each, with no buy found for it.", Color.LIGHT_GRAY)));
		content.add(left(smallLabel("Fix it one of these ways and it counts as a flip.", Color.LIGHT_GRAY)));
		content.add(Box.createVerticalStrut(12));

		// Typing what it cost
		content.add(left(boldLabel("Enter what it cost", HEADING)));
		content.add(Box.createVerticalStrut(4));
		JPanel costRow = new JPanel();
		costRow.setLayout(new BoxLayout(costRow, BoxLayout.X_AXIS));
		costRow.setOpaque(false);
		costRow.add(smallLabel("Paid each", Color.LIGHT_GRAY));
		costRow.add(Box.createHorizontalStrut(6));
		costField.setMaximumSize(costField.getPreferredSize());
		costRow.add(costField);
		costRow.add(Box.createHorizontalStrut(6));
		saveCost.setEnabled(false);
		saveCost.addActionListener(e -> saveCost());
		costRow.add(saveCost);
		costRow.add(Box.createHorizontalGlue());
		content.add(left(costRow));
		content.add(Box.createVerticalStrut(3));
		content.add(left(costResult));
		costField.setToolTipText("Such as 5000, 5k or 1.5m");
		onChange(costField, this::costChanged);
		costField.addActionListener(e -> saveCost());
		costChanged();
		content.add(Box.createVerticalStrut(12));

		// Another character's stock
		content.add(left(boldLabel("Came from another character", HEADING)));
		content.add(Box.createVerticalStrut(4));
		others.setLayout(new BoxLayout(others, BoxLayout.Y_AXIS));
		others.setOpaque(false);
		others.add(left(smallLabel("Looking through your other characters...", Color.GRAY)));
		content.add(left(others));
		content.add(Box.createVerticalStrut(12));

		JButton cancel = new JButton("Cancel");
		cancel.addActionListener(e -> dialog.dispose());
		JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
		bottom.setOpaque(false);
		bottom.add(cancel);
		content.add(left(bottom));

		dialog.setContentPane(content);
		dialog.pack();
		dialog.setSize(Math.max(380, dialog.getWidth()), dialog.getHeight() + 60);
		dialog.setLocationRelativeTo(panel);

		FlipTracker tracker = panel.tracker;
		long account = sale.account;
		long id = sale.id;
		ProfitPanel.offEdt(panel.io(), () -> tracker != null ? tracker.stockFor(account, id) : null, this::showOthers);
	}

	void show()
	{
		dialog.setVisible(true);
		costField.requestFocusInWindow();
	}

	/** What's typed in, each; -1 if it isn't a price. */
	private long costEach()
	{
		String t = costField.getText().trim();
		return t.isEmpty() ? -1 : LinkWindow.parseAmount(t);
	}

	private void costChanged()
	{
		long each = costEach();
		saveCost.setEnabled(each >= 0);
		if (each < 0)
		{
			costResult.setText(costField.getText().trim().isEmpty() ? "Such as 5000, 5k or 1.5m" : "That isn't a price");
			costResult.setForeground(Color.GRAY);
			return;
		}
		long profit = profitAt(each * sale.quantity);
		costResult.setText("Profit " + ProfitFormat.signedGp(profit) + " after tax");
		costResult.setForeground(profit > 0 ? GAIN : profit < 0 ? LOSS : Color.LIGHT_GRAY);
	}

	private long profitAt(long cost)
	{
		return sale.revenue - sale.tax - cost;
	}

	private void saveCost()
	{
		long each = costEach();
		if (each < 0) return;
		long account = sale.account;
		long id = sale.id;
		dialog.dispose();
		panel.edit(card, account, t -> t.setSaleCost(account, id, each));
	}

	/** List the characters holding the item, each with a button to match the sale to their stock. */
	private void showOthers(List<StockHeld> held)
	{
		others.removeAll();
		if (held == null) others.add(left(smallLabel("Your other characters couldn't be read. Try again in a moment.", Color.GRAY)));
		else if (held.isEmpty())
		{
			others.add(left(smallLabel("<html>None of your other characters has any tracked that was bought before "
					+ "this sale. Enter what it cost above instead.</html>", Color.GRAY)));
		}
		for (StockHeld h : held != null ? held : Collections.<StockHeld>emptyList())
		{
			String name = h.name != null && !h.name.isEmpty() ? h.name : "Another character";
			int used = Math.min(h.quantity, sale.quantity);
			long each = h.cost / h.quantity;
			long cost = FlipTracker.share(h.cost, used, h.quantity);
			long profit = FlipTracker.share(sale.revenue - sale.tax, used, sale.quantity) - cost;

			JPanel row = new JPanel(new BorderLayout(8, 0));
			row.setOpaque(false);
			JPanel text = new JPanel(new GridLayout(0, 1, 0, 1));
			text.setOpaque(false);
			text.add(boldLabel(name, Color.WHITE));
			text.add(smallLabel(QuantityFormatter.formatNumber(h.quantity) + " held at " + QuantityFormatter.formatNumber(each) + " each",
					Color.LIGHT_GRAY));
			JLabel result = smallLabel("Profit " + ProfitFormat.signedGp(profit) + " after tax", profit > 0 ? GAIN : profit < 0 ? LOSS : Color.LIGHT_GRAY);
			text.add(result);
			if (used < sale.quantity)
			{
				text.add(smallLabel("Covers " + QuantityFormatter.formatNumber(used) + " of " + QuantityFormatter.formatNumber(sale.quantity)
						+ "; the rest stays to fix", Color.GRAY));
			}
			row.add(text, BorderLayout.CENTER);
			JButton use = new JButton("Use");
			use.setToolTipText("Match the sale to " + name + "'s stock, oldest first. It comes off their stock next time they log in");
			long from = h.account;
			use.addActionListener(e -> useStockOf(from));
			JPanel button = new JPanel(new GridBagLayout());
			button.setOpaque(false);
			button.add(use);
			row.add(button, BorderLayout.EAST);
			row.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
			others.add(left(row));
		}
		others.revalidate();
		dialog.pack();
		dialog.setSize(Math.max(380, dialog.getWidth()), dialog.getHeight());
	}

	private void useStockOf(long from)
	{
		long account = sale.account;
		long id = sale.id;
		dialog.dispose();
		panel.edit(card, account, t -> t.matchSaleTo(account, id, from));
	}

	private static JComponent left(JComponent c)
	{
		c.setAlignmentX(Component.LEFT_ALIGNMENT);
		return c;
	}


}
