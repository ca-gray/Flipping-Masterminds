package com.flippingmasterminds;

import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;
import net.runelite.client.util.QuantityFormatter;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.*;
import java.util.concurrent.*;

public class FlippingMastermindsPanel extends PluginPanel
{
	// ── Filter controls ───────────────────────────────────────────────────────
	private JComboBox<String> timeRangeDropdown;
	private JComboBox<String> performanceDropdown;
	private JTextField minPriceField;
	private JTextField maxPriceField;
	private JTextField minVolumeField;
	private JTextField minMarginField;
	/** Finds items by name; while it has text, or favourites are shown, the other filters step aside. */
	private JTextField searchField;
	private AnimatedButton favouritesToggle;
	private boolean favouritesOnly;
	/** Only the items in the GE slots right now, kept up to date as the slots change. */
	private AnimatedButton slotsToggle;
	private boolean slotsOnly;
	/** Items whose GE slots card is folded down to one line per offer; kept while RuneLite is open. */
	private final Set<Integer> collapsedCards = new HashSet<>();
	/** The items on the Market page shown, in order, for the GE search button. */
	private volatile List<Integer> pageItems = Collections.emptyList();
	private Set<Integer> slotItems = Collections.emptySet();
	/** Items starred on their cards, saved through {@link #saveFavourites}. */
	private final Set<Integer> favourites = new HashSet<>();
	private java.util.function.Consumer<Set<Integer>> saveFavourites = f -> {};
	/** Price history for the cards' graphs; fetched only when a graph is opened. */
	private PriceGraphs priceGraphs;
	private Market market = Market.OSRS;
	/**
	 * Cards showing their graph, by item, oldest opened first, with the graph shown (null while it
	 * loads). At most {@link PriceGraphs#MAX_KEPT}: opening another closes the oldest.
	 */
	private final LinkedHashMap<Integer, PriceGraphs.Series> openGraphs = new LinkedHashMap<>();
	/** The graph drawn for each open card now, to hand it its data when it arrives. */
	private final Map<Integer, PriceGraphView> graphViews = new HashMap<>();
	/** The span each open graph was fetched for: changing the time range above the list loads the matching one. */
	private final Map<Integer, PriceGraphs.Range> graphRanges = new HashMap<>();
	private Border defaultFieldBorder;
	private Border invalidFieldBorder;

	// ── Display toggles (driven by config, not checkboxes in the panel) ───────
	private boolean showIcons       = true;
	private boolean showChange      = true;
	private boolean showMargin      = true;
	private boolean showOfferPrices = true;
	private boolean showVolume      = true;
	private boolean showPrices      = true;
	private boolean showWikiLink    = true;

	// ── Header widgets ────────────────────────────────────────────────────────
	private JButton refreshButton;
	private JButton pauseButton;
	private static final Color PAUSE_RED  = new Color(214, 96, 96);
	private static final Color PLAY_GREEN = new Color(70, 160, 85);
	/** The Market list is held as it is: new prices wait in {@link #waitingMovers} until it resumes. */
	private boolean paused;
	/** Refresh was clicked, so the next prices are shown even while paused. */
	private boolean refreshClicked;
	/** The newest prices that arrived while paused, shown when it resumes; null if none came. */
	private Runnable waitingMovers;
	private JLabel  lastUpdatedLabel;

	// ── Scrollable item list ──────────────────────────────────────────────────
	private JScrollPane viewportScroll;

	// ── Pagination bar (fixed at bottom of panel) ─────────────────────────────
	private JPanel paginationPanel;
	private JLabel pageInfoLabel;

	// ── Pagination state ──────────────────────────────────────────────────────
	/** The items listed, in order, up to {@link #MAX_PAGES} pages of them; only the page shown is built. */
	private List<Row> resultRows = new ArrayList<>();
	private int currentPage = 0;

	// ── Data ──────────────────────────────────────────────────────────────────
	private Map<Integer, Long> baseline, day, week, month, year;
	private Map<Integer, ItemMeta> meta;
	private Map<Integer, Long> dayVolume    = Collections.emptyMap();
	private Map<Integer, Long> weekVolume   = Collections.emptyMap();
	private Map<Integer, Long> monthVolume  = Collections.emptyMap();
	private Map<Integer, Long> yearVolume   = Collections.emptyMap();
	/** Latest insta-buy and insta-sell prices, and when each last traded (epoch seconds). */
	private Map<Integer, Long> latestHigh   = Collections.emptyMap();
	private Map<Integer, Long> latestLow    = Collections.emptyMap();
	private Map<Integer, Long> highTime     = Collections.emptyMap();
	private Map<Integer, Long> lowTime      = Collections.emptyMap();

	// ── Image loading ─────────────────────────────────────────────────────────
	private final ConcurrentMap<Integer, ImageIcon> imageCache = new ConcurrentHashMap<>();
	private final Set<Integer> loadingSet = Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final ItemManager itemManager;
	private final ImageIcon placeholderIcon;
	private final ImageIcon wikiIcon;

	// ── Tab switching ────────────────────────────────────────────────────────
	private JPanel tabBar;
	private TabButton marketTabBtn;
	private TabButton alertsTabBtn;
	private TabButton buyLimitTabBtn;
	private TabButton profitTabBtn;
	private CardLayout cardLayout;
	private JPanel cardPanel;
	private PriceAlertPanel alertPanel;
	private BuyLimitPanel buyLimitPanel;
	private ProfitPanel profitPanel;
	/** Tab icons in tab order: the normal gold ones and their red Hardcore versions. */
	private final ImageIcon[] goldTabIcons;
	private final ImageIcon[] redTabIcons;
	private final JPanel hardcoreBanner;
	private final AnimatedButton whatsNewButton;
	private volatile Runnable onWhatsNewOpened;

	// ── Plugin callback ───────────────────────────────────────────────────────
	private Runnable onRefreshRequested;
	private Runnable onActivated;
	private volatile boolean panelOpen;

	// ── Tab state ────────────────────────────────────────────────────────────
	private String activeTab = "profit";

	// ── Constants ─────────────────────────────────────────────────────────────
	private static final int ITEMS_PER_PAGE = 20;
	/** How wide a folded GE slots card's offer line can be before its comparison goes on a line of its own. */
	private static final int FOLDED_LINE_WIDTH = 175;
	private static final int ICON_SIZE      = 32;
	private static final int TAB_ICON_SIZE  = 22;
	private static final int WIKI_ICON_SIZE = 16;
	private static final int NAME_LIMIT     = 20;
	private static final int MAX_PAGES      = 10;
	private static final int CARD_ARC       = 10;
	private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final DateTimeFormatter CLOCK_FMT = DateTimeFormatter.ofPattern("HH:mm");
	private static final int FILTER_DEBOUNCE_MS = 250;
	/** A margin is only worked out from prices that both traded within this long. */
	static final long MARGIN_MAX_AGE_S = 2 * 60 * 60L;
	/** The minimum margin when its field is left empty: no minimum. */
	private static final long NO_MINIMUM = Long.MIN_VALUE;

	// ── Sort choices ─────────────────────────────────────────────────────────
	private static final String TOP_PERFORMERS  = "Top Performers";
	private static final String UNDERPERFORMERS = "Underperformers";
	private static final String MARGIN          = "Highest Margin";
	private static final String MARGIN_PERCENT  = "Highest Margin %";
	private static final String LIMIT_PROFIT    = "Margin x Buy Limit";
	private static final String RECOMMENDED     = "Recommended";
	/** The player's own number for shuffling Recommended's top picks; see {@link Recommend}. */
	private long recommendSeed;

	private javax.swing.Timer filterDebounce;
	/** The time range being shown, for captions ("24h") and tooltips ("the last 24 hours"). */
	private String rangeShort = "24h";
	private String rangeLong = "the last 24 hours";

	// ── UI colours ───────────────────────────────────────────────────────────
	private static final Color BG_CARD       = ColorScheme.DARKER_GRAY_COLOR;
	private static final Color BORDER_SUBTLE = ColorScheme.DARK_GRAY_COLOR;
	private static final Color BTN_HOVER_BG  = ColorScheme.DARKER_GRAY_HOVER_COLOR;
	private static final Color BTN_PRESS_BG  = ColorScheme.MEDIUM_GRAY_COLOR;
	private static final int   BTN_ARC       = 6;
	private static final Color VALUE_COLOR   = new Color(220, 220, 220);
	private static final Color GAIN_COLOR    = new Color(90, 200, 110);
	private static final Color LOSS_COLOR    = new Color(225, 95, 80);

	// ─────────────────────────────────────────────────────────────────────────

	/**
	 * Pass {@code false} to the PluginPanel super-constructor so RuneLite does
	 * NOT wrap the entire panel in its own JScrollPane. This lets us control
	 * the layout precisely: fixed header at top, scrollable item list in the
	 * middle, fixed pagination bar at the bottom.
	 */
	public FlippingMastermindsPanel(ItemManager itemManager)
	{
		super(false);

		this.itemManager = itemManager;
		placeholderIcon = makePlaceholderIcon(ICON_SIZE, ICON_SIZE);
		wikiIcon = loadIcon("/oswiki_logo.png", WIKI_ICON_SIZE);

		setLayout(new BorderLayout());

		// Top strip: social links + tab bar, always visible
		JPanel topStrip = new JPanel();
		topStrip.setLayout(new BoxLayout(topStrip, BoxLayout.Y_AXIS));
		topStrip.setOpaque(false);

		JPanel socialBar = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 4));
		socialBar.setOpaque(false);
		socialBar.add(createIconHoverButton("/discord_logo.png",
				"https://discord.gg/VnsS2PP4Vt", "Join our Discord!"));
		socialBar.add(createIconHoverButton("/github_logo.png",
				"https://github.com/ca-gray/Flipping-Masterminds", "View on GitHub!"));
		socialBar.add(createIconHoverButton("/oswiki_logo.png",
				"https://prices.runescape.wiki/osrs/", "View Wiki Prices!"));
		whatsNewButton = new AnimatedButton();
		whatsNewButton.setIcon(WhatsNew.icon(false));
		whatsNewButton.setToolTipText("What's new");
		styleIconButton(whatsNewButton);
		whatsNewButton.addActionListener(ev ->
		{
			setWhatsNewUnread(false);
			Runnable opened = onWhatsNewOpened;
			if (opened != null) opened.run();
			WhatsNew.show(this);
		});
		socialBar.add(whatsNewButton);
		topStrip.add(socialBar);

		tabBar = new JPanel(new GridLayout(1, 4, 6, 0));
		tabBar.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));
		tabBar.setOpaque(false);
		goldTabIcons = new ImageIcon[]{
				loadIcon("/market_logo.png", TAB_ICON_SIZE),
				loadIcon("/tracking_logo.png", TAB_ICON_SIZE),
				loadIcon("/buylimit_logo.png", TAB_ICON_SIZE),
				loadIcon("/profit_logo.png", TAB_ICON_SIZE),
		};
		redTabIcons = new ImageIcon[goldTabIcons.length];
		for (int i = 0; i < goldTabIcons.length; i++) redTabIcons[i] = redVersion(goldTabIcons[i]);
		marketTabBtn   = new TabButton(goldTabIcons[0], "Market");
		alertsTabBtn   = new TabButton(goldTabIcons[1], "Alerts");
		buyLimitTabBtn = new TabButton(goldTabIcons[2], "Buy Limits");
		profitTabBtn   = new TabButton(goldTabIcons[3], "Profit");
		profitTabBtn.setTabActive(true);
		marketTabBtn.addActionListener(e -> switchTab("market"));
		alertsTabBtn.addActionListener(e -> switchTab("alerts"));
		buyLimitTabBtn.addActionListener(e -> switchTab("buylimits"));
		profitTabBtn.addActionListener(e -> switchTab("profit"));
		tabBar.add(profitTabBtn);
		tabBar.add(marketTabBtn);
		tabBar.add(alertsTabBtn);
		tabBar.add(buyLimitTabBtn);
		topStrip.add(tabBar);

		JLabel hardcoreLabel = new JLabel("Hardcore world prices");
		hardcoreLabel.setFont(FontManager.getRunescapeSmallFont());
		hardcoreLabel.setForeground(new Color(225, 95, 80));
		hardcoreLabel.setToolTipText("Change this under Game Mode in the plugin settings");
		hardcoreBanner = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 2));
		hardcoreBanner.setOpaque(false);
		hardcoreBanner.add(hardcoreLabel);
		hardcoreBanner.setVisible(false);
		topStrip.add(hardcoreBanner);

		add(topStrip, BorderLayout.NORTH);

		// Market view
		JPanel marketView = new JPanel(new BorderLayout());
		marketView.add(createHeaderPanel(),     BorderLayout.NORTH);
		marketView.add(createBodyPanel(),       BorderLayout.CENTER);
		marketView.add(createPaginationPanel(), BorderLayout.SOUTH);

		// Alerts view
		alertPanel = new PriceAlertPanel(imageCache, loadingSet, itemManager, placeholderIcon);

		// Buy limits view
		buyLimitPanel = new BuyLimitPanel(imageCache, loadingSet, itemManager, placeholderIcon);

		// Profit view
		profitPanel = new ProfitPanel(imageCache, loadingSet, itemManager, placeholderIcon);

		// Card layout to switch between them; the first added shows first
		cardLayout = new CardLayout();
		cardPanel = new JPanel(cardLayout);
		cardPanel.add(profitPanel, "profit");
		cardPanel.add(marketView, "market");
		cardPanel.add(alertPanel, "alerts");
		cardPanel.add(buyLimitPanel, "buylimits");

		add(cardPanel, BorderLayout.CENTER);

		attachFilterListeners();
	}

	/** A square icon from the plugin's resources, or null if it can't be loaded. */
	private ImageIcon loadIcon(String resourcePath, int size)
	{
		try
		{
			BufferedImage raw = ImageUtil.loadImageResource(getClass(), resourcePath);
			return new ImageIcon(ImageUtil.resizeImage(raw, size, size));
		}
		catch (Exception e)
		{
			return null;
		}
	}

	private static ImageIcon redVersion(ImageIcon icon)
	{
		if (icon == null || !(icon.getImage() instanceof BufferedImage)) return icon;
		return new ImageIcon(IconTint.goldToRed((BufferedImage) icon.getImage()));
	}

	/** Show which market's prices are in use: red tab icons and a banner for Hardcore worlds. */
	public void setMarket(Market market)
	{
		// The price market is always one with wiki prices; nothing is shown for any other
		if (market == null || !market.hasPrices()) return;
		boolean changed = market != this.market;
		if (changed)
		{
			// Another market's prices: its graphs would be the wrong ones
			openGraphs.clear();
			graphViews.clear();
			graphRanges.clear();
		}
		this.market = market;
		if (changed) showLoadingMarket();
		boolean hardcore = market == Market.HARDCORE;
		ImageIcon[] icons = hardcore ? redTabIcons : goldTabIcons;
		marketTabBtn.setIcon(icons[0]);
		alertsTabBtn.setIcon(icons[1]);
		buyLimitTabBtn.setIcon(icons[2]);
		profitTabBtn.setIcon(icons[3]);
		hardcoreBanner.setVisible(hardcore);
		alertPanel.setMarket(market);
		// The Profit tab follows the world's market, which the plugin gives it itself
		revalidate();
		repaint();
	}

	/**
	 * Drop the old market's prices and say the new one's are loading. With no item names held,
	 * the new market's first prices are shown even while the list is paused.
	 */
	private void showLoadingMarket()
	{
		baseline = day = week = month = year = null;
		meta = null;
		dayVolume = weekVolume = monthVolume = yearVolume = Collections.emptyMap();
		latestHigh = latestLow = highTime = lowTime = Collections.emptyMap();
		resultRows = new ArrayList<>();
		waitingMovers = null;
		currentPage = 0;

		JPanel loading = new JPanel(new GridBagLayout());
		loading.add(new JLabel(market == Market.HARDCORE ? "Loading Hardcore world prices..." : "Loading prices..."));
		viewportScroll.setViewportView(loading);
		pageInfoLabel.setText("Page 0 / 0");
		lastUpdatedLabel.setText("Loading...");
		lastUpdatedLabel.setForeground(Color.GRAY);
		paginationPanel.revalidate();
		paginationPanel.repaint();
	}

	private void switchTab(String tab)
	{
		activeTab = tab;
		cardLayout.show(cardPanel, tab);
		marketTabBtn.setTabActive("market".equals(tab));
		alertsTabBtn.setTabActive("alerts".equals(tab));
		buyLimitTabBtn.setTabActive("buylimits".equals(tab));
		profitTabBtn.setTabActive("profit".equals(tab));
		if ("alerts".equals(tab)) alertsTabBtn.setNotification(false);
	}

	/** Puts a dot on a tab that isn't open. Only the Alerts tab gets one. */
	public void notifyTab(String tab)
	{
		if ("alerts".equals(tab) && !"alerts".equals(activeTab))
		{
			alertsTabBtn.setNotification(true);
		}
	}

	public PriceAlertPanel getAlertPanel()
	{
		return alertPanel;
	}

	public BuyLimitPanel getBuyLimitPanel()
	{
		return buyLimitPanel;
	}

	public ProfitPanel getProfitPanel()
	{
		return profitPanel;
	}

	// ── Public API ────────────────────────────────────────────────────────────

	public void refreshButtonReset()
	{
		refreshClicked = false;
		refreshButton.setEnabled(true);
		refreshButton.setText("Refresh");
		lastUpdatedLabel.setText("Fetch failed");
		lastUpdatedLabel.setForeground(new Color(220, 50, 50));
	}

	public void setOnRefreshRequested(Runnable callback)
	{
		this.onRefreshRequested = callback;
	}

	/** Called when the panel is opened in the sidebar. */
	public void setOnActivated(Runnable callback)
	{
		this.onActivated = callback;
	}

	/** The search before an offer setup filled it with the offer's item; null while none is shown. */
	private String searchBeforeOffer;
	/** What the offer setup put in the search box. */
	private String offerSearch;

	/**
	 * Show the item an offer is being set up for, by searching for it, while the Market tab is
	 * open and not filtered to favourites or GE slots. With null, when the setup ends, put the
	 * search back as it was, unless the player has changed it since.
	 */
	public void showOfferItem(Integer itemId)
	{
		if (itemId == null)
		{
			if (offerSearch != null && offerSearch.equals(searchField.getText())) searchField.setText(searchBeforeOffer);
			offerSearch = null;
			searchBeforeOffer = null;
			return;
		}
		ItemMeta im = meta != null ? meta.get(itemId) : null;
		if (im == null || !panelOpen || !"market".equals(activeTab) || favouritesOnly || slotsOnly) return;
		// Another item while still setting up: the search to go back to stays the first one
		if (offerSearch == null || !offerSearch.equals(searchField.getText())) searchBeforeOffer = searchField.getText();
		offerSearch = im.name;
		searchField.setText(im.name);
	}

	/** Whether the panel is currently open in the sidebar. */
	public boolean isPanelOpen()
	{
		return panelOpen;
	}

	@Override
	public void onActivate()
	{
		panelOpen = true;
		if (onActivated != null) onActivated.run();
	}

	@Override
	public void onDeactivate()
	{
		panelOpen = false;
	}

	/** Where the cards' graphs come from. */
	public void setPriceGraphs(PriceGraphs priceGraphs)
	{
		this.priceGraphs = priceGraphs;
	}

	/** The starred items, and how to save them when they change. */
	public void setFavourites(Set<Integer> saved, java.util.function.Consumer<Set<Integer>> save)
	{
		favourites.clear();
		favourites.addAll(saved);
		saveFavourites = save;
	}

	/** The items in the GE slots right now; the slots filter follows them. */
	/** Each GE slot's offer, by item, for the GE slots list's cards. */
	private Map<Integer, List<SlotOffer>> slotOffers = Collections.emptyMap();

	/** What each GE slot's offer is, shown under its item's card while the GE slots list is on. */
	public void setSlotOffers(List<SlotOffer> offers)
	{
		Map<Integer, List<SlotOffer>> byItem = new HashMap<>();
		for (SlotOffer o : offers)
		{
			byItem.computeIfAbsent(o.itemId, k -> new ArrayList<>()).add(o);
		}
		slotOffers = byItem;
		if (slotsOnly && baseline != null && meta != null) rebuildResults(true);
	}

	public void setSlotItems(Set<Integer> items)
	{
		if (items.equals(slotItems)) return;
		slotItems = items;
		if (slotsOnly && baseline != null && meta != null) rebuildResults(true);
	}

	/** Take what the item rows show from the settings. */
	public void applyConfig(FlippingMastermindsConfig config)
	{
		showIcons       = config.showIcons();
		showChange      = config.showChange();
		showMargin      = config.showMargin();
		showOfferPrices = config.showOfferPrices();
		showVolume      = config.showVolume();
		showPrices      = config.showPrices();
		showWikiLink    = config.showWikiLink();
		if (baseline != null && meta != null)
		{
			rebuildResults(true);
		}
	}

	// ── Panel builders ────────────────────────────────────────────────────────

	private JPanel createHeaderPanel()
	{
		JPanel headerPanel = new JPanel();
		headerPanel.setLayout(new BoxLayout(headerPanel, BoxLayout.Y_AXIS));

		// Search by name, with the favourites filter beside it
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
		searchField.setToolTipText("Find items by name. While searching, the filters below are ignored");
		// A small x inside the box on the right, shown while something is typed, that clears it
		JLabel clearSearch = new JLabel("×");
		clearSearch.setForeground(Color.GRAY);
		// The bold RuneScape font at its own size, unsmoothed: any other size blurs its pixels
		clearSearch.setFont(FontManager.getRunescapeBoldFont());
		clearSearch.putClientProperty(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
		clearSearch.setHorizontalAlignment(SwingConstants.CENTER);
		clearSearch.setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
		clearSearch.setToolTipText("Clear the search");
		clearSearch.setVisible(false);
		clearSearch.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				searchField.setText("");
				searchField.requestFocusInWindow();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				clearSearch.setForeground(Color.WHITE);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				clearSearch.setForeground(Color.GRAY);
			}
		});
		// Room on the right of the box's own border, so typed text stops before the x
		int clearWidth = 14;
		Insets edge = searchField.getInsets();
		searchField.setBorder(BorderFactory.createCompoundBorder(searchField.getBorder(),
				BorderFactory.createEmptyBorder(0, 0, 0, clearWidth)));
		searchField.setLayout(null);
		searchField.add(clearSearch);
		searchField.addComponentListener(new java.awt.event.ComponentAdapter()
		{
			@Override
			public void componentResized(java.awt.event.ComponentEvent e)
			{
				clearSearch.setBounds(searchField.getWidth() - edge.right - clearWidth, 0, clearWidth, searchField.getHeight());
			}
		});
		addDocumentListener(searchField, () -> clearSearch.setVisible(!searchField.getText().isEmpty()));
		favouritesToggle = new AnimatedButton();
		favouritesToggle.setIcon(MarketIcons.STAR_OFF);
		favouritesToggle.setFocusPainted(false);
		favouritesToggle.setContentAreaFilled(false);
		favouritesToggle.setBorderPainted(false);
		favouritesToggle.setOpaque(false);
		favouritesToggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		favouritesToggle.setToolTipText("Show only your favourites (star items on their cards)");
		favouritesToggle.addActionListener(e ->
		{
			// One list filter at a time
			setListFilter(!favouritesOnly, false);
			rebuildResults();
		});
		slotsToggle = new AnimatedButton();
		slotsToggle.setFocusPainted(false);
		slotsToggle.setContentAreaFilled(false);
		slotsToggle.setBorderPainted(false);
		slotsToggle.setOpaque(false);
		slotsToggle.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		slotsToggle.addActionListener(e ->
		{
			setListFilter(false, !slotsOnly);
			rebuildResults();
		});
		setListFilter(false, false);
		JPanel toggles = new JPanel(new java.awt.GridLayout(1, 2, 2, 0));
		toggles.setOpaque(false);
		toggles.add(slotsToggle);
		toggles.add(favouritesToggle);
		JPanel searchRow = new JPanel(new BorderLayout(4, 0));
		searchRow.setBorder(BorderFactory.createEmptyBorder(5, 7, 0, 5));
		searchRow.add(searchField, BorderLayout.CENTER);
		searchRow.add(toggles, BorderLayout.EAST);
		headerPanel.add(searchRow);

		// Filter grid
		JPanel filterPanel = new JPanel(new GridBagLayout());
		filterPanel.setBorder(BorderFactory.createEmptyBorder(5, 5, 5, 5));

		// Label constraint: tight, no horizontal grow
		GridBagConstraints lbl = new GridBagConstraints();
		lbl.anchor  = GridBagConstraints.WEST;
		lbl.insets  = new Insets(2, 2, 2, 4);
		lbl.gridx   = 0;
		lbl.gridy   = 0;
		lbl.fill    = GridBagConstraints.NONE;
		lbl.weightx = 0.0;

		// Field constraint: fills remaining width
		GridBagConstraints fld = new GridBagConstraints();
		fld.anchor  = GridBagConstraints.WEST;
		fld.insets  = new Insets(2, 0, 2, 2);
		fld.gridx   = 1;
		fld.gridy   = 0;
		fld.fill    = GridBagConstraints.HORIZONTAL;
		fld.weightx = 1.0;

		// Row 0 – Time Range
		filterPanel.add(new JLabel("Range:"), lbl);
		timeRangeDropdown = new JComboBox<>(new String[]{"Day", "Week", "Month", "Year"});
		filterPanel.add(timeRangeDropdown, fld);

		// Row 1 – What to list first
		lbl.gridy++; fld.gridy++;
		filterPanel.add(new JLabel("Sort by:"), lbl);
		performanceDropdown = new JComboBox<>(new String[]{
				TOP_PERFORMERS, UNDERPERFORMERS, MARGIN, MARGIN_PERCENT, LIMIT_PROFIT, RECOMMENDED});
		performanceDropdown.setToolTipText("<html><b>Top / Underperformers:</b> biggest price moves over the time range"
				+ "<br><b>Highest Margin:</b> most profit per item, after GE tax"
				+ "<br><b>Highest Margin %:</b> most profit for the gp you put in"
				+ "<br><b>Margin x Buy Limit:</b> most profit from one 4-hour buy limit"
				+ "<br><b>Recommended:</b> margins worth 100K+ in one buy limit on items busy enough to fill them,"
				+ "<br>&nbsp;&nbsp;&nbsp;in your own order that changes every 4 hours. Only strong picks are listed</html>");
		filterPanel.add(performanceDropdown, fld);

		// Row 2 – Price range: lowest to highest
		lbl.gridy++; fld.gridy++;
		filterPanel.add(new JLabel("Price:"), lbl);
		minPriceField = new JTextField("50");
		minPriceField.setToolTipText("Lowest price, e.g. 50, 10k, 1.5m");
		maxPriceField = new JTextField();
		maxPriceField.setToolTipText("Highest price, e.g. 10k, 1.5m, 2b. Leave empty for no upper limit");
		// Same columns so the two share the width evenly
		minPriceField.setColumns(4);
		maxPriceField.setColumns(4);
		JPanel priceRange = new JPanel();
		priceRange.setLayout(new BoxLayout(priceRange, BoxLayout.X_AXIS));
		priceRange.add(minPriceField);
		JLabel to = new JLabel("to");
		to.setBorder(BorderFactory.createEmptyBorder(0, 5, 0, 5));
		priceRange.add(to);
		priceRange.add(maxPriceField);
		filterPanel.add(priceRange, fld);
		defaultFieldBorder = minPriceField.getBorder();
		invalidFieldBorder = invalidBorderFor(minPriceField);

		// Row 3 – Min volume over the range
		lbl.gridy++; fld.gridy++;
		filterPanel.add(new JLabel("Min volume:"), lbl);
		minVolumeField = new JTextField("100");
		minVolumeField.setToolTipText("Fewest items traded over the time range, e.g. 100, 5k");
		filterPanel.add(minVolumeField, fld);

		// Row 4 – Min margin after tax
		lbl.gridy++; fld.gridy++;
		filterPanel.add(new JLabel("Min margin:"), lbl);
		minMarginField = new JTextField();
		minMarginField.setToolTipText("Minimum profit per item after GE tax, e.g. 500, 10k. Leave empty for any");
		filterPanel.add(minMarginField, fld);

		headerPanel.add(filterPanel);

		// Refresh row
		JPanel refreshRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 8, 4));

		refreshButton = new JButton("Refresh");
		refreshButton.setToolTipText("Re-fetch latest GE price data");
		refreshButton.setFocusPainted(false);
		refreshButton.addActionListener(e -> {
			refreshButton.setEnabled(false);
			refreshButton.setText("Fetching…");
			refreshClicked = true;
			if (onRefreshRequested != null) onRefreshRequested.run();
		});
		refreshRow.add(refreshButton);

		pauseButton = new JButton();
		pauseButton.setFocusPainted(false);
		pauseButton.setPreferredSize(new Dimension(36, refreshButton.getPreferredSize().height));
		pauseButton.addActionListener(e -> setPaused(!paused));
		syncPauseButton();
		refreshRow.add(pauseButton);
		headerPanel.add(refreshRow);

		// On its own line, as "Paused, new prices at 12:34" doesn't fit beside both buttons
		JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 0));
		lastUpdatedLabel = new JLabel("Not yet loaded");
		lastUpdatedLabel.setForeground(Color.GRAY);
		lastUpdatedLabel.setFont(FontManager.getRunescapeSmallFont());
		statusRow.add(lastUpdatedLabel);
		headerPanel.add(statusRow);
		return headerPanel;
	}

	/**
	 * The CENTER region: a JScrollPane whose viewport holds the item list.
	 * Only this region scrolls; the header (NORTH) and pagination bar (SOUTH)
	 * stay fixed.
	 */
	private JScrollPane createBodyPanel()
	{
		viewportScroll = new JScrollPane();
		viewportScroll.setBorder(null);
		viewportScroll.setBackground(getBackground());
		viewportScroll.setHorizontalScrollBarPolicy(
				ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);

		JScrollBar vsb = viewportScroll.getVerticalScrollBar();
		vsb.setPreferredSize(new Dimension(8, 0));
		vsb.setUnitIncrement(16);

		return viewportScroll;
	}

	/**
	 * Fixed pagination bar in the SOUTH region.
	 * Always visible regardless of scroll position.
	 */
	private JPanel createPaginationPanel()
	{
		paginationPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 4));
		paginationPanel.setBorder(
				BorderFactory.createMatteBorder(1, 0, 0, 0, ColorScheme.DARKER_GRAY_HOVER_COLOR));

		JButton prev = new JButton("◀");
		prev.setFocusPainted(false);
		prev.setToolTipText("Previous page");
		prev.addActionListener(e -> showPage(currentPage - 1));
		paginationPanel.add(prev);

		pageInfoLabel = new JLabel("Page 0 / 0");
		paginationPanel.add(pageInfoLabel);

		JButton next = new JButton("▶");
		next.setFocusPainted(false);
		next.setToolTipText("Next page");
		next.addActionListener(e -> showPage(currentPage + 1));
		paginationPanel.add(next);

		return paginationPanel;
	}

	// ── Filter listeners ──────────────────────────────────────────────────────

	private void attachFilterListeners()
	{
		timeRangeDropdown  .addActionListener(e -> refreshWithFilters());
		performanceDropdown.addActionListener(e -> refreshWithFilters());
		// Text fields wait for a pause in typing before rebuilding the list.
		filterDebounce = new javax.swing.Timer(FILTER_DEBOUNCE_MS, e -> refreshWithFilters());
		filterDebounce.setRepeats(false);
		addDocumentListener(minPriceField,  filterDebounce::restart);
		addDocumentListener(maxPriceField,  filterDebounce::restart);
		addDocumentListener(minVolumeField, filterDebounce::restart);
		addDocumentListener(minMarginField, filterDebounce::restart);
		addDocumentListener(searchField,    filterDebounce::restart);
	}

	// ── Public data entry point ───────────────────────────────────────────────

	/**
	 * As below, for prices fetched for {@code forMarket}: ignored if the panel has switched to
	 * another market since, so a late reply can't show the wrong market's prices.
	 */
	public void updateMovers(
			Market forMarket,
			PriceDataFetcher.LatestPriceResult latest,
			Map<Integer, Long> day,
			Map<Integer, Long> week,
			Map<Integer, Long> month,
			Map<Integer, Long> year,
			Map<Integer, ItemMeta> meta,
			Map<Integer, Long> dayVolume,
			Map<Integer, Long> weekVolume,
			Map<Integer, Long> monthVolume,
			Map<Integer, Long> yearVolume)
	{
		if (forMarket != market) return;
		updateMovers(latest, day, week, month, year, meta, dayVolume, weekVolume, monthVolume, yearVolume);
	}

	private void updateMovers(
			PriceDataFetcher.LatestPriceResult latest,
			Map<Integer, Long> day,
			Map<Integer, Long> week,
			Map<Integer, Long> month,
			Map<Integer, Long> year,
			Map<Integer, ItemMeta> meta,
			Map<Integer, Long> dayVolume,
			Map<Integer, Long> weekVolume,
			Map<Integer, Long> monthVolume,
			Map<Integer, Long> yearVolume)
	{
		refreshButton.setEnabled(true);
		refreshButton.setText("Refresh");
		if (priceGraphs != null) priceGraphs.forgetStale();
		// The other tabs keep up while the Market list is paused
		alertPanel.updateMeta(meta);
		alertPanel.updatePrices(latest.baseline);
		buyLimitPanel.updateMeta(meta);
		profitPanel.updateMeta(meta);

		Runnable show = () -> showMovers(latest, day, week, month, year, meta,
				dayVolume, weekVolume, monthVolume, yearVolume);
		// The first prices always show, so a list paused before it loaded isn't left empty
		if (paused && !refreshClicked && this.meta != null)
		{
			waitingMovers = show;
			lastUpdatedLabel.setText("Paused, new prices at " + LocalTime.now().format(TIME_FMT));
			lastUpdatedLabel.setForeground(Color.GRAY);
			return;
		}
		refreshClicked = false;
		waitingMovers = null;
		show.run();
	}

	/** Hold the Market list as it is, or let it update again with the newest prices. */
	private void setPaused(boolean paused)
	{
		this.paused = paused;
		syncPauseButton();
		if (!paused && waitingMovers != null)
		{
			Runnable show = waitingMovers;
			waitingMovers = null;
			show.run();
		}
	}

	private void syncPauseButton()
	{
		// Light red to pause, green to play again
		pauseButton.setIcon(paused ? MarketIcons.PLAY : MarketIcons.PAUSE);
		pauseButton.setBackground(paused ? PLAY_GREEN : PAUSE_RED);
		pauseButton.setToolTipText(paused
				? "Resume: let the list update with the latest prices again"
				: "Pause: stop the list updating every minute. Prices are still fetched for alerts, and Refresh still updates it once");
	}

	/** Put a fetch's prices into the Market list. */
	private void showMovers(
			PriceDataFetcher.LatestPriceResult latest,
			Map<Integer, Long> day,
			Map<Integer, Long> week,
			Map<Integer, Long> month,
			Map<Integer, Long> year,
			Map<Integer, ItemMeta> meta,
			Map<Integer, Long> dayVolume,
			Map<Integer, Long> weekVolume,
			Map<Integer, Long> monthVolume,
			Map<Integer, Long> yearVolume)
	{
		this.baseline    = latest.baseline;
		this.latestHigh  = latest.high;
		this.latestLow   = latest.low;
		this.highTime    = latest.highTime;
		this.lowTime     = latest.lowTime;
		this.day         = day;
		this.week        = week;
		this.month       = month;
		this.year        = year;
		this.meta        = meta;
		this.dayVolume   = dayVolume   != null ? dayVolume   : Collections.emptyMap();
		this.weekVolume  = weekVolume  != null ? weekVolume  : Collections.emptyMap();
		this.monthVolume = monthVolume != null ? monthVolume : Collections.emptyMap();
		this.yearVolume  = yearVolume  != null ? yearVolume  : Collections.emptyMap();

		lastUpdatedLabel.setText((paused ? "Paused, updated " : "Updated ") + LocalTime.now().format(TIME_FMT));
		lastUpdatedLabel.setForeground(Color.GRAY);

		// New prices for the same list: stay on the page and place being looked at
		rebuildResults(true);
	}

	/** Show only favourites, only the GE slots' items, or (both false) everything. */
	private void setListFilter(boolean favourites, boolean slots)
	{
		favouritesOnly = favourites;
		slotsOnly = slots;
		favouritesToggle.setIcon(favouritesOnly ? MarketIcons.STAR_ON : MarketIcons.STAR_OFF);
		favouritesToggle.setToolTipText(favouritesOnly ? "Showing your favourites: click to show everything"
				: "Show only your favourites (star items on their cards)");
		slotsToggle.setIcon(slotsOnly ? MarketIcons.SLOTS_ON : MarketIcons.SLOTS_OFF);
		slotsToggle.setToolTipText(slotsOnly ? "Showing what's in your GE slots: click to show everything"
				: "Show only the items in your GE slots right now");
	}

	// ── Building / filtering results ──────────────────────────────────────────

	private void refreshWithFilters()
	{
		rebuildResults();
	}

	/** Rebuild the list from the first page, for a new filter, sort, search or time range. */
	private void rebuildResults()
	{
		rebuildResults(false);
	}

	/**
	 * @param keepPlace stay on the page shown (or the last one, if there are fewer now) and its
	 *                  scroll position, for new prices or a change that doesn't refilter the list
	 */
	private void rebuildResults(boolean keepPlace)
	{
		String timeRange = safeSelected(timeRangeDropdown,   "Day");
		String perf      = safeSelected(performanceDropdown, TOP_PERFORMERS);
		long   min       = parseFilter(minPriceField,  1L);
		long   max       = parseFilter(maxPriceField,  Long.MAX_VALUE);
		long   minVol    = parseFilter(minVolumeField, 0L);
		long   minMargin = parseFilter(minMarginField, NO_MINIMUM);

		// Mark what can't be used (not a number, or min above max) and leave the list as it is.
		boolean badRange  = min >= 0 && max >= 0 && min > max;
		boolean badMargin = minMargin == -1;
		markInvalid(minPriceField,  min < 0 || badRange);
		markInvalid(maxPriceField,  max < 0 || badRange);
		markInvalid(minVolumeField, minVol < 0);
		markInvalid(minMarginField, badMargin);
		if (min < 0 || max < 0 || minVol < 0 || badRange || badMargin)
		{
			// With nothing listed yet (e.g. after a market change), say why instead of still loading
			if (baseline != null && meta != null && resultRows.isEmpty()) showMessage("Fix the highlighted filter to see prices.");
			return;
		}

		if (baseline == null || meta == null) return;

		Map<Integer, Long> snapshot;
		Map<Integer, Long> volumeMap;
		switch (timeRange)
		{
			case "Week":  snapshot = week;  volumeMap = weekVolume;  rangeShort = "7d";  rangeLong = "the last 7 days";   break;
			case "Month": snapshot = month; volumeMap = monthVolume; rangeShort = "30d"; rangeLong = "the last 30 days";  break;
			case "Year":  snapshot = year;  volumeMap = yearVolume;  rangeShort = "1y";  rangeLong = "the last year";     break;
			default:      snapshot = day;   volumeMap = dayVolume;   rangeShort = "24h"; rangeLong = "the last 24 hours"; break;
		}
		if (snapshot  == null) snapshot  = Collections.emptyMap();
		if (volumeMap == null) volumeMap = Collections.emptyMap();

		boolean byMargin = isMarginSort(perf);
		boolean recommended = perf.equals(RECOMMENDED);
		Map<Integer, Long> daySnapshot = day != null ? day : Collections.<Integer, Long>emptyMap();
		long nowSec = System.currentTimeMillis() / 1000;
		String query = searchField.getText().trim().toLowerCase(Locale.ROOT);
		// Looking for particular items: show every one that matches, not only those the filters let through
		boolean picking = !query.isEmpty() || favouritesOnly || slotsOnly;
		List<Row> rows = new ArrayList<>();
		for (Map.Entry<Integer, Long> e : baseline.entrySet())
		{
			int  id        = e.getKey();
			long curPrice = e.getValue();
			long snapPrice  = snapshot.getOrDefault(id, -1L);

			if (curPrice <= 0) continue;
			ItemMeta im = meta.get(id);
			if (im == null) continue;
			if (favouritesOnly && !favourites.contains(id)) continue;
			if (slotsOnly && !slotItems.contains(id)) continue;
			if (!query.isEmpty() && (im.name == null || !im.name.toLowerCase(Locale.ROOT).contains(query))) continue;

			// Filter on current (baseline) price, NOT the historical snapshot price.
			// This keeps the item list consistent when switching time ranges —
			// only the % change column varies, never which items are shown.
			if (!picking && (curPrice < min || curPrice > max)) continue;

			long volume = volumeMap.getOrDefault(id, 0L);
			if (!picking && volume < minVol) continue;

			long buy  = latestLow.getOrDefault(id, 0L);
			long sell = latestHigh.getOrDefault(id, 0L);
			Long margin = marginOf(id, buy, sell, lowTime.get(id), highTime.get(id), nowSec);
			if (!picking && minMargin != NO_MINIMUM && (margin == null || margin < minMargin)) continue;

			boolean hasChange = snapPrice > 0;
			double changePct = hasChange ? ((double)(curPrice - snapPrice) / snapPrice) * 100.0 : 0;
			long   changeAbs = hasChange ? curPrice - snapPrice : 0;

			double pick = 0;
			if (recommended)
			{
				long dayAgo = daySnapshot.getOrDefault(id, -1L);
				double dayMove = dayAgo > 0 ? (curPrice - dayAgo) * 100.0 / dayAgo : 0;
				pick = Recommend.score(buy, margin, lowTime.get(id), highTime.get(id),
						dayVolume.getOrDefault(id, 0L), im.limit, dayMove, nowSec);
			}

			if (picking)
			{
				// Shown whatever its margin or move; the sort still orders them
			}
			else if (recommended)
			{
				// Only items that pass every check; there may be none
				if (pick <= 0) continue;
			}
			else if (byMargin)
			{
				// Listed by margin, only items that make something after tax are worth showing
				if (margin == null || margin <= 0) continue;
			}
			else
			{
				if (!hasChange) continue;
				if (perf.equals(TOP_PERFORMERS)  && !(changePct > 0.0)) continue;
				if (perf.equals(UNDERPERFORMERS) && !(changePct < 0.0)) continue;
			}

			Row row = new Row(id, im.name, truncateName(im.name),
					changePct, changeAbs, volume, snapPrice, curPrice, margin, buy, sell, im.limit,
					lowTime.get(id), highTime.get(id), dayVolume.getOrDefault(id, 0L));
			row.pick = pick;
			rows.add(row);
		}

		if (recommended) rankPicks(rows, picking);

		rows.sort(rowOrder(perf));
		int most = ITEMS_PER_PAGE * MAX_PAGES;
		resultRows = rows.size() > most ? new ArrayList<>(rows.subList(0, most)) : rows;
		if (keepPlace)
		{
			showPage(Math.max(0, Math.min(currentPage, pageCount() - 1)),
					viewportScroll.getVerticalScrollBar().getValue());
		}
		else
		{
			showPage(0);
		}
	}

	/** One page of the list, built when it is shown. */
	private JPanel buildPage(int pageIndex)
	{
		JPanel page = new JPanel();
		page.setLayout(new BoxLayout(page, BoxLayout.Y_AXIS));
		page.setBackground(getBackground());
		int start = pageIndex * ITEMS_PER_PAGE;
		int end = Math.min(start + ITEMS_PER_PAGE, resultRows.size());
		List<Integer> ids = new ArrayList<>();
		for (int j = start; j < end; j++)
		{
			if (j > start) page.add(Box.createVerticalStrut(4));
			page.add(makeRowPanel(resultRows.get(j)));
			ids.add(resultRows.get(j).id);
		}
		pageItems = Collections.unmodifiableList(ids);
		return page;
	}

	private int pageCount()
	{
		return (resultRows.size() + ITEMS_PER_PAGE - 1) / ITEMS_PER_PAGE;
	}

	// ── Row panel builder ─────────────────────────────────────────────────────

	/**
	 * One item: its name, price and change at the top, then the figures chosen in the settings
	 * in a grid underneath. The first row of the grid is buy, sell and the margin between them;
	 * the second when the buy and sell prices last traded, coloured by how fresh they are for
	 * the item, and the volume.
	 */
	private JPanel makeRowPanel(Row r)
	{
		JPanel card = new JPanel(new BorderLayout(0, 6))
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				g2.setColor(BG_CARD);
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), CARD_ARC, CARD_ARC);
				g2.setColor(BORDER_SUBTLE);
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, CARD_ARC, CARD_ARC);
				g2.dispose();
			}
		};
		card.setOpaque(false);
		card.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JPanel header = new JPanel(new BorderLayout(8, 0));
		header.setOpaque(false);

		// Item icon – name attribute lets refreshVisibleIcons find this label
		if (showIcons)
		{
			JLabel iconLabel = new JLabel();
			iconLabel.setName(String.valueOf(r.id));
			ImageIcon cached = imageCache.get(r.id);
			iconLabel.setIcon(cached != null ? cached : placeholderIcon);
			header.add(iconLabel, BorderLayout.WEST);
		}

		JPanel title = new JPanel();
		title.setLayout(new BoxLayout(title, BoxLayout.Y_AXIS));
		title.setOpaque(false);

		JLabel nameLabel = new JLabel(r.displayName);
		nameLabel.setFont(FontManager.getRunescapeBoldFont());
		nameLabel.setForeground(Color.WHITE);
		if (!r.displayName.equals(r.fullName)) nameLabel.setToolTipText(r.fullName);
		nameLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
		title.add(nameLabel);

		// Price now and how far it has moved over the range, each with a caption saying so
		JPanel priceLine = new JPanel(new GridLayout(1, 2, 6, 0));
		priceLine.setOpaque(false);
		priceLine.setAlignmentX(Component.LEFT_ALIGNMENT);
		priceLine.setBorder(BorderFactory.createEmptyBorder(2, 0, 0, 0));
		if (showPrices)
		{
			priceLine.add(stat("Price now", priceText(r.curPrice), VALUE_COLOR,
					QuantityFormatter.formatNumber(r.curPrice) + " gp, from the latest GE trades"));
		}
		if (showChange)
		{
			String caption = rangeShort + " change";
			priceLine.add(r.snapPrice > 0
					? stat(caption, changeText(r.changePct), signColor(r.changeAbs),
							"From " + priceText(r.snapPrice) + " to " + priceText(r.curPrice) + " over " + rangeLong)
					: placeholder(caption, "No price from " + rangeLong + " ago to compare"));
		}
		if (priceLine.getComponentCount() == 1) priceLine.add(blank());
		// In the GE slots list a card can fold down to its name and one line per offer
		List<SlotOffer> mine = slotsOnly ? slotOffers.get(r.id) : null;
		boolean foldable = mine != null && !mine.isEmpty();
		boolean folded = foldable && collapsedCards.contains(r.id);
		if (!folded && (showPrices || showChange)) title.add(priceLine);
		header.add(title, BorderLayout.CENTER);

		// The buttons run down the card's whole right side, beside the name as well as the figures
		JPanel content = new JPanel(new BorderLayout(0, 6));
		content.setOpaque(false);
		content.add(header, BorderLayout.NORTH);
		card.add(content, BorderLayout.CENTER);

		// Every figure turned on keeps its place; one that isn't known shows a dash, so each card
		// has the same shape. A figure turned off in the settings leaves its place empty.
		long nowSec = System.currentTimeMillis() / 1000;
		JPanel[] cells = {
				showOfferPrices ? price("Buy", r.buy, r.buyTime) : null,
				showOfferPrices ? price("Sell", r.sell, r.sellTime) : null,
				showMargin ? margin(r) : null,
				// Each time sits under the price it belongs to
				showOfferPrices ? tradeTime(r.buy > 0 ? r.buyTime : null, r, nowSec) : null,
				showOfferPrices ? tradeTime(r.sell > 0 ? r.sellTime : null, r, nowSec) : null,
				showVolume ? (r.volume > 0
						? stat("Volume", compact(r.volume), VALUE_COLOR,
								QuantityFormatter.formatNumber(r.volume) + " traded over " + rangeLong)
						: placeholder("Volume", "No trades over " + rangeLong)) : null,
		};
		JPanel stats = new JPanel(new GridLayout(0, 3, 6, 6));
		stats.setOpaque(false);
		for (int row = 0; row < cells.length; row += 3)
		{
			// A row with nothing turned on is left out
			if (cells[row] == null && cells[row + 1] == null && cells[row + 2] == null) continue;
			for (int i = row; i < row + 3; i++)
			{
				stats.add(cells[i] != null ? cells[i] : blank());
			}
		}
		stats.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER_SUBTLE),
				BorderFactory.createEmptyBorder(6, 0, 0, 0)));

		// The card's buttons, down its right side: wiki, favourite, graph
		JPanel buttons = new JPanel();
		buttons.setLayout(new BoxLayout(buttons, BoxLayout.Y_AXIS));
		buttons.setOpaque(false);
		buttons.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 0));
		if (folded)
		{
			// Folded: under the name, one line per offer across the card, and only the button to
			// open it again, so the card stays short
			JPanel lines = new JPanel();
			lines.setLayout(new BoxLayout(lines, BoxLayout.Y_AXIS));
			lines.setOpaque(false);
			Font small = FontManager.getRunescapeSmallFont();
			FontMetrics fm = getFontMetrics(small);
			for (SlotOffer o : mine)
			{
				String one = SlotOfferCard.summary(o, r.buy, r.sell);
				String compare = SlotOfferCard.compareShort(o, r.buy, r.sell);
				// Too wide for the card: the comparison goes on a line of its own
				boolean split = compare != null && fm.stringWidth(one.replaceAll("<[^>]+>", "")) > FOLDED_LINE_WIDTH;
				lines.add(foldedLine(split ? SlotOfferCard.summaryWithoutCompare(o) : one, small));
				if (split) lines.add(foldedLine(compare, small));
			}
			content.add(lines, BorderLayout.CENTER);
			buttons.add(foldButton(r, card, true));
			card.add(buttons, BorderLayout.EAST);
			return card;
		}
		if (showWikiLink) buttons.add(createWikiButton(r.id));
		AnimatedButton star = iconButton(favourites.contains(r.id) ? MarketIcons.STAR_ON : MarketIcons.STAR_OFF,
				favourites.contains(r.id) ? "Remove from favourites" : "Add to favourites");
		star.addActionListener(e -> toggleFavourite(r.id, star));
		buttons.add(star);
		boolean graphOpen = openGraphs.containsKey(r.id);
		AnimatedButton graph = iconButton(graphOpen ? MarketIcons.GRAPH_CLOSE : MarketIcons.GRAPH_OPEN,
				graphOpen ? "Back to the figures" : "Show a price graph");
		buttons.add(graph);
		if (foldable) buttons.add(foldButton(r, card, false));
		card.add(buttons, BorderLayout.EAST);

		JPanel body = new JPanel(new BorderLayout());
		body.setOpaque(false);
		content.add(body, BorderLayout.CENTER);
		// In the GE slots list: your own offers for the item, under the wiki figures
		if (foldable)
		{
			JPanel offersBox = new JPanel();
			offersBox.setLayout(new BoxLayout(offersBox, BoxLayout.Y_AXIS));
			offersBox.setOpaque(false);
			long nowMs = System.currentTimeMillis();
			for (SlotOffer o : mine)
			{
				offersBox.add(SlotOfferCard.build(o, r.buy, r.sell, r.dayVolume, r.limit, nowMs));
			}
			content.add(offersBox, BorderLayout.SOUTH);
		}
		showBody(r, body, stats, graphOpen);
		graph.addActionListener(e ->
		{
			boolean open = toggleGraph(r.id);
			graph.setIcon(open ? MarketIcons.GRAPH_CLOSE : MarketIcons.GRAPH_OPEN);
			graph.setToolTipText(open ? "Back to the figures" : "Show a price graph");
			showBody(r, body, stats, open);
		});
		return card;
	}

	private static JLabel foldedLine(String html, Font font)
	{
		JLabel line = new JLabel("<html>" + html + "</html>");
		line.setFont(font);
		line.setForeground(new Color(220, 220, 220));
		line.setAlignmentX(Component.LEFT_ALIGNMENT);
		return line;
	}

	/** The GE slots card's button to fold it to one line per offer, or open it out again. */
	private AnimatedButton foldButton(Row r, JPanel card, boolean folded)
	{
		AnimatedButton fold = iconButton(folded ? MarketIcons.EXPAND : MarketIcons.COLLAPSE,
				folded ? "Show everything" : "Fold down to one line per offer");
		fold.addActionListener(e ->
		{
			if (folded) collapsedCards.remove(r.id);
			else collapsedCards.add(r.id);
			// Only this card is made again, so the list keeps its place
			Container page = card.getParent();
			if (page == null) return;
			int at = page.getComponentZOrder(card);
			page.remove(card);
			page.add(makeRowPanel(r), at);
			page.revalidate();
			page.repaint();
			refreshVisibleIcons();
		});
		return fold;
	}

	/** A card's figures, or its graph in their place, starting to fetch the graph if it's needed. */
	private void showBody(Row r, JPanel body, JPanel stats, boolean graphOpen)
	{
		body.removeAll();
		if (graphOpen)
		{
			PriceGraphs.Range range = graphRange();
			PriceGraphView view = new PriceGraphView(range.lookback);
			view.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, BORDER_SUBTLE));
			graphViews.put(r.id, view);
			PriceGraphs.Series shown = openGraphs.get(r.id);
			// One gone out of date is fetched again, like one not fetched yet
			boolean fresh = shown != null && !shown.stale(System.currentTimeMillis() / 1000);
			if (fresh && graphRanges.get(r.id) == range) view.setSeries(shown);
			else loadGraph(r.id, range);
			JPanel pad = new JPanel(new BorderLayout());
			pad.setOpaque(false);
			pad.setBorder(BorderFactory.createEmptyBorder(6, 0, 0, 0));
			pad.add(view, BorderLayout.CENTER);
			body.add(pad, BorderLayout.CENTER);
		}
		else
		{
			graphViews.remove(r.id);
			if (stats.getComponentCount() > 0) body.add(stats, BorderLayout.CENTER);
		}
		body.revalidate();
		body.repaint();
	}

	/** The graph span matching the time range chosen above the list. */
	private PriceGraphs.Range graphRange()
	{
		switch (safeSelected(timeRangeDropdown, "Day"))
		{
			case "Week":  return PriceGraphs.Range.WEEK;
			case "Month": return PriceGraphs.Range.MONTH;
			case "Year":  return PriceGraphs.Range.YEAR;
			default:      return PriceGraphs.Range.DAY;
		}
	}

	/**
	 * Open or close an item's graph. Opening one past the limit closes the oldest open graph.
	 *
	 * @return whether it is open now
	 */
	private boolean toggleGraph(int itemId)
	{
		if (openGraphs.containsKey(itemId))
		{
			openGraphs.remove(itemId);
			graphRanges.remove(itemId);
			return false;
		}
		if (openGraphs.size() >= PriceGraphs.MAX_KEPT)
		{
			Integer oldest = openGraphs.keySet().iterator().next();
			openGraphs.remove(oldest);
			graphViews.remove(oldest);
			graphRanges.remove(oldest);
			// Its card goes back to its figures when the list is next drawn
		}
		openGraphs.put(itemId, null);
		return true;
	}

	/** Fetch a graph (only ever when one is opened) and hand it to its card if it's still open. */
	private void loadGraph(int itemId, PriceGraphs.Range range)
	{
		// What it showed before, kept if this fetch fails
		PriceGraphs.Series before = graphRanges.put(itemId, range) == range ? openGraphs.get(itemId) : null;
		if (priceGraphs == null)
		{
			PriceGraphView view = graphViews.get(itemId);
			if (view != null) view.setSeries(null);
			return;
		}
		Market forMarket = market;
		priceGraphs.load(forMarket, itemId, range, series ->
		{
			// Closed, or the time range or market changed, while it was on its way
			if (market != forMarket || !openGraphs.containsKey(itemId) || graphRanges.get(itemId) != range) return;
			// A failed fetch keeps the graph open, so its button still closes it: showing what it had
			// before if anything, and tried again when the card is next drawn
			if (series != null) openGraphs.put(itemId, series);
			PriceGraphs.Series shown = series != null ? series : before;
			PriceGraphView view = graphViews.get(itemId);
			if (view != null) view.setSeries(shown);
		});
	}

	private void toggleFavourite(int itemId, AnimatedButton star)
	{
		boolean now = !favourites.contains(itemId);
		if (now) favourites.add(itemId);
		else favourites.remove(itemId);
		star.setIcon(now ? MarketIcons.STAR_ON : MarketIcons.STAR_OFF);
		star.setToolTipText(now ? "Remove from favourites" : "Add to favourites");
		saveFavourites.accept(new HashSet<>(favourites));
		// Unstarred while only favourites are shown: it leaves the list
		if (favouritesOnly && !now) rebuildResults(true);
	}

	/** A small borderless button showing just an icon, lit under the mouse like the wiki button. */
	private AnimatedButton iconButton(ImageIcon icon, String tooltip)
	{
		AnimatedButton btn = new AnimatedButton();
		btn.setIcon(icon);
		btn.setToolTipText(tooltip);
		btn.setFocusPainted(false);
		btn.setContentAreaFilled(false);
		btn.setBorderPainted(false);
		btn.setOpaque(false);
		btn.setMargin(new Insets(1, 1, 1, 1));
		btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		btn.addMouseListener(new MouseAdapter()
		{
			@Override public void mouseEntered(MouseEvent e)  { btn.setBg(BTN_HOVER_BG); }
			@Override public void mouseExited(MouseEvent e)   { btn.setBg(null); }
			@Override public void mousePressed(MouseEvent e)  { btn.setBg(BTN_PRESS_BG); }
			@Override public void mouseReleased(MouseEvent e) { btn.setBg(BTN_HOVER_BG); }
		});
		return btn;
	}

	/** A small grey caption with its figure underneath. */
	private static JPanel stat(String caption, String value, Color color, String tip)
	{
		JPanel cell = new JPanel(new BorderLayout());
		cell.setOpaque(false);
		JLabel captionLabel = new JLabel(caption);
		captionLabel.setFont(FontManager.getRunescapeSmallFont());
		captionLabel.setForeground(Color.GRAY);
		cell.add(captionLabel, BorderLayout.NORTH);
		JLabel valueLabel = new JLabel(value);
		valueLabel.setForeground(color);
		cell.add(valueLabel, BorderLayout.CENTER);
		if (tip != null) cell.setToolTipText(tip);
		return cell;
	}

	/** A buy or sell price, or a dash if there isn't one. */
	private static JPanel price(String caption, long gp, Long epochSec)
	{
		return gp > 0 ? stat(caption, ProfitPanel.formatPrice(gp), VALUE_COLOR, exactTip(gp, epochSec))
				: placeholder(caption, "No " + caption.toLowerCase(Locale.ROOT) + " price yet");
	}

	/** The margin after tax, or a dash saying why it can't be worked out. */
	private static JPanel margin(Row r)
	{
		if (r.margin != null)
		{
			return stat("Margin", signed(r.margin), signColor(r.margin),
					"After " + QuantityFormatter.formatNumber(GeTax.perItem(r.id, r.sell)) + " gp GE tax");
		}
		return placeholder("Margin", r.buy > 0 && r.sell > 0
				? "Needs both prices to have traded in the last 2 hours"
				: "Needs both a buy and a sell price");
	}

	/** A caption over a grey dash, for a figure that isn't known. */
	private static JPanel placeholder(String caption, String why)
	{
		return stat(caption, "-", Color.GRAY, why);
	}

	/** "+19.1%", or "+5,049%" once the decimal stops mattering. */
	private static String changeText(double pct)
	{
		return Math.abs(pct) >= 1000 ? String.format(Locale.ROOT, "%+,.0f%%", pct)
				: String.format(Locale.ROOT, "%+.1f%%", pct);
	}

	/** When a price last traded, "18:52", coloured by how fresh that is for the item. */
	private static JPanel tradeTime(Long epochSec, Row r, long nowSec)
	{
		if (epochSec == null) return placeholder("Traded", "No trade time known");
		long age = Math.max(0, nowSec - epochSec);
		PriceAge.Freshness fresh = PriceAge.of(age, r.dayVolume, r.limit);
		long gap = PriceAge.expectedGap(r.dayVolume, r.limit);
		String ago = age < 60 ? "Under a minute ago" : ProfitPanel.formatDuration(age * 1000) + " ago";
		return stat("Traded", CLOCK_FMT.format(toLocal(epochSec)), fresh.color,
				ago + ", " + fresh.label + ": it usually trades every " + ProfitPanel.formatDuration(gap * 1000));
	}

	private static JPanel blank()
	{
		JPanel empty = new JPanel();
		empty.setOpaque(false);
		return empty;
	}

	/** "2,421,000 gp at 18:52:07": the exact price and when it last traded. */
	private static String exactTip(long gp, Long epochSec)
	{
		return QuantityFormatter.formatNumber(gp) + " gp"
				+ (epochSec == null ? "" : " at " + TIME_FMT.format(toLocal(epochSec)));
	}

	private static LocalTime toLocal(long epochSec)
	{
		return java.time.Instant.ofEpochSecond(epochSec).atZone(java.time.ZoneId.systemDefault()).toLocalTime();
	}

	/** A price with "gp" while it is written out in full: "262 gp", "2,520 gp", "2.41M". */
	private static String priceText(long gp)
	{
		String s = ProfitPanel.formatPrice(gp);
		return gp < 100_000 ? s + " gp" : s;
	}

	/** "44K", "1.4M": short, without a needless ".0". */
	private static String compact(long n)
	{
		return formatNumber(n).replaceAll("\\.0(?=[KMB]$)", "");
	}

	private static String signed(long n)
	{
		return (n > 0 ? "+" : "") + compact(n);
	}

	private static Color signColor(long n)
	{
		return n > 0 ? GAIN_COLOR : n < 0 ? LOSS_COLOR : VALUE_COLOR;
	}

	/**
	 * Put Recommended's picks in the player's own order, shuffled a little; items that aren't
	 * picks are dropped, or listed last while searching.
	 */
	private void rankPicks(List<Row> rows, boolean picking)
	{
		double[] scores = new double[rows.size()];
		int[] ids = new int[rows.size()];
		for (int i = 0; i < rows.size(); i++)
		{
			scores[i] = rows.get(i).pick;
			ids[i] = rows.get(i).id;
		}
		double[] order = Recommend.order(scores, ids, recommendSeed, System.currentTimeMillis());
		List<Row> kept = new ArrayList<>();
		for (int i = 0; i < rows.size(); i++)
		{
			rows.get(i).pick = order[i];
			if (order[i] > 0 || picking) kept.add(rows.get(i));
		}
		rows.clear();
		rows.addAll(kept);
	}

	/** The player's own number for Recommended's shuffle, made once and kept in their settings. */
	public void setRecommendSeed(long seed)
	{
		recommendSeed = seed;
	}

	private static boolean isMarginSort(String perf)
	{
		return perf.equals(MARGIN) || perf.equals(MARGIN_PERCENT) || perf.equals(LIMIT_PROFIT);
	}

	private static Comparator<Row> rowOrder(String perf)
	{
		switch (perf)
		{
			case UNDERPERFORMERS:
				return Comparator.comparingDouble(r -> r.changePct);
			case MARGIN:
				// Items with no margin (shown while searching) go last
				return Comparator.comparingLong((Row r) -> r.margin != null ? r.margin : Long.MIN_VALUE).reversed();
			case MARGIN_PERCENT:
				return Comparator.comparingDouble((Row r) -> r.margin != null ? r.marginPercent() : -Double.MAX_VALUE).reversed();
			case RECOMMENDED:
				// While searching, items that aren't picks go last, by margin
				return Comparator.comparingDouble((Row r) -> r.pick)
						.thenComparingLong(r -> r.margin != null ? r.margin : Long.MIN_VALUE).reversed();
			case LIMIT_PROFIT:
				// Items with no known buy limit go last, by margin
				return Comparator.comparingLong(Row::limitProfit)
						.thenComparingLong(r -> r.margin != null ? r.margin : Long.MIN_VALUE).reversed();
			default:
				return Comparator.comparingDouble((Row r) -> r.changePct).reversed();
		}
	}

	/**
	 * What one item makes bought at the latest insta-sell price and sold at the latest insta-buy
	 * price, after GE tax; null without both prices or if either last traded over
	 * {@link #MARGIN_MAX_AGE_S} ago. A missing trade time counts as recent.
	 */
	static Long marginOf(int itemId, long buy, long sell, Long buyTime, Long sellTime, long nowSec)
	{
		if (buy <= 0 || sell <= 0) return null;
		if (buyTime != null && nowSec - buyTime > MARGIN_MAX_AGE_S) return null;
		if (sellTime != null && nowSec - sellTime > MARGIN_MAX_AGE_S) return null;
		return GeTax.margin(itemId, buy, sell);
	}

	// ── Animated buttons ──────────────────────────────────────────────────────

	/**
	 * Shared button base: paints a rounded highlight behind the content on
	 * hover (darker on press), making interactivity visually clear.
	 */
	static class AnimatedButton extends JButton
	{
		private Color bgColor = null;

		void setBg(Color c) { bgColor = c; repaint(); }

		@Override
		protected void paintComponent(Graphics g)
		{
			if (bgColor != null)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
						RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setColor(bgColor);
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), BTN_ARC, BTN_ARC);
				g2.dispose();
			}
			super.paintComponent(g);
		}
	}

	static class TabButton extends JButton
	{
		private boolean tabActive = false;
		private boolean notification = false;
		private boolean hovered = false;

		private static final Color ACTIVE_BG       = ColorScheme.DARKER_GRAY_HOVER_COLOR;
		private static final Color HOVER_BG        = ColorScheme.DARK_GRAY_COLOR;
		private static final Color INACTIVE_BG     = ColorScheme.DARKER_GRAY_COLOR;
		private static final Color ACCENT           = new Color(90, 140, 220);
		private static final Color NOTIF_DOT       = new Color(240, 160, 40);
		private static final int TAB_ARC           = 10;

		TabButton(ImageIcon icon, String tooltip)
		{
			if (icon != null) setIcon(icon);
			setToolTipText(tooltip);
			setFocusPainted(false);
			setContentAreaFilled(false);
			setBorderPainted(false);
			setOpaque(false);
			setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			setPreferredSize(new Dimension(0, 36));

			addMouseListener(new MouseAdapter()
			{
				@Override public void mouseEntered(MouseEvent e) { hovered = true;  repaint(); }
				@Override public void mouseExited(MouseEvent e)  { hovered = false; repaint(); }
			});
		}

		void setTabActive(boolean active) { this.tabActive = active; repaint(); }
		void setNotification(boolean on)  { this.notification = on;  repaint(); }

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);

			int w = getWidth(), h = getHeight();

			if (tabActive)
				g2.setColor(ACTIVE_BG);
			else if (hovered)
				g2.setColor(HOVER_BG);
			else
				g2.setColor(INACTIVE_BG);

			g2.fillRoundRect(0, 0, w, h, TAB_ARC, TAB_ARC);

			if (tabActive)
			{
				g2.setColor(ACCENT);
				int lineW = w / 2;
				g2.fillRoundRect((w - lineW) / 2, h - 3, lineW, 3, 2, 2);
			}

			g2.dispose();
			super.paintComponent(g);

			if (notification && !tabActive)
			{
				Graphics2D g3 = (Graphics2D) g.create();
				g3.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g3.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				g3.setColor(NOTIF_DOT);
				int dotSize = 8;
				g3.fillOval(w - 14, 4, dotSize, dotSize);
				g3.dispose();
			}
		}
	}

	private AnimatedButton createWikiButton(int itemId)
	{
		AnimatedButton btn = new AnimatedButton();
		if (wikiIcon != null) btn.setIcon(wikiIcon);
		else btn.setText("Wiki");
		btn.setFocusPainted(false);
		btn.setContentAreaFilled(false);
		btn.setBorderPainted(false);
		btn.setOpaque(false);
		btn.setForeground(new Color(180, 180, 220));
		btn.setToolTipText("View on Wiki Prices");
		btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		btn.addMouseListener(new MouseAdapter()
		{
			@Override public void mouseEntered(MouseEvent e)  { btn.setBg(BTN_HOVER_BG); }
			@Override public void mouseExited(MouseEvent e)   { btn.setBg(null); }
			@Override public void mousePressed(MouseEvent e)  { btn.setBg(BTN_PRESS_BG); }
			@Override public void mouseReleased(MouseEvent e) { btn.setBg(BTN_HOVER_BG); }
		});
		btn.addActionListener(e -> LinkBrowser.browse(
				"https://prices.runescape.wiki/osrs/item/" + itemId));
		return btn;
	}

	private AnimatedButton createIconHoverButton(String resourcePath, String url, String tooltip)
	{
		AnimatedButton btn = new AnimatedButton();
		try
		{
			BufferedImage raw = ImageUtil.loadImageResource(getClass(), resourcePath);
			btn.setIcon(new ImageIcon(ImageUtil.resizeImage(raw, 24, 24)));
		}
		catch (Exception e)
		{
			btn.setText("?");
		}

		btn.setToolTipText(tooltip);
		styleIconButton(btn);
		btn.addActionListener(ev -> LinkBrowser.browse(url));
		return btn;
	}

	/** The look and hover of the icon buttons along the top. */
	private static void styleIconButton(AnimatedButton btn)
	{
		btn.setFocusPainted(false);
		btn.setContentAreaFilled(false);
		btn.setBorderPainted(false);
		btn.setOpaque(false);
		btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		btn.addMouseListener(new MouseAdapter()
		{
			@Override public void mouseEntered(MouseEvent e)  { btn.setBg(BTN_HOVER_BG); }
			@Override public void mouseExited(MouseEvent e)   { btn.setBg(null); }
			@Override public void mousePressed(MouseEvent e)  { btn.setBg(BTN_PRESS_BG); }
			@Override public void mouseReleased(MouseEvent e) { btn.setBg(BTN_HOVER_BG); }
		});
	}

	/** The items on the Market page shown, in order; empty when there are none. Any thread. */
	public List<Integer> pageItems()
	{
		return pageItems;
	}

	/** Put the red dot on the What's new scroll, or take it off. */
	public void setWhatsNewUnread(boolean unread)
	{
		whatsNewButton.setIcon(WhatsNew.icon(unread));
		whatsNewButton.setToolTipText(unread ? "What's new: something new since you last looked" : "What's new");
	}

	/** Told when the What's new window is opened, so it can be remembered as read. */
	public void setOnWhatsNewOpened(Runnable opened)
	{
		onWhatsNewOpened = opened;
	}

	// ── Image loading ─────────────────────────────────────────────────────────

	/** Load an item icon from the game cache via ItemManager, then run {@code onComplete} on the EDT. */
	static void loadIconAsync(int itemId, int size,
							  ConcurrentMap<Integer, ImageIcon> cache,
							  Set<Integer> loading,
							  ItemManager itemManager,
							  Runnable onComplete)
	{
		if (cache.containsKey(itemId) || !loading.add(itemId)) return;

		AsyncBufferedImage img = itemManager.getImage(itemId);
		img.onLoaded(() ->
		{
			cache.put(itemId, new ImageIcon(ImageUtil.resizeImage(img, size, size, true)));
			loading.remove(itemId);
			SwingUtilities.invokeLater(onComplete);
		});
	}

	private void scheduleImageLoad(int id)
	{
		loadIconAsync(id, ICON_SIZE, imageCache, loadingSet, itemManager, this::refreshVisibleIcons);
	}

	private void refreshVisibleIcons()
	{
		if (resultRows.isEmpty() || currentPage < 0 || currentPage >= pageCount()) return;

		Component view = viewportScroll.getViewport().getView();
		if (!(view instanceof JPanel)) return;

		JPanel wrapper = (JPanel) view;
		if (wrapper.getComponentCount() == 0 || !(wrapper.getComponent(0) instanceof JPanel)) return;

		refreshIcons((JPanel) wrapper.getComponent(0));
	}

	/** Fill in the item icons under {@code parent}, loading any not in the cache yet. */
	private void refreshIcons(Container parent)
	{
		for (Component c : parent.getComponents())
		{
			if (c instanceof JLabel && c.getName() != null)
			{
				try
				{
					int id = Integer.parseInt(c.getName());
					ImageIcon icon = imageCache.get(id);
					if (icon != null) ((JLabel) c).setIcon(icon);
					else scheduleImageLoad(id);
				}
				catch (NumberFormatException ignored) {}
			}
			else if (c instanceof Container)
			{
				refreshIcons((Container) c);
			}
		}
	}

	// ── Pagination ────────────────────────────────────────────────────────────

	private void showPage(int pageIndex)
	{
		showPage(pageIndex, 0);
	}

	/** A message in place of the list. */
	private void showMessage(String text)
	{
		JPanel panel = new JPanel(new GridBagLayout());
		panel.add(new JLabel(text));
		viewportScroll.setViewportView(panel);
		currentPage = 0;
		pageItems = Collections.emptyList();
		pageInfoLabel.setText("Page 0 / 0");
		paginationPanel.revalidate();
		paginationPanel.repaint();
	}

	/** What an empty list says: for a filter with nothing in it yet, how to fill it. */
	private String noResultsText()
	{
		boolean searching = searchField != null && !searchField.getText().trim().isEmpty();
		if (slotsOnly && !searching)
		{
			return "<b>Nothing in your GE slots</b><br><br>Place an offer at the Grand Exchange and its item "
					+ "shows here with the latest prices, until you collect it.";
		}
		if (favouritesOnly && favourites.isEmpty())
		{
			return "<b>No favourites yet</b><br><br>Click the star on an item's card to add it. Then turn on "
					+ "this filter to see just your favourites.";
		}
		if (!searching && RECOMMENDED.equals(safeSelected(performanceDropdown, TOP_PERFORMERS)))
		{
			return "<b>No strong picks right now</b><br><br>Nothing within your filters has a margin worth 100K "
					+ "in one buy limit on a busy enough market. Try a wider price range or a lower minimum volume.";
		}
		return "No results found.";
	}

	/** Show a page, scrolled down to {@code scrollTo}. */
	private void showPage(int pageIndex, int scrollTo)
	{
		final int totalPages = pageCount();

		if (totalPages == 0)
		{
			JPanel noResults = new JPanel(new GridBagLayout());
			noResults.add(new JLabel("<html><div style='text-align:center;width:150px'>" + noResultsText() + "</div></html>"));
			viewportScroll.setViewportView(noResults);
			currentPage = 0;
			pageItems = Collections.emptyList();
			pageInfoLabel.setText("Page 0 / 0");
		}
		else
		{
			if      (pageIndex < 0)            currentPage = totalPages - 1;
			else if (pageIndex >= totalPages)   currentPage = 0;
			else                                currentPage = pageIndex;

			// Wrap in a BorderLayout.NORTH so the list doesn't stretch vertically
			JPanel contentWrapper = new JPanel(new BorderLayout());
			contentWrapper.setBackground(getBackground());
			contentWrapper.add(buildPage(currentPage), BorderLayout.NORTH);
			viewportScroll.setViewportView(contentWrapper);

			pageInfoLabel.setText("Page " + (currentPage + 1) + " / " + totalPages);
		}

		paginationPanel.revalidate();
		paginationPanel.repaint();
		viewportScroll.revalidate();
		viewportScroll.repaint();

		if (totalPages > 0)
		{
			SwingUtilities.invokeLater(() ->
					viewportScroll.getVerticalScrollBar().setValue(scrollTo));
			refreshVisibleIcons();
		}
	}

	// ── Formatting ────────────────────────────────────────────────────────────

	/** "1.5M", "12.3K"; amounts under 1,000 are written out as "950 gp". */
	static String formatGp(long gp)
	{
		return Math.abs(gp) >= 1_000 ? formatNumber(gp) : gp + " gp";
	}

	/** Shorten to one decimal with a K / M / B suffix; numbers under 1,000 are left alone. */
	private static String formatNumber(long num)
	{
		double abs = Math.abs((double) num);
		if (abs >= 1_000_000_000) return String.format(Locale.ROOT, "%.1fB", num / 1_000_000_000.0);
		if (abs >= 1_000_000)     return String.format(Locale.ROOT, "%.1fM", num / 1_000_000.0);
		if (abs >= 1_000)         return String.format(Locale.ROOT, "%.1fK", num / 1_000.0);
		return String.valueOf(num);
	}

	// ── Utilities ─────────────────────────────────────────────────────────────

	/**
	 * Read a filter field: a plain number or shorthand such as 10k, 1.5m, 2b.
	 *
	 * @return the value, {@code fallback} if the field is empty, or -1 if it can't be read
	 */
	private static long parseFilter(JTextField field, long fallback)
	{
		String text = field.getText().trim();
		return text.isEmpty() ? fallback : PriceAlertPanel.parseShorthandPrice(text);
	}

	private void markInvalid(JTextField field, boolean invalid)
	{
		field.setBorder(invalid ? invalidFieldBorder : defaultFieldBorder);
	}

	/** A red outline the same size as the field's normal border, for input that can't be used. */
	static Border invalidBorderFor(JTextField field)
	{
		Insets d = field.getBorder().getBorderInsets(field);
		return BorderFactory.createCompoundBorder(
				BorderFactory.createLineBorder(new Color(220, 60, 60), 2),
				BorderFactory.createEmptyBorder(
						Math.max(0, d.top - 2), Math.max(0, d.left - 2),
						Math.max(0, d.bottom - 2), Math.max(0, d.right - 2)));
	}

	private static String safeSelected(JComboBox<String> cb, String fallback)
	{
		Object sel = cb.getSelectedItem();
		return sel == null ? fallback : sel.toString();
	}

	private static ImageIcon makePlaceholderIcon(int w, int h)
	{
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setColor(ColorScheme.MEDIUM_GRAY_COLOR);
		g.fillRect(0, 0, w, h);
		g.dispose();
		return new ImageIcon(img);
	}

	private static String truncateName(String name)
	{
		if (name == null) return "";
		if (name.length() <= NAME_LIMIT) return name;
		return name.substring(0, NAME_LIMIT) + "…";
	}

	private static void addDocumentListener(JTextField field, Runnable onChange)
	{
		field.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e)  { onChange.run(); }
			public void removeUpdate(DocumentEvent e)  { onChange.run(); }
			public void changedUpdate(DocumentEvent e) { onChange.run(); }
		});
	}

	// ── Row data class ────────────────────────────────────────────────────────

	private static class Row
	{
		final int    id;
		final String fullName;
		final String displayName;
		final double changePct;
		final long   changeAbs;
		final long   volume;
		final long   snapPrice;
		final long   curPrice;
		/** Profit per item after tax, or null when it can't be worked out. */
		final Long   margin;
		/** Latest insta-sell and insta-buy prices: where to buy and sell. */
		final long   buy;
		final long   sell;
		final int    limit;
		/** When the buy and sell prices last traded, in epoch seconds, or null if not known. */
		final Long   buyTime;
		final Long   sellTime;
		/** Items traded in the last 24 hours, whatever the time range: how busy the item is. */
		final long   dayVolume;
		/** Where Recommended lists it: its shuffled score, 0 if it isn't a pick. */
		double pick;

		Row(int id, String fullName, String displayName,
			double changePct, long changeAbs, long volume, long snapPrice, long curPrice,
			Long margin, long buy, long sell, int limit, Long buyTime, Long sellTime, long dayVolume)
		{
			this.dayVolume   = dayVolume;
			this.buyTime     = buyTime;
			this.sellTime    = sellTime;
			this.margin      = margin;
			this.buy         = buy;
			this.sell        = sell;
			this.limit       = limit;
			this.id          = id;
			this.fullName    = fullName;
			this.displayName = displayName;
			this.changePct   = changePct;
			this.changeAbs   = changeAbs;
			this.volume      = volume;
			this.snapPrice   = snapPrice;
			this.curPrice    = curPrice;
		}

		double marginPercent()
		{
			return margin != null && buy > 0 ? margin * 100.0 / buy : 0;
		}

		long limitProfit()
		{
			return margin != null ? margin * limit : 0;
		}
	}
}