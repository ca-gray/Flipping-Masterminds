package com.flippingmasterminds;

import com.google.gson.Gson;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellEditor;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.util.function.IntFunction;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The Flipping Utilities import, from the settings tickbox: read the copied files, show what
 * each character's import would replace and ask to go ahead, then import with a progress bar.
 * The reading and importing run off the Swing thread, so the client keeps running meanwhile.
 */
@Slf4j
final class FuImportDialog
{
	private static final String FU_FOLDER = ".runelite/plugin-data/flipping-utilities";
	private static final String TITLE = "Import from Flipping Utilities";
	/** Only one import at a time. */
	private static final AtomicBoolean RUNNING = new AtomicBoolean();

	private final Component parent;
	private final FlipTracker tracker;
	private final Gson gson;
	/** Item names, to name the linked flips made from recipe flips; may give null. */
	private final IntFunction<String> names;
	private final Filepath folder;

	/** The confirmation table's rows. Swing thread. */
	private final List<Row> rows = new ArrayList<>();
	/** Each account's current {flips, lots} in normal and Hardcore worlds, by hash. */
	private final Map<Long, int[][]> counts = new HashMap<>();
	/** Replayed trades by {@link Group#key()}, worked out once and reused by the import. */
	private final Map<List<Object>, FlipTracker.Imported> previews = new ConcurrentHashMap<>();
	/** Groups being worked out, and ones that failed. Swing thread. */
	private final Set<List<Object>> pending = new HashSet<>();
	private final Set<List<Object>> broken = new HashSet<>();
	/** The confirmation table's model, once shown. */
	private RowModel model;
	/** What was read, for going back to the table. Swing thread. */
	private FuImport.Found found;
	/** Each group's unsold items and their held numbers, by {@link Group#key()}. Swing thread. */
	private final Map<List<Object>, List<FuStockList.Item>> stock = new HashMap<>();
	/** The stock list's search and order, kept when going back and forth. */
	private String stockSearch = "";
	private FuStockList.Sort stockSort = FuStockList.Sort.VALUE;

	private FuImportDialog(Component parent, FlipTracker tracker, Gson gson, Filepath folder, IntFunction<String> names)
	{
		this.parent = parent;
		this.tracker = tracker;
		this.gson = gson;
		this.names = names;
		this.folder = folder;
	}

	/** Start the import. Swing thread. */
	static void start(Component parent, FlipTracker tracker, Gson gson, Filepath pluginDirectory, IntFunction<String> names)
	{
		if (tracker == null || pluginDirectory == null)
		{
			JOptionPane.showMessageDialog(parent, "Profit tracking isn't running, so there's nowhere to import into.",
					TITLE, JOptionPane.WARNING_MESSAGE);
			return;
		}
		if (!RUNNING.compareAndSet(false, true))
		{
			JOptionPane.showMessageDialog(parent, "An import is already running.",
					TITLE, JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		Filepath folder = pluginDirectory.joinSegment(FuImport.FOLDER);
		try
		{
			folder.createDirectories();
		}
		catch (IOException e)
		{
			log.warn("Could not create the Flipping Utilities import folder", e);
		}
		new FuImportDialog(parent, tracker, gson, folder, names).instructions(null);
	}

	// ── What goes where ─────────────────────────────────────────────────────

	/** Where a row's trades go: an account FMM has, or a new one under the character's name. */
	static final class Target
	{
		/** The account's hash, or for a new one the placeholder it will get; equal keys are one account. */
		final long key;
		/** The account to import into, or {@link FlipTracker#NEW_ACCOUNT}. */
		final long hash;
		/** The account's name, or the new one's; null for an account never seen by name. */
		final String name;
		/** An account imported before that hasn't logged in yet. */
		final boolean placeholder;

		private Target(long key, long hash, String name, boolean placeholder)
		{
			this.key = key;
			this.hash = hash;
			this.name = name;
			this.placeholder = placeholder;
		}

		static Target existing(long hash, String name, boolean placeholder)
		{
			return new Target(hash, hash, name, placeholder);
		}

		static Target fresh(String name)
		{
			return new Target(FlipTracker.placeholderHash(name), FlipTracker.NEW_ACCOUNT, name, true);
		}

		boolean isNew()
		{
			return hash == FlipTracker.NEW_ACCOUNT;
		}

		/** The name to show, e.g. "Woox". */
		String shortName()
		{
			return name != null ? name : "Unnamed account";
		}

		@Override
		public String toString()
		{
			if (isNew()) return "New: " + name;
			return shortName() + (placeholder ? " (not logged in yet)" : "");
		}

		@Override
		public boolean equals(Object o)
		{
			return o instanceof Target && ((Target) o).key == key;
		}

		@Override
		public int hashCode()
		{
			return Long.hashCode(key);
		}
	}

	/** What a character's file can go into: every account FMM has, then a new one unless one is already waiting under that name. */
	static List<Target> choices(List<Target> existing, String name)
	{
		List<Target> out = new ArrayList<>(existing);
		Target fresh = Target.fresh(name);
		if (!out.contains(fresh)) out.add(fresh);
		return out;
	}

	/** The account FMM would pick for a character: the one {@code named}, else a new one. */
	static Target defaultTarget(List<Target> choices, Long named, String name)
	{
		Target fresh = Target.fresh(name);
		for (Target t : choices)
		{
			if (named != null && t.key == named) return t;
		}
		for (Target t : choices)
		{
			if (t.equals(fresh)) return t;
		}
		return fresh;
	}

	/** One character's file in the confirmation table. */
	static final class Row
	{
		/** Its place in the table, to tell rows apart in a group's key. */
		final int index;
		final FuImport.Account account;
		final List<Target> choices;
		Target target;
		boolean include = true;
		boolean hardcore;

		Row(int index, FuImport.Account account, List<Target> choices, Target target)
		{
			this.index = index;
			this.account = account;
			this.choices = choices;
			this.target = target;
		}

		Market market()
		{
			return hardcore ? Market.HARDCORE : Market.OSRS;
		}
	}

	/** The ticked rows going into one account in one game mode, imported together. */
	static final class Group
	{
		final Target target;
		final Market market;
		final List<Row> rows = new ArrayList<>();

		Group(Target target, Market market)
		{
			this.target = target;
			this.market = market;
		}

		/** Same key, same replay: the account, game mode and which files. */
		List<Object> key()
		{
			List<Integer> indexes = new ArrayList<>();
			for (Row r : rows) indexes.add(r.index);
			return Arrays.asList(target.key, market.name(), indexes);
		}

		/** The files' names for the stock list, e.g. "Woox + Zezima". */
		String files()
		{
			List<String> names = new ArrayList<>();
			for (Row r : rows) names.add(r.account.name);
			return FuStockList.characters(names);
		}

		/** The characters' names, e.g. "Woox and Zezima". */
		String names()
		{
			List<String> names = new ArrayList<>();
			for (Row r : rows) names.add(r.account.name);
			return joinNames(names);
		}

		/** The trades to replay: one file's, or several combined with their repeats taken out. */
		FuImport.Account account()
		{
			if (rows.size() == 1) return rows.get(0).account;
			List<FuImport.Account> accounts = new ArrayList<>();
			for (Row r : rows) accounts.add(r.account);
			return FuImport.merge(target.name != null ? target.name : rows.get(0).account.name, accounts);
		}
	}

	/** The ticked rows, grouped by the account and game mode they go into, in table order. */
	static List<Group> groups(List<Row> rows)
	{
		Map<List<Object>, Group> out = new LinkedHashMap<>();
		for (Row r : rows)
		{
			if (!r.include) continue;
			out.computeIfAbsent(Arrays.asList(r.target.key, r.market().name()), k -> new Group(r.target, r.market())).rows.add(r);
		}
		return new ArrayList<>(out.values());
	}

	/** "Woox", "Woox and Zezima", "Woox, Zezima and Lynx Titan". */
	static String joinNames(List<String> names)
	{
		if (names.isEmpty()) return "";
		if (names.size() == 1) return names.get(0);
		return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
	}

	/** The group a ticked row is in; null for an unticked one. */
	private static Group groupOf(List<Group> groups, Row row)
	{
		for (Group g : groups)
		{
			if (g.rows.contains(row)) return g;
		}
		return null;
	}

	// ── Reading ─────────────────────────────────────────────────────────────

	private void read()
	{
		Progress progress = new Progress("Reading Flipping Utilities files...");
		progress.indeterminate();
		run(() ->
		{
			FuImport.Found found = FuImport.read(folder, gson);
			long now = System.currentTimeMillis();
			List<Target> existing = new ArrayList<>();
			Map<Long, int[][]> current = new HashMap<>();
			for (FlipTracker.AccountInfo a : tracker.allAccounts())
			{
				existing.add(Target.existing(a.hash, a.name, a.placeholder));
				current.put(a.hash, new int[][]{tracker.counts(a.hash, Market.OSRS), tracker.counts(a.hash, Market.HARDCORE)});
			}
			List<Row> read = new ArrayList<>();
			for (FuImport.Account a : found.accounts)
			{
				List<Target> choices = choices(existing, a.name);
				read.add(new Row(read.size(), a, choices, defaultTarget(choices, tracker.accountNamed(a.name), a.name)));
			}
			// Replay each import as the table first shows it
			for (Group g : groups(read))
			{
				previews.put(g.key(), FlipTracker.rebuild(g.account(), g.market, now, names, null));
			}
			SwingUtilities.invokeLater(() ->
			{
				progress.close();
				this.found = found;
				if (read.isEmpty())
				{
					instructions(found.unreadable.isEmpty()
							? "There's nothing in the folder yet. Copy the files in, then press Continue."
							: "These files couldn't be read, so copy them in again: " + String.join(", ", found.unreadable) + ".");
				}
				else
				{
					rows.addAll(read);
					counts.putAll(current);
					confirm(found);
				}
			});
		});
	}

	/**
	 * How to get the files in. RuneLite only lets this plugin open its own folder, so the player
	 * copies Flipping Utilities' files into it. Shown again after Copy folder path, so Continue
	 * can be pressed once they're copied.
	 *
	 * @param note shown above the steps, e.g. that the folder is still empty; null for none
	 */
	private void instructions(String note)
	{
		String text = "<html><body style='width:380px'>"
				+ (note != null ? "<b>" + note + "</b><br><br>" : "")
				+ "RuneLite only lets FMM open its own folder, so copy your Flipping Utilities files into it first:"
				+ "<ol>"
				+ "<li>Open <b>" + FU_FOLDER + "</b> (in your user folder) and copy your character files, "
				+ "such as <i>Woox.json</i>. Copy the <i>.backup.json</i> files too if you like.</li>"
				+ "<li>Open FMM's import folder. <b>Copy folder path</b> below copies where it is, to paste into "
				+ "your file explorer's address bar:<br>" + folder + "</li>"
				+ "<li>Paste the files there, then press <b>Continue</b>.</li>"
				+ "</ol>"
				+ "Next you'll see what each character's import would bring in and replace, before anything changes."
				+ "</body></html>";
		Object[] options = {"Copy folder path", "Continue", "Cancel"};
		int choice = JOptionPane.showOptionDialog(parent, text, TITLE,
				JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE, null, options, options[1]);
		if (choice == 0)
		{
			copyPath();
			instructions("The folder's path is copied. Paste it into your file explorer's address bar to open it.");
		}
		else if (choice == 1) read();
		else RUNNING.set(false);
	}

	/** Put the import folder's path on the clipboard. */
	private void copyPath()
	{
		try
		{
			Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(folder.toString()), null);
		}
		catch (IllegalStateException e)
		{
			log.debug("Could not copy the import folder's path: {}", e.toString());
		}
	}

	// ── Confirming ──────────────────────────────────────────────────────────

	/** Show what each character's import would replace, and go ahead only if confirmed. */
	private void confirm(FuImport.Found found)
	{
		JPanel content = new JPanel(new BorderLayout(0, 10));
		Dimension fit = fit(1000, 360);
		StringBuilder warning = new StringBuilder("<html><body style='width:" + (fit.width - 30) + "px'>"
				+ "<b>This replaces all of your current FMM progress in the account chosen for each ticked character</b>, "
				+ "in the game mode chosen for it: its flips, unsold stock and long-term holds. Other accounts, and the "
				+ "other game mode, are left alone. Each replaced account is backed up first, as a "
				+ "<i>.before-fu-import</i> copy in FMM's data folder. <i>New</i> puts the trades under the character's "
				+ "name until it first logs in with FMM, then they join it."
				+ "<br><br>Flipping Utilities doesn't record which kind of world a trade was on. Tick Hardcore for a "
				+ "character that plays there; any Leagues or Deadman trades in a file count as normal-world trades "
				+ "(or Hardcore, if ticked). Sales with no buy before them can't be given a profit and are left out. "
				+ "All unsold stock comes in; on the next step you say how much of it you still hold long-term. "
				+ "Imported flips count toward ranks.");
		if (!found.unreadable.isEmpty())
		{
			warning.append("<br><br>Couldn't be read, so left out: ").append(escape(String.join(", ", found.unreadable)))
					.append(". Copy them again to include them.");
		}
		if (!found.skipped.isEmpty())
		{
			warning.append("<br><br>Not imported:<ul style='margin-top:0'>");
			for (String s : found.skipped) warning.append("<li>").append(escape(s)).append("</li>");
			warning.append("</ul>");
		}
		warning.append("</body></html>");
		content.add(new JLabel(warning.toString()), BorderLayout.NORTH);

		RowModel model = new RowModel();
		JTable table = new JTable(model)
		{
			@Override
			public TableCellEditor getCellEditor(int row, int column)
			{
				// Each character has its own list, as each can go into a new account of its own name
				if (column == RowModel.INTO) return new DefaultCellEditor(new JComboBox<>(rows.get(row).choices.toArray(new Target[0])));
				return super.getCellEditor(row, column);
			}
		};
		int rowHeight = table.getFontMetrics(table.getFont()).getHeight() + 8;
		table.setRowHeight(rowHeight);
		table.setFillsViewportHeight(true);
		int[] widths = {50, 110, 170, 150, 60, 130, 65, 160};
		for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
		JScrollPane scroll = new JScrollPane(table);
		scroll.setPreferredSize(new Dimension(fit.width, Math.min(fit.height, rowHeight * (rows.size() + 1) + 8)));
		content.add(scroll, BorderLayout.CENTER);

		JLabel together = new JLabel();
		content.add(together, BorderLayout.SOUTH);
		together.setText(togetherText(fit.width - 30));
		model.addTableModelListener(e -> together.setText(togetherText(fit.width - 30)));

		Object[] options = {"Next", "Cancel"};
		int choice = JOptionPane.showOptionDialog(parent, content, TITLE,
				JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
		if (table.isEditing()) table.getCellEditor().stopCellEditing();
		List<Group> groups = groups(rows);
		if (choice != 0 || groups.isEmpty())
		{
			cancel();
			return;
		}
		toStock(groups);
	}

	/** Drop everything and end the import. Swing thread. */
	private void cancel()
	{
		rows.clear();
		previews.clear();
		stock.clear();
		RUNNING.set(false);
	}

	/**
	 * A size that fits the RuneLite window: at most {@code width} wide, and at most
	 * {@code height} (or what the window leaves for a table) high.
	 */
	private Dimension fit(int width, int height)
	{
		Window w = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
		if (w == null || w.getWidth() <= 0) return new Dimension(width, height);
		return new Dimension(Math.max(420, Math.min(width, w.getWidth() - 80)),
				Math.max(120, Math.min(height, w.getHeight() - 360)));
	}

	/** Below the table: which characters go into one account together, or that none are ticked. */
	private String togetherText(int width)
	{
		List<Group> groups = groups(rows);
		if (groups.isEmpty()) return "<html><b>No characters are ticked, so nothing will be imported.</b></html>";
		StringBuilder text = new StringBuilder();
		for (Group g : groups)
		{
			if (g.rows.size() < 2) continue;
			text.append("<li>").append(escape(g.names())).append(" go into ").append(escape(intoName(g)))
					.append(", ").append(g.market.label().toLowerCase(Locale.ROOT)).append(": their trades are combined and imported "
					+ "together, with trades in more than one file counted once.</li>");
		}
		if (text.length() == 0) return "";
		return "<html><body style='width:" + width + "px'>Imported together:<ul style='margin-top:0'>" + text + "</ul></body></html>";
	}

	/** The account a group goes into, e.g. "Woox's account" or "a new account for Woox". */
	private static String intoName(Group g)
	{
		if (g.target.isNew()) return "a new account for " + g.target.name;
		return g.target.name != null ? g.target.name + "'s account" : "an unnamed account";
	}

	/** Work out, off the Swing thread, the replay of any group whose options changed. Swing thread. */
	private void refresh()
	{
		List<Group> groups = groups(rows);
		Set<List<Object>> keys = new HashSet<>();
		long now = System.currentTimeMillis();
		for (Group g : groups)
		{
			List<Object> key = g.key();
			keys.add(key);
			if (previews.containsKey(key) || pending.contains(key) || broken.contains(key)) continue;
			pending.add(key);
			FuImport.Account account = g.account();
			Market market = g.market;
			try
			{
				tracker.ioExecutor().execute(() ->
				{
					FlipTracker.Imported p = null;
					try
					{
						p = FlipTracker.rebuild(account, market, now, names, null);
						previews.put(key, p);
					}
					catch (Exception e)
					{
						log.warn("Could not work out a Flipping Utilities import's preview", e);
					}
					boolean ok = p != null;
					SwingUtilities.invokeLater(() ->
					{
						pending.remove(key);
						if (!ok) broken.add(key);
						if (!rows.isEmpty()) fireRows();
					});
				});
			}
			catch (RejectedExecutionException e)
			{
				// Shutting down; the import says so if it's tried
				pending.remove(key);
				broken.add(key);
			}
		}
		// Only what the table shows now is kept
		previews.keySet().removeIf(k -> !keys.contains(k) && !pending.contains(k));
	}

	private void fireRows()
	{
		if (model != null) model.fireTableRowsUpdated(0, rows.size() - 1);
	}

	// ── Unsold stock ────────────────────────────────────────────────────────

	/** One group as it stood when Next was pressed, for working out off the Swing thread. */
	private static final class Pending
	{
		final List<Object> key;
		final FuImport.Account account;
		final Market market;
		final String files;
		final boolean listed;

		Pending(Group g, boolean listed)
		{
			key = g.key();
			account = g.account();
			market = g.market;
			files = g.files();
			this.listed = listed;
		}
	}

	/** The unsold items of a replay, for the stock list. */
	static List<FuStockList.Item> stockItems(String files, FlipTracker.Imported imported, IntFunction<String> names)
	{
		List<FuStockList.Item> out = new ArrayList<>();
		for (FlipTracker.UnsoldItem u : imported.unsold())
		{
			out.add(new FuStockList.Item(files, u.itemId, FuStockList.itemName(names, u.itemId), u.quantity, u.cost,
					u.oldest, u.newest));
		}
		return out;
	}

	/** Work out any replay and stock list still missing, then show the stock step. Swing thread. */
	private void toStock(List<Group> groups)
	{
		List<Pending> missing = new ArrayList<>();
		for (Group g : groups)
		{
			List<Object> key = g.key();
			boolean listed = stock.containsKey(key);
			if (!listed || !previews.containsKey(key)) missing.add(new Pending(g, listed));
		}
		if (missing.isEmpty())
		{
			stock(groups);
			return;
		}
		Progress progress = new Progress("Working out unsold stock...");
		progress.indeterminate();
		run(() ->
		{
			long now = System.currentTimeMillis();
			Map<List<Object>, List<FuStockList.Item>> made = new HashMap<>();
			for (Pending p : missing)
			{
				FlipTracker.Imported imported = previews.get(p.key);
				if (imported == null)
				{
					imported = FlipTracker.rebuild(p.account, p.market, now, names, null);
					previews.put(p.key, imported);
				}
				if (!p.listed) made.put(p.key, stockItems(p.files, imported, names));
			}
			SwingUtilities.invokeLater(() ->
			{
				progress.close();
				stock.putAll(made);
				stock(groups);
			});
		});
	}

	/**
	 * The unsold stock step: how many of each unsold item are still held long-term. Always shown,
	 * so the import is never more than one step from Back. Swing thread.
	 */
	private void stock(List<Group> groups)
	{
		// Only the groups imported now keep their numbers; a changed group was listed afresh
		Set<List<Object>> keys = new HashSet<>();
		List<FuStockList.Item> all = new ArrayList<>();
		for (Group g : groups)
		{
			keys.add(g.key());
			List<FuStockList.Item> items = stock.get(g.key());
			if (items != null) all.addAll(items);
		}
		stock.keySet().removeIf(k -> !keys.contains(k));

		Dimension fit = fit(900, 400);
		JPanel content = new JPanel(new BorderLayout(0, 10));
		FuStockList list = null;
		if (all.isEmpty())
		{
			content.add(new JLabel("<html><b>No unsold stock.</b> Nothing was left unsold, so there's nothing to "
					+ "choose here. Press Import to go on.</html>"), BorderLayout.NORTH);
		}
		else
		{
			content.add(new JLabel("<html><body style='width:" + (fit.width - 30) + "px'>"
					+ "<b>Unsold stock.</b> Flipping Utilities can't tell whether these are still in your bank: they may "
					+ "have been sold on mobile, used or moved. Enter how many of each you still hold as a "
					+ "<b>long-term investment</b> (the oldest buys first); <i>All</i> fills in all of it. The rest comes "
					+ "in as normal flipping stock and stays in Activity for 7 days from the import, where it can "
					+ "still be sold or marked long-term.</body></html>"), BorderLayout.NORTH);
			list = new FuStockList(all, stockSearch, stockSort, fit.width, fit.height);
			content.add(list.component(), BorderLayout.CENTER);
		}

		Object[] options = {"Import", "Back", "Cancel"};
		int choice = JOptionPane.showOptionDialog(parent, content, TITLE,
				JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
		boolean ok = list == null || list.commit();
		if (list != null)
		{
			stockSearch = list.searchText();
			stockSort = list.order();
		}
		if (choice == 0)
		{
			if (!ok)
			{
				JOptionPane.showMessageDialog(parent, "A held number wasn't between 0 and how many are unsold, "
						+ "so it was left as it was. Check it and press Import again.", TITLE, JOptionPane.WARNING_MESSAGE);
				stock(groups);
				return;
			}
			importGroups(groups);
		}
		else if (choice == 1) confirm(found);
		else cancel();
	}

	// ── Importing ───────────────────────────────────────────────────────────

	/** One group's import, as it stood when confirmed. */
	private static final class Job
	{
		final Target target;
		final Market market;
		final String names;
		/** The name the account is imported under. */
		final String name;
		final int files;
		/** {item id, how many held long-term} for each unsold item. */
		final List<int[]> held = new ArrayList<>();
		/** How many items have some held long-term. */
		final int heldItems;
		FuImport.Account account;
		FlipTracker.Imported imported;

		Job(Group g, FlipTracker.Imported preview, List<FuStockList.Item> stock)
		{
			target = g.target;
			market = g.market;
			names = g.names();
			if (stock != null)
			{
				for (FuStockList.Item i : stock) held.add(new int[]{i.itemId, i.held});
			}
			heldItems = stock == null ? 0 : FuStockList.heldItems(stock);
			name = target.name != null ? target.name : g.rows.get(0).account.name;
			files = g.rows.size();
			// Combined only if it has to be worked out again
			account = preview == null ? g.account() : null;
			imported = preview;
		}
	}

	/** What one import brought in. */
	private static final class Done
	{
		final Job job;
		final int flips;
		final int recipeFlips;
		/** Unsold items brought in. */
		final int items;

		Done(Job job, int flips, int recipeFlips, int items)
		{
			this.job = job;
			this.flips = flips;
			this.recipeFlips = recipeFlips;
			this.items = items;
		}
	}

	private void importGroups(List<Group> groups)
	{
		List<Job> jobs = new ArrayList<>();
		for (Group g : groups) jobs.add(new Job(g, previews.get(g.key()), stock.get(g.key())));
		// The table is done with; the jobs hold what's still needed
		rows.clear();
		previews.clear();
		stock.clear();
		Progress progress = new Progress("Importing...");
		progress.determinate(jobs.size() * 2);
		AtomicInteger done = new AtomicInteger();
		run(() ->
		{
			// Anything recorded from here on is a trade made during the import, and is kept
			long since = System.currentTimeMillis();
			List<Done> results = new ArrayList<>();
			for (int i = 0; i < jobs.size(); i++)
			{
				Job job = jobs.get(i);
				String label = "Importing into " + job.target.shortName() + " (" + (i + 1) + " of " + jobs.size() + ")";
				SwingUtilities.invokeLater(() -> progress.label(label));
				FlipTracker.Imported imported = job.imported != null ? job.imported
						: FlipTracker.rebuild(job.account, job.market, since, names, null);
				for (int[] h : job.held) imported.setHeld(h[0], h[1]);
				progress.step(done.incrementAndGet());
				tracker.importInto(job.target.hash, job.name, imported, since);
				progress.step(done.incrementAndGet());
				results.add(new Done(job, imported.flips, imported.linked, imported.unsold().size()));
				// Free the trades as soon as each is in
				job.account = null;
				job.imported = null;
			}
			SwingUtilities.invokeLater(() ->
			{
				progress.close();
				RUNNING.set(false);
				JOptionPane.showMessageDialog(parent, summary(results), TITLE, JOptionPane.INFORMATION_MESSAGE);
			});
		});
	}

	/** What went into which account. */
	private static String summary(List<Done> results)
	{
		StringBuilder text = new StringBuilder("<html><body style='width:400px'>Imported:<ul style='margin-top:0'>");
		int fresh = 0;
		int held = 0;
		for (Done d : results)
		{
			Job j = d.job;
			if (j.target.isNew()) fresh++;
			text.append("<li><b>").append(escape(j.target.shortName())).append("</b>")
					.append(j.target.isNew() ? " (new)" : "").append(", ").append(j.market.label().toLowerCase(Locale.ROOT));
			if (j.files > 1 || !AccountNames.sameName(j.names, j.target.name))
			{
				text.append(", from ").append(escape(j.names));
			}
			text.append(": ").append(count(d.flips, "flip", "flips"));
			if (d.recipeFlips > 0) text.append(" (").append(count(d.recipeFlips, "linked recipe flip", "linked recipe flips")).append(")");
			text.append(" and ").append(count(d.items, "unsold item", "unsold items"));
			if (j.heldItems > 0) text.append(", ").append(QuantityFormatter.formatNumber(j.heldItems)).append(" kept long-term");
			text.append("</li>");
			held += j.heldItems;
		}
		text.append("</ul>");
		text.append(held == 0 ? "No items were kept long-term; unsold stock is in Activity for 7 days."
				: count(held, "item was", "items were") + " kept long-term in all; the rest of the unsold stock "
				+ "is in Activity for 7 days.");
		if (fresh > 0)
		{
			text.append("<br><br>").append(fresh == 1 ? "The new account is" : "The new accounts are").append(" listed under the character's name "
					+ "in the Profit tab, and join").append(fresh == 1 ? "s" : "").append(" the real account on first login with FMM.");
		}
		return text.append("</body></html>").toString();
	}

	private static String count(int n, String one, String many)
	{
		return QuantityFormatter.formatNumber(n) + " " + (n == 1 ? one : many);
	}

	/** The table's unsold stock: "None", or e.g. "12 items (4.5M)". */
	static String unsoldText(int items, long cost)
	{
		if (items == 0) return "None";
		return count(items, "item", "items") + " (" + QuantityFormatter.quantityToStackSize(cost) + ")";
	}

	/** Text safe to put in a label's HTML. */
	static String escape(String s)
	{
		return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	// ── Running ─────────────────────────────────────────────────────────────

	/**
	 * Run off the Swing thread, on the ledger's own IO executor; an error ends the import with a
	 * message rather than leaving it stuck.
	 */
	private void run(Runnable task)
	{
		try
		{
			tracker.ioExecutor().execute(() ->
			{
				try
				{
					task.run();
				}
				catch (Exception e)
				{
					log.warn("Flipping Utilities import failed", e);
					failed("The import stopped with an error: " + e + "\nAnything already imported was backed up first.");
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			// The plugin is shutting down
			failed("The import couldn't start, as FMM is shutting down.");
		}
	}

	/** End the import with an error message. */
	private void failed(String message)
	{
		SwingUtilities.invokeLater(() ->
		{
			for (Progress p : OPEN) p.close();
			cancel();
			JOptionPane.showMessageDialog(parent, message, TITLE, JOptionPane.ERROR_MESSAGE);
		});
	}

	// ── The table ───────────────────────────────────────────────────────────

	/** The table's rows: the ticks and accounts can be changed, the rest is shown. */
	private final class RowModel extends AbstractTableModel
	{
		static final int INCLUDE = 0;
		static final int NAME = 1;
		static final int INTO = 2;
		static final int REPLACES = 3;
		static final int FLIPS = 4;
		static final int UNSOLD = 5;
		static final int HARDCORE = 6;
		static final int NOTE = 7;
		private final String[] columns = {"Import", "Character", "Import into", "Replaces in FMM", "FU flips",
				"Unsold stock", "Hardcore", "Note"};

		RowModel()
		{
			model = this;
		}

		@Override
		public int getRowCount()
		{
			return rows.size();
		}

		@Override
		public int getColumnCount()
		{
			return columns.length;
		}

		@Override
		public String getColumnName(int column)
		{
			return columns[column];
		}

		@Override
		public Class<?> getColumnClass(int column)
		{
			return column == INCLUDE || column == HARDCORE ? Boolean.class : Object.class;
		}

		@Override
		public boolean isCellEditable(int row, int column)
		{
			return column == INCLUDE || column == INTO || column == HARDCORE;
		}

		@Override
		public Object getValueAt(int row, int column)
		{
			Row r = rows.get(row);
			switch (column)
			{
				case INCLUDE:
					return r.include;
				case NAME:
					return r.account.name + (r.account.fromBackup ? " (backup)" : "");
				case INTO:
					return r.target;
				case REPLACES:
					if (r.target.isNew()) return "Nothing, joins on first login";
					int[][] now = counts.get(r.target.hash);
					int[] c = now == null ? new int[]{0, 0} : now[r.hardcore ? 1 : 0];
					return count(c[0], "flip", "flips") + ", " + c[1] + " in stock";
				case HARDCORE:
					return r.hardcore;
				case NOTE:
					return note(r);
				default:
					return figure(r, column);
			}
		}

		/** The replay's figures for a ticked row; shared by the rows imported together. */
		private String figure(Row r, int column)
		{
			Group g = groupOf(groups(rows), r);
			if (g == null) return "-";
			List<Object> key = g.key();
			FlipTracker.Imported p = previews.get(key);
			if (p == null) return broken.contains(key) ? "Couldn't work out" : "Working out...";
			switch (column)
			{
				case FLIPS:
					return QuantityFormatter.formatNumber(p.flips);
				default:
					long cost = 0;
					List<FlipTracker.UnsoldItem> unsold = p.unsold();
					for (FlipTracker.UnsoldItem u : unsold) cost += u.cost;
					return unsoldText(unsold.size(), cost);
			}
		}

		private String note(Row r)
		{
			Group g = groupOf(groups(rows), r);
			if (g == null) return "Not imported";
			if (g.rows.size() < 2) return "";
			List<String> others = new ArrayList<>();
			for (Row o : g.rows)
			{
				if (o != r) others.add(o.account.name);
			}
			return "Imported together with " + joinNames(others);
		}

		@Override
		public void setValueAt(Object value, int row, int column)
		{
			Row r = rows.get(row);
			boolean on = Boolean.TRUE.equals(value);
			if (column == INCLUDE) r.include = on;
			else if (column == INTO && value instanceof Target) r.target = (Target) value;
			else if (column == HARDCORE) r.hardcore = on;
			refresh();
			// Other rows' notes and figures can change too
			fireTableRowsUpdated(0, rows.size() - 1);
		}
	}

	// ── Progress ────────────────────────────────────────────────────────────

	/** A small window with a progress bar, updated from any thread. */
	private final class Progress
	{
		private final JDialog dialog;
		private final JLabel label;
		private final JProgressBar bar = new JProgressBar();
		private volatile int lastShown = -1;
		private volatile int max;

		Progress(String text)
		{
			Window owner = parent != null ? SwingUtilities.getWindowAncestor(parent) : null;
			dialog = new JDialog(owner, TITLE, Dialog.ModalityType.MODELESS);
			dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
			label = new JLabel(text);
			JPanel content = new JPanel(new BorderLayout(0, 8));
			content.setBorder(BorderFactory.createEmptyBorder(12, 14, 12, 14));
			content.add(label, BorderLayout.NORTH);
			bar.setPreferredSize(new Dimension(320, 16));
			content.add(bar, BorderLayout.CENTER);
			dialog.setContentPane(content);
			dialog.pack();
			dialog.setLocationRelativeTo(parent);
			dialog.setVisible(true);
			OPEN.add(this);
		}

		void indeterminate()
		{
			bar.setIndeterminate(true);
		}

		void determinate(int max)
		{
			this.max = Math.max(1, max);
			bar.setIndeterminate(false);
			bar.setMaximum(this.max);
			bar.setStringPainted(true);
		}

		void label(String text)
		{
			label.setText(text);
		}

		/** Show {@code done} of the total; only every 1% reaches the Swing thread. */
		void step(int done)
		{
			int percent = (int) (done * 100L / Math.max(1, max));
			if (percent == lastShown) return;
			lastShown = percent;
			SwingUtilities.invokeLater(() -> bar.setValue(done));
		}

		void close()
		{
			OPEN.remove(this);
			dialog.dispose();
		}
	}

	/** Progress windows still open, closed if the import stops with an error. */
	private static final List<Progress> OPEN = new CopyOnWriteArrayList<>();
}
