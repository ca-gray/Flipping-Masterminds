package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * The Link window: buys in one column, sales in the next and other costs in the third, then
 * Merge to make them one flip, such as uncut gems bought and the cut gems sold. Opened by an
 * Activity card's Link button; pressing Link on another card while it's open adds that card.
 * Everything in it is from one account. EDT only; the ledger is read and changed on the IO
 * executor, as another account's means reading its file.
 */
final class LinkWindow
{
	private static final String TITLE = "Link items";
	private static final Color BUY_COLOR = new Color(80, 185, 85);
	private static final Color SELL_COLOR = new Color(215, 70, 60);
	private static final Color FEE_COLOR = new Color(150, 160, 190);
	private static final Color PROFIT_COLOR = new Color(90, 200, 110);
	private static final Color LOSS_COLOR = new Color(225, 95, 80);
	/** Most choices listed in an Add list before it scrolls. */
	private static final int ADD_LIST_ROWS = 12;
	/** Text boxes' usual text colour, for putting back once an amount is fixed. */
	private static final Color FIELD_TEXT = new JTextField().getForeground();

	private enum Kind
	{
		/** One buy offer's unsold stock. */
		LOT,
		/** An item's long-term hold. */
		HOLD,
		/** A sale with no buy. */
		SALE
	}

	private final FlipTracker tracker;
	/** Where the ledger is read and changed; gives null to do it in place. */
	private final Supplier<Executor> io;
	/** Asks before changing another account's record if it looks logged in elsewhere; false to stop. */
	private final EditCheck okToEdit;
	private final IntFunction<String> names;
	private final IntFunction<Icon> icons;
	private final Runnable onClose;
	private final JDialog dialog;

	/** Asks, if need be, before an account's record is changed, then answers on the Swing thread: true to go ahead. */
	interface EditCheck
	{
		void ask(Component parent, long account, Consumer<Boolean> answer);
	}

	/** The account and market everything comes from; null until the first item is added. */
	private Long account;
	private Market market;

	private final List<Entry> buys = new ArrayList<>();
	private final List<Entry> sells = new ArrayList<>();
	private final List<FeeRow> fees = new ArrayList<>();
	private final JPanel buyList = list();
	private final JPanel sellList = list();
	private final JPanel feeList = list();
	private final JLabel buyTotal = small("", Color.LIGHT_GRAY);
	private final JLabel sellTotal = small("", Color.LIGHT_GRAY);
	private final JLabel feeTotal = small("", Color.LIGHT_GRAY);
	private final JLabel summary = new JLabel();
	private final JLabel profitLabel = new JLabel();
	private final JLabel status = small(" ", FEE_COLOR);
	private final JButton mergeButton = new JButton("Merge");
	/** The profit as last worked out. */
	private long profit;
	/** Counts the refreshes started: only the newest one's reading is used. */
	private int refreshes;
	/** A merge has been sent and not come back yet. */
	private boolean merging;
	/** Closed: readings that come back late are dropped. */
	private boolean closed;

	/**
	 * @param io where the ledger is read and changed; null to do it in place
	 * @param okToEdit asks, if need be, before another account's record is changed
	 * @param names an item's name
	 * @param icons an item's icon, or a placeholder while it loads
	 * @param onClose told when the window closes
	 */
	LinkWindow(Component parent, FlipTracker tracker, Supplier<Executor> io, EditCheck okToEdit,
			   IntFunction<String> names, IntFunction<Icon> icons, Runnable onClose)
	{
		this.tracker = tracker;
		this.io = io;
		this.okToEdit = okToEdit;
		this.names = names;
		this.icons = icons;
		this.onClose = onClose;

		Window owner = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
		dialog = new JDialog(owner, TITLE, Dialog.ModalityType.MODELESS);
		dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		dialog.addWindowListener(new WindowAdapter()
		{
			@Override
			public void windowClosed(WindowEvent e)
			{
				closed = true;
				onClose.run();
			}
		});

		JPanel content = new JPanel(new BorderLayout(0, 10));
		content.setBackground(ColorScheme.DARK_GRAY_COLOR);
		content.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

		JLabel intro = small("<html>Put together what went into a transformation and what came out of it, such as uncut gems "
				+ "bought and the cut gems sold.<br>Set how many of each were used; the rest stays in Activity. Add any other "
				+ "costs, such as a fee, in the third column. Merge makes them one flip.</html>", Color.LIGHT_GRAY);
		content.add(intro, BorderLayout.NORTH);

		JPanel columns = new JPanel(new GridLayout(1, 3, 10, 0));
		columns.setOpaque(false);
		columns.add(column("Buy", BUY_COLOR, buyList, buyTotal, addButton("+ Add buy", true)));
		columns.add(column("Sell", SELL_COLOR, sellList, sellTotal, addButton("+ Add sale", false)));
		JButton addFee = new JButton("+ Add cost");
		addFee.addActionListener(e -> addFee());
		columns.add(column("Additional costs", FEE_COLOR, feeList, feeTotal, addFee));
		content.add(columns, BorderLayout.CENTER);

		JPanel bottom = new JPanel(new BorderLayout(10, 4));
		bottom.setOpaque(false);
		JPanel figures = new JPanel(new GridLayout(3, 1, 0, 2));
		figures.setOpaque(false);
		summary.setFont(FontManager.getRunescapeSmallFont());
		summary.setForeground(Color.LIGHT_GRAY);
		profitLabel.setFont(FontManager.getRunescapeBoldFont());
		figures.add(profitLabel);
		figures.add(summary);
		figures.add(status);
		bottom.add(figures, BorderLayout.CENTER);
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		buttons.setOpaque(false);
		JButton cancel = new JButton("Cancel");
		cancel.addActionListener(e -> dialog.dispose());
		mergeButton.addActionListener(e -> merge());
		buttons.add(cancel);
		buttons.add(mergeButton);
		bottom.add(buttons, BorderLayout.EAST);
		content.add(bottom, BorderLayout.SOUTH);

		dialog.setContentPane(content);
		dialog.setSize(940, 500);
		dialog.setMinimumSize(new Dimension(660, 360));
		dialog.setLocationRelativeTo(parent);
		addFee();
		recompute();
	}

	// ── Adding ───────────────────────────────────────────────────────────────

	void addLot(FlipTracker.Lot lot, Market market)
	{
		add(Kind.LOT, lot.account, market, lot.id, lot.itemId);
	}

	void addHold(FlipTracker.Position hold, Market market)
	{
		add(Kind.HOLD, hold.account, market, hold.itemId, hold.itemId);
	}

	void addSale(FlipTracker.Flip sale, Market market)
	{
		add(Kind.SALE, sale.account, market, sale.id, sale.itemId);
	}

	private void add(Kind kind, long fromAccount, Market fromMarket, long id, int itemId)
	{
		boolean empty = buys.isEmpty() && sells.isEmpty();
		if (!empty && (account != fromAccount || market != fromMarket))
		{
			show();
			JOptionPane.showMessageDialog(dialog, "Everything in one link has to be from the same character, on the same kind of world.\n"
					+ "Merge or cancel this one first.", TITLE, JOptionPane.WARNING_MESSAGE);
			return;
		}
		account = fromAccount;
		market = fromMarket;
		List<Entry> column = kind == Kind.SALE ? sells : buys;
		for (Entry e : column)
		{
			if (e.kind == kind && e.id == id)
			{
				show();
				e.qty.requestFocusInWindow();
				return;
			}
		}
		read(fromAccount, fromMarket, s ->
		{
			// Since it was asked for: added already, or the window started over on another character
			if (added(kind, id) || !Objects.equals(account, fromAccount) || market != fromMarket)
			{
				show();
				return;
			}
			Entry e = new Entry(kind, id, itemId);
			if (!e.load(s))
			{
				show();
				status.setText(names.apply(itemId) + " is no longer waiting for a match.");
				return;
			}
			e.qty.setText(Integer.toString(e.max));
			column.add(e);
			layout();
			show();
		});
	}

	/** Read an account's flips off the Swing thread, then carry on with them on it, unless closed by then. */
	private void read(long fromAccount, Market fromMarket, Consumer<FlipTracker.Snapshot> then)
	{
		ProfitPanel.offEdt(io.get(), () -> tracker.snapshot(fromMarket, fromAccount), s ->
		{
			if (closed) return;
			if (s == null)
			{
				show();
				status.setText("Couldn't read the profit record. Try again.");
				return;
			}
			then.accept(s);
		});
	}

	void show()
	{
		if (!dialog.isVisible()) dialog.setVisible(true);
		dialog.toFront();
	}

	void close()
	{
		closed = true;
		dialog.dispose();
	}

	/** The Add buttons: a list of what else this account has waiting. */
	private JButton addButton(String text, boolean buy)
	{
		JButton button = new JButton(text);
		button.addActionListener(e -> showAddList(buy, button));
		return button;
	}

	/** One choice in an Add list. */
	private static final class Choice
	{
		final Kind kind;
		final long id;
		final int itemId;
		final String text;

		Choice(Kind kind, long id, int itemId, String text)
		{
			this.kind = kind;
			this.id = id;
			this.itemId = itemId;
			this.text = text;
		}
	}

	private void showAddList(boolean buy, Component under)
	{
		if (account == null) return;
		long from = account;
		Market fromMarket = market;
		read(from, fromMarket, s ->
		{
			if (Objects.equals(account, from) && market == fromMarket && under.isShowing()) showAddList(buy, under, s);
		});
	}

	private void showAddList(boolean buy, Component under, FlipTracker.Snapshot s)
	{
		long account = this.account;
		List<Choice> choices = new ArrayList<>();
		long now = System.currentTimeMillis();
		if (buy)
		{
			for (FlipTracker.Position p : FlipTracker.positions(s.lots))
			{
				if (p.account != account || !p.hold || added(Kind.HOLD, p.itemId)) continue;
				choices.add(new Choice(Kind.HOLD, p.itemId, p.itemId, names.apply(p.itemId) + " · "
						+ QuantityFormatter.formatNumber(p.quantity) + " · long-term"));
			}
			List<FlipTracker.Lot> lots = new ArrayList<>(s.lots);
			lots.sort(Comparator.comparingLong((FlipTracker.Lot l) -> -l.time));
			for (FlipTracker.Lot l : lots)
			{
				if (l.account != account || l.hold || added(Kind.LOT, l.id)) continue;
				choices.add(new Choice(Kind.LOT, l.id, l.itemId, names.apply(l.itemId) + " · "
						+ QuantityFormatter.formatNumber(l.quantity) + " · " + age(now, l.time)));
			}
		}
		else
		{
			for (FlipTracker.Flip f : s.flips)
			{
				if (f.account != account || f.matched() || added(Kind.SALE, f.id)) continue;
				choices.add(new Choice(Kind.SALE, f.id, f.itemId, names.apply(f.itemId) + " · "
						+ QuantityFormatter.formatNumber(f.quantity) + " · " + age(now, f.sellTime)));
			}
		}

		JPopupMenu menu = new JPopupMenu();
		if (choices.isEmpty())
		{
			JMenuItem none = new JMenuItem(buy ? "No other buys waiting on this character" : "No other sales waiting on this character");
			none.setEnabled(false);
			menu.add(none);
		}
		else
		{
			JList<Choice> list = new JList<>(choices.toArray(new Choice[0]));
			list.setVisibleRowCount(Math.min(ADD_LIST_ROWS, choices.size()));
			list.setCellRenderer((l, c, index, selected, focus) ->
			{
				JLabel label = new JLabel(c.text, icons.apply(c.itemId), SwingConstants.LEFT);
				label.setIconTextGap(8);
				label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 8));
				label.setOpaque(true);
				label.setBackground(selected ? ColorScheme.DARK_GRAY_HOVER_COLOR : ColorScheme.DARKER_GRAY_COLOR);
				label.setForeground(Color.WHITE);
				return label;
			});
			list.addMouseMotionListener(new MouseAdapter()
			{
				@Override
				public void mouseMoved(MouseEvent e)
				{
					list.setSelectedIndex(list.locationToIndex(e.getPoint()));
				}
			});
			list.addMouseListener(new MouseAdapter()
			{
				@Override
				public void mouseReleased(MouseEvent e)
				{
					int i = list.locationToIndex(e.getPoint());
					if (i < 0) return;
					Choice c = choices.get(i);
					menu.setVisible(false);
					add(c.kind, account, market, c.id, c.itemId);
				}
			});
			JScrollPane scroll = new JScrollPane(list);
			scroll.setBorder(BorderFactory.createEmptyBorder());
			menu.add(scroll);
		}
		menu.show(under, 0, under.getHeight());
	}

	private boolean added(Kind kind, long id)
	{
		for (Entry e : kind == Kind.SALE ? sells : buys)
		{
			if (e.kind == kind && e.id == id) return true;
		}
		return false;
	}

	private void addFee()
	{
		FeeRow f = new FeeRow();
		fees.add(f);
		layout();
		f.label.requestFocusInWindow();
	}

	// ── Keeping up with the ledger ───────────────────────────────────────────

	/**
	 * Read the items again after the ledger has changed: what's no longer waiting is taken out,
	 * and the amounts left are brought up to date.
	 */
	void refresh()
	{
		if (account == null || closed) return;
		long from = account;
		Market fromMarket = market;
		int refresh = ++refreshes;
		read(from, fromMarket, s ->
		{
			// Only the newest reading, and only for what the window still holds
			if (refresh == refreshes && Objects.equals(account, from) && market == fromMarket) refresh(s);
		});
	}

	private void refresh(FlipTracker.Snapshot s)
	{
		List<String> gone = new ArrayList<>();
		for (List<Entry> column : java.util.Arrays.asList(buys, sells))
		{
			column.removeIf(e ->
			{
				if (e.load(s)) return false;
				gone.add(names.apply(e.itemId));
				return true;
			});
		}
		if (!gone.isEmpty())
		{
			status.setText(String.join(", ", gone) + (gone.size() == 1 ? " is" : " are")
					+ " no longer waiting for a match, so " + (gone.size() == 1 ? "it was" : "they were") + " taken out.");
		}
		layout();
	}

	// ── Laying out ───────────────────────────────────────────────────────────

	private void layout()
	{
		fill(buyList, buys, "Press Link on a buy in Activity, or Add buy below.");
		fill(sellList, sells, "Press Link on a sale in Activity, or Add sale below.");
		feeList.removeAll();
		for (FeeRow f : fees)
		{
			feeList.add(f.row);
			feeList.add(Box.createVerticalStrut(4));
		}
		feeList.add(Box.createVerticalGlue());
		for (JPanel p : new JPanel[]{buyList, sellList, feeList})
		{
			p.revalidate();
			p.repaint();
		}
		recompute();
	}

	private void fill(JPanel list, List<Entry> entries, String hint)
	{
		list.removeAll();
		if (entries.isEmpty())
		{
			JLabel empty = small("<html>" + hint + "</html>", Color.GRAY);
			empty.setAlignmentX(Component.LEFT_ALIGNMENT);
			list.add(empty);
		}
		for (Entry e : entries)
		{
			e.refreshRow();
			list.add(e.row);
			list.add(Box.createVerticalStrut(4));
		}
		list.add(Box.createVerticalGlue());
	}

	private static JPanel list()
	{
		JPanel p = new JPanel();
		p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
		p.setOpaque(false);
		return p;
	}

	private static JPanel column(String title, Color color, JPanel list, JLabel total, JComponent button)
	{
		JPanel col = new JPanel(new BorderLayout(0, 6));
		col.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		col.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createMatteBorder(3, 0, 0, 0, color),
				BorderFactory.createEmptyBorder(8, 8, 8, 8)));
		JPanel head = new JPanel(new BorderLayout(6, 0));
		head.setOpaque(false);
		JLabel name = new JLabel(title);
		name.setFont(FontManager.getRunescapeBoldFont());
		name.setForeground(color);
		head.add(name, BorderLayout.WEST);
		head.add(total, BorderLayout.EAST);
		col.add(head, BorderLayout.NORTH);

		JPanel top = new WidthTracking();
		top.setOpaque(false);
		top.add(list, BorderLayout.NORTH);
		JScrollPane scroll = new JScrollPane(top, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
				ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setOpaque(false);
		scroll.getViewport().setOpaque(false);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		col.add(scroll, BorderLayout.CENTER);
		col.add(button, BorderLayout.SOUTH);
		return col;
	}

	/** A scroll pane's view that is always as wide as the pane, and only scrolls up and down. */
	private static final class WidthTracking extends JPanel implements Scrollable
	{
		WidthTracking()
		{
			super(new BorderLayout());
		}

		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction)
		{
			return visible.height;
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

	/** A text box that shows a grey hint while it's empty. */
	private static final class HintField extends JTextField
	{
		private final String hint;

		HintField(String hint, int columns)
		{
			super(columns);
			this.hint = hint;
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			super.paintComponent(g);
			if (!getText().isEmpty()) return;
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setColor(Color.GRAY);
			g2.setFont(getFont());
			Insets in = getInsets();
			FontMetrics fm = g2.getFontMetrics();
			int y = in.top + (getHeight() - in.top - in.bottom - fm.getHeight()) / 2 + fm.getAscent();
			int x = getHorizontalAlignment() == RIGHT ? getWidth() - in.right - fm.stringWidth(hint) : in.left;
			g2.drawString(hint, x, y);
			g2.dispose();
		}
	}

	private static JLabel small(String text, Color color)
	{
		JLabel l = new JLabel(text);
		l.setFont(FontManager.getRunescapeSmallFont());
		l.setForeground(color);
		return l;
	}

	private static JButton removeButton(Runnable action)
	{
		JButton x = new JButton("×");
		x.setToolTipText("Take it out");
		x.setMargin(new Insets(0, 4, 0, 4));
		x.setFocusable(false);
		x.addActionListener(e -> action.run());
		return x;
	}

	private void onEdit(JTextField field)
	{
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				recompute();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				recompute();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				recompute();
			}
		});
	}

	private static String age(long now, long time)
	{
		return time > 0 ? GeHistoryExtender.formatAge(now - time) : "time unknown";
	}

	/** A number typed as 5000, 5,000, 5k or 1.5m; -1 if it isn't one. */
	static long parseAmount(String text)
	{
		// Commas are left in: the parser takes them as thousands only where they can be
		return PriceAlertPanel.parseShorthandPrice(text.trim());
	}

	// ── The columns' rows ────────────────────────────────────────────────────

	/** A buy or sale in its column, with how many of it are used. */
	private final class Entry
	{
		final Kind kind;
		/** The lot's or sale's number; the item for a hold. */
		final long id;
		final int itemId;
		/** How many there are to use. */
		int max;
		/** A lot's cost or a sale's revenue, for all {@link #max}. */
		long amount;
		long tax;
		long time;
		/** A hold's lots, oldest first, as {quantity, cost}: used in that order. */
		final List<long[]> layers = new ArrayList<>();

		final JTextField qty = new JTextField(5);
		final JLabel name = new JLabel();
		final JLabel info = small("", Color.GRAY);
		/** When it traded, or that it's a long-term hold, beside the name. */
		final JLabel when = small("", Color.GRAY);
		final JPanel row = new JPanel(new BorderLayout(6, 0));

		Entry(Kind kind, long id, int itemId)
		{
			this.kind = kind;
			this.id = id;
			this.itemId = itemId;
			row.setBackground(ColorScheme.DARK_GRAY_COLOR);
			row.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
			row.setAlignmentX(Component.LEFT_ALIGNMENT);
			row.add(new JLabel(icons.apply(itemId)), BorderLayout.WEST);
			JPanel text = new JPanel(new GridLayout(2, 1, 0, 2));
			text.setOpaque(false);
			name.setText(names.apply(itemId));
			name.setFont(FontManager.getRunescapeFont());
			name.setForeground(Color.WHITE);
			name.setMinimumSize(new Dimension(0, 0));
			info.setMinimumSize(new Dimension(0, 0));
			text.add(name);
			text.add(info);
			row.add(text, BorderLayout.CENTER);
			JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
			right.setOpaque(false);
			qty.setHorizontalAlignment(JTextField.RIGHT);
			qty.setToolTipText("How many of them went into this flip");
			onEdit(qty);
			right.add(qty);
			right.add(removeButton(() ->
			{
				(kind == Kind.SALE ? sells : buys).remove(this);
				layout();
			}));
			// When it traded, under the amount
			JPanel side = new JPanel(new BorderLayout(0, 2));
			side.setOpaque(false);
			side.add(right, BorderLayout.NORTH);
			when.setHorizontalAlignment(SwingConstants.RIGHT);
			when.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 4));
			side.add(when, BorderLayout.SOUTH);
			row.add(side, BorderLayout.EAST);
			row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
		}

		/** Read it from the ledger; false if it's no longer waiting. */
		boolean load(FlipTracker.Snapshot s)
		{
			layers.clear();
			switch (kind)
			{
				case LOT:
					for (FlipTracker.Lot l : s.lots)
					{
						if (l.id != id || l.account != account || l.hold) continue;
						max = l.quantity;
						amount = l.cost;
						time = l.time;
						return max > 0;
					}
					return false;
				case HOLD:
					List<FlipTracker.Lot> held = new ArrayList<>();
					for (FlipTracker.Lot l : s.lots)
					{
						if (l.hold && l.itemId == itemId && l.account == account && l.quantity > 0) held.add(l);
					}
					held.sort(Comparator.comparingLong(l -> l.time));
					max = 0;
					amount = 0;
					time = 0;
					for (FlipTracker.Lot l : held)
					{
						layers.add(new long[]{l.quantity, l.cost});
						max += l.quantity;
						amount += l.cost;
						if (time == 0) time = l.time;
					}
					return max > 0;
				default:
					for (FlipTracker.Flip f : s.flips)
					{
						if (f.id != id || f.account != account || f.matched()) continue;
						max = f.quantity;
						amount = f.revenue;
						tax = f.tax;
						time = f.sellTime;
						return max > 0;
					}
					return false;
			}
		}

		void refreshRow()
		{
			long each = max > 0 ? amount / max : 0;
			info.setText("of " + QuantityFormatter.formatNumber(max) + " · " + ProfitPanel.formatPrice(each) + " each");
			when.setText(kind == Kind.HOLD ? "long-term" : age(System.currentTimeMillis(), time));
		}

		/** How many are used, or -1 if what's typed isn't a number from 1 to {@link #max}. */
		int used()
		{
			long q = parseAmount(qty.getText());
			return q >= 1 && q <= max ? (int) q : -1;
		}

		/** What {@code n} of them cost (a buy) or sold for (a sale), worked out as the ledger does. */
		long value(int n)
		{
			if (kind != Kind.HOLD) return FlipTracker.share(amount, n, max);
			long total = 0;
			int left = n;
			for (long[] layer : layers)
			{
				if (left == 0) break;
				int take = (int) Math.min(layer[0], left);
				total += FlipTracker.share(layer[1], take, (int) layer[0]);
				left -= take;
			}
			return total;
		}

		long tax(int n)
		{
			return FlipTracker.share(tax, n, max);
		}
	}

	/** A cost in the third column: what it was for, and how much. */
	private final class FeeRow
	{
		final JTextField label = new HintField("e.g. Decanting fee", 0);
		final JTextField amount = new HintField("e.g. 100k", 7);
		final JPanel row = new JPanel(new BorderLayout(4, 0));

		FeeRow()
		{
			row.setOpaque(false);
			row.setAlignmentX(Component.LEFT_ALIGNMENT);
			label.setToolTipText("What it was for, such as Decanting fee");
			amount.setToolTipText("How much, such as 100k, 2.5m or 25,000");
			amount.setHorizontalAlignment(JTextField.RIGHT);
			onEdit(amount);
			JPanel caption = new JPanel(new BorderLayout());
			caption.setOpaque(false);
			caption.add(label, BorderLayout.CENTER);
			row.add(caption, BorderLayout.CENTER);
			JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
			right.setOpaque(false);
			right.add(amount);
			right.add(removeButton(() ->
			{
				fees.remove(this);
				layout();
			}));
			row.add(right, BorderLayout.EAST);
			row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
		}

		/** The amount: 0 if left empty, -1 if what's typed isn't one. */
		long value()
		{
			String t = amount.getText().trim();
			return t.isEmpty() ? 0 : parseAmount(t);
		}
	}

	// ── Figures and merging ──────────────────────────────────────────────────

	/** Work the figures out again from what's typed, and allow Merge only when it all makes sense. */
	private void recompute()
	{
		boolean ok = !buys.isEmpty() && !sells.isEmpty();
		long cost = 0;
		long sold = 0;
		long tax = 0;
		long feeTotalGp = 0;
		for (Entry e : buys)
		{
			int n = e.used();
			e.qty.setForeground(n < 0 ? LOSS_COLOR : FIELD_TEXT);
			if (n < 0) ok = false;
			else cost += e.value(n);
		}
		for (Entry e : sells)
		{
			int n = e.used();
			e.qty.setForeground(n < 0 ? LOSS_COLOR : FIELD_TEXT);
			if (n < 0) ok = false;
			else
			{
				sold += e.value(n);
				tax += e.tax(n);
			}
		}
		for (FeeRow f : fees)
		{
			long v = f.value();
			f.amount.setForeground(v < 0 ? LOSS_COLOR : FIELD_TEXT);
			if (v < 0) ok = false;
			else feeTotalGp += v;
		}
		profit = sold - tax - cost - feeTotalGp;
		buyTotal.setText(buys.isEmpty() ? "" : ProfitPanel.gp(cost));
		sellTotal.setText(sells.isEmpty() ? "" : ProfitPanel.gp(sold));
		feeTotal.setText(feeTotalGp == 0 ? "" : ProfitPanel.gp(feeTotalGp));
		summary.setText("Cost " + ProfitPanel.gp(cost) + "   ·   Sold for " + ProfitPanel.gp(sold) + "   ·   GE tax "
				+ ProfitPanel.gp(tax) + "   ·   Costs " + ProfitPanel.gp(feeTotalGp)
				+ (sells.isEmpty() ? "" : "   ·   Listed as " + name()));
		if (buys.isEmpty() || sells.isEmpty())
		{
			profitLabel.setText("Add at least one buy and one sale");
			profitLabel.setForeground(Color.LIGHT_GRAY);
		}
		else if (!ok)
		{
			profitLabel.setText("Fix the amounts in red");
			profitLabel.setForeground(LOSS_COLOR);
		}
		else
		{
			profitLabel.setText("Profit " + ProfitPanel.signedGp(profit));
			profitLabel.setForeground(profit >= 0 ? PROFIT_COLOR : LOSS_COLOR);
		}
		mergeButton.setEnabled(ok && !merging);
	}

	/** What the flip will be listed under, from the sales as typed. */
	private String name()
	{
		List<String> bought = new ArrayList<>();
		for (Entry e : buys) bought.add(names.apply(e.itemId));
		List<Map.Entry<String, Long>> sold = new ArrayList<>();
		for (Entry e : sells)
		{
			int n = e.used();
			sold.add(new AbstractMap.SimpleEntry<>(names.apply(e.itemId), n > 0 ? e.value(n) : 0L));
		}
		return LinkName.of(bought, sold);
	}

	private void merge()
	{
		recompute();
		if (merging || !mergeButton.isEnabled() || account == null) return;
		List<FlipTracker.LinkSource> sources = new ArrayList<>();
		for (Entry e : buys)
		{
			sources.add(new FlipTracker.LinkSource(true, e.kind == Kind.HOLD, e.id, e.itemId, e.used()));
		}
		for (Entry e : sells)
		{
			sources.add(new FlipTracker.LinkSource(false, false, e.id, e.itemId, e.used()));
		}
		List<FlipTracker.Fee> costs = new ArrayList<>();
		for (FeeRow f : fees)
		{
			long v = f.value();
			if (v <= 0) continue;
			String label = f.label.getText().trim();
			costs.add(new FlipTracker.Fee(label.isEmpty() ? "Cost" : label, v));
		}
		String name = name();
		int answer = JOptionPane.showConfirmDialog(dialog, "<html><body style='width:300px'>Merge these into one flip, listed as <b>"
						+ name.replace("<", "&lt;") + "</b>, with a profit of " + ProfitPanel.signedGp(profit)
						+ "?<br><br>What's used leaves Activity. A merge can't be undone, but the flip can be deleted like any other.</body></html>",
				TITLE, JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE);
		if (answer != JOptionPane.OK_OPTION) return;
		long from = account;
		Market fromMarket = market;
		merging = true;
		mergeButton.setEnabled(false);
		okToEdit.ask(dialog, from, ok ->
		{
			if (!ok)
			{
				merging = false;
				if (!closed) recompute();
				return;
			}
			send(from, fromMarket, sources, costs, name);
		});
	}

	/** Make the link off the Swing thread; close once it's made, or say why it wasn't. */
	private void send(long from, Market fromMarket, List<FlipTracker.LinkSource> sources, List<FlipTracker.Fee> costs, String name)
	{
		ProfitPanel.offEdt(io.get(), () -> tracker.link(from, fromMarket, sources, costs, name), id ->
		{
			merging = false;
			if (closed) return;
			if (id == null)
			{
				recompute();
				JOptionPane.showMessageDialog(dialog, "The merge couldn't be saved. Nothing was changed; try again.",
						TITLE, JOptionPane.WARNING_MESSAGE);
				return;
			}
			if (id < 0)
			{
				recompute();
				JOptionPane.showMessageDialog(dialog, "Something here has changed since it was added: sold, removed or used up.\n"
						+ "Check the amounts and try again.", TITLE, JOptionPane.WARNING_MESSAGE);
				refresh();
				return;
			}
			close();
		});
	}
}
