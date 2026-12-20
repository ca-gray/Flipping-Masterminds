package com.flippingmasterminds;

import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.flippingmasterminds.ProfitCardParts.BadgedIcon;
import com.flippingmasterminds.ProfitCardParts.Details;
import com.flippingmasterminds.ProfitPanel.Period;
import com.flippingmasterminds.ProfitPanel.Sort;
import com.flippingmasterminds.ProfitPanel.View;
import com.flippingmasterminds.ProfitWidgets.FitHeightPanel;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/** The Profit tab's Flips list: completed flips one by one, or added up By item. */
final class ProfitFlipsView
{
	/** Rows shown at most; the totals always cover everything. */
	/** Flips listed on one page; arrows under the list go through the rest. */
	private static final int FLIPS_PER_PAGE = 50;

	private final ProfitPanel panel;

	ProfitFlipsView(ProfitPanel panel)
	{
		this.panel = panel;
	}

	void addFlipRows(List<FlipTracker.Flip> flips, boolean anyEver)
	{
		if (panel.horizonFilter != null) addHorizonFilterBar();
		if (panel.flipItemFilter != null) addItemFilterBar();
		if (flips.isEmpty())
		{
			panel.addEmptyMessage(anyEver
					? "<b>No flips in this period</b><br><br>Pick a longer one above to see earlier flips."
					: "<b>No flips yet</b><br><br>Buy an item on the GE, sell it and collect the coins. "
					+ "Your profit then shows here.");
			return;
		}

		// Flips arrive newest first; the sort is stable, so equal ones stay in that order.
		List<FlipTracker.Flip> sorted = new ArrayList<>();
		for (FlipTracker.Flip f : flips)
		{
			if (panel.flipItemFilter != null && !panel.flipItemFilter.equals(itemKey(f))) continue;
			if (panel.horizonFilter == null || (f.matched() && DeskStats.Horizon.of(f) == panel.horizonFilter)) sorted.add(f);
		}
		if (sorted.isEmpty())
		{
			panel.addEmptyMessage("<b>No flips here in this period</b><br><br>Pick a longer one above, or press Show all.");
			return;
		}
		Comparator<FlipTracker.Flip> order = flipOrder();
		if (order != null) sorted.sort(order);

		ZoneId zone = ZoneId.systemDefault();
		LocalDate today = LocalDate.now(zone);
		int pages = (sorted.size() + FLIPS_PER_PAGE - 1) / FLIPS_PER_PAGE;
		// Fewer pages than before, e.g. after deleting flips: stay on the last one
		panel.flipPage = Math.max(0, Math.min(panel.flipPage, pages - 1));
		int first = panel.flipPage * FLIPS_PER_PAGE;
		int end = Math.min(first + FLIPS_PER_PAGE, sorted.size());
		LocalDate day = null;
		boolean undatedHeader = false;
		if (panel.flipSort != Sort.RECENT) panel.listPanel.add(Box.createVerticalStrut(6));
		for (int i = first; i < end; i++)
		{
			FlipTracker.Flip flip = sorted.get(i);
			if (panel.flipSort == Sort.RECENT)
			{
				if (flip.sellTime <= 0)
				{
					if (!undatedHeader) panel.addHeader(smallLabel("Date unknown", Color.LIGHT_GRAY), new JLabel());
					undatedHeader = true;
				}
				else
				{
					LocalDate flipDay = Instant.ofEpochMilli(flip.sellTime).atZone(zone).toLocalDate();
					if (!flipDay.equals(day))
					{
						day = flipDay;
						addDayHeader(day, today, sorted, zone);
					}
				}
			}
			panel.listPanel.add(makeFlipRow(flip));
			panel.listPanel.add(Box.createVerticalStrut(4));
		}
		if (pages > 1) addFlipPager(pages, first, end, sorted.size());
	}

	/**
	 * Under the list: arrows either side of the page number, and which flips are shown. Left goes
	 * back a page and right forward one; each wraps round at the ends, like the Market tab's pages.
	 */
	private void addFlipPager(int pages, int first, int end, int total)
	{
		JPanel row = new FitHeightPanel(new FlowLayout(FlowLayout.CENTER, 10, 0));
		row.setBorder(BorderFactory.createEmptyBorder(6, 0, 2, 0));
		row.add(pagerArrow("<", () -> showFlipPage((panel.flipPage - 1 + pages) % pages)));
		row.add(boldLabel("Page " + (panel.flipPage + 1) + " of " + pages, Color.WHITE));
		row.add(pagerArrow(">", () -> showFlipPage((panel.flipPage + 1) % pages)));
		JPanel range = centered(smallLabel("Flips " + QuantityFormatter.formatNumber(first + 1) + "-"
				+ QuantityFormatter.formatNumber(end) + " of " + QuantityFormatter.formatNumber(total), Color.GRAY));
		// Lined up like the cards above, or the list's layout pushes them off centre
		row.setAlignmentX(Component.CENTER_ALIGNMENT);
		range.setAlignmentX(Component.CENTER_ALIGNMENT);
		panel.listPanel.add(row);
		panel.listPanel.add(range);
		panel.flipPager = row;
	}

	private void showFlipPage(int page)
	{
		panel.flipPage = page;
		panel.rebuild();
		// The list stays where it is, and the arrows stay in view (a shorter last page would
		// otherwise leave them off the bottom), so the next click is in the same place
		SwingUtilities.invokeLater(() ->
		{
			JPanel pager = panel.flipPager;
			if (pager != null && pager.getParent() != null)
			{
				pager.scrollRectToVisible(new Rectangle(0, 0, pager.getWidth(), pager.getHeight() + 30));
			}
		});
	}

	/** Says which horizon the list is cut down to, with the way back to every flip. */
	void addHorizonFilterBar()
	{
		JLabel clear = smallLabel("Show all", accent());
		clear.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		clear.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				panel.horizonFilter = null;
				panel.flipPage = 0;
				panel.rebuild();
			}
		});
		panel.addHeader(smallLabel(panel.horizonFilter.label + " only", Color.WHITE), clear);
	}

	/** Says which item the list is cut down to, with the way back to every flip. */
	private void addItemFilterBar()
	{
		JLabel clear = smallLabel("Show all", accent());
		clear.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		clear.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				panel.flipItemFilter = null;
				panel.itemsReturn = null;
				panel.flipPage = 0;
				panel.rebuild();
			}
		});
		String key = panel.flipItemFilter;
		String name = key.startsWith("L") ? key.substring(1) : panel.nameOf(Integer.parseInt(key.substring(1)));
		JLabel only = smallLabel(name + " only", Color.WHITE);
		if (panel.itemsReturn == null)
		{
			panel.addHeader(only, clear);
			return;
		}
		// Back to By item, scrolled to where it was, with the same cards open
		int scrolledTo = panel.itemsReturn;
		JLabel back = smallLabel("< Back", accent());
		back.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		back.setToolTipText("Back to the items, where you were");
		back.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mousePressed(MouseEvent e)
			{
				panel.itemsReturn = null;
				panel.flipItemFilter = null;
				panel.byItem = true;
				panel.showView(View.FLIPS);
				SwingUtilities.invokeLater(() -> panel.listScroll.getVerticalScrollBar().setValue(scrolledTo));
			}
		});
		only.setMinimumSize(new Dimension(0, 0));
		JPanel left = new JPanel(new BorderLayout(8, 0));
		left.setOpaque(false);
		left.add(back, BorderLayout.WEST);
		left.add(only, BorderLayout.CENTER);
		JPanel wrap = new JPanel(new BorderLayout(6, 0));
		wrap.setBorder(BorderFactory.createEmptyBorder(6, 2, 4, 2));
		wrap.add(left, BorderLayout.CENTER);
		wrap.add(clear, BorderLayout.EAST);
		wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		panel.listPanel.add(wrap);
	}

	/**
	 * Which By item card a flip is added up in: its item's, or for a linked flip one of its own
	 * shared by the linked flips of the same name, so a breakdown isn't hidden in one of its pieces.
	 */
	private String itemKey(FlipTracker.Flip f)
	{
		return f.linked != null ? "L" + linkedName(f) : "i" + f.itemId;
	}

	private String linkedName(FlipTracker.Flip f)
	{
		return f.linked.name != null ? f.linked.name : panel.nameOf(f.itemId);
	}

	/** Open the one-by-one list with only this card's flips, from a By item card. */
	private void showItemFlips(String key)
	{
		// Not saved: By item is still what it opens on next time
		panel.itemsReturn = panel.listScroll.getVerticalScrollBar().getValue();
		panel.byItem = false;
		panel.flipItemFilter = key;
		panel.showView(View.FLIPS);
		SwingUtilities.invokeLater(() -> panel.listScroll.getVerticalScrollBar().setValue(0));
	}

	/** Delete every flip of an item in the period shown, straight away, with Undo on the bar below. */
	private void deleteItemFlips(ItemStats st, String itemName)
	{
		if (panel.tracker == null) return;
		Map<Long, Set<Long>> ids = new java.util.HashMap<>();
		for (FlipTracker.Flip f : st.all)
		{
			ids.computeIfAbsent(f.account, a -> new java.util.HashSet<>()).add(f.id);
		}
		// All accounts can be shown: a warning for each that's logged in elsewhere
		String done = "Deleted " + st.all.size() + (st.all.size() == 1 ? " flip" : " flips") + " of " + itemName;
		panel.deleteAllWithUndo("item:" + st.key, ids.keySet(), done, t -> t.takeFlips(ids));
	}

	/** The chosen order, or null for most recent first. Sales with no recorded buy go last. */
	private Comparator<FlipTracker.Flip> flipOrder()
	{
		Comparator<FlipTracker.Flip> key;
		switch (panel.flipSort)
		{
			case PROFIT:
				key = Comparator.comparingLong((FlipTracker.Flip f) -> -f.profit());
				break;
			case LOSS:
				key = Comparator.comparingLong((FlipTracker.Flip f) -> f.profit());
				break;
			case RETURN:
				key = Comparator.comparingDouble(
						(FlipTracker.Flip f) -> f.cost + f.fees() > 0 ? -(double) f.profit() / (f.cost + f.fees()) : 0);
				break;
			default:
				return null;
		}
		return Comparator.comparing((FlipTracker.Flip f) -> !f.matched()).thenComparing(key);
	}

	/** "Today", "Yesterday" or the date, with that day's profit on the right. */
	private void addDayHeader(LocalDate day, LocalDate today, List<FlipTracker.Flip> flips, ZoneId zone)
	{
		long start = day.atStartOfDay(zone).toInstant().toEpochMilli();
		long end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
		long profit = 0;
		boolean any = false;
		for (FlipTracker.Flip f : flips)
		{
			if (f.matched() && f.sellTime >= start && f.sellTime < end)
			{
				profit += f.profit();
				any = true;
			}
		}
		String name = day.equals(today) ? "Today" : day.equals(today.minusDays(1)) ? "Yesterday" : DAY_FMT.format(day);
		JLabel total = smallLabel(any ? signedGp(profit) : "", any ? profitColor(profit) : Color.GRAY);
		panel.addHeader(smallLabel(name, Color.LIGHT_GRAY), total);
	}

	JPanel makeFlipRow(FlipTracker.Flip flip)
	{
		if (flip.linked != null) return makeLinkedFlipRow(flip);
		String key = flipKey(flip);
		String itemName = panel.nameOf(flip.itemId);
		long sellEach = flip.revenue / flip.quantity;
		String qty = QuantityFormatter.formatNumber(flip.quantity);

		// Laid out as a By item card: the profit large with its return, every other figure opened
		Details details = new Details();
		JLabel headline;
		String[] lines;
		if (flip.matched())
		{
			long buyEach = flip.cost / flip.quantity;
			headline = bigFigure(signedGp(flip.profit()), profitColor(flip.profit()));
			lines = new String[]{flip.cost > 0 ? percent(flip.profit(), flip.cost) + " return" : ""};

			// The symbol after the name says it too briefly to be sure of
			if (flip.hold) details.note("Sold from your long-term hold");
			if (flip.costEntered) details.note("You entered what it cost, as no buy was found");
			// Averages, as a flip can be several buys and sales at different prices
			details.heading("Prices")
					.add("Avg buy", fullGp(buyEach, false))
					.add("Avg sell", fullGp(sellEach, false))
					.add("Avg profit each", perItem(flip.profit(), flip.quantity), profitColor(flip.profit()));
			addPerHour(details, flip);
			details.heading("Totals")
					.add("Total cost", fullGp(flip.cost, false))
					.add("Sold for", fullGp(flip.revenue, false))
					.add("GE tax", fullGp(flip.tax, false));
			details.heading("Timing")
					.add("Quantity", qty);
			if (flip.buyTime > 0) details.add("Bought", formatTime(flip.buyTime));
			if (flip.sellTime > 0) details.add("Sold", formatTime(flip.sellTime));
			if (flip.buyTime > 0 && flip.sellTime > 0)
			{
				details.add("Held", formatDuration(flip.sellTime - flip.buyTime));
			}
			if (flip.boughtOn != null && !flip.boughtOn.isEmpty() && panel.tracker != null)
			{
				List<String> names = new ArrayList<>();
				for (long account : flip.boughtOn)
				{
					// As read with the account list, so the disk isn't read here
					String name = panel.cleanName(panel.cachedName(account));
					names.add(!name.isEmpty() ? name : "another account");
				}
				details.note("Includes stock bought on " + String.join(", ", names));
			}
			if (flip.fromHistory) details.note("Filled in from your GE history");
		}
		else
		{
			// No buy, so no profit: it isn't added into any total
			headline = bigFigure("-", Color.GRAY);
			lines = new String[]{"Not counted"};

			details.note(flip.historyChecked ? "Buy too old to be in your GE history" : "Open History at the GE to find the buy");
			details.heading("Prices")
					.add("Avg sell", fullGp(sellEach, false));
			details.heading("Totals")
					.add("Sold for", fullGp(flip.revenue, false))
					.add("GE tax", fullGp(flip.tax, false));
			details.heading("Timing")
					.add("Quantity", qty);
			if (flip.sellTime > 0) details.add("Sold", formatTime(flip.sellTime));
		}
		JLabel delete = pillButton("Delete flip", LOSS_COLOR, () -> panel.deleteWithUndo(key, flip.account,
				"Deleted a flip of " + qty + " x " + itemName, t -> t.takeFlip(flip.account, flip.id)));
		// Its number finds its trades in the GE history of the account it was made on
		if (flip.sellTime > 0 && panel.tracker != null && flip.account == panel.currentAccount)
		{
			JLabel id = pill("#" + flip.id, Color.GRAY);
			id.setToolTipText("Search #" + flip.id + " in GE History to see this flip's trades");
			// Takes the click itself, so clicking it doesn't close the card
			id.addMouseListener(new MouseAdapter()
			{
			});
			details.actions(id, delete);
		}
		else
		{
			details.actions(delete);
		}
		// A sale from a long-term hold has a symbol after its name, so it reads differently from a quick flip
		return panel.makeRow(flip.itemId, flip.quantity, itemName, headline, lines, key, details.panel,
				flip.hold ? "Long-term" : null);
	}

	/** A flip card's key, for keeping it open and its buttons off across rebuilds. */
	private static String flipKey(FlipTracker.Flip flip)
	{
		return "f" + flip.account + ":" + flip.market() + ":" + flip.id + ":" + flip.itemId + ":" + flip.sellTime;
	}

	/**
	 * A flip made in the Link window: listed under its own name with a Linked tag, and opening it
	 * shows each buy, sale and cost that went into it.
	 */
	private JPanel makeLinkedFlipRow(FlipTracker.Flip flip)
	{
		FlipTracker.Linked linked = flip.linked;
		String key = flipKey(flip);
		String name = linked.name != null ? linked.name : panel.nameOf(flip.itemId);
		long profit = flip.profit();
		long fees = flip.fees();
		// What went in: the items' cost and the other costs
		long spent = flip.cost + fees;
		java.util.Set<Integer> bought = new java.util.LinkedHashSet<>();
		for (FlipTracker.Part b : linked.buys) bought.add(b.itemId);
		String from = bought.isEmpty() ? "" : "From " + panel.nameOf(bought.iterator().next())
				+ (bought.size() > 1 ? " +" + (bought.size() - 1) : "");
		JLabel headline = bigFigure(signedGp(profit), profitColor(profit));
		String[] lines = {spent > 0 ? percent(profit, spent) + " return" : ""};

		// No tag on the card: its icon's badge marks it, and this says it
		Details details = new Details();
		details.note("Linked by hand from Activity");
		details.heading("Bought");
		for (FlipTracker.Part b : linked.buys)
		{
			details.add(QuantityFormatter.formatNumber(b.quantity) + " x " + panel.nameOf(b.itemId), fullGp(b.amount, false));
		}
		details.heading("Sold");
		for (FlipTracker.Part sp : linked.sells)
		{
			details.add(QuantityFormatter.formatNumber(sp.quantity) + " x " + panel.nameOf(sp.itemId), fullGp(sp.amount, false));
		}
		if (!linked.fees.isEmpty())
		{
			details.heading("Other costs");
			for (FlipTracker.Fee f : linked.fees)
			{
				details.add(f.label, fullGp(f.amount, false));
			}
		}
		details.heading("Totals")
				.add("Total cost", fullGp(flip.cost, false))
				.add("Sold for", fullGp(flip.revenue, false));
		if (fees > 0) details.add("Other costs", fullGp(fees, false));
		details.add("GE tax", fullGp(flip.tax, false));
		// No prices on a linked flip, so it goes with what it made
		addPerHour(details, flip);
		if (flip.buyTime > 0 || flip.sellTime > 0)
		{
			details.heading("Timing");
			if (flip.buyTime > 0) details.add("Bought", formatTime(flip.buyTime));
			if (flip.sellTime > 0) details.add("Sold", formatTime(flip.sellTime));
			if (flip.buyTime > 0 && flip.sellTime > 0)
			{
				details.add("Held", formatDuration(flip.sellTime - flip.buyTime));
			}
		}
		JLabel delete = pillButton("Delete flip", LOSS_COLOR, () -> panel.deleteWithUndo(key, flip.account,
				"Deleted the linked flip " + name, t -> t.takeFlip(flip.account, flip.id)));
		// Its number finds every buy and sale it was made of in the GE history, as for any flip
		if (flip.sellTime > 0 && panel.tracker != null && flip.account == panel.currentAccount)
		{
			JLabel id = pill("#" + flip.id, Color.GRAY);
			id.setToolTipText("Search #" + flip.id + " in GE History to see the buys and sales this flip was made of");
			// Takes the click itself, so clicking it doesn't close the card
			id.addMouseListener(new MouseAdapter()
			{
			});
			details.actions(id, delete);
		}
		else
		{
			details.actions(delete);
		}
		LinkedIcon icon = linkedIcon(linked);
		return panel.makeRow(icon.itemId, name, headline, lines, key, details.panel, null,
				new BadgedIcon(icon.quantity, icon.badge));
	}

	/** What a linked flip's card shows as its icon: an item, how many of it, and a badge on its corner. */
	private static final class LinkedIcon
	{
		final int itemId;
		final int quantity;
		final ImageIcon badge;

		LinkedIcon(int itemId, int quantity, ImageIcon badge)
		{
			this.itemId = itemId;
			this.quantity = quantity;
			this.badge = badge;
		}
	}

	/**
	 * A linked flip's icon, by the kind of transformation:
	 * <ul>
	 *   <li>a breakdown (one item in, several out, such as an armour set into its pieces): the item
	 *       bought, with four arrows pointing out on its corner</li>
	 *   <li>a combination (several in, one out): the item made, with four arrows pointing in on its corner</li>
	 *   <li>otherwise (one into one, such as uncut rubies into rubies): the item made, with a small
	 *       icon of what went in on its corner. With several of either, the biggest by value</li>
	 * </ul>
	 */
	private LinkedIcon linkedIcon(FlipTracker.Linked linked)
	{
		Map<Integer, long[]> in = byItem(linked.buys);
		Map<Integer, long[]> out = byItem(linked.sells);
		if (in.isEmpty() || out.isEmpty()) return new LinkedIcon(biggest(out.isEmpty() ? in : out), 0, null);
		if (in.size() == 1 && out.size() > 1)
		{
			int item = in.keySet().iterator().next();
			return new LinkedIcon(item, (int) in.get(item)[0], arrowBadge(true));
		}
		int made = biggest(out);
		if (in.size() > 1 && out.size() == 1)
		{
			return new LinkedIcon(made, (int) out.get(made)[0], arrowBadge(false));
		}
		return new LinkedIcon(made, (int) out.get(made)[0], smallIcon(biggest(in)));
	}

	/** Parts added up per item, as {quantity, value}, in the order they first come. */
	private static Map<Integer, long[]> byItem(List<FlipTracker.Part> parts)
	{
		Map<Integer, long[]> out = new LinkedHashMap<>();
		for (FlipTracker.Part p : parts)
		{
			long[] t = out.computeIfAbsent(p.itemId, k -> new long[2]);
			t[0] += p.quantity;
			t[1] += p.amount;
		}
		return out;
	}

	private static int biggest(Map<Integer, long[]> byItem)
	{
		int best = -1;
		long most = Long.MIN_VALUE;
		for (Map.Entry<Integer, long[]> e : byItem.entrySet())
		{
			if (e.getValue()[1] > most)
			{
				most = e.getValue()[1];
				best = e.getKey();
			}
		}
		return best;
	}

	/** How big the icon of what went in is drawn on a linked flip's corner. */
	private static final int SMALL_ICON = 18;

	/** An item's icon drawn small for a corner; an arrow until the icon has loaded. */
	private ImageIcon smallIcon(int itemId)
	{
		ImageIcon full = panel.imageCache.get(itemId);
		if (full == null)
		{
			// The list is drawn again once it's loaded, with the icon in place of the arrow
			FlippingMastermindsPanel.loadIconAsync(itemId, ICON_SIZE, panel.imageCache, panel.loadingSet, panel.itemManager,
					() -> SwingUtilities.invokeLater(panel::rebuild));
			return arrowBadge(false);
		}
		BufferedImage img = new BufferedImage(SMALL_ICON, SMALL_ICON, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		// A dark disc behind it, so it stands apart from the item underneath
		g.setColor(new Color(0, 0, 0, 150));
		g.fillOval(0, 0, SMALL_ICON - 1, SMALL_ICON - 1);
		g.drawImage(full.getImage(), 1, 1, SMALL_ICON - 2, SMALL_ICON - 2, null);
		g.dispose();
		return new ImageIcon(img);
	}

	/**
	 * One By item card's flips over the period, added up: an item's, or the linked flips of one name.
	 * Only flips with a known cost count.
	 */
	private static final class ItemStats
	{
		/** See {@link #itemKey}. */
		final String key;
		final int itemId;
		final String name;
		/** The newest linked flip's links, for the card's icon; null for an item's card. */
		FlipTracker.Linked linked;
		long profit;
		long cost;
		long revenue;
		long fees;
		int flips;
		int quantity;
		/** How many were bought within the period, see {@link #boughtInPeriod}; 0 for a linked card. */
		long bought;
		long holdMs;
		int held;
		/** The profit of the flips whose hold time is known, for the profit per hour held. */
		long heldProfit;
		long lastSold;
		/** Newest first. */
		final List<FlipTracker.Flip> recent = new ArrayList<>();
		/** Every flip added, with and without a known cost, for deleting them all. */
		final List<FlipTracker.Flip> all = new ArrayList<>();

		ItemStats(String key, int itemId, String name)
		{
			this.key = key;
			this.itemId = itemId;
			this.name = name;
		}

		void add(FlipTracker.Flip f)
		{
			if (linked == null) linked = f.linked;
			profit += f.profit();
			cost += f.cost;
			revenue += f.revenue;
			fees += f.fees();
			flips++;
			quantity += f.quantity;
			if (f.buyTime > 0 && f.sellTime > f.buyTime)
			{
				holdMs += f.sellTime - f.buyTime;
				held++;
				heldProfit += f.profit();
			}
			lastSold = Math.max(lastSold, f.sellTime);
			recent.add(f);
		}
	}

	/**
	 * How many of each item were bought within the period, for the By item cards' "Bought": the buys
	 * of flips, sold since or not, and the buys still waiting to sell, long-term holds included.
	 * Under a Desk horizon only that horizon's flips count, as a buy still waiting has none yet.
	 */
	Map<Integer, Long> boughtInPeriod(FlipTracker.Snapshot s, long since, long until)
	{
		// All, or a custom range over the whole timeline, also takes buys with no time
		boolean all = panel.period == Period.ALL || panel.period == Period.CUSTOM && panel.customCoversAll(s);
		Map<Integer, Long> bought = new HashMap<>();
		for (FlipTracker.Flip f : s.flips)
		{
			if (!f.matched() || f.linked != null) continue;
			if (panel.horizonFilter != null && DeskStats.Horizon.of(f) != panel.horizonFilter) continue;
			if (f.buyTime > 0 ? f.buyTime >= since && f.buyTime < until : all) bought.merge(f.itemId, (long) f.quantity, Long::sum);
		}
		if (panel.horizonFilter != null) return bought;
		for (FlipTracker.Lot l : s.lots)
		{
			if (l.time > 0 ? l.time >= since && l.time < until : all) bought.merge(l.itemId, (long) l.quantity, Long::sum);
		}
		return bought;
	}

	/** One card per item flipped in the period, and one per name of linked flips. */
	/** @param anyEver whether the account has a completed flip in any period, to tell a new player what to do */
	void addItemRows(List<FlipTracker.Flip> flips, Map<Integer, Long> bought, boolean anyEver)
	{
		Map<String, ItemStats> byItem = new java.util.LinkedHashMap<>();
		for (FlipTracker.Flip f : flips)
		{
			// Flips arrive newest first, so each card's recent list is too
			if (f.matched())
			{
				byItem.computeIfAbsent(itemKey(f),
						k -> new ItemStats(k, f.itemId, f.linked != null ? linkedName(f) : panel.nameOf(f.itemId))).add(f);
			}
		}
		for (FlipTracker.Flip f : flips)
		{
			ItemStats st = byItem.get(itemKey(f));
			if (st != null) st.all.add(f);
		}
		for (ItemStats st : byItem.values())
		{
			if (st.key.startsWith("i")) st.bought = bought.getOrDefault(st.itemId, 0L);
		}
		if (byItem.isEmpty())
		{
			panel.addEmptyMessage(anyEver
					? "<b>No flips in this period</b><br><br>Pick a longer one above to see more items."
					: "<b>No flips yet</b><br><br>Once you've flipped an item, it gets a card here with its "
					+ "profit, flips and best price, so you can see which items pay.");
			return;
		}

		List<ItemStats> items = new ArrayList<>(byItem.values());
		switch (panel.itemSort)
		{
			case LOSS:
				items.sort(Comparator.comparingLong(i -> i.profit));
				break;
			case FLIPS:
				items.sort(Comparator.comparingInt((ItemStats i) -> -i.flips).thenComparingLong(i -> -i.profit));
				break;
			case RECENT:
				items.sort(Comparator.comparingLong(i -> -i.lastSold));
				break;
			default:
				items.sort(Comparator.comparingLong(i -> -i.profit));
				break;
		}

		panel.listPanel.add(Box.createVerticalStrut(6));
		for (ItemStats item : items)
		{
			panel.listPanel.add(makeItemRow(item));
			panel.listPanel.add(Box.createVerticalStrut(4));
		}
	}

	/**
	 * A By item card, kept plain for sharing: the profit and, under the name, the number of flips and
	 * the profit each (a linked card's return, as its items differ). Opened, only what that doesn't say.
	 */
	private JPanel makeItemRow(ItemStats st)
	{
		boolean linked = st.linked != null;
		long spent = st.cost + st.fees;
		JLabel headline = bigFigure(signedGp(st.profit), profitColor(st.profit));
		// Was it a lot for what it cost: the return, beside the profit, saying what it is
		String[] lines = {spent > 0 ? percent(st.profit, spent) + " return" : ""};

		Details details = new Details();
		// No tag on the card, so it looks like any other: its icon's badge marks it, and this says it
		if (linked) details.note("Linked flips");
		if (linked)
		{
			// Its items differ, so there's no price each: what went in and came out instead
			details.heading("Totals")
					.add("Total cost", fullGp(st.cost, false))
					.add("Sold for", fullGp(st.revenue, false));
			if (st.fees > 0) details.add("Other costs", fullGp(st.fees, false));
			if (st.held > 0) details.add("Profit per hour held", perHour(st.heldProfit, st.holdMs), profitColor(st.heldProfit));
		}
		else
		{
			long buyEach = st.quantity > 0 ? st.cost / st.quantity : 0;
			long sellEach = st.quantity > 0 ? st.revenue / st.quantity : 0;
			details.heading("Prices")
					.add("Avg buy", fullGp(buyEach, false))
					.add("Avg sell", fullGp(sellEach, false))
					.add("Avg profit each", perItem(st.profit, st.quantity), profitColor(st.profit));
			if (st.held > 0) details.add("Profit per hour held", perHour(st.heldProfit, st.holdMs), profitColor(st.heldProfit));
		}
		details.heading("Volume");
		if (!linked)
		{
			// Bought and sold each count only within the period, so they needn't match
			details.add("Bought", QuantityFormatter.formatNumber(st.bought))
					.add("Sold", QuantityFormatter.formatNumber(st.quantity));
		}
		if (st.held > 0) details.add("Avg hold", formatDuration(st.holdMs / st.held));
		details.actions(
				pillButton("Show all flips", accent(), () -> showItemFlips(st.key)),
				pillButton("Delete all", LOSS_COLOR, () -> deleteItemFlips(st, st.name)));

		String key = "item:" + st.key;
		if (!linked) return panel.makeRow(st.itemId, st.quantity, st.name, headline, lines, key, details.panel);
		// The newest flip's icon, with how many of its item went through all the card's flips
		LinkedIcon icon = linkedIcon(st.linked);
		long shown = 0;
		for (FlipTracker.Flip f : st.recent)
		{
			long[] sold = byItem(f.linked.sells).get(icon.itemId);
			long[] bought = byItem(f.linked.buys).get(icon.itemId);
			shown += sold != null ? sold[0] : bought != null ? bought[0] : 0;
		}
		return panel.makeRow(icon.itemId, st.name, headline, lines, key, details.panel, null,
				new BadgedIcon((int) Math.min(shown, Integer.MAX_VALUE), icon.badge));
	}

	/** A flip's profit per hour held, when both its buy and its sale times are known. */
	private static void addPerHour(Details details, FlipTracker.Flip flip)
	{
		if (flip.buyTime > 0 && flip.sellTime > flip.buyTime)
		{
			details.add("Profit per hour held", perHour(flip.profit(), flip.sellTime - flip.buyTime), profitColor(flip.profit()));
		}
	}
}
