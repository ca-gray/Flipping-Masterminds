package com.flippingmasterminds;

import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.flippingmasterminds.ProfitCardParts.BadgedIcon;
import com.flippingmasterminds.ProfitCardParts.Chevron;
import com.flippingmasterminds.ProfitCardParts.Details;
import com.flippingmasterminds.ProfitCardParts.Row;
import com.flippingmasterminds.ProfitCardParts.Tag;
import com.flippingmasterminds.ProfitPanel.Sort;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/** The Profit tab's Activity list: long-term holds, then the buys and sales waiting for a match. */
final class ProfitActivityView
{
	/** How long a note of what the GE history changed stays on show. */
	private static final long UPDATE_NOTE_MS = TimeUnit.MINUTES.toMillis(2);

	private final ProfitPanel panel;

	ProfitActivityView(ProfitPanel panel)
	{
		this.panel = panel;
	}

	/** Ask for the GE history to be opened when it can fill something in, and say what it filled in. */
	void addHistoryNotice(FlipTracker.Snapshot s)
	{
		if (s.otherAccounts) return;
		int waiting = 0;
		for (FlipTracker.Flip f : s.flips)
		{
			if (!f.matched() && !f.historyChecked) waiting++;
		}

		FlipTracker.HistoryUpdate update = s.historyUpdate;
		if (waiting > 0 || !s.historyRead)
		{
			String heading = waiting > 0
					? "Match " + waiting + (waiting == 1 ? " sale" : " sales") + " to their buys"
					: "Bring in your past trades";
			addNotice(heading, "Open <b>History</b>&nbsp;at the Grand Exchange and your flips update from it.",
					accent());
		}
		else if (update != null && System.currentTimeMillis() - update.time < UPDATE_NOTE_MS)
		{
			StringBuilder note = new StringBuilder();
			if (update.sales > 0) note.append(update.sales).append(update.sales == 1 ? " sale" : " sales").append(" matched");
			if (update.sales > 0 && update.buys > 0) note.append(", ");
			if (update.buys > 0) note.append(update.buys).append(update.buys == 1 ? " buy" : " buys").append(" added");
			addNotice("Updated from your GE history", note.toString(), PROFIT_COLOR);
		}
	}

	private void addNotice(String heading, String body, Color accent)
	{
		JLabel label = new JLabel("<html><b>" + heading + "</b><br>" + body + "</html>");
		label.setFont(FontManager.getRunescapeSmallFont());
		label.setForeground(Color.LIGHT_GRAY);
		// The width the text wraps at comes from the row, so it mustn't ask for more itself
		label.setMinimumSize(new Dimension(0, 0));
		label.setPreferredSize(new Dimension(10, 46));

		Row row = new Row(accent);
		row.setCursor(Cursor.getDefaultCursor());
		row.add(label, BorderLayout.CENTER);
		panel.listPanel.add(Box.createVerticalStrut(6));
		panel.listPanel.add(row);
	}

	/** A buy or a sale in Activity, waiting for its match. */
	private static final class Waiting
	{
		final FlipTracker.Lot buy;
		final FlipTracker.Flip sale;

		Waiting(FlipTracker.Lot buy, FlipTracker.Flip sale)
		{
			this.buy = buy;
			this.sale = sale;
		}

		/** When it traded; 0 if not known. */
		long time()
		{
			return buy != null ? buy.time : sale.sellTime;
		}

		/** What it cost, or what it sold for. */
		long value()
		{
			return buy != null ? buy.cost : sale.revenue;
		}
	}

	/**
	 * Long-term holds first, in a section that can be folded away, then each buy and sale still
	 * waiting for its match, one card per offer.
	 *
	 * @param allPositions every position, for the long-term cards' "Back to flipping"
	 */
	void addActivityRows(List<FlipTracker.Position> holds, List<FlipTracker.Lot> buys,
						 List<FlipTracker.Flip> sells, List<FlipTracker.Position> allPositions)
	{
		if (holds.isEmpty() && buys.isEmpty() && sells.isEmpty())
		{
			panel.addEmptyMessage("<b>Nothing waiting</b><br><br>Items you buy show here until they sell, and sales "
					+ "until their buy is found. Each one then becomes a flip. Long-term holds are kept at the top.");
			return;
		}

		if (!holds.isEmpty())
		{
			addLongTermHeader(holds);
			if (!panel.longTermCollapsed)
			{
				List<FlipTracker.Position> sorted = new ArrayList<>(holds);
				// Biggest first, as Holding listed them
				sorted.sort(Comparator.comparingLong((FlipTracker.Position p) -> -p.cost));
				for (FlipTracker.Position p : sorted)
				{
					panel.listPanel.add(makeHoldingRow(p, heldOf(allPositions, p.account, p.itemId)));
					panel.listPanel.add(Box.createVerticalStrut(4));
				}
			}
		}

		List<Waiting> waiting = new ArrayList<>();
		for (FlipTracker.Lot l : buys) waiting.add(new Waiting(l, null));
		for (FlipTracker.Flip f : sells) waiting.add(new Waiting(null, f));
		if (waiting.isEmpty()) return;
		switch (panel.activitySort)
		{
			case VALUE:
				waiting.sort(Comparator.comparingLong((Waiting w) -> -w.value()));
				break;
			case OLDEST:
				// Unknown times last
				waiting.sort(Comparator.comparingLong((Waiting w) -> w.time() > 0 ? w.time() : Long.MAX_VALUE));
				break;
			default:
				waiting.sort(Comparator.comparingLong((Waiting w) -> w.time() > 0 ? -w.time() : Long.MAX_VALUE));
				break;
		}

		boolean byDay = panel.activitySort != Sort.VALUE;
		if (!byDay)
		{
			panel.addHeader(smallLabel("Waiting for a match", Color.LIGHT_GRAY), new JLabel());
		}
		ZoneId zone = ZoneId.systemDefault();
		LocalDate today = LocalDate.now(zone);
		LocalDate day = null;
		boolean undatedHeader = false;
		for (Waiting w : waiting)
		{
			if (byDay)
			{
				if (w.time() <= 0)
				{
					if (!undatedHeader) panel.addHeader(smallLabel("Date unknown", Color.LIGHT_GRAY), new JLabel());
					undatedHeader = true;
				}
				else
				{
					LocalDate d = Instant.ofEpochMilli(w.time()).atZone(zone).toLocalDate();
					if (!d.equals(day))
					{
						day = d;
						String name = d.equals(today) ? "Today" : d.equals(today.minusDays(1)) ? "Yesterday" : DAY_FMT.format(d);
						panel.addHeader(smallLabel(name, Color.LIGHT_GRAY), new JLabel());
					}
				}
			}
			panel.listPanel.add(w.buy != null ? makeBuyRow(w.buy) : makeSellRow(w.sale));
			panel.listPanel.add(Box.createVerticalStrut(4));
		}
	}

	/** "▾ Long-term holds (3)", with what they'd make if sold now; clicking it folds them away. */
	private void addLongTermHeader(List<FlipTracker.Position> holds)
	{
		long ifSold = 0;
		boolean anyPriced = false;
		for (FlipTracker.Position p : holds)
		{
			if (panel.sellPrice(p.itemId) <= 0) continue;
			ifSold += unrealised(p);
			anyPriced = true;
		}
		JLabel left = smallLabel((panel.longTermCollapsed ? "▸ " : "▾ ") + "Long-term holds (" + holds.size() + ")",
				Color.LIGHT_GRAY);
		JLabel right = smallLabel(anyPriced ? signedGp(ifSold) + " if sold now" : "", anyPriced ? profitColor(ifSold) : Color.GRAY);
		JPanel wrap = new JPanel(new BorderLayout(6, 0));
		wrap.setBorder(BorderFactory.createEmptyBorder(6, 2, 4, 2));
		wrap.add(left, BorderLayout.WEST);
		wrap.add(right, BorderLayout.EAST);
		wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		wrap.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		wrap.setToolTipText(panel.longTermCollapsed ? "Show your long-term holds" : "Hide your long-term holds");
		wrap.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				panel.longTermCollapsed = !panel.longTermCollapsed;
				panel.saveLongTermCollapsed.accept(panel.longTermCollapsed);
				panel.rebuild();
			}
		});
		panel.listPanel.add(wrap);
	}

	/**
	 * An Activity card: the item's icon with the GE's Buy or Sell icon on its corner, then its
	 * name, the total in bold, and how many at what price and when. Clicking it opens {@code details}.
	 */
	private JPanel makeActivityCard(int itemId, int quantity, String itemName, long total, String line,
									boolean buy, String key, JPanel details)
	{
		Color edge = buy ? BUY_COLOR : SELL_COLOR;
		Row row = new Row(edge);
		JPanel summary = new JPanel(new BorderLayout(8, 0));
		summary.setOpaque(false);

		ImageIcon badge = buy ? panel.buyIcon : panel.sellIcon;
		JLabel iconLbl = new BadgedIcon(quantity, badge);
		ImageIcon cached = panel.imageCache.get(itemId);
		iconLbl.setIcon(cached != null ? cached : panel.placeholderIcon);
		iconLbl.setVerticalAlignment(SwingConstants.CENTER);
		if (cached == null)
		{
			panel.pendingIcons.watch(itemId, iconLbl);
			FlippingMastermindsPanel.loadIconAsync(itemId, ICON_SIZE,
					panel.imageCache, panel.loadingSet, panel.itemManager, () -> panel.pendingIcons.apply(panel.imageCache));
		}
		summary.add(iconLbl, BorderLayout.WEST);

		JLabel nameLabel = new JLabel(itemName);
		nameLabel.setFont(FontManager.getRunescapeFont());
		nameLabel.setForeground(Color.WHITE);
		nameLabel.setMinimumSize(new Dimension(0, 0));

		JPanel middle = new JPanel(new BorderLayout(6, 0));
		middle.setOpaque(false);
		JLabel totalLabel = boldLabel(gp(total), Color.WHITE);
		middle.add(totalLabel, BorderLayout.WEST);
		// Until the game has loaded the GE's icons, the word says which it is
		if (badge == null) middle.add(new Tag(buy ? "BUY" : "SELL", edge), BorderLayout.EAST);

		JLabel detail = smallLabel(line, Color.GRAY);
		detail.setMinimumSize(new Dimension(0, 0));

		JPanel column = new JPanel(new GridLayout(3, 1, 0, 3));
		column.setOpaque(false);
		column.add(nameLabel);
		column.add(middle);
		column.add(detail);
		summary.add(column, BorderLayout.CENTER);
		Chevron chevron = new Chevron(row);
		summary.add(chevron, BorderLayout.EAST);
		row.add(summary, BorderLayout.NORTH);
		return panel.openable(row, chevron, details, key);
	}

	/** One offer's unsold stock: how many it bought at what price, and when. */
	private JPanel makeBuyRow(FlipTracker.Lot lot)
	{
		String key = "b" + lot.account + ":" + lot.id;
		String itemName = panel.nameOf(lot.itemId);
		String qty = QuantityFormatter.formatNumber(lot.quantity);
		long avg = lot.cost / lot.quantity;
		// "3 of 5" once part of the offer has sold
		boolean partSold = lot.bought > lot.quantity;
		String amount = partSold ? qty + " of " + QuantityFormatter.formatNumber(lot.bought) : qty;

		Details details = new Details()
				.add("Quantity", partSold ? amount + " left" : qty)
				.add("Avg paid", fullGp(avg, false))
				.add("Total paid", fullGp(lot.cost, false))
				.add("Break-even sale", fullGp(panel.breakEven(lot.itemId, avg), false));
		if (lot.time > 0) details.add("Bought", formatTime(lot.time));
		details.note("Becomes a flip when it sells");
		if (lot.fromHistory) details.note("Found in your GE history");
		details.actions(
				panel.linkButton(() -> panel.linkWindow().addLot(lot, lot.market())),
				pillButton("Keep long-term", accent(), () ->
				{
					panel.edit(key, lot.account, t -> t.holdLot(lot.account, lot.id, true));
				}),
				// Straight away, with Undo on the bar below; no profit or loss is counted for them
				pillButton("Delete", LOSS_COLOR, () -> panel.deleteWithUndo(key, lot.account,
						"Stopped tracking " + qty + " x " + itemName, t -> t.takeLot(lot.account, lot.id))));
		return makeActivityCard(lot.itemId, lot.quantity, itemName, lot.cost, activityLine(avg, lot.time),
				true, key, details.panel);
	}

	/** A sale with no buy found for it yet: how many it sold at what price, and when. */
	private JPanel makeSellRow(FlipTracker.Flip sale)
	{
		String key = "s" + sale.account + ":" + sale.id;
		String itemName = panel.nameOf(sale.itemId);
		String qty = QuantityFormatter.formatNumber(sale.quantity);
		long sellEach = sale.revenue / sale.quantity;

		Details details = new Details()
				.add("Quantity", qty)
				.add("Avg sell", fullGp(sellEach, false))
				.add("Sold for", fullGp(sale.revenue, false))
				.add("GE tax", fullGp(sale.tax, false));
		if (sale.sellTime > 0) details.add("Sold", formatTime(sale.sellTime));
		details.note(sale.historyChecked ? "Its buy isn't in your GE history. Fix it to count it as a flip"
				: "Open History at the GE to look for its buy, or fix it yourself");
		JLabel fix = pillButton("Fix", accent(), () ->
		{
			if (panel.tracker != null) new FixSaleWindow(panel, sale, key).show();
		});
		fix.setToolTipText("Enter what it cost, or match it to stock another of your characters holds");
		JLabel delete = pillButton("Delete", LOSS_COLOR, () -> panel.deleteWithUndo(key, sale.account,
				"Deleted a sale of " + qty + " x " + itemName, t -> t.takeFlip(sale.account, sale.id)));
		details.actions(panel.linkButton(() -> panel.linkWindow().addSale(sale, sale.market())), fix, delete);
		return makeActivityCard(sale.itemId, sale.quantity, itemName, sale.revenue, activityLine(sellEach, sale.sellTime),
				false, key, details.panel);
	}

	private static int heldOf(List<FlipTracker.Position> positions, long account, int itemId)
	{
		for (FlipTracker.Position p : positions)
		{
			if (p.hold && p.account == account && p.itemId == itemId) return p.quantity;
		}
		return 0;
	}

	/**
	 * What a long-term hold would make if sold at the latest price, after tax; 0 with no price.
	 * Flipping stock is always 0: its profit or loss is only counted once it sells.
	 */
	private long unrealised(FlipTracker.Position p)
	{
		if (!p.hold) return 0;
		long each = panel.sellPrice(p.itemId);
		return each > 0 ? (each - GeTax.perItem(p.itemId, each)) * p.quantity - p.cost : 0;
	}

	private JPanel makeHoldingRow(FlipTracker.Position p, int heldOfItem)
	{
		String key = "h" + p.account + ":" + p.itemId + ":" + p.hold;
		String itemName = panel.nameOf(p.itemId);
		String qty = QuantityFormatter.formatNumber(p.quantity);
		long avg = p.cost / p.quantity;
		long each = panel.sellPrice(p.itemId);

		long now = System.currentTimeMillis();
		String held = p.since > 0 ? "Held " + formatDuration(now - p.since) : "Held for unknown time";
		// Flipping stock leaves the tracker a week after it was bought
		// Imported stock's week runs from the import, not from when it was bought
		long leaves = !p.hold && p.expiryStart > 0 ? p.expiryStart + FlipTracker.FLIP_STOCK_MS : 0;
		if (leaves > 0)
		{
			long left = leaves - now;
			held += ", " + (left < TimeUnit.DAYS.toMillis(1) ? formatDuration(left)
					: (left + TimeUnit.DAYS.toMillis(1) - 1) / TimeUnit.DAYS.toMillis(1) + "d") + " left";
		}
		Details details = new Details()
				.add("Quantity", qty)
				.add("Avg paid", fullGp(avg, false))
				.add("Total paid", fullGp(p.cost, false));
		JLabel headline;
		String[] lines;
		if (!p.hold)
		{
			// Nothing is counted until the sale confirms it
			headline = boldLabel(gp(0), Color.LIGHT_GRAY);
			lines = new String[]{"Bought at " + formatPrice(avg), "", held, "awaiting sale"};
			if (each > 0) details.add("Price now", fullGp(each, false));
		}
		else if (each > 0)
		{
			long unrealised = unrealised(p);
			headline = boldLabel(signedGp(unrealised), profitColor(unrealised));
			lines = new String[]{"Bought at " + formatPrice(avg), p.cost > 0 ? percent(unrealised, p.cost) : "",
					held, "now " + formatPrice(each)};
			details.add("Price now", fullGp(each, false))
					.add("GE tax if sold", fullGp(GeTax.perItem(p.itemId, each) * p.quantity, false))
					.add("Profit if sold", fullGp(unrealised, true), profitColor(unrealised));
		}
		else
		{
			headline = boldLabel("-", Color.GRAY);
			lines = new String[]{"Bought at " + formatPrice(avg), "", held, "no price"};
		}
		details.add("Break-even sale", fullGp(panel.breakEven(p.itemId, avg), false));
		if (p.since > 0) details.add("Bought", formatTime(p.since));
		if (leaves > 0) details.add("Leaves tracking", formatTime(leaves));
		details.note(p.hold ? "Long-term hold: kept until you sell it" : "Keep it long-term to stop it leaving");
		if (p.fromHistory) details.note("Found in your GE history");
		JLabel link = panel.linkButton(() -> panel.linkWindow().addHold(p, panel.shownMarket()));
		// Only long-term holds have a Link button: flipping stock is linked from its buy cards
		details.actions(
				p.hold ? link : new JLabel(),
				// The whole stack in one click
				pillButton(p.hold ? "Back to flipping" : "Keep long-term", accent(), () ->
				{
					Market m = panel.shownMarket();
					int target = p.hold ? 0 : heldOfItem + p.quantity;
					panel.edit(key, p.account, t -> t.setHold(p.account, m, p.itemId, target));
				}),
				pillButton("Delete", LOSS_COLOR, () ->
				{
					Market m = panel.shownMarket();
					panel.deleteWithUndo(key, p.account, "Stopped tracking " + qty + " x " + itemName,
							t -> t.takeStock(p.account, m, p.itemId, p.hold, p.quantity));
				}));
		return panel.makeRow(p.itemId, p.quantity, itemName, headline, lines, key, details.panel);
	}
}
