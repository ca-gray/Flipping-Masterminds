package com.flippingmasterminds;

import lombok.extern.slf4j.Slf4j;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.flippingmasterminds.ProfitCardParts.Chevron;
import com.flippingmasterminds.ProfitCardParts.FigureRow;
import com.flippingmasterminds.ProfitCardParts.NameLine;
import com.flippingmasterminds.ProfitCardParts.Row;
import com.flippingmasterminds.ProfitCardParts.StackIcon;
import com.flippingmasterminds.ProfitCardParts.Tag;
import com.flippingmasterminds.ProfitWidgets.FitHeightPanel;
import com.flippingmasterminds.ProfitWidgets.FitWidthPanel;
import com.flippingmasterminds.ProfitWidgets.ViewButton;

import static com.flippingmasterminds.ProfitFormat.*;
import static com.flippingmasterminds.ProfitStyle.*;

/**
 * The Profit tab. One headline number for a chosen period, what is tied up in stock and what
 * that stock would make today, then one of three views: the desk (results by how long trades
 * were held, a calendar of the last five weeks and the best and worst plays), the completed
 * flips, or the stock being held. The headline card names the period's dates and the ranks the
 * player has earned, so a screenshot of the tab explains itself. EDT only; the tracker's disk
 * reads and edits go to the IO executor, and their results come back to the Swing thread.
 */
@Slf4j
public class ProfitPanel extends JPanel
{
	/** The periods the headline profit can cover. */
	enum Period
	{
		SESSION("Session", "Since you started RuneLite"),
		TODAY("Today", "Since midnight"),
		WEEK("Week", "The last 7 days"),
		MONTH("Month", "The last 30 days"),
		ALL("All", "Everything recorded"),
		CUSTOM("Custom", "Pick any range: drag the ends of the timeline, or drag between them to move it");

		final String label;
		final String tip;

		Period(String label, String tip)
		{
			this.label = label;
			this.tip = tip;
		}
	}

	/** The orders the lists can be put in. */
	enum Sort
	{
		RECENT("Most recent"),
		PROFIT("Highest profit"),
		LOSS("Biggest loss"),
		RETURN("Best return"),
		VALUE("Largest value"),
		OLDEST("Oldest"),
		FLIPS("Most flips");

		final String label;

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

	private static final Sort[] FLIP_SORTS = {Sort.RECENT, Sort.PROFIT, Sort.LOSS, Sort.RETURN};
	private static final Sort[] ACTIVITY_SORTS = {Sort.RECENT, Sort.VALUE, Sort.OLDEST};
	private static final Sort[] ITEM_SORTS = {Sort.PROFIT, Sort.LOSS, Sort.FLIPS, Sort.RECENT};
	/** Flips listed under an opened item card. */

	/** What is listed under the summary. */
	enum View
	{
		DESK, FLIPS, ACTIVITY
	}

	/** The tallest the GE's Buy and Sell icons are drawn, as a badge on the item's icon. */
	private static final int SIDE_ICON_HEIGHT = 14;
	/** The GE's Buy and Sell icons, scaled for the cards; null until the game has loaded them. */
	ImageIcon buyIcon;
	ImageIcon sellIcon;
	/** The window for linking buys and sales into one flip; null while it's closed. */
	private LinkWindow linkWindow;

	FlipTracker tracker;
	/** The market shown, set by the plugin from the Game Mode setting. */
	Market market = Market.OSRS;
	private Map<Integer, ItemMeta> meta;
	private Map<Integer, Long> latestHigh = Collections.emptyMap();
	private Map<Integer, Long> latestLow  = Collections.emptyMap();
	/** The market the prices above are for; null for none. */
	private Market pricesMarket;
	/** The account logged in when the tracker was last read, or -1 for none: kept so the Swing thread needn't ask. */
	long currentAccount = -1;
	/** Cards whose action was sent and whose change isn't read back yet: their buttons are off till then. */
	private final Set<String> pendingCards = new java.util.HashSet<>();
	/** Edits asked for or running; the pending cards are let go by the first read started with none. */
	private int editsRunning;
	Period period = Period.SESSION;
	/** The account shown: its hash or {@link FlipTracker#ALL_ACCOUNTS}; null for the one logged in. */
	private Long viewAccount;
	private List<AccountChoice> accountChoices = Collections.emptyList();
	/** True while the account choices are being set rather than picked. */
	private boolean settingAccount;
	/** The account shown was picked for the player as nobody is logged in; the logged-in one is shown once someone is. */
	private boolean pickedWhileLoggedOut;
	/** The first and last day of the custom range, inclusive; null until it is first opened. */
	LocalDate customFrom;
	LocalDate customTo;
	/** The custom range ended on today when it was set, so it keeps ending on today as the days pass. */
	boolean customEndsToday;

	/** Where the tracker's disk reads and edits run; null to run them in place. */
	private Executor io;
	/** What was last read from the tracker; null until the first read is in. */
	private Loaded loaded;
	/** Counts the reads started: only the newest one's result is shown. */
	private int loadGeneration;
	/** A read has started and not come back yet, for the market and account below. */
	private boolean loading;
	private Market loadingMarket;
	private Long loadingAccount;
	/** The tracker changed while the tab was hidden: read again when it's shown. */
	private boolean stale;
	private boolean showRanks = true;
	/** Per flip, Win rate, In stock and Long-term if sold are hidden behind the eye. */
	boolean statsHidden;
	java.util.function.Consumer<Boolean> saveStatsHidden = h -> {};
	/** Activity's long-term holds section is folded away. */
	boolean longTermCollapsed;
	java.util.function.Consumer<Boolean> saveLongTermCollapsed = c -> {};
	private View view = View.DESK;
	/** Only the flips of this horizon are listed; null for all of them. */
	DeskStats.Horizon horizonFilter;
	Sort flipSort = Sort.RECENT;
	Sort activitySort = Sort.RECENT;
	Sort itemSort = Sort.PROFIT;
	/** The Flips view adds its flips up per item instead of listing them one by one. */
	boolean byItem;
	private java.util.function.Consumer<Boolean> saveByItem = b -> {};
	/** Only the flips of this By item card are listed, by its {@link ProfitFlipsView#itemKey}; null for every item. */
	String flipItemFilter;
	/**
	 * Where By item was scrolled to when a card's Show all flips was clicked, for the Back above
	 * that card's flips; null once the list is left any other way.
	 */
	Integer itemsReturn;
	/** True while the sort choices are being swapped for the other list's. */
	private boolean settingSort;

	final JPanel summaryPanel;
	private final JPanel rankBar;
	private final JComboBox<AccountChoice> accountBox;
	/** Kept between rebuilds so it can be added back as it is. */
	final ProfitTimeline timeline = new ProfitTimeline(this);
	/** What the three views list, each built by its own class. */
	final ProfitDeskView deskView = new ProfitDeskView(this);
	final ProfitFlipsView flipsView = new ProfitFlipsView(this);
	final ProfitActivityView activityView = new ProfitActivityView(this);
	private final ProfitSummaryView summaryView = new ProfitSummaryView(this);
	private final ViewButton deskButton;
	private final ViewButton flipsButton;
	private final ViewButton activityButton;
	/** Switches the Flips view between one by one and grouped by item, named after the one it switches to. */
	private final ViewButton byItemButton;
	/** Clears the shown account's profit record. */
	private final JLabel wipeButton;
	private final JComboBox<Sort> sortBox;
	private final JPanel sortBar;
	/** Above the sort bar: finds items by name in Flips, By item and Activity. */
	private final JPanel searchRow;
	private final JTextField searchField;
	/** What's typed in the search box, lower case and trimmed; empty for everything. */
	private String search = "";
	final JPanel listPanel;
	private final Timer refreshTimer;

	final ConcurrentMap<Integer, ImageIcon> imageCache;
	/** Cards opened to show their details, kept open across rebuilds. */
	private final Set<String> openRows = new java.util.HashSet<>();
	/** The theme chosen in the settings, and the one shown: the default while the chosen one is locked. */
	private ProfitTheme chosenTheme = ProfitTheme.DEFAULT;
	/** The special themes whose codes have been typed in the settings. */
	private Set<ProfitTheme> codeUnlocked = java.util.EnumSet.noneOf(ProfitTheme.class);
	/**
	 * Moves Snowfall's snow, or Kingpin's falling coins; runs only while the tab is on screen
	 * showing one of them. Snow falls in the glow only; the coins fall down the whole tab.
	 */
	private final Timer snowTimer = new Timer(SNOW_STEP_MS, e ->
	{
		if (!isShowing()) return;
		if (shown.coinShower()) stepCoins();
		else repaint(0, 0, getWidth(), glowHeight());
	});
	/** A burst of changes to the flips (a trade filling bit by bit) makes one read, after the last. */
	private final Timer refreshSoon = new Timer(150, e -> trackerChanged());
	/** Says which rank unlocks the chosen theme while it is locked. */
	private final JLabel themeNote = new JLabel();
	/** The tab's title, in the theme's colour. */
	private final GildedTitle title;
	JScrollPane listScroll;
	/** The page of the Flips list being shown, from 0. Back to the first whenever what's listed changes. */
	int flipPage;
	/** The row with the page arrows, kept in view when the page changes. */
	JPanel flipPager;
	final Set<Integer> loadingSet;
	final ItemManager itemManager;
	final ImageIcon placeholderIcon;
	final PendingIcons pendingIcons = new PendingIcons();

	public ProfitPanel(ConcurrentMap<Integer, ImageIcon> imageCache,
					   Set<Integer> loadingSet,
					   ItemManager itemManager,
					   ImageIcon placeholderIcon)
	{
		this.imageCache      = imageCache;
		this.loadingSet      = loadingSet;
		this.itemManager     = itemManager;
		this.placeholderIcon = placeholderIcon;

		setLayout(new BorderLayout());

		// Header
		JPanel header = new JPanel();
		header.setOpaque(false);
		header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
		header.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));

		// Whose flips
		accountBox = new JComboBox<>();
		accountBox.setFont(FontManager.getRunescapeSmallFont());
		accountBox.setFocusable(false);
		accountBox.addActionListener(e ->
		{
			AccountChoice chosen = (AccountChoice) accountBox.getSelectedItem();
			if (settingAccount || chosen == null) return;
			viewAccount = chosen.hash;
			pickedWhileLoggedOut = false;
			flipPage = 0;
			flipItemFilter = null;
			itemsReturn = null;
			rebuild();
		});
		wipeButton = pillButton("Wipe", LOSS_COLOR, this::wipeShownAccount);
		wipeButton.setToolTipText("Delete this account's whole profit record " + onMarket(market));
		JPanel filterRow = new FitHeightPanel(new BorderLayout(6, 0));
		filterRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
		filterRow.add(accountBox, BorderLayout.CENTER);
		filterRow.add(wipeButton, BorderLayout.EAST);
		header.add(filterRow);

		// The title on its own, centred, with the player's ranks under it
		title = new GildedTitle("Profit Tracker");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setForeground(Color.WHITE);
		JPanel titleBar = new FitHeightPanel(new BorderLayout());
		titleBar.add(title, BorderLayout.CENTER);
		header.add(titleBar);

		rankBar = new FitHeightPanel(new FlowLayout(FlowLayout.CENTER, 4, 0));
		rankBar.setBorder(BorderFactory.createEmptyBorder(4, 0, 0, 0));
		header.add(rankBar);
		themeNote.setFont(FontManager.getRunescapeSmallFont());
		themeNote.setForeground(Color.GRAY);
		themeNote.setVisible(false);
		header.add(centered(themeNote));
		header.add(Box.createVerticalStrut(8));

		summaryPanel = new JPanel()
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				paintCard(this, g, false);
			}
		};
		summaryPanel.setLayout(new BoxLayout(summaryPanel, BoxLayout.Y_AXIS));
		summaryPanel.setOpaque(false);
		summaryPanel.setBorder(BorderFactory.createEmptyBorder(8, 10, 10, 10));
		summaryPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		header.add(summaryPanel);
		header.add(Box.createVerticalStrut(8));

		// The three views, as a row of buttons with the open one highlighted
		deskButton = new ViewButton("Desk");
		deskButton.addActionListener(e -> showView(View.DESK));
		flipsButton = new ViewButton("Flips");
		flipsButton.addActionListener(e ->
		{
			horizonFilter = null;
			flipItemFilter = null;
			itemsReturn = null;
			showView(View.FLIPS);
		});
		activityButton = new ViewButton("Activity");
		activityButton.addActionListener(e -> showView(View.ACTIVITY));
		deskButton.setActive(true);
		JPanel viewBar = new JPanel(new GridLayout(1, 3, 4, 0));
		viewBar.setOpaque(false);
		viewBar.setAlignmentX(Component.LEFT_ALIGNMENT);
		viewBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
		viewBar.add(deskButton);
		viewBar.add(flipsButton);
		viewBar.add(activityButton);
		header.add(viewBar);
		header.add(Box.createVerticalStrut(6));

		sortBox = new JComboBox<>();
		sortBox.setFont(FontManager.getRunescapeSmallFont());
		sortBox.setFocusable(false);
		sortBox.addActionListener(e ->
		{
			Sort chosen = (Sort) sortBox.getSelectedItem();
			if (settingSort || chosen == null) return;
			if (view == View.ACTIVITY) activitySort = chosen;
			else if (byItem) itemSort = chosen;
			else flipSort = chosen;
			flipPage = 0;
			rebuild();
		});
		searchField = new JTextField()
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
		searchField.setToolTipText("Find items by name in the list below");
		// Waits for a pause in typing, so the list isn't rebuilt on every key
		Timer searchDebounce = new Timer(250, e ->
		{
			String typed = searchField.getText().trim().toLowerCase(Locale.ROOT);
			if (typed.equals(search)) return;
			search = typed;
			flipPage = 0;
			rebuild();
		});
		searchDebounce.setRepeats(false);
		searchField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener()
		{
			@Override
			public void insertUpdate(javax.swing.event.DocumentEvent e)
			{
				searchDebounce.restart();
			}

			@Override
			public void removeUpdate(javax.swing.event.DocumentEvent e)
			{
				searchDebounce.restart();
			}

			@Override
			public void changedUpdate(javax.swing.event.DocumentEvent e)
			{
				searchDebounce.restart();
			}
		});
		searchRow = new JPanel(new BorderLayout());
		searchRow.setOpaque(false);
		searchRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		searchRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		searchRow.setBorder(BorderFactory.createEmptyBorder(0, 0, 4, 0));
		searchRow.add(searchField, BorderLayout.CENTER);
		header.add(searchRow);

		sortBar = new JPanel(new BorderLayout(6, 0));
		sortBar.setOpaque(false);
		sortBar.setAlignmentX(Component.LEFT_ALIGNMENT);
		sortBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
		sortBar.add(smallLabel("Sort by", Color.GRAY), BorderLayout.WEST);
		sortBar.add(sortBox, BorderLayout.CENTER);
		byItemButton = new ViewButton("By item");
		byItemButton.setFont(FontManager.getRunescapeSmallFont());
		byItemButton.setPreferredSize(new Dimension(56, 22));
		byItemButton.addActionListener(e ->
		{
			byItem = !byItem;
			// Kept between restarts until it's clicked again
			saveByItem.accept(byItem);
			flipItemFilter = null;
			itemsReturn = null;
			showView(View.FLIPS);
		});
		sortBar.add(byItemButton, BorderLayout.EAST);
		header.add(sortBar);
		syncSortBox();
		add(header, BorderLayout.NORTH);

		// Scrollable list
		listPanel = new JPanel();
		listPanel.setLayout(new BoxLayout(listPanel, BoxLayout.Y_AXIS));
		// Lines the rows up with the cards in the header
		listPanel.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));

		listPanel.setOpaque(false);
		JPanel wrapper = new FitWidthPanel();
		wrapper.setOpaque(false);
		wrapper.add(listPanel, BorderLayout.NORTH);

		JScrollPane scroll = new JScrollPane(wrapper);
		listScroll = scroll;
		scroll.setOpaque(false);
		scroll.getViewport().setOpaque(false);
		// Repaints rather than copies when scrolling, as the background behind the list is drawn by the tab
		scroll.getViewport().setScrollMode(JViewport.SIMPLE_SCROLL_MODE);
		scroll.setBorder(null);
		scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		JScrollBar vsb = scroll.getVerticalScrollBar();
		vsb.setPreferredSize(new Dimension(8, 0));
		vsb.setUnitIncrement(16);
		add(scroll, BorderLayout.CENTER);
		add(buildUndoBar(), BorderLayout.SOUTH);

		// Keeps the periods and stock values current, but only while the tab is on screen;
		// it is rebuilt as soon as it is shown again.
		// Old flipping stock is let go of off the Swing thread, as it reads every account's file;
		// the tracker says if that changed anything, and the tab is read again then
		refreshTimer = new Timer(60_000, e ->
		{
			expireStock();
			refresh();
		});
		refreshTimer.start();
		addHierarchyListener(e ->
		{
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
			syncSnow();
			if (!isShowing()) return;
			if (stale) requestLoad();
			else rebuild();
		});
		// A new panel after the plugin is turned off and on takes the theme still shown
		styleForTheme();
	}

	public void stopTimer()
	{
		undoTimer.stop();
		refreshTimer.stop();
		refreshSoon.stop();
		snowTimer.stop();
		// Reads still going are not shown
		loadGeneration++;
		loading = false;
		// Not left open once the plugin is turned off
		if (linkWindow != null) linkWindow.close();
	}

	public void setTracker(FlipTracker tracker)
	{
		this.tracker = tracker;
		loaded = null;
		expireStock();
		rebuild();
	}

	/**
	 * Where the tracker's disk reads and edits run, such as the plugin's scheduler; null to run
	 * them in place, on the Swing thread.
	 */
	public void setIoExecutor(Executor io)
	{
		this.io = io;
	}

	/**
	 * Run {@code work} on {@code io}, then hand its result to {@code done} on the Swing thread.
	 * With no executor, or one shutting down, both run here and now. If {@code work} fails,
	 * {@code done} is still called, with null.
	 */
	/** The executor that reads and writes files, or null before it's set. */
	Executor io()
	{
		return io;
	}

	static <T> void offEdt(Executor io, Supplier<T> work, Consumer<T> done)
	{
		if (io != null)
		{
			try
			{
				io.execute(() ->
				{
					T result = attempt(work);
					SwingUtilities.invokeLater(() -> done.accept(result));
				});
				return;
			}
			catch (RejectedExecutionException ignored)
			{
				// Shutting down: done here instead
			}
		}
		done.accept(attempt(work));
	}

	/** What {@code work} gives, or null if it throws. */
	static <T> T attempt(Supplier<T> work)
	{
		try
		{
			return work.get();
		}
		catch (RuntimeException ex)
		{
			log.warn("A change to the profit record failed", ex);
			return null;
		}
	}

	/** Let go of flipping stock kept too long, on every account, off the Swing thread. */
	private void expireStock()
	{
		FlipTracker t = tracker;
		if (t == null) return;
		offEdt(io, () ->
		{
			t.expireStock();
			return null;
		}, ignored -> {});
	}

	/** What was read from the tracker for one market and account, to build the tab from. */
	private static final class Loaded
	{
		final FlipTracker tracker;
		final Market market;
		/** The account it was read for: as {@link #viewAccount}. */
		final Long account;
		final List<FlipTracker.AccountInfo> accounts;
		final FlipTracker.Snapshot view;
		/** Every account's flips together, for the ranks. */
		final FlipTracker.Snapshot ranks;
		/** The account logged in then, or -1 for none. */
		final long current;

		Loaded(FlipTracker tracker, Market market, Long account, List<FlipTracker.AccountInfo> accounts,
			   FlipTracker.Snapshot view, FlipTracker.Snapshot ranks, long current)
		{
			this.tracker = tracker;
			this.market = market;
			this.account = account;
			this.accounts = accounts;
			this.view = view;
			this.ranks = ranks;
			this.current = current;
		}

		/** Nothing: no tracker to read. */
		static Loaded empty(Market market, Long account)
		{
			return new Loaded(null, market, account, Collections.emptyList(), new FlipTracker.Snapshot(),
					new FlipTracker.Snapshot(), -1);
		}

		/** All of it from the tracker: walks the data folder and reads other accounts' files. */
		static Loaded read(FlipTracker t, Market market, Long account)
		{
			long current = t.currentAccount();
			List<FlipTracker.AccountInfo> accounts = t.accounts(market);
			boolean all = account != null && account == FlipTracker.ALL_ACCOUNTS;
			FlipTracker.Snapshot view = account == null ? t.snapshot(market) : t.snapshot(market, account);
			FlipTracker.Snapshot ranks = all ? view : t.snapshot(market, FlipTracker.ALL_ACCOUNTS);
			return new Loaded(t, market, account, accounts, view, ranks, current);
		}
	}

	/**
	 * Read the tracker again for the market and account shown, off the Swing thread, and rebuild
	 * once it's in. Only the newest read is shown, so an older one finishing late can't undo it.
	 */
	private void requestLoad()
	{
		stale = false;
		FlipTracker t = tracker;
		if (t == null)
		{
			rebuild();
			return;
		}
		int generation = ++loadGeneration;
		Market m = market;
		Long account = viewAccount;
		// Started after every edit was done, so it shows what they changed
		boolean afterEdits = editsRunning == 0;
		loading = true;
		loadingMarket = m;
		loadingAccount = account;
		offEdt(io, () -> Loaded.read(t, m, account), l ->
		{
			// A newer read has started since, or the plugin has stopped
			if (generation != loadGeneration) return;
			loading = false;
			if (l == null) return;
			loaded = l;
			if (afterEdits) pendingCards.clear();
			rebuild();
		});
	}

	/** The flips have changed: bring the Link window and, if it's on screen, the tab up to date. */
	private void trackerChanged()
	{
		// The Link window can be open with the tab hidden
		if (linkWindow != null) linkWindow.refresh();
		if (isShowing()) requestLoad();
		else stale = true;
	}

	/** The special themes whose codes the settings hold. */
	public void setCodeUnlocked(Set<ProfitTheme> unlocked)
	{
		if (codeUnlocked.equals(unlocked)) return;
		codeUnlocked = java.util.EnumSet.noneOf(ProfitTheme.class);
		codeUnlocked.addAll(unlocked);
		rebuild();
		repaint();
	}

	@Override
	public void addNotify()
	{
		super.addNotify();
		syncSnow();
	}

	@Override
	public void removeNotify()
	{
		// refreshSoon runs on: the Link window may be open with the side panel closed
		snowTimer.stop();
		super.removeNotify();
	}

	/** Snow or coins fall only with Snowfall or Kingpin shown, animation on, and the tab on screen. */
	private void syncSnow()
	{
		int step = shown.coinShower() ? COIN_STEP_MS : SNOW_STEP_MS;
		if (snowTimer.getDelay() != step)
		{
			snowTimer.setDelay(step);
			snowTimer.setInitialDelay(step);
		}
		if ((shown.snowy() || shown.coinShower()) && isShowing() && animated) snowTimer.start();
		else snowTimer.stop();
		coinsDrawn = null;
	}

	/**
	 * Let the themes move, or hold them still where they are: Kingpin's coins and glints and
	 * Snowfall's snow.
	 */
	public void setAnimated(boolean on)
	{
		if (animated == on) return;
		animated = on;
		syncSnow();
		title.syncTimer();
		for (Component c : rankBar.getComponents())
		{
			if (c instanceof RankBadge) ((RankBadge) c).syncTimer();
		}
		repaint();
	}


	/** Read the flips again shortly, once they stop changing. Swing thread. */
	void refreshSoon()
	{
		refreshSoon.setRepeats(false);
		refreshSoon.restart();
	}

	/** The theme chosen in the settings; it shows once the player's ranks unlock it. */
	public void setTheme(ProfitTheme theme)
	{
		chosenTheme = theme != null ? theme : ProfitTheme.DEFAULT;
		rebuild();
		repaint();
	}

	/** The theme's background, with its colour glowing across the top. */
	@Override
	protected void paintComponent(Graphics g)
	{
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setColor(shown.background());
		g2.fillRect(0, 0, getWidth(), getHeight());
		if (shown.glow() != null)
		{
			int h = glowHeight();
			g2.setPaint(new GradientPaint(0, 0, shown.glow(), 0, h, shown.background()));
			g2.fillRect(0, 0, getWidth(), h);
			if (shown.snowy()) paintSnow(g2, h);
		}
		g2.dispose();
	}

	/** Kingpin's coins fall in front of everything, cards included, so they're drawn after the cards. */
	@Override
	protected void paintChildren(Graphics g)
	{
		super.paintChildren(g);
		if (!shown.coinShower()) return;
		Graphics2D g2 = (Graphics2D) g.create();
		paintCoins(g2);
		g2.dispose();
	}

	private int glowHeight()
	{
		return Math.min(getHeight(), shown.gilded() ? 360 : 260);
	}

	private static final int SNOWFLAKES = 40;

	/**
	 * Snowfall's snow: small flakes drifting slowly down through the glow and fading as they reach
	 * its foot. Each flake's place, size and speed come from its number, so nothing is stored.
	 */
	private void paintSnow(Graphics2D g2, int h)
	{
		g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		double seconds = animationTime() / 1000.0;
		int w = getWidth();
		double travel = h + 8;
		for (int i = 0; i < SNOWFLAKES; i++)
		{
			double a = frac(i * 0.6180339887 + 0.13);
			double b = frac(i * 0.7548776662 + 0.41);
			double c = frac(i * 0.5698402910 + 0.77);
			// Bigger flakes are nearer: faster and brighter
			double size = 1.4 + c * 2.2;
			double speed = 7 + c * 13;
			double y = (seconds * speed + b * travel) % travel - 4;
			double x = a * w + Math.sin(seconds * (0.5 + b * 0.6) + i) * 5;
			x = ((x % w) + w) % w;
			double fade = Math.max(0, Math.min(1, 1 - y / h));
			g2.setColor(new Color(255, 255, 255, (int) Math.round((110 + 120 * c) * fade)));
			g2.fill(new java.awt.geom.Ellipse2D.Double(x - size / 2, y - size / 2, size, size));
		}
	}

	/** The game's single gold coin and single platinum token, shrunk for falling; null until loaded. */
	private volatile BufferedImage coinIcon;
	private volatile BufferedImage tokenIcon;
	private boolean coinIconsAsked;
	/** How often the coins move on. They're slow, so this still looks smooth. */
	private static final int COIN_STEP_MS = 100;
	/**
	 * How often the snow moves on. Each step redraws the glow band across the top, so it's kept
	 * to a few times a second.
	 */
	private static final int SNOW_STEP_MS = 200;
	/** How big a falling coin or token is drawn. */
	private static final int COIN_SIZE = 13;
	/** About one falling at a time for each this many pixels of the tab's height. */
	private static final int COIN_SPACING = 110;
	private static final int COINS = 995;
	private static final int PLATINUM_TOKEN = 13204;

	/**
	 * Kingpin's falling money: single gold coins and platinum tokens drifting slowly down the whole
	 * tab with a gentle sway, in front of the cards. They're partly see-through, so the cards'
	 * writing still reads through them. Like the snow, each one's place, size and speed come
	 * from its number; which of the two it is comes up afresh each time it falls.
	 */
	private void paintCoins(Graphics2D g2)
	{
		loadCoinIcons();
		BufferedImage coin = coinIcon;
		BufferedImage token = tokenIcon;
		if (coin == null || token == null) return;
		g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		// Only the coins in the part being drawn: as they move, just the small patch round each is
		Rectangle clip = g2.getClipBounds();
		Composite before = g2.getComposite();
		for (Coin c : coinsAt(animationTime()))
		{
			if (clip != null && !clip.intersects(c.place)) continue;
			g2.setComposite(AlphaComposite.SrcOver.derive(c.alpha));
			g2.drawImage(c.platinum ? token : coin, c.place.x, c.place.y, c.place.width, c.place.height, null);
		}
		g2.setComposite(before);
	}

	/** Where one falling coin or token is, and how it's drawn. */
	private static final class Coin
	{
		final Rectangle place;
		final boolean platinum;
		final float alpha;

		Coin(Rectangle place, boolean platinum, float alpha)
		{
			this.place = place;
			this.platinum = platinum;
			this.alpha = alpha;
		}
	}

	/** Where each coin is at {@code timeMs}, for the tab's size. */
	private Coin[] coinsAt(long timeMs)
	{
		double seconds = timeMs / 1000.0;
		int w = getWidth();
		int h = getHeight();
		double travel = h + COIN_SIZE * 2;
		int count = Math.max(5, Math.min(8, h / COIN_SPACING));
		Coin[] out = new Coin[count];
		for (int i = 0; i < count; i++)
		{
			double a = frac(i * 0.6180339887 + 0.29);
			double b = frac(i * 0.7548776662 + 0.53);
			double c = frac(i * 0.5698402910 + 0.11);
			// Nearer ones are a little bigger, faster and brighter
			double speed = 9 + c * 11;
			double fallen = seconds * speed + b * travel;
			long lap = (long) Math.floor(fallen / travel);
			double y = fallen - lap * travel - COIN_SIZE * 2;
			double x = a * (w - COIN_SIZE) + Math.sin(seconds * (0.4 + b * 0.5) + i) * 6;
			int size = (int) Math.round(COIN_SIZE * (0.8 + 0.3 * c));
			// A fresh pick each fall: about one in three a platinum token
			boolean platinum = frac(Math.sin(i * 12.9898 + lap * 78.233) * 43758.5453) < 0.35;
			out[i] = new Coin(new Rectangle((int) Math.round(x), (int) Math.round(y), size, size),
					platinum, (float) (0.45 + 0.3 * c));
		}
		return out;
	}

	/** Where the coins were last drawn, and at what size of tab; null to draw the whole tab next. */
	private Coin[] coinsDrawn;
	private Dimension coinsDrawnIn;

	/**
	 * Move the coins on: only the small patch where each was and now is gets drawn again, not
	 * the whole tab, and nothing for a coin that hasn't moved a whole pixel.
	 */
	private void stepCoins()
	{
		if (coinIcon == null || tokenIcon == null)
		{
			// Draws the tab, which asks for the icons
			repaint();
			return;
		}
		Coin[] now = coinsAt(animationTime());
		Coin[] was = coinsDrawn;
		Dimension size = getSize();
		coinsDrawn = now;
		if (was == null || was.length != now.length || !size.equals(coinsDrawnIn))
		{
			coinsDrawnIn = size;
			repaint();
			return;
		}
		for (int i = 0; i < now.length; i++)
		{
			Rectangle from = was[i].place;
			Rectangle to = now[i].place;
			if (from.equals(to) && was[i].platinum == now[i].platinum) continue;
			Rectangle patch = from.union(to);
			// A pixel round it, for the smoothing at its edges
			patch.grow(1, 1);
			// Each on its own: one redraw over all of them would cover most of the tab
			paintImmediately(patch);
		}
	}

	/** Ask the game for the two icons once; the tab is redrawn as they arrive anyway. */
	private void loadCoinIcons()
	{
		if (coinIconsAsked || itemManager == null) return;
		coinIconsAsked = true;
		net.runelite.client.util.AsyncBufferedImage coin = itemManager.getImage(COINS, 1, false);
		net.runelite.client.util.AsyncBufferedImage token = itemManager.getImage(PLATINUM_TOKEN, 1, false);
		coin.onLoaded(() -> coinIcon = trimmed(coin));
		token.onLoaded(() -> tokenIcon = trimmed(token));
	}

	/** An item icon cut down to its drawn pixels, so the coin itself fills the size it's drawn at. */
	private static BufferedImage trimmed(BufferedImage img)
	{
		int minX = img.getWidth(), minY = img.getHeight(), maxX = -1, maxY = -1;
		for (int y = 0; y < img.getHeight(); y++)
		{
			for (int x = 0; x < img.getWidth(); x++)
			{
				if ((img.getRGB(x, y) >>> 24) == 0) continue;
				minX = Math.min(minX, x);
				minY = Math.min(minY, y);
				maxX = Math.max(maxX, x);
				maxY = Math.max(maxY, y);
			}
		}
		if (maxX < 0) return null;
		// Square, so it isn't squashed when drawn
		int side = Math.max(maxX - minX, maxY - minY) + 1;
		BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(img, (side - (maxX - minX + 1)) / 2 - minX, (side - (maxY - minY + 1)) / 2 - minY, null);
		g.dispose();
		return out;
	}

	private static double frac(double v)
	{
		return v - Math.floor(v);
	}

	/** Colour what isn't painted per frame: the title and the two lists to choose from. */
	private void styleForTheme()
	{
		title.setForeground(shown.title());
		for (JComboBox<?> box : new JComboBox<?>[]{accountBox, sortBox})
		{
			if (box == null) continue;
			box.setBackground(shown.surface());
			box.setForeground(Color.WHITE);
		}
	}

	public void setShowRanks(boolean showRanks)
	{
		if (this.showRanks == showRanks) return;
		this.showRanks = showRanks;
		refresh();
	}

	/** Use the GE's own Buy or Sell icon on Activity's cards in place of the word. */
	public void setSideIcon(boolean buy, java.awt.image.BufferedImage sprite)
	{
		if (sprite == null) return;
		// Small enough already: drawn as it is, so it stays sharp
		ImageIcon icon;
		if (sprite.getHeight() <= SIDE_ICON_HEIGHT) icon = new ImageIcon(sprite);
		else
		{
			int width = Math.max(1, sprite.getWidth() * SIDE_ICON_HEIGHT / sprite.getHeight());
			icon = new ImageIcon(sprite.getScaledInstance(width, SIDE_ICON_HEIGHT, Image.SCALE_SMOOTH));
		}
		if (buy) buyIcon = icon;
		else sellIcon = icon;
		refresh();
	}

	/** Whether Flips starts added up By item, and where to save it when By item or By flip is clicked. */
	public void setByItem(boolean on, java.util.function.Consumer<Boolean> save)
	{
		saveByItem = save;
		if (byItem == on) return;
		byItem = on;
		// The sort choices and the button's name go with it
		syncSortBox();
		refresh();
	}

	/** Whether Activity's long-term holds start folded away, and where to save it when they're folded. */
	public void setLongTermCollapsed(boolean collapsed, java.util.function.Consumer<Boolean> save)
	{
		saveLongTermCollapsed = save;
		if (longTermCollapsed == collapsed) return;
		longTermCollapsed = collapsed;
		refresh();
	}

	/** Whether the stats under the summary start hidden, and where to save it when the eye is clicked. */
	public void setStatsHidden(boolean hidden, java.util.function.Consumer<Boolean> save)
	{
		saveStatsHidden = save;
		if (statsHidden == hidden) return;
		statsHidden = hidden;
		refresh();
	}

	/**
	 * The market whose flips to show, from the Game Mode setting: with Auto, the world the player
	 * is on. What's listed starts over, read for that market. Swing thread.
	 */
	public void setMarket(Market next)
	{
		if (next == null || next == market) return;
		market = next;
		flipPage = 0;
		flipItemFilter = null;
		itemsReturn = null;
		horizonFilter = null;
		wipeButton.setToolTipText("Delete this account's whole profit record " + onMarket(market));
		rebuild();
	}

	/** "on normal worlds", "on Hardcore worlds", "on Raging Echoes League": where a market's trades were made. */
	static String onMarket(Market m)
	{
		if (m == null) return "";
		if (m == Market.OSRS) return "on normal worlds";
		return "on " + m.label();
	}

	public void updateMeta(Map<Integer, ItemMeta> meta)
	{
		this.meta = meta;
		refresh();
	}

	/**
	 * Latest wiki prices of {@code pricesFor}, for valuing the long-term holds. Used only while
	 * that market is the one shown.
	 */
	public void updatePrices(Market pricesFor, Map<Integer, Long> high, Map<Integer, Long> low)
	{
		pricesMarket = pricesFor;
		latestHigh = high != null ? high : Collections.emptyMap();
		latestLow  = low  != null ? low  : Collections.emptyMap();
		refresh();
	}

	/** Rebuild from what was last read if the tab is on screen; otherwise it is rebuilt when next shown. */
	void refresh()
	{
		if (isShowing()) rebuild();
	}

	void showView(View view)
	{
		if (view != View.FLIPS) itemsReturn = null;
		this.view = view;
		flipPage = 0;
		syncSortBox();
		rebuild();
	}

	/** Offer the orders that fit the list being shown, with its current one selected. */
	private void syncSortBox()
	{
		settingSort = true;
		boolean activity = view == View.ACTIVITY;
		boolean items = view == View.FLIPS && byItem;
		sortBox.setModel(new DefaultComboBoxModel<>(activity ? ACTIVITY_SORTS : items ? ITEM_SORTS : FLIP_SORTS));
		sortBox.setSelectedItem(activity ? activitySort : items ? itemSort : flipSort);
		sortBar.setVisible(view != View.DESK);
		searchRow.setVisible(view != View.DESK);
		byItemButton.setVisible(view == View.FLIPS);
		// Names the other way of listing, the one a click switches to; never highlighted
		byItemButton.setText(items ? "By flip" : "By item");
		byItemButton.setToolTipText(items ? "List the flips one by one again"
				: "Add the flips up per item: the profit and return of each");
		byItemButton.setActive(false);
		settingSort = false;
	}

	/**
	 * Build the tab from what was last read from the tracker. If that was for another market or
	 * account, it's read again first, and built once that's in.
	 */
	void rebuild()
	{
		// Not while the timeline is dragged, which taking it out and back would end; letting go rebuilds
		if (timeline.isDragging() && timeline.isShowing()) return;
		Loaded got = tracker == null ? Loaded.empty(market, viewAccount) : loaded;
		if (got == null || got.tracker != tracker || got.market != market)
		{
			loadIfNotLoading();
			return;
		}
		currentAccount = got.current;
		syncAccountBox(got.accounts);
		// The account shown may have just changed
		if (!Objects.equals(got.account, viewAccount))
		{
			loadIfNotLoading();
			return;
		}
		rollCustomRange();
		FlipTracker.Snapshot s = got.view;
		List<FlipTracker.Position> positions = FlipTracker.positions(s.lots);

		// The period chosen for the headline also decides which flips are listed.
		long since = periodStart();
		long until = periodEnd();
		List<FlipTracker.Flip> flips = new ArrayList<>();
		for (FlipTracker.Flip f : s.flips)
		{
			if (f.sellTime >= since && f.sellTime < until) flips.add(f);
			// A custom range over the whole timeline also takes flips with no date, like All
			else if (f.sellTime <= 0 && customCoversAll(s)) flips.add(f);
		}

		rebuildRanks(got.ranks);
		summaryView.rebuildSummary(s, flips, positions);

		deskButton.setActive(view == View.DESK);
		flipsButton.setActive(view == View.FLIPS);
		activityButton.setActive(view == View.ACTIVITY);
		flipsButton.setText("Flips");
		activityButton.setText("Activity");

		listPanel.removeAll();
		pendingIcons.clear();
		if (!s.loaded)
		{
			addEmptyMessage("Log in to see your flips.");
		}
		else
		{
			if (view == View.ACTIVITY) activityView.addHistoryNotice(s);
			// Flips lists completed flips only; a sale still waiting for its buy is in Activity
			List<FlipTracker.Flip> completed = new ArrayList<>();
			for (FlipTracker.Flip f : flips)
			{
				if (f.matched()) completed.add(f);
			}
			// Activity: long-term holds, then each offer still waiting for its match, whatever the period
			List<FlipTracker.Position> holds = new ArrayList<>();
			for (FlipTracker.Position p : positions)
			{
				if (p.hold) holds.add(p);
			}
			List<FlipTracker.Lot> buys = new ArrayList<>();
			for (FlipTracker.Lot l : s.lots)
			{
				if (!l.hold) buys.add(l);
			}
			List<FlipTracker.Flip> sells = new ArrayList<>();
			for (FlipTracker.Flip f : s.flips)
			{
				if (!f.matched()) sells.add(f);
			}

			// The search narrows the list only; the headline still covers the whole period
			List<FlipTracker.Flip> listedFlips = completed;
			List<FlipTracker.Position> listedHolds = holds;
			List<FlipTracker.Lot> listedBuys = buys;
			List<FlipTracker.Flip> listedSells = sells;
			if (!search.isEmpty())
			{
				listedFlips = new ArrayList<>();
				for (FlipTracker.Flip f : completed)
				{
					if (matchesSearch(f.itemId) || f.linked != null && f.linked.name != null
							&& f.linked.name.toLowerCase(Locale.ROOT).contains(search)) listedFlips.add(f);
				}
				listedHolds = new ArrayList<>();
				for (FlipTracker.Position p : holds)
				{
					if (matchesSearch(p.itemId)) listedHolds.add(p);
				}
				listedBuys = new ArrayList<>();
				for (FlipTracker.Lot l : buys)
				{
					if (matchesSearch(l.itemId)) listedBuys.add(l);
				}
				listedSells = new ArrayList<>();
				for (FlipTracker.Flip f : sells)
				{
					if (matchesSearch(f.itemId)) listedSells.add(f);
				}
			}
			boolean activity = view == View.ACTIVITY;
			boolean nothingFound = !search.isEmpty() && view != View.DESK
					&& (activity ? listedHolds.isEmpty() && listedBuys.isEmpty() && listedSells.isEmpty()
					&& !(holds.isEmpty() && buys.isEmpty() && sells.isEmpty())
					: listedFlips.isEmpty() && !completed.isEmpty());
			if (nothingFound)
			{
				addEmptyMessage("<b>No items match \"" + searchField.getText().trim().replace("<", "&lt;").replace(">", "&gt;")
						+ "\"</b><br><br>" + (activity ? "Nothing by that name is waiting for a match or held long-term."
						: "No item by that name was flipped in this period. Pick a longer one above, or clear the search."));
			}
			else if (view == View.DESK) deskView.addDesk(s, flips);
			else if (activity) activityView.addActivityRows(listedHolds, listedBuys, listedSells, positions);
			else if (byItem)
			{
				List<FlipTracker.Flip> inHorizon = listedFlips;
				if (horizonFilter != null)
				{
					flipsView.addHorizonFilterBar();
					inHorizon = new ArrayList<>();
					for (FlipTracker.Flip f : listedFlips)
					{
						if (DeskStats.Horizon.of(f) == horizonFilter) inHorizon.add(f);
					}
				}
				flipsView.addItemRows(inHorizon, flipsView.boughtInPeriod(s, since, until), anyCompleted(s));
			}
			else flipsView.addFlipRows(listedFlips, !completed.isEmpty() || anyCompleted(s));
		}
		seeThrough(listPanel);
		listPanel.revalidate();
		listPanel.repaint();
	}

	/** Read the tracker for the market and account shown, unless that read is already under way. */
	private void loadIfNotLoading()
	{
		if (loading && loadingMarket == market && Objects.equals(loadingAccount, viewAccount)) return;
		requestLoad();
	}

	/** The Link window, opened if it isn't open already. */
	LinkWindow linkWindow()
	{
		if (linkWindow == null)
		{
			LinkWindow[] made = new LinkWindow[1];
			made[0] = new LinkWindow(this, tracker, () -> io, this::confirmEdit, this::nameOf, this::iconFor, () ->
			{
				if (linkWindow == made[0]) linkWindow = null;
			});
			linkWindow = made[0];
		}
		return linkWindow;
	}

	/** An item's icon, or the placeholder while it loads. */
	private Icon iconFor(int itemId)
	{
		ImageIcon cached = imageCache.get(itemId);
		if (cached != null) return cached;
		FlippingMastermindsPanel.loadIconAsync(itemId, ICON_SIZE, imageCache, loadingSet, itemManager, () -> {});
		return placeholderIcon;
	}

	/** A Link button: puts the card into the Link window. */
	JLabel linkButton(Runnable addTo)
	{
		JLabel button = pillButton("Link", INFO_COLOR, () ->
		{
			if (tracker != null) addTo.run();
		});
		button.setToolTipText("Link it with other buys and sales into one flip, such as a transformation");
		return button;
	}

	// ── GE history ───────────────────────────────────────────────────────────

	/** The market being shown: the world's, or the one picked from the list. */
	Market shownMarket()
	{
		return market;
	}

	/** An account's character name as last read, or null if it isn't known. */
	String cachedName(long hash)
	{
		Loaded l = loaded;
		if (l == null) return null;
		for (FlipTracker.AccountInfo a : l.accounts)
		{
			if (a.hash == hash) return a.name;
		}
		return null;
	}

	/**
	 * Whether to go ahead with a change to an account's record, told to {@code answer} on the
	 * Swing thread. Always for the account logged in here; for another that looks logged in on
	 * another RuneLite, only if the player says so, as that client may write its own copy back
	 * over the change.
	 */
	void confirmEdit(Component parent, long account, Consumer<Boolean> answer)
	{
		confirmEdits(parent, Collections.singletonList(account), answer);
	}

	/** As {@link #confirmEdit}, for several accounts at once: true only if every one may be changed. */
	private void confirmEdits(Component parent, java.util.Collection<Long> accounts, Consumer<Boolean> answer)
	{
		FlipTracker t = tracker;
		if (t == null)
		{
			answer.accept(false);
			return;
		}
		List<Long> others = new ArrayList<>();
		for (long a : accounts)
		{
			if (a != currentAccount) others.add(a);
		}
		if (others.isEmpty())
		{
			answer.accept(true);
			return;
		}
		// Looking at their files waits on the tracker, so not on this thread
		offEdt(io, () ->
		{
			List<Long> live = new ArrayList<>();
			for (long a : others)
			{
				if (t.maybeLiveElsewhere(a)) live.add(a);
			}
			return live;
		}, live ->
		{
			// Not known: ask about each of them
			for (long a : live != null ? live : others)
			{
				if (!carryOnAnyway(parent, a))
				{
					answer.accept(false);
					return;
				}
			}
			answer.accept(true);
		});
	}

	/** Ask whether to change an account's record though it looks logged in on another RuneLite. */
	private boolean carryOnAnyway(Component parent, long account)
	{
		String name = cleanName(cachedName(account));
		Object[] options = {"Carry on", "Cancel"};
		int answer = JOptionPane.showOptionDialog(parent,
				(name.isEmpty() ? "That account" : name) + " looks logged in on another RuneLite. "
						+ "That client may undo this change. Log it out there first, or carry on anyway?",
				"Profit Tracker", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[1]);
		return answer == 0;
	}

	void edit(String card, long account, Consumer<FlipTracker> change)
	{
		edit(card, Collections.singletonList(account), change, null);
	}

	/**
	 * Make a change to accounts' records, after the warning above if needed. It runs off the
	 * Swing thread, as another account's change reads and writes its file; the tab is read again
	 * once it's done, even if it failed. The card it came from (if any) has its buttons turned
	 * off until then, so it can't be sent twice. {@code started} (if any) runs once it's sent.
	 */
	void edit(String card, java.util.Collection<Long> accounts, Consumer<FlipTracker> change, Runnable started)
	{
		FlipTracker t = tracker;
		if (t == null) return;
		editsRunning++;
		holdCard(card, true);
		confirmEdits(this, accounts, ok ->
		{
			if (!ok)
			{
				editsRunning--;
				holdCard(card, false);
				return;
			}
			if (started != null) started.run();
			offEdt(io, () ->
			{
				change.accept(t);
				return null;
			}, ignored ->
			{
				editsRunning--;
				refreshSoon();
			});
		});
	}

	// ── Undo ─────────────────────────────────────────────────────────────────

	/** How long a delete can be undone for, not counting while the mouse is over the bar. */
	static final int UNDO_MS = 8_000;
	private static final int UNDO_TICK_MS = 100;
	/** What the last delete took out, until it's undone or the bar goes. */
	private List<FlipTracker.Removed> undoable;
	private int undoLeft;
	private JPanel undoBar;
	/** Holds the Undo button, made again each time so it takes the theme's colour. */
	private JPanel undoButton;
	private final ProfitWidgets.CrispLabel undoText = new ProfitWidgets.CrispLabel("");
	private final Timer undoTimer = new Timer(UNDO_TICK_MS, e -> undoTick());

	/** The bar along the bottom saying what was deleted, with Undo; hidden until something is. */
	private JComponent buildUndoBar()
	{
		undoBar = new JPanel(new BorderLayout(8, 0))
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				paintCard(this, g, false);
				// How long is left, as a line shrinking along the bottom
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setColor(ProfitTheme.alpha(accent(), 160));
				int w = (int) ((getWidth() - 12) * (long) undoLeft / UNDO_MS);
				g2.fillRect(6, getHeight() - 3, Math.max(0, w), 2);
				g2.dispose();
			}
		};
		undoBar.setOpaque(false);
		undoBar.setBorder(BorderFactory.createEmptyBorder(6, 8, 7, 8));
		undoText.setFont(FontManager.getRunescapeSmallFont());
		undoText.setForeground(Color.LIGHT_GRAY);
		undoBar.add(undoText, BorderLayout.CENTER);
		undoButton = new JPanel(new GridBagLayout());
		undoButton.setOpaque(false);
		undoBar.add(undoButton, BorderLayout.EAST);

		JPanel holder = new JPanel(new BorderLayout());
		holder.setOpaque(false);
		holder.setBorder(BorderFactory.createEmptyBorder(4, 8, 8, 8));
		holder.add(undoBar, BorderLayout.CENTER);
		holder.setVisible(false);
		return holder;
	}

	/**
	 * Delete something straight away, then offer to undo it for a few seconds.
	 *
	 * @param done what the bar says, such as "Deleted a flip of 3 x Abyssal whip" (plain text)
	 * @param take makes the delete, saying what it took out
	 */
	void deleteWithUndo(String card, long account, String done, java.util.function.Function<FlipTracker, FlipTracker.Removed> take)
	{
		deleteAllWithUndo(card, Collections.singletonList(account), done, t -> Collections.singletonList(take.apply(t)));
	}

	/** {@link #deleteWithUndo} for a delete across several accounts. */
	void deleteAllWithUndo(String card, java.util.Collection<Long> accounts, String done,
						   java.util.function.Function<FlipTracker, List<FlipTracker.Removed>> take)
	{
		edit(card, accounts, t ->
		{
			List<FlipTracker.Removed> removed = take.apply(t);
			SwingUtilities.invokeLater(() -> offerUndo(done, removed));
		}, null);
	}

	/** Show the bar for what was just deleted, in place of any earlier one, which can no longer be undone. */
	private void offerUndo(String done, List<FlipTracker.Removed> removed)
	{
		List<FlipTracker.Removed> kept = new ArrayList<>();
		if (removed != null)
		{
			for (FlipTracker.Removed r : removed)
			{
				if (r != null && !r.isEmpty()) kept.add(r);
			}
		}
		if (kept.isEmpty()) return;
		undoable = kept;
		undoLeft = UNDO_MS;
		// A set width, so a long name wraps rather than running under the button
		undoText.setText("<html><div style='width:125px'>"
				+ done.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</div></html>");
		undoButton.removeAll();
		undoButton.add(pillButton("Undo", accent(), this::undo));
		undoBar.getParent().setVisible(true);
		revalidate();
		repaint();
		undoTimer.restart();
	}

	/** Count down, holding still while the mouse is over the bar so it doesn't go while reaching for Undo. */
	private void undoTick()
	{
		if (undoable == null)
		{
			clearUndo();
			return;
		}
		if (undoBar.isShowing() && undoBar.getMousePosition(true) != null) return;
		undoLeft -= UNDO_TICK_MS;
		if (undoLeft <= 0) clearUndo();
		else undoBar.repaint();
	}

	private void clearUndo()
	{
		undoable = null;
		undoTimer.stop();
		if (undoBar != null && undoBar.getParent().isVisible())
		{
			undoBar.getParent().setVisible(false);
			revalidate();
			repaint();
		}
	}

	/** Put back what the last delete took out. */
	private void undo()
	{
		List<FlipTracker.Removed> taken = undoable;
		clearUndo();
		if (taken == null) return;
		java.util.Set<Long> accounts = new java.util.LinkedHashSet<>();
		for (FlipTracker.Removed r : taken) accounts.add(r.account);
		edit(null, accounts, t ->
		{
			for (FlipTracker.Removed r : taken) t.putBack(r);
		}, null);
	}

	/** Turn a card's buttons off while its change is under way, or back on. */
	private void holdCard(String card, boolean hold)
	{
		if (card == null) return;
		if (hold) pendingCards.add(card);
		else pendingCards.remove(card);
		refresh();
	}

	/** One entry of the account chooser. */
	private static final class AccountChoice
	{
		/** The account's hash, {@link FlipTracker#ALL_ACCOUNTS}, or null for the one logged in. */
		final Long hash;
		final String label;

		AccountChoice(Long hash, String label)
		{
			this.hash = hash;
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}

		@Override
		public boolean equals(Object o)
		{
			return o instanceof AccountChoice && Objects.equals(hash, ((AccountChoice) o).hash)
					&& label.equals(((AccountChoice) o).label);
		}

		@Override
		public int hashCode()
		{
			return Objects.hash(hash, label);
		}
	}

	/** Offer the accounts that have flipped in the market shown, and all of them together. */
	private void syncAccountBox(List<FlipTracker.AccountInfo> accounts)
	{
		List<AccountChoice> choices = new ArrayList<>();
		int unnamed = 0;
		boolean anyCurrent = false;
		for (FlipTracker.AccountInfo a : accounts)
		{
			String label = a.name != null ? cleanName(a.name) : a.current ? "This account" : "Other account " + (++unnamed);
			choices.add(new AccountChoice(a.current ? null : a.hash, label));
			anyCurrent |= a.current;
		}
		if (choices.size() > 1) choices.add(new AccountChoice(FlipTracker.ALL_ACCOUNTS, "All accounts"));

		// Someone has logged in since an account was picked for being logged out: show theirs
		if (pickedWhileLoggedOut && anyCurrent)
		{
			pickedWhileLoggedOut = false;
			viewAccount = null;
			flipPage = 0;
		}
		AccountChoice selected = null;
		for (AccountChoice c : choices)
		{
			if (Objects.equals(c.hash, viewAccount)) selected = c;
		}
		// The account shown has gone (or is now the one logged in)
		if (selected == null && viewAccount != null)
		{
			viewAccount = null;
			flipPage = 0;
			for (AccountChoice c : choices)
			{
				if (c.hash == null) selected = c;
			}
		}
		// Logged out with saved accounts: the first of them rather than an empty list and a Wipe that does nothing
		if (selected == null && !choices.isEmpty())
		{
			selected = choices.get(0);
			viewAccount = selected.hash;
			pickedWhileLoggedOut = true;
			flipPage = 0;
		}

		settingAccount = true;
		// Only replaced when the choices change, so a list the player has open isn't closed
		if (!choices.equals(accountChoices))
		{
			accountChoices = choices;
			accountBox.setModel(new DefaultComboBoxModel<>(choices.toArray(new AccountChoice[0])));
		}
		accountBox.setSelectedItem(selected);
		settingAccount = false;
		accountBox.setVisible(!choices.isEmpty());
		// One account at a time, never all of them at once
		wipeButton.setVisible(!choices.isEmpty() && !Objects.equals(viewAccount, FlipTracker.ALL_ACCOUNTS));
	}

	// ── Summary ──────────────────────────────────────────────────────────────

	/**
	 * The play rank and the profit rank, side by side under the title. Both come from every flip
	 * of every account in the market shown, whichever account is being shown.
	 */
	private void rebuildRanks(FlipTracker.Snapshot s)
	{
		rankBar.removeAll();
		rankBar.setVisible(showRanks && s.loaded);

		List<Long> big = new ArrayList<>();
		long total = s.archived.profit;
		if (s.archived.bigProfits != null) big.addAll(s.archived.bigProfits);
		for (FlipTracker.Flip f : s.flips)
		{
			if (f.matched()) total += f.profit();
		}
		// Flips of an item held all at the same time count as one play
		for (long p : Ranks.playProfits(s.flips))
		{
			if (p >= Ranks.MIN_PLAY_PROFIT) big.add(p);
		}

		Ranks.Play play = Ranks.play(big);
		applyTheme(play, Ranks.total(total), s.loaded);
		if (!rankBar.isVisible()) return;

		Ranks.Play nextPlay = play.next();
		StringBuilder playTip = new StringBuilder("<html>");
		playTip.append(play.requirement);
		if (nextPlay != null) playTip.append("<br>Next: ").append(nextPlay.label).append(", ").append(nextPlay.requirement);
		playTip.append("<br>Flips of one item held all at the same time count as one flip");
		playTip.append("<br>From every account's flips ").append(onMarket(market));
		playTip.append("</html>");

		Ranks.Total rank = Ranks.total(total);
		Ranks.Total nextRank = rank.next();
		StringBuilder totalTip = new StringBuilder("<html>");
		totalTip.append(rank.amount).append(" profit logged");
		if (nextRank != null) totalTip.append("<br>Next: ").append(nextRank.label).append(" at ").append(nextRank.amount);
		totalTip.append("<br>From every account's flips ").append(onMarket(market));
		totalTip.append("</html>");

		// Both badges always, the same size. The top profit rank glints, so its black and gold
		// stands out from the dark panel
		boolean kingpin = rank == Ranks.Total.KINGPIN;
		rankBar.add(new RankBadge(play.label, play.color, play == Ranks.Play.MASTERMIND, false, playTip.toString()));
		rankBar.add(new RankBadge(rank.label, rank.color, kingpin, kingpin, totalTip.toString()));
		rankBar.revalidate();
		rankBar.repaint();
	}

	/** Show the chosen theme if the ranks unlock it, the default otherwise, saying what unlocks it. */
	private void applyTheme(Ranks.Play play, Ranks.Total total, boolean known)
	{
		// Until an account's flips are loaded the ranks aren't known: a theme a rank unlocks keeps
		// what is shown. A code's theme, or the default, doesn't need them
		if (!known && chosenTheme.needsRanks()) return;
		boolean unlocked = chosenTheme.byCode ? codeUnlocked.contains(chosenTheme) : chosenTheme.unlockedBy(play, total);
		ProfitTheme next = unlocked ? chosenTheme : ProfitTheme.DEFAULT;
		themeNote.setVisible(!unlocked);
		if (!unlocked)
		{
			themeNote.setText(chosenTheme.byCode
					? "Enter its code under Theme Code in the settings"
					: "Reach " + chosenTheme.unlockRequirement() + " to unlock this theme");
		}
		if (next != shown)
		{
			shown = next;
			styleForTheme();
			repaint();
		}
		// Every time, as this panel may be new while the theme shown is not
		syncSnow();
		title.syncTimer();
	}

	long periodStart()
	{
		long now = System.currentTimeMillis();
		switch (period)
		{
			case SESSION:
				return tracker != null ? tracker.sessionStart() : Long.MAX_VALUE;
			case TODAY:
				return LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
			case WEEK:
				return now - TimeUnit.DAYS.toMillis(7);
			case MONTH:
				return now - TimeUnit.DAYS.toMillis(30);
			case CUSTOM:
				return customFrom.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
			default:
				return Long.MIN_VALUE;
		}
	}

	/**
	 * Whether the custom range starts at the left end of the timeline. The archive holds
	 * the oldest flips, older than any listed, so a range from the start includes it.
	 */
	boolean customFromStart(FlipTracker.Snapshot s)
	{
		if (period != Period.CUSTOM) return false;
		ZoneId zone = ZoneId.systemDefault();
		LocalDate first = LocalDate.now(zone).minusDays(ProfitTimeline.MIN_DAYS - 1);
		for (FlipTracker.Flip f : s.flips)
		{
			if (!f.matched() || f.sellTime <= 0) continue;
			LocalDate day = Instant.ofEpochMilli(f.sellTime).atZone(zone).toLocalDate();
			if (day.isBefore(first)) first = day;
		}
		return !customFrom.isAfter(first);
	}

	/** Whether the custom range runs the whole timeline, so it shows the same as All. */
	boolean customCoversAll(FlipTracker.Snapshot s)
	{
		rollCustomRange();
		return customFromStart(s) && (customEndsToday || !customTo.isBefore(LocalDate.now()));
	}

	/** A custom range that ended on today keeps ending on today, however long the tab stays open. */
	void rollCustomRange()
	{
		customTo = rolledEnd(customTo, customEndsToday, LocalDate.now());
	}

	/**
	 * Where a custom range ends: {@code today} for one that ended on today when it was set and
	 * now ends on an earlier day; otherwise where it was set to end.
	 */
	static LocalDate rolledEnd(LocalDate end, boolean endsToday, LocalDate today)
	{
		if (end == null || !endsToday || !end.isBefore(today)) return end;
		return today;
	}

	/** When the period ends: the day after a custom range, otherwise never. */
	private long periodEnd()
	{
		if (period == Period.CUSTOM) rollCustomRange();
		return period == Period.CUSTOM
				? customTo.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
				: Long.MAX_VALUE;
	}

	/**
	 * A character name as it can be typed: the game's non-breaking spaces as plain ones, runs of
	 * spaces as one, and none at either end. "" for null.
	 */
	static String cleanName(String name)
	{
		if (name == null) return "";
		return name.replace('\u00A0', ' ').replace('\u2007', ' ').replace('\u202F', ' ')
				.replaceAll("\\s+", " ").trim();
	}

	/** Whether what was typed is the name, cleaned up as above and in any case. */
	static boolean namesMatch(String typed, String name)
	{
		return cleanName(typed).equalsIgnoreCase(cleanName(name));
	}

	/**
	 * Clear the shown account's whole profit record in the market shown, after the player types
	 * its name (or WIPE for an account with no name saved) to confirm.
	 */
	private void wipeShownAccount()
	{
		if (tracker == null) return;
		long account = viewAccount != null ? viewAccount : currentAccount;
		if (account == -1 || account == FlipTracker.ALL_ACCOUNTS) return;
		// As read with the account list, so the disk isn't read here; shown as it can be typed
		String name = cleanName(cachedName(account));
		String needed = !name.isEmpty() ? name : "WIPE";
		String typed = JOptionPane.showInputDialog(this,
				"This deletes every flip, held item and archived total of "
						+ (!name.isEmpty() ? name : "this account") + " " + onMarket(market) + ".\n"
						+ "It can't be undone. Log that account out of any other RuneLite first.\n\n"
						+ "Type " + needed + " to confirm:",
				"Wipe profit record", JOptionPane.WARNING_MESSAGE);
		if (typed == null) return;
		if (!namesMatch(typed, needed))
		{
			JOptionPane.showMessageDialog(this, "That didn't match, so nothing was deleted.",
					"Wipe profit record", JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		Market m = market;
		edit(null, Collections.singletonList(account), tr -> tr.wipeAccount(account, m), () ->
		{
			flipPage = 0;
			flipItemFilter = null;
			itemsReturn = null;
		});
	}

	/** Whether the account has any completed flip at all, in any period. */
	static boolean anyCompleted(FlipTracker.Snapshot s)
	{
		if (s.archived.flips > 0) return true;
		for (FlipTracker.Flip f : s.flips)
		{
			if (f.matched()) return true;
		}
		return false;
	}

	/** The lowest sale price that gets back what an item cost, once tax is taken off. */
	static long breakEven(int itemId, long costEach)
	{
		return GeTax.priceForNet(itemId, costEach);
	}

	/**
	 * The price a sell offer for the item should get: the wiki's latest buy price, else its sell
	 * price. 0 when the prices in hand aren't for the market shown.
	 */
	long sellPrice(int itemId)
	{
		if (pricesMarket != market || !market.hasPrices()) return 0;
		Long price = latestHigh.get(itemId);
		if (price == null || price <= 0) price = latestLow.get(itemId);
		return price != null ? price : 0;
	}

	// ── Row building ─────────────────────────────────────────────────────────

	/**
	 * A card with the item's icon and quantity, its name and the headline figure, then two quieter
	 * lines; {@code lines} holds their left and right text in turn. The card's left edge takes the
	 * headline's colour. Clicking it opens {@code details} underneath, and clicking again closes them.
	 */
	JPanel makeRow(int itemId, int quantity, String itemName, JLabel headline, String[] lines,
				   String key, JPanel details)
	{
		return makeRow(itemId, quantity, itemName, headline, lines, key, details, null);
	}

	/** As above, with {@code tag} (if not null) in a small outlined label at the start of the last line. */
	JPanel makeRow(int itemId, int quantity, String itemName, JLabel headline, String[] lines,
				   String key, JPanel details, String tag)
	{
		return makeRow(itemId, itemName, headline, lines, key, details, tag, new StackIcon(quantity));
	}

	/** As above, with the item's icon drawn by {@code iconLbl}, such as one with a badge on its corner. */
	JPanel makeRow(int itemId, String itemName, JLabel headline, String[] lines,
				   String key, JPanel details, String tag, JLabel iconLbl)
	{
		Row row = new Row(headline.getForeground());
		JPanel summary = new JPanel(new BorderLayout(6, 0));
		summary.setOpaque(false);

		ImageIcon cached = imageCache.get(itemId);
		iconLbl.setIcon(cached != null ? cached : placeholderIcon);
		if (cached == null)
		{
			pendingIcons.watch(itemId, iconLbl);
			FlippingMastermindsPanel.loadIconAsync(itemId, ICON_SIZE,
					imageCache, loadingSet, itemManager, () -> pendingIcons.apply(imageCache));
		}
		summary.add(iconLbl, BorderLayout.WEST);

		// In the centre of a BorderLayout a label that doesn't fit is cut short with "..."
		// The name is in the regular weight so that the figure beside it is what stands out
		JLabel nameLabel = new JLabel(itemName);
		nameLabel.setFont(FontManager.getRunescapeFont());
		nameLabel.setForeground(Color.WHITE);
		nameLabel.setMinimumSize(new Dimension(0, 0));
		JPanel top = new JPanel(new BorderLayout(6, 0));
		top.setOpaque(false);
		top.add(nameLabel, BorderLayout.CENTER);
		top.add(headline, BorderLayout.EAST);

		if (lines.length < 2)
		{
			// Just the name (and a tag's symbol after it), with the figure under it at full width so
			// neither is cut short. At its right the one text given (if any) in the figure's colour
			JPanel figure = new FigureRow(headline, null, lines.length == 1 ? lines[0] : "", headline.getForeground());
			JPanel stack = new JPanel(new BorderLayout(0, 2));
			stack.setOpaque(false);
			stack.add(tag != null ? new NameLine(nameLabel, tagSymbol(tag)) : nameLabel, BorderLayout.NORTH);
			stack.add(figure, BorderLayout.CENTER);
			// Straight into the card: a wrapper that centres it would fall back to its smallest height
			// when a long name doesn't fit, and cut off the figure
			summary.add(stack, BorderLayout.CENTER);
			Chevron chevron = new Chevron(row);
			summary.add(chevron, BorderLayout.EAST);
			row.add(summary, BorderLayout.NORTH);
			return openable(row, chevron, details, key);
		}

		// Two lines under the name, or one when only two texts are given
		JPanel column = new JPanel(new GridLayout(lines.length / 2 + 1, 1, 0, 2));
		column.setOpaque(false);
		column.add(top);
		JPanel last = detailLine(lines[0], lines[1], INFO_COLOR);
		if (lines.length > 2)
		{
			column.add(last);
			last = detailLine(lines[2], lines[3], Color.GRAY);
		}
		if (tag != null)
		{
			JPanel left = new JPanel(new BorderLayout(4, 0));
			left.setOpaque(false);
			left.add(new Tag(tag, accent()), BorderLayout.WEST);
			left.add(((BorderLayout) last.getLayout()).getLayoutComponent(BorderLayout.CENTER), BorderLayout.CENTER);
			last.add(left, BorderLayout.CENTER);
		}
		column.add(last);
		summary.add(column, BorderLayout.CENTER);
		Chevron chevron = new Chevron(row);
		summary.add(chevron, BorderLayout.EAST);
		row.add(summary, BorderLayout.NORTH);
		return openable(row, chevron, details, key);
	}

	/** Open and close {@code details} under the card when it's clicked, and light it up under the mouse. */
	JPanel openable(Row row, Chevron chevron, JPanel details, String key)
	{
		boolean open = openRows.contains(key);
		// Its change is under way: nothing more until it's read back
		if (pendingCards.contains(key)) disablePills(details);
		details.setVisible(open);
		chevron.setOpen(open);
		row.add(details, BorderLayout.CENTER);

		row.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseReleased(MouseEvent e)
			{
				if (!row.contains(e.getPoint())) return;
				boolean nowOpen = !details.isVisible();
				if (nowOpen) openRows.add(key);
				else openRows.remove(key);
				details.setVisible(nowOpen);
				chevron.setOpen(nowOpen);
				row.revalidate();
				row.repaint();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				row.setHovered(true);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				// Moving onto a link inside the row also counts as leaving it.
				if (!row.contains(e.getPoint())) row.setHovered(false);
			}
		});
		return row;
	}

	/** A line above a group of rows: what the group is on the left, a figure for it on the right. */
	void addHeader(JLabel left, JLabel right)
	{
		JPanel wrap = new JPanel(new BorderLayout(6, 0));
		wrap.setBorder(BorderFactory.createEmptyBorder(6, 2, 4, 2));
		wrap.add(left, BorderLayout.WEST);
		wrap.add(right, BorderLayout.EAST);
		wrap.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		listPanel.add(wrap);
	}

	void addEmptyMessage(String text)
	{
		JPanel empty = new JPanel(new GridBagLayout());
		empty.setBorder(BorderFactory.createEmptyBorder(30, 10, 30, 10));
		// HTML with a fixed width lets longer messages wrap instead of running off the panel.
		JLabel emptyLabel = new JLabel("<html><div style='text-align:center;width:150px'>" + text + "</div></html>");
		emptyLabel.setForeground(Color.GRAY);
		empty.add(emptyLabel);
		listPanel.add(empty);
	}

	// ── Input and formatting ─────────────────────────────────────────────────

	/** Whether the item's name contains what's typed in the search box. */
	private boolean matchesSearch(int itemId)
	{
		return nameOf(itemId).toLowerCase(Locale.ROOT).contains(search);
	}

	String nameOf(int itemId)
	{
		ItemMeta im = meta != null ? meta.get(itemId) : null;
		return im != null ? im.name : "Item " + itemId;
	}

	// Kept here for the rest of the plugin, which formats as the Profit tab does

	/** See {@link ProfitFormat#gp}. */
	static String gp(long gp)
	{
		return ProfitFormat.gp(gp);
	}

	/** See {@link ProfitFormat#signedGp}. */
	static String signedGp(long gp)
	{
		return ProfitFormat.signedGp(gp);
	}

	/** See {@link ProfitFormat#percent}. */
	static String percent(long profit, long cost)
	{
		return ProfitFormat.percent(profit, cost);
	}

	/** See {@link ProfitFormat#formatPrice}. */
	static String formatPrice(long gp)
	{
		return ProfitFormat.formatPrice(gp);
	}

	/** See {@link ProfitFormat#formatDuration}. */
	static String formatDuration(long ms)
	{
		return ProfitFormat.formatDuration(ms);
	}
}
