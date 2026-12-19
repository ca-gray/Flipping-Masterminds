package com.flippingmasterminds;

import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellEditor;
import javax.swing.table.TableCellRenderer;
import java.awt.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.IntFunction;

/**
 * The import's unsold stock step: every unsold item of every import, with a box for how many
 * of it are still held long-term. The numbers live on the {@link Item}s, so searching and
 * sorting keep them. Swing thread, apart from the static helpers.
 */
final class FuStockList
{
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

	/** The list's orders. */
	enum Sort
	{
		VALUE("Highest value"),
		QUANTITY("Highest quantity"),
		NAME("Name A–Z"),
		OLDEST("Oldest buy"),
		NEWEST("Newest buy");

		private final String label;

		Sort(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	/** One unsold item of one import. */
	static final class Item
	{
		/** The import's FU file name(s), e.g. "Woox + Zezima". */
		final String character;
		final int itemId;
		final String name;
		final int unsold;
		/** What all of it cost. */
		final long cost;
		final long oldest;
		final long newest;
		/** How many are held long-term; 0 to {@link #unsold}. */
		int held;

		Item(String character, int itemId, String name, int unsold, long cost, long oldest, long newest)
		{
			this.character = character;
			this.itemId = itemId;
			this.name = name;
			this.unsold = unsold;
			this.cost = cost;
			this.oldest = oldest;
			this.newest = newest;
		}

		/** What each cost on average. */
		long each()
		{
			return unsold <= 0 ? 0 : Math.round((double) cost / unsold);
		}
	}

	// ── Pure helpers ────────────────────────────────────────────────────────

	/** The files an import is made from, e.g. "Woox" or "Woox + Zezima". */
	static String characters(List<String> names)
	{
		return String.join(" + ", names);
	}

	/** An item's name, or "Item 1234" if there's none. */
	static String itemName(IntFunction<String> names, int itemId)
	{
		String name = names == null ? null : names.apply(itemId);
		return name == null || name.trim().isEmpty() ? "Item " + itemId : name;
	}

	/** The box's number: empty is 0; -1 for anything that isn't a whole number from 0 to {@code unsold}. */
	static int parseHeld(String text, int unsold)
	{
		String s = text == null ? "" : text.trim().replace(",", "");
		if (s.isEmpty()) return 0;
		if (s.length() > 10) return -1;
		for (int i = 0; i < s.length(); i++)
		{
			if (s.charAt(i) < '0' || s.charAt(i) > '9') return -1;
		}
		long n = Long.parseLong(s);
		return n <= unsold ? (int) n : -1;
	}

	/** The items whose name contains {@code search} (any case), in the chosen order. */
	static List<Item> visible(List<Item> all, String search, Sort sort)
	{
		String needle = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
		List<Item> out = new ArrayList<>();
		for (Item i : all)
		{
			if (needle.isEmpty() || i.name.toLowerCase(Locale.ROOT).contains(needle)) out.add(i);
		}
		out.sort(order(sort));
		return out;
	}

	private static Comparator<Item> order(Sort sort)
	{
		Comparator<Item> byName = Comparator.comparing((Item i) -> i.name.toLowerCase(Locale.ROOT))
				.thenComparing(i -> i.character.toLowerCase(Locale.ROOT));
		switch (sort == null ? Sort.VALUE : sort)
		{
			case QUANTITY:
				return Comparator.comparingInt((Item i) -> -i.unsold).thenComparing(byName);
			case NAME:
				return byName;
			case OLDEST:
				return Comparator.comparingLong((Item i) -> i.oldest).thenComparing(byName);
			case NEWEST:
				return Comparator.comparingLong((Item i) -> -i.newest).thenComparing(byName);
			default:
				return Comparator.comparingLong((Item i) -> -i.cost).thenComparing(byName);
		}
	}

	/** When it was bought: "3 Mar 2026", or "1 Jan 2026 – 3 Mar 2026" over several days. */
	static String bought(long oldest, long newest, ZoneId zone)
	{
		// 0 is an unknown time
		if (oldest <= 0 && newest <= 0) return "Unknown";
		if (oldest <= 0) oldest = newest;
		if (newest <= 0) newest = oldest;
		LocalDate from = Instant.ofEpochMilli(oldest).atZone(zone).toLocalDate();
		LocalDate to = Instant.ofEpochMilli(newest).atZone(zone).toLocalDate();
		if (!to.isAfter(from)) return DATE.format(from);
		return DATE.format(from) + " – " + DATE.format(to);
	}

	/** How many items have some held long-term. */
	static int heldItems(List<Item> items)
	{
		int n = 0;
		for (Item i : items)
		{
			if (i.held > 0) n++;
		}
		return n;
	}

	// ── The list ────────────────────────────────────────────────────────────

	private static final int CHARACTER = 0;
	private static final int NAME = 1;
	private static final int UNSOLD = 2;
	private static final int EACH = 3;
	private static final int COST = 4;
	private static final int BOUGHT = 5;
	private static final int HELD = 6;
	private static final int ALL = 7;
	private static final String[] COLUMNS = {"Character", "Item", "Unsold", "Avg cost each", "Total cost", "Bought",
			"Held long-term", ""};

	private final List<Item> all;
	private final ZoneId zone = ZoneId.systemDefault();
	private List<Item> shown;
	private final JTextField search = new JTextField(14);
	private final JComboBox<Sort> sort = new JComboBox<>(Sort.values());
	private final Model model = new Model();
	private final JTable table = new JTable(model);
	private final JPanel panel = new JPanel(new BorderLayout(0, 6));

	/**
	 * @param width  the list's width, to fit the window
	 * @param height the most height the table may take
	 */
	FuStockList(List<Item> all, String searchText, Sort order, int width, int height)
	{
		this.all = all;
		search.setText(searchText);
		sort.setSelectedItem(order == null ? Sort.VALUE : order);
		shown = visible(all, searchText, order);

		JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		bar.add(new JLabel("Search:"));
		bar.add(search);
		bar.add(new JLabel("Sort by:"));
		bar.add(sort);
		panel.add(bar, BorderLayout.NORTH);

		search.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				update();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				update();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				update();
			}
		});
		// Enter in the search box searches, rather than pressing Import
		search.addActionListener(e -> update());
		sort.addActionListener(e -> update());

		int rowHeight = table.getFontMetrics(table.getFont()).getHeight() + 8;
		table.setRowHeight(rowHeight);
		table.setFillsViewportHeight(true);
		table.getTableHeader().setReorderingAllowed(false);
		// Clicking away commits the box, or drops a number that isn't allowed
		table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
		table.getColumnModel().getColumn(HELD).setCellEditor(new HeldEditor());
		AllButton button = new AllButton();
		table.getColumnModel().getColumn(ALL).setCellRenderer(button);
		table.getColumnModel().getColumn(ALL).setCellEditor(button);
		int[] widths = {110, 160, 70, 90, 90, 170, 100, 50};
		for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);

		JScrollPane scroll = new JScrollPane(table);
		scroll.setPreferredSize(new Dimension(width, Math.min(height, rowHeight * (all.size() + 1) + 8)));
		panel.add(scroll, BorderLayout.CENTER);
	}

	JComponent component()
	{
		return panel;
	}

	String searchText()
	{
		return search.getText();
	}

	Sort order()
	{
		return (Sort) sort.getSelectedItem();
	}

	/** Finish typing in a box; false if its number isn't allowed, which is then dropped. */
	boolean commit()
	{
		if (!table.isEditing()) return true;
		TableCellEditor editor = table.getCellEditor();
		if (editor.stopCellEditing()) return true;
		editor.cancelCellEditing();
		return false;
	}

	/** Search or order changed: show the rows again, keeping their numbers. */
	private void update()
	{
		commit();
		shown = visible(all, search.getText(), order());
		model.fireTableDataChanged();
	}

	private final class Model extends AbstractTableModel
	{
		@Override
		public int getRowCount()
		{
			return shown.size();
		}

		@Override
		public int getColumnCount()
		{
			return COLUMNS.length;
		}

		@Override
		public String getColumnName(int column)
		{
			return COLUMNS[column];
		}

		@Override
		public boolean isCellEditable(int row, int column)
		{
			return column == HELD || column == ALL;
		}

		@Override
		public Object getValueAt(int row, int column)
		{
			Item i = shown.get(row);
			switch (column)
			{
				case CHARACTER:
					return i.character;
				case NAME:
					return i.name;
				case UNSOLD:
					return QuantityFormatter.formatNumber(i.unsold);
				case EACH:
					return QuantityFormatter.formatNumber(i.each());
				case COST:
					return QuantityFormatter.formatNumber(i.cost);
				case BOUGHT:
					return bought(i.oldest, i.newest, zone);
				case HELD:
					return i.held == 0 ? "" : QuantityFormatter.formatNumber(i.held);
				default:
					return "All";
			}
		}

		@Override
		public void setValueAt(Object value, int row, int column)
		{
			if (column != HELD || !(value instanceof Integer)) return;
			shown.get(row).held = (Integer) value;
			fireTableRowsUpdated(row, row);
		}
	}

	/** The held box: Enter or clicking away commits it; a number that isn't allowed is refused. */
	private final class HeldEditor extends DefaultCellEditor
	{
		private final JTextField field;
		private final Border normal;
		private int unsold;
		private int value;

		HeldEditor()
		{
			super(new JTextField());
			field = (JTextField) getComponent();
			field.setHorizontalAlignment(JTextField.RIGHT);
			normal = field.getBorder();
			setClickCountToStart(1);
		}

		@Override
		public Component getTableCellEditorComponent(JTable t, Object v, boolean selected, int row, int column)
		{
			Item i = shown.get(row);
			unsold = i.unsold;
			field.setBorder(normal);
			field.setToolTipText("0 to " + QuantityFormatter.formatNumber(unsold));
			field.setText(i.held == 0 ? "" : Integer.toString(i.held));
			return field;
		}

		@Override
		public Object getCellEditorValue()
		{
			return value;
		}

		@Override
		public boolean stopCellEditing()
		{
			int n = parseHeld(field.getText(), unsold);
			if (n < 0)
			{
				field.setBorder(BorderFactory.createLineBorder(Color.RED));
				return false;
			}
			value = n;
			return super.stopCellEditing();
		}
	}

	/** Each row's All button: fills the box with all of it. */
	private final class AllButton extends AbstractCellEditor implements TableCellRenderer, TableCellEditor
	{
		private final JButton shownButton = new JButton("All");
		private final JButton editButton = new JButton("All");
		private int row = -1;

		AllButton()
		{
			shownButton.setMargin(new Insets(0, 4, 0, 4));
			editButton.setMargin(new Insets(0, 4, 0, 4));
			editButton.addActionListener(e ->
			{
				int r = row;
				fireEditingStopped();
				if (r >= 0 && r < shown.size())
				{
					Item i = shown.get(r);
					i.held = i.unsold;
					model.fireTableRowsUpdated(r, r);
				}
			});
		}

		@Override
		public Component getTableCellRendererComponent(JTable t, Object v, boolean selected, boolean focus, int r, int c)
		{
			return shownButton;
		}

		@Override
		public Component getTableCellEditorComponent(JTable t, Object v, boolean selected, int r, int c)
		{
			row = r;
			return editButton;
		}

		@Override
		public Object getCellEditorValue()
		{
			return null;
		}
	}
}
