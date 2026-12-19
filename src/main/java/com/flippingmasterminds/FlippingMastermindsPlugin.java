package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.inject.Provides;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ClientTick;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GrandExchangeOfferChanged;
import net.runelite.api.events.ScriptCallbackEvent;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.Notifier;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.SpriteManager;
import net.runelite.client.game.chatbox.ChatboxPanelManager;
import net.runelite.client.util.Filepath;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.QuantityFormatter;
import net.runelite.client.util.Text;
import okhttp3.OkHttpClient;

import javax.inject.Inject;
import javax.inject.Singleton;
import javax.swing.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@Slf4j
@PluginDescriptor(
		name = "Flipping Masterminds",
		description = "Profit tracking for your flips, market movers, price alerts, buy limit tracking and an extended, searchable GE trade history",
		tags = {"grand exchange", "prices", "flipping", "profit", "merching", "trade history", "buy limit", "alerts"},
		// Data folder: .runelite/plugin-data/flipping-masterminds. RuneLite moves the folder
		// older versions used (.runelite/flipping-masterminds) there on first use.
		internalName = "flipping-masterminds",
		legacyDataDirectory = "flipping-masterminds"
)
public class FlippingMastermindsPlugin extends Plugin
{
	@Inject private Client client;
	@Inject private ClientThread clientThread;
	@Inject private FlippingMastermindsConfig config;
	@Inject private ClientToolbar clientToolbar;
	@Inject private ConfigManager configManager;
	@Inject private BuyLimitTracker buyLimitTracker;
	@Inject private PriceAlertTracker priceAlertTracker;
	@Inject private OverlayManager overlayManager;
	@Inject private GrandExchangeOverlay geOverlay;
	@Inject private ItemManager itemManager;
	@Inject private SpriteManager spriteManager;
	@Inject private ChatboxPanelManager chatboxPanelManager;
	@Inject private TooltipManager tooltipManager;
	@Inject private ChatMessageManager chatMessageManager;
	@Inject private Notifier notifier;

	/** Settings that change what the market item rows show. */
	private static final java.util.Set<String> ROW_SETTINGS = com.google.common.collect.ImmutableSet.of(
			"showIcons", "showChange", "showMargin", "showOfferPrices",
			"showVolume", "showPrices", "showWikiLink");

	private NavigationButton navButton;
	private BufferedImage navIcon;
	private FlippingMastermindsPanel panel;

	/**
	 * The market of the world the player is on, which trades, GE slots, history and buy limits are
	 * kept under; null until known this run. Set on the client thread.
	 */
	private volatile Market worldMarket;
	/** The world market last known, kept when the plugin restarts logged out; for the Profit tab. */
	private volatile Market lastKnownWorld = Market.OSRS;
	/** The last market with prices the player was on, for Game Mode: Auto on a world without them. */
	private volatile Market lastPricedMarket = Market.OSRS;
	/** The market whose prices are in use, from the Game Mode setting. */
	private volatile Market market = Market.OSRS;
	/** Price history from the wiki, shared by the Market tab and the GE slots' graphs. */
	private PriceGraphs priceGraphs;

	private volatile boolean loggedIn = false;
	/** Whether the logged-in character's name has been given to the profit tracker. */
	private boolean accountNamed;

	@Inject private Gson gson;
	@Inject private OkHttpClient okHttpClient;
	private GEDataSender sender;
	private PriceDataFetcher fetcher;

	private volatile long loginTime = 0;
	/** When prices were last fetched successfully. */
	private volatile long lastFetchMs = 0;
	/** When a fetch last started, whatever came of it, so a failing wiki isn't asked on every panel open. */
	private volatile long lastAttemptMs = 0;
	private final AtomicBoolean fetchQueued = new AtomicBoolean();
	/** Short window after login to let the client fully settle before we fire events. */
	private static final long LOGIN_IGNORE_WINDOW_MS = 3_000;
	/** Delay after login before sending queued chat alerts so the player is fully loaded in. */
	private static final long CHAT_READY_DELAY_MS = 15_000;
	private final Queue<String> pendingChatMessages = new ConcurrentLinkedQueue<>();
	/** Items whose buy limit has reset and that still need a chat message. */
	private final Queue<Integer> pendingLimitResets = new ConcurrentLinkedQueue<>();

	private ScheduledExecutorService scheduler;
	private volatile ScheduledFuture<?> pendingSend = null;
	private static final long DEBOUNCE_DELAY_MS = 200;
	private static final long LOGIN_JITTER_MAX_MS = 5_000;
	/** How often the latest prices are fetched; the wiki updates them about once a minute. */
	private static final long AUTO_REFRESH_SECONDS = 60;


	private ScheduledFuture<?> autoRefreshFuture = null;
	private ScheduledFuture<?> buyLimitCheckFuture = null;
	private volatile Set<Integer> knownBuyLimitItems = new HashSet<>();

	private volatile ExecutorService executor;
	private GeHistoryExtender geHistory;
	/** The saved GE history, told the character's name for its file. Client thread. */
	private GeHistoryStore historyStore;
	private GeOfferValueExpander offerValues;
	/** Notices trades being collected; client thread only. */
	private GeTradeWatcher tradeWatcher;
	/** The player's flips and profit. Kept on this computer; never part of what is sent to the API. */
	private FlipTracker flipTracker;
	/** The plugin's data folder, or null if it couldn't be opened. */
	private Filepath pluginDirectory;



	// ── Price data held in memory ─────────────────────────────────────────────
	private volatile Map<Integer, Long> latestHigh = new HashMap<>();
	private volatile Map<Integer, Long> latestLow  = new HashMap<>();

	private volatile Map<Integer, ItemMeta> itemMeta = new HashMap<>();
	/** Items traded in the last 24 hours: how busy each item is, for the slot timers. */
	private volatile Map<Integer, Long> dayVolume = new HashMap<>();
	/** When each GE slot's offer last did something; made on first use, once the config is injected. */
	private SlotTimers slotTimers;


	// ─────────────────────────────────────────────────────────────────────────
	@Override
	protected void startUp()
	{
		log.debug("Flipping Masterminds plugin started");
		// Before anything below saves a setting, so a first install can be told from an update
		startWhatsNew();

		// A restart starts afresh: nothing is left over from the last run
		accountNamed = false;
		slotItems = Collections.emptySet();
		offerItemShown = -1;
		snowfallAccount = -1;
		snowfallFromId = Long.MAX_VALUE;
		snowfallSalesFrom = Long.MAX_VALUE;
		prices = null;
		pricesItem = -1;
		pricesAt = 0;
		saleMade = null;
		saleSlot = -1;
		priceFetchFailing = false;
		// Found again at login (or below if logged in), so every tracker is told it this run
		Market lastWorld = worldMarket != null ? worldMarket : Market.OSRS;
		lastKnownWorld = lastWorld;
		worldMarket = null;

		ScheduledThreadPoolExecutor stpe = new ScheduledThreadPoolExecutor(1, r -> {
			Thread t = new Thread(r, "fmm-scheduler");
			t.setDaemon(true);
			return t;
		});
		// On shutdown, drop future delayed tasks (login snapshot, chat flush) but still
		// run tasks that are already due, such as pending history writes.
		stpe.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
		scheduler = stpe;

		dataFolderFailed = false;
		Filepath dataDirectory = historyDirectory();
		pluginDirectory = dataDirectory;
		// The import tickbox works like a button, so it never stays ticked
		if (config.importFlippingUtilities())
		{
			configManager.setConfiguration(FlippingMastermindsConfig.GROUP, FlippingMastermindsConfig.IMPORT_FLIPPING_UTILITIES, false);
		}
		historyStore = new GeHistoryStore(dataDirectory, gson, scheduler);
		geHistory = new GeHistoryExtender(client, clientThread, chatboxPanelManager, itemManager,
				historyStore, config,
				tooltipManager, this::getLatestHigh, this::getLatestLow);
		tradeWatcher = new GeTradeWatcher();
		offerHelper = new OfferHelper(client);
		flipTracker = new FlipTracker(dataDirectory, gson, scheduler);
		geHistory.setHistoryListener(this::reconcileFlips);
		geHistory.setFlipLookup(id ->
		{
			FlipTracker flips = flipTracker;
			return flips != null ? flips.flipWindow(id) : null;
		});

		offerValues = new GeOfferValueExpander(client, config);

		sender = new GEDataSender(okHttpClient, scheduler);
		fetcher = new PriceDataFetcher(okHttpClient, gson);

		panel = new FlippingMastermindsPanel(itemManager);

		// Wire the manual-refresh button back to this plugin
		panel.setOnRefreshRequested(this::submitFetch);
		panel.setOnActivated(this::refreshIfStale);

		// Graphs are fetched only when a card's graph is opened, or the GE shows an open offer's
		priceGraphs = new PriceGraphs(okHttpClient);
		panel.setPriceGraphs(priceGraphs);
		panel.setFavourites(loadFavourites(), this::saveFavourites);
		panel.setRecommendSeed(recommendSeed());
		panel.setWhatsNewUnread(whatsNewSeen() < WhatsNew.VERSION);
		panel.setOnWhatsNewOpened(() -> configManager.setConfiguration(FlippingMastermindsConfig.GROUP,
				WHATS_NEW_SEEN_KEY, WhatsNew.VERSION));

		// Apply persisted toggle states from config
		panel.applyConfig(config);
		panel.getProfitPanel().setShowRanks(config.showRanks());
		panel.getProfitPanel().setAnimated(config.themeAnimations());
		panel.getProfitPanel().setTheme(config.profitTheme());
		applyThemeCode(false);
		// The GE's small Buy and Sell icons, as badges on Activity's cards, once the game has loaded them
		FlippingMastermindsPanel shown = panel;
		spriteManager.getSpriteAsync(net.runelite.api.gameval.SpriteID.GeSmallicons.COLLECTION_BOX_OFFER_BUY, 0,
				img -> SwingUtilities.invokeLater(() -> shown.getProfitPanel().setSideIcon(true, img)));
		spriteManager.getSpriteAsync(net.runelite.api.gameval.SpriteID.GeSmallicons.COLLECTION_BOX_OFFER_SELL, 0,
				img -> SwingUtilities.invokeLater(() -> shown.getProfitPanel().setSideIcon(false, img)));
		panel.getProfitPanel().setIoExecutor(scheduler);
		panel.getProfitPanel().setStatsHidden(
				Boolean.parseBoolean(configManager.getConfiguration(FlippingMastermindsConfig.GROUP, STATS_HIDDEN_KEY)),
				hidden -> configManager.setConfiguration(FlippingMastermindsConfig.GROUP, STATS_HIDDEN_KEY, hidden));
		panel.getProfitPanel().setLongTermCollapsed(
				Boolean.parseBoolean(configManager.getConfiguration(FlippingMastermindsConfig.GROUP, LONG_TERM_COLLAPSED_KEY)),
				collapsed -> configManager.setConfiguration(FlippingMastermindsConfig.GROUP, LONG_TERM_COLLAPSED_KEY, collapsed));
		panel.getProfitPanel().setByItem(
				Boolean.parseBoolean(configManager.getConfiguration(FlippingMastermindsConfig.GROUP, BY_ITEM_KEY)),
				on -> configManager.setConfiguration(FlippingMastermindsConfig.GROUP, BY_ITEM_KEY, on));

		// The tracker may have loaded before login; make sure it holds the current account's
		// limits before the offers below are caught up, and before the tab first reads it.
		synchronized (buyLimitTracker)
		{
			buyLimitTracker.setMarket(lastWorld);
			buyLimitTracker.reload();
			knownBuyLimitItems = new HashSet<>(buyLimitTracker.getAllTracked().keySet());
		}
		SlotTimers timers = getSlotTimers();
		timers.setMarket(lastWorld);
		timers.reload();

		// Wire trackers to tabs
		panel.getAlertPanel().setTracker(priceAlertTracker);
		panel.getBuyLimitPanel().setBuyLimitTracker(buyLimitTracker);
		panel.getProfitPanel().setTracker(flipTracker);
		panel.getProfitPanel().setMarket(profitMarket());
		FlippingMastermindsPanel p = panel;
		flipTracker.setListener(() ->
		{
			SwingUtilities.invokeLater(() -> p.getProfitPanel().refreshSoon());
			clientThread.invokeLater(this::checkSnowfallHat);
		});

		market = config.gameMode().market(null, lastPricedMarket);
		panel.setMarket(market);

		navIcon = null;
		try
		{
			navIcon = ImageUtil.loadImageResource(getClass(), "/mastermind_logo.png");
		}
		catch (Exception e)
		{
			log.warn("Could not load mastermind_logo.png, using null icon");
		}

		FlippingMastermindsPanel listed = panel;
		geSearchButton = new GeSearchButton(client, listed::pageItems, navIcon);

		navButton = buildNavButton(market);
		clientToolbar.addNavigation(navButton);
		overlayManager.add(geOverlay);
		loggedIn = false;

		// Enabled (or updated) while already logged in: there will be no login event, so
		// treat the session as already settled.
		clientThread.invoke(() ->
		{
			// Done here so it follows the last shutdown's restore, which also runs on the client thread
			hiddenTaxButtons.clear();
			writtenDescs.clear();
			offerStatusLines = "";
			// LOADING is a region load while logged in
			GameState state = client.getGameState();
			if (state != GameState.LOGGED_IN && state != GameState.LOADING) return;
			loginTime = 0;
			loggedIn  = true;
			tellWhatsNew();
			tellDataFolderFailed();
			updateWorldMarket();
			Market tradedOn = worldMarket;
			long account = client.getAccountHash();
			GeHistoryExtender h = geHistory;
			if (h != null && config.extendedGeHistory()) h.preloadHistory(account);
			FlipTracker flips = flipTracker;
			if (flips != null) flips.preload(account);
			// Pick up offers already finished and waiting to be collected.
			GeTradeWatcher w = tradeWatcher;
			GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
			for (int i = 0; w != null && offers != null && i < offers.length; i++)
			{
				if (offers[i] != null) w.onOfferChanged(account, tradedOn, i, offers[i], true);
			}
			// And anything traded while the plugin was off, buy offers first
			for (int pass = 0; pass < 2; pass++)
			{
				for (int i = 0; offers != null && i < offers.length; i++)
				{
					if (offers[i] != null && isBuy(offers[i].getState()) == (pass == 0)) trackOffer(i, offers[i], true);
				}
			}
			// Buy limits too. "Settling" counts only what filled since the slot's saved fill, and
			// nothing for a slot with none saved, as when it can't tell when that offer filled.
			// An empty slot is really empty now, so it isn't settling: its saved fill goes.
			for (int i = 0; offers != null && i < offers.length; i++)
			{
				if (offers[i] != null) trackBuyLimit(i, offers[i], offers[i].getState() != GrandExchangeOfferState.EMPTY);
			}
			publishSlotItems();
			// Sales just caught up filled while the plugin was off, so they can't unlock Snowfall
			snowfallSalesFrom = System.currentTimeMillis() + 1;
		});

		SwingUtilities.invokeLater(() -> panel.getBuyLimitPanel().rebuildList());

		executor = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "fmm-executor");
			t.setDaemon(true);
			return t;
		});
		// A fetch dropped by the last shutdown never cleared its flag.
		fetchQueued.set(false);
		submitFetch();

		scheduleAutoRefresh();

		buyLimitCheckFuture = scheduler.scheduleAtFixedRate(
				this::checkBuyLimitResets, 30, 30, TimeUnit.SECONDS);
	}

	@Override
	protected void shutDown()
	{
		log.debug("Flipping Masterminds plugin stopped");
		loggedIn = false;
		pendingChatMessages.clear();
		pendingLimitResets.clear();

		overlayManager.remove(geOverlay);
		if (navButton != null) clientToolbar.removeNavigation(navButton);
		FlippingMastermindsPanel p = panel;
		if (p != null)
		{
			p.getAlertPanel().stopTimer();
			p.getBuyLimitPanel().stopTimer();
			p.getProfitPanel().stopTimer();
			p.getProfitPanel().setIoExecutor(null);
		}

		// Give the game back its tax info button and its own description text
		clientThread.invokeLater(() ->
		{
			showTaxInfoButtons();
			restoreOfferDescs();
			removeWikiLines();
		});

		if (autoRefreshFuture != null && !autoRefreshFuture.isDone()) autoRefreshFuture.cancel(false);
		if (buyLimitCheckFuture != null && !buyLimitCheckFuture.isDone()) buyLimitCheckFuture.cancel(false);
		autoRefreshFuture = null;
		buyLimitCheckFuture = null;
		knownBuyLimitItems = new HashSet<>();

		ExecutorService ex = executor;
		executor = null;
		if (ex != null) ex.shutdownNow();

		GEDataSender s = sender;
		sender = null;
		if (s != null) s.shutdown();

		GeHistoryExtender h = geHistory;
		if (h != null) clientThread.invokeLater(() ->
		{
			h.removeCommas();
			h.removeInjected();
		});
		geHistory = null;
		historyStore = null;

		GeOfferValueExpander v = offerValues;
		if (v != null) clientThread.invokeLater(v::restore);
		offerValues = null;

		// Any unsaved flips are written by the scheduler before it stops (see below).
		if (flipTracker != null) flipTracker.setListener(null);
		flipTracker = null;
		OfferHelper helper = offerHelper;
		if (helper != null) clientThread.invoke(helper::clear);
		offerHelper = null;
		GeSearchButton searchButton = geSearchButton;
		if (searchButton != null) clientThread.invoke(searchButton::shutDown);
		geSearchButton = null;
		tradeWatcher = null;

		ScheduledFuture<?> send = pendingSend;
		if (send != null && !send.isDone()) send.cancel(false);
		pendingSend = null;
		// shutdown() rather than shutdownNow() so queued history writes still finish;
		// delayed tasks are dropped by the executor's shutdown policy.
		ScheduledExecutorService sched = scheduler;
		scheduler = null;
		if (sched != null) sched.shutdown();
	}

	private NavigationButton buildNavButton(Market m)
	{
		boolean hardcore = m == Market.HARDCORE;
		return NavigationButton.builder()
				.tooltip(hardcore ? "Flipping Masterminds (Hardcore worlds)" : "Flipping Masterminds")
				.icon(hardcore && navIcon != null ? IconTint.goldToRed(navIcon) : navIcon)
				.priority(5)
				.panel(panel)
				.build();
	}

	/**
	 * Work out which market the Game Mode setting means right now and, if that has changed,
	 * switch to it: drop the other market's prices, recolour the icons and fetch again.
	 */
	private void applyGameMode()
	{
		Market m = config.gameMode().market(worldMarket, lastPricedMarket);
		// Locked with fetchPrices, so a fetch for the old market can't store its prices after this
		synchronized (this)
		{
			if (m == market) return;
			market = m;
			latestHigh  = new HashMap<>();
			latestLow   = new HashMap<>();
			lastFetchMs = 0;
			lastAttemptMs = 0;
		}
		log.debug("Now using {} prices", m);

		SwingUtilities.invokeLater(() ->
		{
			// Stopped in the meantime, or switched again (a later call then handles it).
			FlippingMastermindsPanel p = panel;
			if (scheduler == null || p == null || m != market) return;
			p.setMarket(m);
			clientToolbar.removeNavigation(navButton);
			navButton = buildNavButton(m);
			clientToolbar.addNavigation(navButton);
		});

		// If a fetch for the old market is running, it sees the change and fetches again itself
		// (see submitFetch).
		submitFetch();
	}

	/**
	 * Note the market of the world the player is on and, if it has changed, move everything kept
	 * per market over to it: GE history, buy limits, slot timers and the Profit tab. Client thread.
	 */
	private void updateWorldMarket()
	{
		Market m = Market.forWorld(client);
		if (m == worldMarket) return;
		worldMarket = m;
		lastKnownWorld = m;
		if (m.hasPrices()) lastPricedMarket = m;
		log.debug("Trading on {}", m);

		GeHistoryExtender h = geHistory;
		if (h != null) h.setMarket(m);
		// Locked with checkBuyLimitResets, as for a profile change
		synchronized (buyLimitTracker)
		{
			buyLimitTracker.setMarket(m);
			buyLimitTracker.reload();
			knownBuyLimitItems = new HashSet<>(buyLimitTracker.getAllTracked().keySet());
		}
		SlotTimers timers = getSlotTimers();
		timers.setMarket(m);
		timers.reload();
		// Looked up for the old market's slots
		prices = null;
		pricesItem = -1;
		saleMade = null;
		saleSlot = -1;

		FlippingMastermindsPanel p = panel;
		if (p != null) SwingUtilities.invokeLater(() -> p.getBuyLimitPanel().rebuildList());
		showProfitMarket();
		applyGameMode();
	}

	/**
	 * The market whose flips the Profit tab shows, from the Game Mode setting: with Auto, the world
	 * the player is on (or was last on, logged out), Leagues and Deadman included; otherwise the
	 * normal or Hardcore worlds it names.
	 */
	private Market profitMarket()
	{
		GameMode mode = config.gameMode();
		if (mode == GameMode.OSRS) return Market.OSRS;
		if (mode == GameMode.HARDCORE) return Market.HARDCORE;
		Market w = worldMarket;
		return w != null ? w : lastKnownWorld;
	}

	/** Point the Profit tab at {@link #profitMarket()}. */
	private void showProfitMarket()
	{
		Market m = profitMarket();
		FlippingMastermindsPanel p = panel;
		if (p != null) SwingUtilities.invokeLater(() -> p.getProfitPanel().setMarket(m));
	}

	/** Whether the wiki has prices for the world the player is on; if not, no wiki prices are shown in game. */
	boolean showsWikiPrices()
	{
		Market m = worldMarket;
		return m == null || m.hasPrices();
	}

	/** The plugin's data folder from RuneLite, or null (history then isn't saved) if it can't be opened. */
	/** The data folder couldn't be opened this run, so nothing is saved; the chat says so once at login. */
	private volatile boolean dataFolderFailed;

	private Filepath historyDirectory()
	{
		try
		{
			return getPluginDirectory();
		}
		catch (IOException e)
		{
			log.warn("Could not open plugin data directory; GE history, profit tracking and imports won't be saved: {}", e.toString());
			dataFolderFailed = true;
			return null;
		}
	}

	// ── Game-state events ─────────────────────────────────────────────────────

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		// LOGGED_IN also fires after every region load (LOADING -> LOGGED_IN); only the first
		// one after the login screen or a world hop is an actual login.
		if (event.getGameState() == GameState.LOGGED_IN && !loggedIn)
		{
			loggedIn  = true;
			loginTime = System.currentTimeMillis();
			tellWhatsNew();
			tellDataFolderFailed();
			accountNamed = false;
			log.debug("Account logged in, GE scanning enabled after cooldown");
			// A hop can change the market; also picks the Game Mode's prices
			updateWorldMarket();
			applyGameMode();
			refreshIfStale();

			GeHistoryExtender h = geHistory;
			if (h != null && config.extendedGeHistory()) h.preloadHistory(client.getAccountHash());
			FlipTracker flips = flipTracker;
			if (flips != null) flips.preload(client.getAccountHash());
			// Sales caught up while the login settles filled while logged out: no Snowfall for them
			snowfallSalesFrom = loginTime + LOGIN_IGNORE_WINDOW_MS;

			ScheduledExecutorService sched = scheduler;
			if (sched == null) return;
			try
			{
				// Send a GE snapshot on login (if token is set), with jitter to spread login storms
				if (!config.apiToken().isEmpty())
				{
					long loginJitter = (long) (Math.random() * LOGIN_JITTER_MAX_MS);
					sched.schedule(
							() -> sendOffersIfChanged("Login snapshot"),
							LOGIN_IGNORE_WINDOW_MS + loginJitter,
							TimeUnit.MILLISECONDS
					);
				}
				else
				{
					log.debug("No API token configured – skipping login snapshot");
				}

				// Send queued messages after a delay so chat is ready. Always scheduled: an alert
				// or limit reset may be queued during the delay, when nothing else would send it.
				sched.schedule(this::flushPendingChatMessages,
						CHAT_READY_DELAY_MS, TimeUnit.MILLISECONDS);
			}
			catch (RejectedExecutionException ignored)
			{
				// Shutting down
			}
		}
		else if (event.getGameState() == GameState.LOGIN_SCREEN
				|| event.getGameState() == GameState.HOPPING
				|| event.getGameState() == GameState.CONNECTION_LOST)
		{
			loggedIn = false;
			if (event.getGameState() == GameState.LOGIN_SCREEN) publishSlotItems();
			log.debug("Account logged out – GE scanning disabled");
		}
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		// Buy limits are per account. Locked with checkBuyLimitResets so it never compares
		// the new account's limits against the old account's.
		synchronized (buyLimitTracker)
		{
			buyLimitTracker.reload();
			knownBuyLimitItems = new HashSet<>(buyLimitTracker.getAllTracked().keySet());
			// Resets not yet announced belong to the previous account.
			pendingLimitResets.clear();
		}
		getSlotTimers().reload();
		FlippingMastermindsPanel p = panel;
		if (p != null) SwingUtilities.invokeLater(() -> p.getBuyLimitPanel().rebuildList());
		// A new profile type (Leagues, Deadman...) is a new market too
		clientThread.invoke(() ->
		{
			GameState state = client.getGameState();
			if (state == GameState.LOGGED_IN || state == GameState.LOADING) updateWorldMarket();
		});
	}

	// ── Config change events ──────────────────────────────────────────────────

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!FlippingMastermindsConfig.GROUP.equals(event.getGroup())) return;

		String key = event.getKey();
		if (FlippingMastermindsConfig.IMPORT_FLIPPING_UTILITIES.equals(key))
		{
			// Works like a button: untick it, then start the import
			if (!Boolean.parseBoolean(event.getNewValue())) return;
			configManager.setConfiguration(FlippingMastermindsConfig.GROUP, key, false);
			FlipTracker flips = flipTracker;
			Filepath dir = pluginDirectory;
			SwingUtilities.invokeLater(() -> FuImportDialog.start(client.getCanvas(), flips, gson, dir, this::itemName));
		}
		else if (ROW_SETTINGS.contains(key))
		{
			SwingUtilities.invokeLater(() -> panel.applyConfig(config));
		}
		else if ("showRanks".equals(key))
		{
			SwingUtilities.invokeLater(() -> panel.getProfitPanel().setShowRanks(config.showRanks()));
		}
		else if ("themeAnimations".equals(key))
		{
			SwingUtilities.invokeLater(() -> panel.getProfitPanel().setAnimated(config.themeAnimations()));
		}
		else if ("profitTheme".equals(key))
		{
			SwingUtilities.invokeLater(() -> panel.getProfitPanel().setTheme(config.profitTheme()));
		}
		else if ("themeCode".equals(key))
		{
			// Only a real change to what's typed counts: the settings being loaded again
			// (a profile switch, a sync) say nothing in the chat
			applyThemeCode(!ThemeCodes.normalise(event.getOldValue()).equals(ThemeCodes.normalise(event.getNewValue())));
		}
		else if ("autoRefresh".equals(key))
		{
			scheduleAutoRefresh();
		}
		else if ("gameMode".equals(key))
		{
			applyGameMode();
			showProfitMarket();
		}
		else if ("apiToken".equals(key))
		{
			String token = config.apiToken();
			if (token.isEmpty())
			{
				// Cleared: a snapshot about to be made is never sent
				ScheduledFuture<?> send = pendingSend;
				if (send != null && !send.isDone()) send.cancel(false);
			}
			GEDataSender s = sender;
			if (s != null) s.onTokenChanged(token);
			// Set: the new token gets a snapshot now, not on the next trade
			if (!token.isEmpty() && loggedIn) scheduleSend("Token set");
		}
		else if ("profitTracking".equals(key))
		{
			// The account was named while tracking was off; name it again so the tracker hears it
			if (config.profitTracking()) accountNamed = false;
		}
		else if ("extendedGeHistory".equals(key) || "extendedGeHistorySize".equals(key)
				|| "showTradeAge".equals(key))
		{
			// Re-injected on the next tick with the new settings.
			GeHistoryExtender h = geHistory;
			if (h != null) clientThread.invokeLater(() ->
			{
				h.removeInjected();
				// Turned on while logged in: there is no login to load the saved history
				if ("extendedGeHistory".equals(key) && config.extendedGeHistory()
						&& client.getGameState() == GameState.LOGGED_IN)
				{
					h.preloadHistory(client.getAccountHash());
				}
			});
		}
		else if ("geOfferInfo".equals(key))
		{
			// Turned off: the tax info button and the game's own text come back
			if (!config.geOfferInfo()) clientThread.invokeLater(() ->
			{
				showTaxInfoButtons();
				restoreOfferDescs();
			});
		}
		else if ("historyCommas".equals(key))
		{
			// The game's rows go back as they were; archived rows are remade in the new style
			GeHistoryExtender h = geHistory;
			if (h != null) clientThread.invokeLater(() ->
			{
				h.removeCommas();
				h.removeInjected();
			});
		}
	}

	private void scheduleAutoRefresh()
	{
		if (autoRefreshFuture != null && !autoRefreshFuture.isDone())
		{
			autoRefreshFuture.cancel(false);
			autoRefreshFuture = null;
		}

		ScheduledExecutorService sched = scheduler;
		FlippingMastermindsPanel p = panel;
		if (!config.autoRefresh() || sched == null || p == null) return;

		try
		{
			autoRefreshFuture = sched.scheduleAtFixedRate(
					() -> {
						// Nobody is looking and no alert needs checking: skip, and catch up
						// on login or when the panel opens.
						if (!loggedIn && !p.isPanelOpen() && !priceAlertTracker.hasActiveAlerts()) return;
						submitFetch();
					},
					AUTO_REFRESH_SECONDS,
					AUTO_REFRESH_SECONDS,
					TimeUnit.SECONDS
			);
		}
		catch (RejectedExecutionException ignored)
		{
			// Shutting down
		}
	}

	/** Queue a price fetch unless one is already queued or running. */
	private void submitFetch()
	{
		ExecutorService ex = executor;
		if (ex == null || !fetchQueued.compareAndSet(false, true)) return;
		try
		{
			ex.submit(() ->
			{
				Market fetched = null;
				try
				{
					fetched = fetchAllData();
				}
				finally
				{
					// A fetch left over from before a restart leaves the new run's flag alone
					if (executor == ex) fetchQueued.set(false);
				}
				// The game mode changed just after the last check, when another fetch couldn't be queued
				if (executor == ex && fetched != market) submitFetch();
			});
		}
		catch (RejectedExecutionException e)
		{
			if (executor == ex) fetchQueued.set(false);
		}
	}

	/**
	 * Fetch now if auto-refresh is on and the last successful fetch is older than the interval.
	 * At most one try per interval, so a wiki that keeps failing isn't asked on every panel open.
	 */
	private void refreshIfStale()
	{
		if (!config.autoRefresh()) return;
		long intervalMs = TimeUnit.SECONDS.toMillis(AUTO_REFRESH_SECONDS);
		long now = System.currentTimeMillis();
		if (now - lastFetchMs >= intervalMs && now - lastAttemptMs >= intervalMs) submitFetch();
	}

	// ── GE offer events ───────────────────────────────────────────────────────

	/** The items in the GE slots, last sent to the Market tab's filter. */
	private Set<Integer> slotItems = Collections.emptySet();
	/** The offers in the GE slots, last sent to the Market tab's GE slots list. */
	private List<SlotOffer> slotOffers = Collections.emptyList();

	/**
	 * Tell the Market tab which items are in the GE slots, and what each slot's offer is, if that
	 * has changed. Client thread.
	 */
	private void publishSlotItems()
	{
		Set<Integer> items = new HashSet<>();
		List<SlotOffer> offersNow = new ArrayList<>();
		GrandExchangeOffer[] offers = client.getGameState() == GameState.LOGGED_IN || client.getGameState() == GameState.LOADING
				? client.getGrandExchangeOffers() : null;
		for (int slot = 0; offers != null && slot < offers.length; slot++)
		{
			GrandExchangeOffer o = offers[slot];
			// Anything in a slot: buying, selling, or finished and waiting to be collected
			if (o == null || o.getState() == GrandExchangeOfferState.EMPTY || o.getItemId() <= 0) continue;
			items.add(o.getItemId());
			SlotOffer read = readOffer(slot, o);
			if (read != null) offersNow.add(read);
		}
		boolean itemsChanged = !items.equals(slotItems);
		boolean offersChanged = !offersNow.equals(slotOffers);
		if (!itemsChanged && !offersChanged) return;
		slotItems = items;
		slotOffers = offersNow;
		Set<Integer> shown = Collections.unmodifiableSet(items);
		List<SlotOffer> shownOffers = Collections.unmodifiableList(offersNow);
		SwingUtilities.invokeLater(() ->
		{
			panel.setSlotOffers(shownOffers);
			panel.setSlotItems(shown);
		});
	}

	/** One slot's offer for the Market tab, or null for one it can't describe. Client thread. */
	private SlotOffer readOffer(int slot, GrandExchangeOffer o)
	{
		SlotOffer.Status status;
		boolean buy;
		switch (o.getState())
		{
			case BUYING:         buy = true;  status = SlotOffer.Status.OPEN; break;
			case BOUGHT:         buy = true;  status = SlotOffer.Status.DONE; break;
			case CANCELLED_BUY:  buy = true;  status = SlotOffer.Status.CANCELLED; break;
			case SELLING:        buy = false; status = SlotOffer.Status.OPEN; break;
			case SOLD:           buy = false; status = SlotOffer.Status.DONE; break;
			case CANCELLED_SELL: buy = false; status = SlotOffer.Status.CANCELLED; break;
			default:             return null;
		}
		long since = 0;
		SlotTimers timers = getSlotTimers();
		if (timers != null && status == SlotOffer.Status.OPEN)
		{
			since = timers.lastActivity(slot, buy, o.getItemId(), o.getTotalQuantity(), o.getPrice(), o.getQuantitySold());
		}
		// What the stock being sold cost, from this account's own record of it
		Long costEach = null;
		FlipTracker flips = flipTracker;
		Market m = worldMarket;
		if (!buy && flips != null && m != null) costEach = flips.itemPrices(m, o.getItemId()).avgCost();
		return new SlotOffer(slot, o.getItemId(), buy, status, o.getPrice(), o.getQuantitySold(),
				o.getTotalQuantity(), since, costEach);
	}

	@Subscribe
	public void onGrandExchangeOfferChanged(GrandExchangeOfferChanged event)
	{
		long now = System.currentTimeMillis();
		// "Settling": just after login the game replays every slot's state (EMPTY first, then
		// the real state). Those events are not new trades, so handlers treat them carefully.
		boolean settling = !loggedIn || now - loginTime < LOGIN_IGNORE_WINDOW_MS;
		GrandExchangeOffer offer = event.getOffer();
		int slot = event.getSlot();
		// The slots belong to the world's market: switch the trackers first if it changed
		GameState gameState = client.getGameState();
		if (gameState == GameState.LOGGED_IN || gameState == GameState.LOADING) updateWorldMarket();

		GeTradeWatcher w = tradeWatcher;
		GeHistoryEntry collected = w == null ? null
				: w.onOfferChanged(client.getAccountHash(), Market.forWorld(client), slot, offer, settling);
		if (collected != null)
		{
			GeHistoryExtender h = geHistory;
			if (h != null && config.extendedGeHistory()) h.recordCollected(collected);
		}
		trackOffer(slot, offer, settling);

		trackBuyLimit(slot, offer, settling);
		timeSlot(slot, offer, settling);
		publishSlotItems();

		if (settling || config.apiToken().isEmpty()) return;
		scheduleSend("Slot updated: " + slot);
	}

	/** Send a snapshot shortly, once a burst of changes has settled. */
	private void scheduleSend(String reason)
	{
		ScheduledFuture<?> send = pendingSend;
		if (send != null && !send.isDone()) send.cancel(false);
		ScheduledExecutorService sched = scheduler;
		if (sched == null) return;
		try
		{
			pendingSend = sched.schedule(
					() -> sendOffersIfChanged(reason), DEBOUNCE_DELAY_MS, TimeUnit.MILLISECONDS);
		}
		catch (RejectedExecutionException ignored)
		{
			// Shutting down
		}
	}

	/**
	 * Give the profit tracker what an offer has traded. Items count as they trade, not when they
	 * are collected, so stock taken out of an offer that is still going is tracked, and so is
	 * selling it. This stays on this computer.
	 */
	private void trackOffer(int slot, GrandExchangeOffer offer, boolean settling)
	{
		FlipTracker flips = flipTracker;
		if (flips == null || !config.profitTracking()) return;
		GrandExchangeOfferState state = offer.getState();
		if (state == GrandExchangeOfferState.EMPTY)
		{
			// Login replays EMPTY before each slot's real state; only a real one means collected
			if (!settling && flips.ensureAccount(client.getAccountHash())) flips.clearSlot(Market.forWorld(client), slot);
			return;
		}
		if (!flips.ensureAccount(client.getAccountHash())) return;
		boolean buy = isBuy(state);
		if (settling && !buy)
		{
			// Catching up after login: the slots come in order, so take in what the buy offers
			// traded first, or a sale in an earlier slot would find none of the stock it came from
			GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
			for (int i = 0; offers != null && i < offers.length; i++)
			{
				if (offers[i] != null && isBuy(offers[i].getState())) recordOffer(flips, i, offers[i], true);
			}
		}
		recordOffer(flips, slot, offer, buy);
	}

	private boolean recordOffer(FlipTracker flips, int slot, GrandExchangeOffer offer, boolean buy)
	{
		GrandExchangeOfferState state = offer.getState();
		boolean finished = state != GrandExchangeOfferState.BUYING && state != GrandExchangeOfferState.SELLING;
		return flips.recordOffer(Market.forWorld(client), slot, buy, offer.getItemId(), offer.getTotalQuantity(),
				offer.getPrice(), offer.getQuantitySold(), offer.getSpent(), finished, System.currentTimeMillis());
	}

	private static boolean isBuy(GrandExchangeOfferState state)
	{
		return state == GrandExchangeOfferState.BUYING || state == GrandExchangeOfferState.BOUGHT
				|| state == GrandExchangeOfferState.CANCELLED_BUY;
	}

	/**
	 * Tell the profit tracker and the GE history the character's name once the game knows it, so
	 * accounts can be told apart; their files are named with it. A changed name renames them.
	 */
	private void nameAccount()
	{
		Player player = client.getLocalPlayer();
		String name = player != null ? player.getName() : null;
		if (name == null || name.isEmpty()) return;
		accountNamed = true;
		long account = client.getAccountHash();
		GeHistoryStore history = historyStore;
		if (history != null) history.setAccountName(account, name);
		FlipTracker flips = flipTracker;
		ScheduledExecutorService io = scheduler;
		if (flips == null || io == null || !config.profitTracking()) return;
		try
		{
			io.execute(() -> flips.setAccountName(account, name));
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	/** Fill in the profit tracker from the GE history the player has just opened. Stays on this computer. */
	private void reconcileFlips(List<GeHistoryEntry> history)
	{
		FlipTracker flips = flipTracker;
		ScheduledExecutorService io = scheduler;
		if (flips == null || io == null || !config.profitTracking()) return;
		long account = client.getAccountHash();
		// Called on the client thread: the world the history was opened on
		Market tradedOn = Market.forWorld(client);
		try
		{
			io.execute(() ->
			{
				if (flips.ensureAccount(account)) flips.reconcile(tradedOn, history);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	/** Start or reset the slot's timer: a new offer, or anything more traded. */
	void timeSlot(int slot, GrandExchangeOffer offer, boolean settling)
	{
		GrandExchangeOfferState state = offer.getState();
		getSlotTimers().onOfferUpdate(slot, state == GrandExchangeOfferState.EMPTY, isBuy(state), offer.getItemId(),
				offer.getTotalQuantity(), offer.getPrice(), offer.getQuantitySold(), settling, System.currentTimeMillis());
	}

	/** Count newly bought quantity towards the 4-hour buy limit. */
	private void trackBuyLimit(int slot, GrandExchangeOffer offer, boolean settling)
	{
		GrandExchangeOfferState state = offer.getState();
		buyLimitTracker.onOfferUpdate(slot, offer.getItemId(), offer.getQuantitySold(),
				offer.getTotalQuantity(), (int) Math.min(offer.getPrice(), Integer.MAX_VALUE), isBuy(state),
				state == GrandExchangeOfferState.EMPTY, settling);
	}

	// ── Extended GE history ──────────────────────────────────────────────────

	@Subscribe
	public void onClientTick(ClientTick event)
	{
		if (!accountNamed && loggedIn) nameAccount();

		GeHistoryExtender h = geHistory;
		if (h != null && config.extendedGeHistory()) h.tick();
		if (h != null && config.historyCommas()) h.addCommas();

		GeOfferValueExpander v = offerValues;
		if (v != null) v.tick();

		if (config.geLatestPrices() || config.geOfferInfo()) addLinesToOfferStatus();
		updateOfferHelp();
		GeSearchButton searchButton = geSearchButton;
		if (searchButton != null) searchButton.tick(config.geSearchButton());
	}

	/** The Market tab's page as the GE search results, when its button in the chatbox asks for them. */
	@Subscribe
	public void onGrandExchangeSearched(net.runelite.api.events.GrandExchangeSearched event)
	{
		GeSearchButton searchButton = geSearchButton;
		if (event.isConsumed() || searchButton == null) return;
		if (searchButton.fillResults()) event.consume();
	}

	// ── Offer setup help ─────────────────────────────────────────────────────

	private OfferHelper offerHelper;
	private GeSearchButton geSearchButton;
	/** The account's own prices for the item being set up, looked up again at most every couple of seconds. */
	private int pricesItem = -1;
	private long pricesAt;
	private FlipTracker.ItemPrices prices;

	/** Chips in the chatbox prompt while an offer is being set up. */
	private void updateOfferHelp()
	{
		OfferHelper helper = offerHelper;
		if (helper == null) return;
		Widget setup = client.getWidget(InterfaceID.GeOffers.SETUP);
		boolean settingUp = setup != null && !setup.isHidden();
		int itemId = settingUp ? client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH) : -1;
		showOfferItem(itemId);
		if (itemId <= 0)
		{
			helper.clear();
			setupInfo = null;
			return;
		}
		boolean buy = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) == 0;
		FlipTracker.ItemPrices own = ownPrices(itemId);
		// None on a world the wiki has no prices for
		Long instaBuy = getLatestHigh().get(itemId);
		Long instaSell = getLatestLow().get(itemId);

		List<OfferHelper.Chip> chips = Collections.emptyList();
		int promptMode = client.getVarcIntValue(VarClientID.MESLAYERMODE);
		if (config.geOfferChips() && OfferHelper.isNumberPrompt(promptMode))
		{
			Widget title = client.getWidget(InterfaceID.Chatbox.MES_TEXT);
			String asks = title != null && title.getText() != null ? title.getText().toLowerCase(Locale.ROOT) : "";
			if (asks.contains("price"))
			{
				Long avg = own.avgCost();
				chips = OfferHelper.priceChips(buy, instaBuy, instaSell, own.lastBuy, own.lastSell,
						avg != null ? ProfitPanel.breakEven(itemId, avg) : null);
			}
			else if (asks.contains("how many"))
			{
				chips = OfferHelper.quantityChips(buy, limitLeft(itemId));
			}
		}
		helper.show(chips, promptMode);

		if (config.geOfferInfo())
		{
			long price = client.getVarpLongValue(VarPlayerID.GE_NEWOFFER_PRICE);
			if (price <= 0) price = setupPriceFromScreen(setup);
			int quantity = client.getVarbitValue(VarbitID.GE_NEWOFFER_QUANTITY);
			String wiki = config.geLatestPrices() ? wikiPriceLine(instaBuy, instaSell) : null;
			OfferInfo info = buy ? OfferInfo.buy(wiki, itemId, price, quantity, instaBuy, limitLine(itemId))
					: OfferInfo.sale(wiki, itemId, price, quantity, own.avgCost(), null, "Profit");
			setupInfo = info;
		}
		else setupInfo = null;

	}

	/** The item whose offer is being set up, last told to the Market tab; -1 for none. */
	private int offerItemShown = -1;

	/** Tell the Market tab when an offer setup starts, changes item or ends, so it can show the item. */
	private void showOfferItem(int itemId)
	{
		int shown = itemId > 0 ? itemId : -1;
		if (shown == offerItemShown) return;
		offerItemShown = shown;
		FlippingMastermindsPanel p = panel;
		if (p != null) SwingUtilities.invokeLater(() -> p.showOfferItem(shown > 0 ? shown : null));
	}

	private FlipTracker.ItemPrices ownPrices(int itemId)
	{
		long now = System.currentTimeMillis();
		FlipTracker flips = flipTracker;
		if (prices == null || itemId != pricesItem || now - pricesAt > 2_000)
		{
			// The account's own trades on this world, like the flips they were booked to
			prices = flips != null ? flips.itemPrices(Market.forWorld(client), itemId) : new FlipTracker.ItemPrices();
			pricesItem = itemId;
			pricesAt = now;
		}
		return prices;
	}

	/** "54,982 coins" in the setup screen's price box, read when the game's own value isn't there. */
	private static final java.util.regex.Pattern PRICE_BOX = java.util.regex.Pattern.compile("^([\\d,]+) coins?$");

	private long setupPriceFromScreen(Widget w)
	{
		return findPrice(w, 4);
	}

	private static long findPrice(Widget w, int depth)
	{
		if (w == null || depth < 0) return 0;
		if (w.getText() != null)
		{
			java.util.regex.Matcher m = PRICE_BOX.matcher(Text.removeTags(w.getText()).trim());
			if (m.matches())
			{
				try
				{
					return Long.parseLong(m.group(1).replace(",", ""));
				}
				catch (NumberFormatException ignored)
				{
				}
			}
		}
		for (Widget[] kids : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (kids == null) continue;
			for (Widget k : kids)
			{
				long found = findPrice(k, depth - 1);
				if (found > 0) return found;
			}
		}
		return 0;
	}

	/**
	 * The description box lines worked out each tick for the setup and status screens. They are
	 * written to the box just before each frame is drawn: the game rewrites the setup screen's
	 * examine text as it updates, which would replace anything written earlier in the frame.
	 */
	private OfferInfo setupInfo;
	private OfferInfo statusInfo;

	/** Write the description box lines, after the game's own updates for the frame. */
	private void drawOfferInfo()
	{
		Widget setupScreen = client.getWidget(InterfaceID.GeOffers.SETUP);
		Widget details = client.getWidget(InterfaceID.GeOffers.DETAILS);
		if (setupScreen == null && details == null)
		{
			// The GE's offer screens are gone, and the widgets changed on them with them
			hiddenTaxButtons.clear();
			writtenDescs.clear();
		}
		if (!config.geOfferInfo())
		{
			showTaxInfoButtons();
			return;
		}
		OfferInfo setup = setupInfo;
		if (setup != null && setupScreen != null && !setupScreen.isHidden())
		{
			Widget desc = client.getWidget(InterfaceID.GeOffers.SETUP_DESC);
			showOfferInfo(desc, setup);
			hideTaxInfoButton(setupScreen, desc);
		}
		OfferInfo status = statusInfo;
		if (status != null && details != null && !details.isHidden())
		{
			Widget desc = client.getWidget(InterfaceID.GeOffers.DETAILS_DESC);
			showOfferInfo(desc, status);
			hideTaxInfoButton(details, desc);
		}
	}

	/** The game's tax info buttons this plugin hid, to show again when the setting is turned off. */
	private final Set<Widget> hiddenTaxButtons = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * Hide the game's tax info button, which sits over the description box and would cover our
	 * lines. It is found as a small icon whose centre is inside the box, as the game doesn't name it.
	 */
	private void hideTaxInfoButton(Widget screen, Widget desc)
	{
		if (desc == null || desc.isHidden()) return;
		java.awt.Rectangle box = desc.getBounds();
		if (box == null || box.isEmpty()) return;
		hideIconsOver(screen, desc, box, 4);
	}

	private void hideIconsOver(Widget w, Widget desc, java.awt.Rectangle box, int depth)
	{
		if (w == null || depth < 0) return;
		for (Widget[] kids : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (kids == null) continue;
			for (Widget k : kids)
			{
				if (k == null || k == desc) continue;
				java.awt.Rectangle r = k.getBounds();
				boolean over = r != null && !r.isEmpty() && box.contains(r.getCenterX(), r.getCenterY());
				// A small icon, not text: the info button
				if (over && !k.isSelfHidden() && k.getType() != WidgetType.TEXT && r.width <= 30 && r.height <= 30)
				{
					k.setHidden(true);
					hiddenTaxButtons.add(k);
				}
				hideIconsOver(k, desc, box, depth - 1);
			}
		}
	}

	private void showTaxInfoButtons()
	{
		if (hiddenTaxButtons.isEmpty()) return;
		for (Widget w : hiddenTaxButtons) w.setHidden(false);
		hiddenTaxButtons.clear();
	}

	/**
	 * Description boxes this plugin wrote to: the game's own text there before, and ours, so the
	 * game's text can be put back when the plugin stops or the setting is turned off. Client thread.
	 */
	private final Map<Widget, String[]> writtenDescs = new IdentityHashMap<>();

	/** Put the offer's lines in the description box, in place of the examine text, as many as fit. */
	private void showOfferInfo(Widget desc, OfferInfo info)
	{
		if (desc == null || desc.isHidden()) return;
		int lineHeight = desc.getLineHeight() > 0 ? desc.getLineHeight() : 12;
		int fits = desc.getHeight() > 0 ? Math.max(1, desc.getHeight() / lineHeight) : 4;
		String text = info.text(fits);
		String current = desc.getText();
		if (text.isEmpty() || text.equals(current)) return;
		// Anything but our last lines is the game's own text: remember it to put back
		String[] written = writtenDescs.get(desc);
		String original = written != null && written[1].equals(current) ? written[0] : current;
		writtenDescs.put(desc, new String[]{original == null ? "" : original, text});
		desc.setText(text);
	}

	/** Put back the game's text in the description boxes, where ours is still showing. Client thread. */
	private void restoreOfferDescs()
	{
		for (Map.Entry<Widget, String[]> e : writtenDescs.entrySet())
		{
			Widget desc = e.getKey();
			if (e.getValue()[1].equals(desc.getText())) desc.setText(e.getValue()[0]);
		}
		writtenDescs.clear();
	}

	/** Take away the wiki lines added under the examine text, when the plugin stops. Client thread. */
	private void removeWikiLines()
	{
		// The wiki line added under the setup screen's examine text
		Widget setupDesc = client.getWidget(InterfaceID.GeOffers.SETUP_DESC);
		String setupText = setupDesc != null ? setupDesc.getText() : null;
		int wiki = setupText != null ? setupText.indexOf("<br>Latest Wiki") : -1;
		if (wiki >= 0) setupDesc.setText(setupText.substring(0, wiki));

		// And the lines added under the status screen's
		Widget statusDesc = client.getWidget(InterfaceID.GeOffers.DETAILS_DESC);
		String statusText = statusDesc != null ? statusDesc.getText() : null;
		if (statusText != null && !offerStatusLines.isEmpty() && statusText.endsWith(offerStatusLines))
		{
			statusDesc.setText(statusText.substring(0, statusText.length() - offerStatusLines.length()));
		}
		offerStatusLines = "";
	}

	/** "Limit: 40/70 left, resets 2h 13m" for the item, or null if its limit isn't known. */
	private String limitLine(int itemId)
	{
		ItemMeta meta = itemMeta.get(itemId);
		if (meta == null || meta.limit <= 0) return null;
		BuyLimitTracker.Limit used = buyLimitTracker.get(itemId);
		if (used == null) return OfferInfo.limitLine(meta.limit, 0, 0);
		long msLeft = used.firstBuyTimestamp + BuyLimitTracker.WINDOW_MS - System.currentTimeMillis();
		return OfferInfo.limitLine(meta.limit, used.quantityBought, msLeft);
	}

	/** What's left of the item's 4-hour buy limit, or null if its limit isn't known. */
	private Integer limitLeft(int itemId)
	{
		ItemMeta meta = itemMeta.get(itemId);
		if (meta == null || meta.limit <= 0) return null;
		BuyLimitTracker.Limit used = buyLimitTracker.get(itemId);
		return Math.max(0, meta.limit - (used != null ? used.quantityBought : 0));
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		GeHistoryExtender h = geHistory;
		if (h != null && config.extendedGeHistory()) h.addHoverTooltip();
		drawOfferInfo();
	}

	// ── GE examine text enhancement ──────────────────────────────────────────

	@Subscribe
	public void onScriptCallbackEvent(ScriptCallbackEvent event)
	{
		if (!config.geLatestPrices() || config.geOfferInfo()) return;

		String name = event.getEventName();
		if (!"geBuyExamineText".equals(name) && !"geSellExamineText".equals(name))
			return;

		int itemId = client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH);
		if (itemId <= 0) return;

		String wikiLine = wikiPriceLine(getLatestHigh().get(itemId), getLatestLow().get(itemId));
		if (wikiLine == null) return;

		// Added to the widget afterwards rather than to the script's result: RuneLite's own
		// Grand Exchange plugin replaces that result, so this is what lets both lines show.
		clientThread.invokeLater(() ->
		{
			Widget descWidget = client.getWidget(InterfaceID.GeOffers.SETUP_DESC);
			if (descWidget == null) return;

			String text = descWidget.getText();
			if (text != null && !text.contains("Latest Wiki"))
			{
				descWidget.setText(text + "<br>" + wikiLine);
			}
		});
	}

	/** What was last added under the offer status screen's examine text, to replace next time. */
	private String offerStatusLines = "";

	/**
	 * On the status screen of an offer that has been placed, under the examine text: the wiki
	 * prices. Checked every tick,
	 * as the game rewrites the text whenever the offer changes; the lines are replaced rather
	 * than kept so that they follow the latest prices.
	 */
	private void addLinesToOfferStatus()
	{
		statusInfo = null;
		Widget details = client.getWidget(InterfaceID.GeOffers.DETAILS);
		if (details == null || details.isHidden()) return;

		// 1 to 8 while an offer's status screen is open
		int slot = client.getVarbitValue(VarbitID.GE_SELECTEDSLOT) - 1;
		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (offers == null || slot < 0 || slot >= offers.length || offers[slot] == null) return;
		GrandExchangeOffer offer = offers[slot];
		Widget descWidget = client.getWidget(InterfaceID.GeOffers.DETAILS_DESC);
		if (descWidget == null) return;
		String text = descWidget.getText();
		if (text == null || text.isEmpty()) return;

		int itemId = offer.getItemId();
		if (config.geOfferInfo())
		{
			statusInfo = statusInfo(slot, offer);
			return;
		}
		StringBuilder lines = new StringBuilder();
		if (config.geLatestPrices())
		{
			String wikiLine = wikiPriceLine(getLatestHigh().get(itemId), getLatestLow().get(itemId));
			if (wikiLine != null) lines.append("<br>").append(wikiLine);
		}

		String base = !offerStatusLines.isEmpty() && text.endsWith(offerStatusLines)
				? text.substring(0, text.length() - offerStatusLines.length()) : text;
		offerStatusLines = lines.toString();
		String updated = base + offerStatusLines;
		if (!updated.equals(text)) descWidget.setText(updated);
	}

	/** The description box's lines for a placed offer: what has traded so far, or the whole offer if nothing has. */
	private OfferInfo statusInfo(int slot, GrandExchangeOffer offer)
	{
		int itemId = offer.getItemId();
		GrandExchangeOfferState state = offer.getState();
		boolean buy = isBuy(state);
		Long instaBuy = getLatestHigh().get(itemId);
		String wiki = config.geLatestPrices() ? wikiPriceLine(instaBuy, getLatestLow().get(itemId)) : null;
		int traded = offer.getQuantitySold();
		// What it actually traded at, once it has; the offer's price until then
		long price = traded > 0 && offer.getSpent() > 0 ? offer.getSpent() / traded : offer.getPrice();
		int quantity = traded > 0 ? traded : offer.getTotalQuantity();
		if (buy) return OfferInfo.buy(wiki, itemId, price, quantity, instaBuy, null);

		long[] made = traded > 0 ? slotSale(slot, itemId, traded) : null;
		// The profit recorded for what has sold, when all of it was matched to a cost
		Long soldProfit = made != null && made[2] == traded ? made[0] : null;
		Long madeCostEach = made != null ? made[1] / made[2] : null;
		if (state != GrandExchangeOfferState.SELLING)
		{
			// Sold or cancelled: what actually sold
			Long costEach = madeCostEach != null ? madeCostEach : traded > 0 ? null : ownPrices(itemId).avgCost();
			return OfferInfo.sale(wiki, itemId, price, quantity, costEach, soldProfit, "Profit");
		}

		// Still selling: the whole offer, what has sold at what it fetched and the rest at the offer's price
		int total = offer.getTotalQuantity();
		int left = Math.max(0, total - traded);
		long offerPrice = offer.getPrice();
		Long avg = ownPrices(itemId).avgCost();
		long soldTaxEach = traded > 0 ? GeTax.perItem(itemId, price) : 0;
		long leftTaxEach = GeTax.perItem(itemId, offerPrice);
		long tax = soldTaxEach * traded + leftTaxEach * left;
		Long soldPart = traded == 0 ? Long.valueOf(0) : soldProfit != null ? soldProfit
				: avg != null ? Long.valueOf((price - soldTaxEach - avg) * traded) : null;
		Long leftPart = left == 0 ? Long.valueOf(0)
				: avg != null ? Long.valueOf((offerPrice - leftTaxEach - avg) * left) : null;
		Long profit = soldPart != null && leftPart != null ? Long.valueOf(soldPart + leftPart) : null;
		return OfferInfo.saleTotals(wiki, itemId, total, tax, avg != null ? avg : madeCostEach, profit, "Profit if sold");
	}

	/** The slot's sale as last looked up, kept for a couple of seconds as the screen asks every tick. */
	private int saleSlot = -1;
	private int saleItem;
	private int saleSold;
	private long saleAt;
	private long[] saleMade;

	/** What the profit tracker recorded for the slot's sale so far; looked up again when it sells more. */
	private long[] slotSale(int slot, int itemId, int sold)
	{
		long now = System.currentTimeMillis();
		if (slot != saleSlot || itemId != saleItem || sold != saleSold || now - saleAt > 2_000)
		{
			FlipTracker flips = flipTracker;
			saleMade = flips != null ? flips.slotSale(Market.forWorld(client), slot, itemId) : null;
			saleSlot = slot;
			saleItem = itemId;
			saleSold = sold;
			saleAt = now;
		}
		return saleMade;
	}

	/** "Latest Wiki INB: 1,475,000 / INS: 1,385,000", or null if the wiki has neither price. */
	static String wikiPriceLine(Long inb, Long ins)
	{
		if (inb == null && ins == null) return null;
		StringBuilder sb = new StringBuilder("Latest Wiki");
		if (inb != null) sb.append(" INB: ").append(QuantityFormatter.formatNumber(inb));
		if (inb != null && ins != null) sb.append(" /");
		if (ins != null) sb.append(" INS: ").append(QuantityFormatter.formatNumber(ins));
		return sb.toString();
	}

	// ── Sending GE data ───────────────────────────────────────────────────────

	private void sendOffersIfChanged(String reason)
	{
		clientThread.invokeLater(() ->
		{
			// The token may have been cleared since this was scheduled: then nothing is sent
			if (config.apiToken().isEmpty()) return;
			if (client == null
					|| client.getGrandExchangeOffers() == null
					|| client.getLocalPlayer()        == null)
			{
				log.debug("sendOffersIfChanged: client not ready, skipping");
				return;
			}
			// Only normal worlds' offers are sent: never Hardcore, Leagues, Deadman and so on
			if (Market.forWorld(client) != Market.OSRS) return;

			GrandExchangeOffer[]          offers    = client.getGrandExchangeOffers();
			List<Map<String, Object>>     offerList = new ArrayList<>();

			for (int i = 0; i < offers.length; i++)
			{
				GrandExchangeOffer    offer    = offers[i];
				Map<String, Object>   slotData = new HashMap<>();
				slotData.put("slot", i);

				if (offer == null || offer.getState() == GrandExchangeOfferState.EMPTY)
				{
					slotData.put("state", "EMPTY");
				}
				else
				{
					slotData.put("state",          offer.getState().toString());
					slotData.put("itemId",         offer.getItemId());
					slotData.put("quantitySold",   offer.getQuantitySold());
					slotData.put("totalQuantity",  offer.getTotalQuantity());
					slotData.put("price",          offer.getPrice());
				}
				offerList.add(slotData);
			}

			List<Map<String, Object>>          buyLimitList = new ArrayList<>();
			Map<Integer, BuyLimitTracker.Limit> tracked     = buyLimitTracker.getAllTracked();

			for (Map.Entry<Integer, BuyLimitTracker.Limit> entry : tracked.entrySet())
			{
				Map<String, Object> record = new HashMap<>();
				record.put("itemId",            entry.getKey());
				record.put("quantityBought",    entry.getValue().quantityBought);
				record.put("firstBuyTimestamp", entry.getValue().firstBuyTimestamp);
				buyLimitList.add(record);
			}

			String playerName  = client.getLocalPlayer().getName();
			long   accountHash = client.getAccountHash();

			Map<String, Object> payloadMap = new HashMap<>();
			payloadMap.put("playerName",  playerName);
			payloadMap.put("accountHash", accountHash);
			payloadMap.put("offers",      offerList);
			payloadMap.put("buyLimits",   buyLimitList);

			GEDataSender s = sender;
			if (s == null) return;
			// The reason is left out of the key, so the same data isn't sent twice just
			// because it was triggered differently.
			String dedupeKey = gson.toJson(payloadMap);
			payloadMap.put("reason", reason);
			String jsonPayload = gson.toJson(payloadMap);
			s.submit(jsonPayload, dedupeKey, config.apiToken());
		});
	}

	// ── Price / volume fetching ───────────────────────────────────────────────

	/** Fetch the prices of the game mode's market; returns the market fetched last. */
	Market fetchAllData()
	{
		// Again if the game mode changed while fetching: those prices were for the old market.
		Market m;
		do
		{
			m = market;
			lastAttemptMs = System.currentTimeMillis();
			fetchPrices(m);
		}
		while (m != market);
		return m;
	}

	/** Whether the last price fetch failed, so a wiki outage is warned about once. */
	private volatile boolean priceFetchFailing;

	private void fetchPrices(Market m)
	{
		PriceDataFetcher fetch = fetcher;
		FlippingMastermindsPanel shown = panel;
		if (fetch == null || shown == null) return;
		try
		{
			PriceDataFetcher.FetchResult result = fetch.fetchAll(m);
			// Locked with applyGameMode: stored only while this market is still the one in use
			synchronized (this)
			{
				if (m != market) return;
				// An incomplete fetch is retried the next time the panel opens or the player logs in.
				if (result.complete) lastFetchMs = System.currentTimeMillis();

				latestHigh = result.latest.high;
				latestLow  = result.latest.low;
				if (result.itemMeta != null) itemMeta = result.itemMeta;
				if (result.day != null && result.day.volume != null) dayVolume = result.day.volume;
			}
			priceFetchFailing = false;
			SwingUtilities.invokeLater(() ->
					shown.getProfitPanel().updatePrices(m, result.latest.high, result.latest.low));

			if (result.day == null || result.itemMeta == null)
			{
				// No price history or item names yet (their first fetch failed): the market
				// list can't be built, but the overlay and alerts still use the latest prices.
				SwingUtilities.invokeLater(shown::refreshButtonReset);
			}
			else
			{
				// Hand the panel this fetch's data directly rather than re-reading shared fields later.
				SwingUtilities.invokeLater(() -> shown.updateMovers(m,
						result.latest,
						result.day.prices, result.week.prices, result.month.prices, result.year.prices,
						result.itemMeta,
						result.day.volume, result.week.volume, result.month.volume, result.year.volume
				));
			}

			checkPriceAlerts(result.latest.baseline, m);
		}
		catch (Exception e)
		{
			// Warned once when the wiki stops answering, not every minute while it's down
			if (priceFetchFailing) log.debug("Failed to fetch price data: {}", e.toString());
			else log.warn("Failed to fetch price data: {}", e.toString());
			priceFetchFailing = true;
			SwingUtilities.invokeLater(shown::refreshButtonReset);
		}
	}

	// ── Price alert checking ─────────────────────────────────────────────────

	private void checkPriceAlerts(Map<Integer, Long> prices, Market m)
	{
		PriceAlertTracker.CheckResult result = priceAlertTracker.checkPrices(prices, m);

		boolean uiChanged = !result.newlyTriggered.isEmpty() || !result.newlyStale.isEmpty();

		if (uiChanged)
		{
			SwingUtilities.invokeLater(() -> {
				panel.getAlertPanel().rebuildAlertList();
				panel.notifyTab("alerts");
			});
		}

		for (PriceAlertTracker.PriceAlert alert : result.newlyTriggered)
		{
			String dir = alert.direction == PriceAlertTracker.Direction.BELOW
					? "fell to" : "rose to";
			String msg = alert.itemName + " " + dir + " "
					+ formatGpSimple(alert.triggeredPrice)
					+ " (target: " + formatGpSimple(alert.targetPrice) + ")";
			pendingChatMessages.add(msg);
			notifier.notify(config.priceAlertNotification(), "Flipping Masterminds: " + msg);
		}

		for (PriceAlertTracker.PriceAlert alert : result.newlyStale)
		{
			String dir = alert.direction == PriceAlertTracker.Direction.BELOW
					? "fall below" : "rise above";
			String msg = "Alert expired: " + alert.itemName
					+ " never " + dir + " " + formatGpSimple(alert.targetPrice)
					+ " within " + formatDurationSimple(alert.expiryMs) + ".";
			pendingChatMessages.add(msg);
			notifier.notify(config.priceAlertNotification(), "Flipping Masterminds: " + msg);
		}

		if (!pendingChatMessages.isEmpty() && loggedIn
				&& System.currentTimeMillis() - loginTime >= CHAT_READY_DELAY_MS)
		{
			flushPendingChatMessages();
		}
	}

	/** A chat message: sent now if chat is ready, otherwise once it is (see {@link #CHAT_READY_DELAY_MS}). */
	private void say(String message)
	{
		pendingChatMessages.add(message);
		if (loggedIn && System.currentTimeMillis() - loginTime >= CHAT_READY_DELAY_MS) flushPendingChatMessages();
	}

	private void flushPendingChatMessages()
	{
		if (!loggedIn) return;

		List<Integer> resets = new ArrayList<>();
		for (Integer id; (id = pendingLimitResets.poll()) != null; ) resets.add(id);
		if (resets.size() >= 5)
		{
			pendingChatMessages.add(resets.size() + " buy limits have reset. Check the Buy Limits tab.");
		}
		else
		{
			for (int itemId : resets)
			{
				pendingChatMessages.add("Buy limit reset: " + buyLimitItemName(itemId)
						+ ". 4-hour window expired, you can buy again.");
			}
		}

		// poll() hands each message to exactly one caller, so none is sent twice or lost
		// when two threads get here together.
		for (String msg; (msg = pendingChatMessages.poll()) != null; )
		{
			String formatted = new ChatMessageBuilder()
					.append(ChatColorType.HIGHLIGHT)
					.append("[FMM] ")
					.append(ChatColorType.NORMAL)
					.append(msg)
					.build();
			chatMessageManager.queue(QueuedMessage.builder()
					.type(ChatMessageType.GAMEMESSAGE)
					.runeLiteFormattedMessage(formatted)
					.build());
		}
	}

	/**
	 * Unlocks the special themes whose codes are in the settings: the one in the box, and every
	 * correct one entered before, which is remembered so the box can take the next. Each is checked
	 * again here, so editing the saved list unlocks nothing. Done off the client thread, as the hash
	 * is slow on purpose. The chat says so once when a theme is first unlocked, or when a code
	 * just typed is wrong.
	 */
	private void applyThemeCode(boolean typed)
	{
		String code = config.themeCode();
		String saved = configManager.getConfiguration(FlippingMastermindsConfig.GROUP, THEME_CODES_KEY);
		FlippingMastermindsPanel shown = panel;
		ScheduledExecutorService sched = scheduler;
		if (sched == null || shown == null) return;
		try
		{
			sched.execute(() -> unlockThemes(code, saved, typed, shown));
		}
		catch (RejectedExecutionException ignored)
		{
			// Shutting down
		}
	}

	private void unlockThemes(String code, String saved, boolean typed, FlippingMastermindsPanel shown)
	{
		Set<ProfitTheme> unlocked = EnumSet.noneOf(ProfitTheme.class);
		if (Boolean.parseBoolean(configManager.getConfiguration(FlippingMastermindsConfig.GROUP, SNOWFALL_HAT_KEY)))
		{
			unlocked.add(ProfitTheme.SNOWFALL);
		}
		List<String> keep = new ArrayList<>();
		for (String c : saved == null ? new String[0] : saved.split(","))
		{
			ProfitTheme t = ThemeCodes.themeFor(c);
			if (t != null && unlocked.add(t)) keep.add(ThemeCodes.normalise(c));
		}
		ProfitTheme typedTheme = ThemeCodes.themeFor(code);
		boolean newlyUnlocked = typedTheme != null && unlocked.add(typedTheme);
		if (newlyUnlocked)
		{
			keep.add(ThemeCodes.normalise(code));
			configManager.setConfiguration(FlippingMastermindsConfig.GROUP, THEME_CODES_KEY, String.join(",", keep));
		}
		themesUnlocked = unlocked;
		SwingUtilities.invokeLater(() -> shown.getProfitPanel().setCodeUnlocked(unlocked));
		// Said once: when a theme is first unlocked, or a newly typed code is wrong. A theme
		// that was already unlocked isn't announced again
		if (newlyUnlocked)
		{
			say("Theme code accepted: " + typedTheme + " is unlocked. Pick it under Theme in the settings.");
		}
		else if (typed && typedTheme == null && !ThemeCodes.normalise(code).isEmpty())
		{
			say("That theme code isn't right. Check it against the one from the Discord.");
		}
	}

	/**
	 * Unlocks Snowfall when a flip of 10K or more is made while wearing the original Santa hat,
	 * announced once. Runs on the client thread after each change to the flips; without the hat
	 * on it costs next to nothing, and the flips are only looked through while it is worn.
	 */
	private void checkSnowfallHat()
	{
		FlipTracker flips = flipTracker;
		if (flips == null || themesUnlocked.contains(ProfitTheme.SNOWFALL)) return;
		long account = flips.currentAccount();
		if (account == -1) return;
		// Linked flips numbered from here on are new since the last look, hat or not, so one made
		// without the hat doesn't count once it is put on. Those there before the first look don't count.
		long fromId = account == snowfallAccount ? snowfallFromId : Long.MAX_VALUE;
		snowfallAccount = account;
		snowfallFromId = flips.nextId();
		// While the login settles, trades caught up were made while logged out: they are passed
		// over (the number above moves past them), and sales from then never count (see snowfallSalesFrom)
		long now = System.currentTimeMillis();
		if (!loggedIn || now - loginTime < LOGIN_IGNORE_WINDOW_MS) return;
		if (!wearingSantaHat()) return;
		long salesFrom = snowfallSalesFrom;
		// The flips of the world the player is on, where the trade was just booked
		if (!flips.anyFlip(Market.forWorld(client), f -> SnowfallHat.counts(f, fromId, salesFrom, now))) return;
		configManager.setConfiguration(FlippingMastermindsConfig.GROUP, SNOWFALL_HAT_KEY, true);
		themesUnlocked = EnumSet.of(ProfitTheme.SNOWFALL, themesUnlocked.toArray(new ProfitTheme[0]));
		say("Ho ho ho! Santa saw that one. Snowfall is unlocked: pick it under Theme in the settings.");
		applyThemeCode(false);
	}

	private boolean wearingSantaHat()
	{
		ItemContainer worn = client.getItemContainer(net.runelite.api.gameval.InventoryID.WORN);
		if (worn == null) return false;
		Item head = worn.getItem(EquipmentInventorySlot.HEAD.getSlotIdx());
		return head != null && head.getId() == net.runelite.api.gameval.ItemID.SANTA_HAT;
	}

	// ── Buy limit reset detection ────────────────────────────────────────────

	private void checkBuyLimitResets()
	{
		List<Integer> resetItems = new ArrayList<>();
		synchronized (buyLimitTracker)
		{
			Set<Integer> currentItems = buyLimitTracker.getAllTracked().keySet();
			for (int itemId : knownBuyLimitItems)
			{
				if (!currentItems.contains(itemId))
				{
					resetItems.add(itemId);
				}
			}
			knownBuyLimitItems = new HashSet<>(currentItems);
		}

		if (resetItems.isEmpty()) return;

		// Turned into chat messages when they are sent, so resets that build up while
		// logged out are summarised in one line.
		pendingLimitResets.addAll(resetItems);

		notifier.notify(config.buyLimitNotification(), resetItems.size() == 1
				? "Flipping Masterminds: buy limit reset for " + buyLimitItemName(resetItems.get(0))
				: "Flipping Masterminds: " + resetItems.size() + " buy limits have reset");

		SwingUtilities.invokeLater(() -> panel.getBuyLimitPanel().rebuildList());

		if (loggedIn && System.currentTimeMillis() - loginTime >= CHAT_READY_DELAY_MS)
		{
			flushPendingChatMessages();
		}
	}

	private String buyLimitItemName(int itemId)
	{
		Map<Integer, ItemMeta> meta = itemMeta;
		ItemMeta im = meta != null ? meta.get(itemId) : null;
		return im != null ? im.name : "Item " + itemId;
	}

	private static String formatDurationSimple(long ms)
	{
		long hours = ms / (60 * 60 * 1000L);
		if (hours < 24) return hours + " hour" + (hours != 1 ? "s" : "");
		long days = hours / 24;
		if (days < 7)   return days + " day" + (days != 1 ? "s" : "");
		long weeks = days / 7;
		return weeks + " week" + (weeks != 1 ? "s" : "");
	}

	private static String formatGpSimple(long gp)
	{
		String s = FlippingMastermindsPanel.formatGp(gp);
		return s.endsWith(" gp") ? s : s + " gp";
	}

	// ── Guice providers ───────────────────────────────────────────────────────

	@Provides
	@Singleton
	BuyLimitTracker provideBuyLimitTracker(ConfigManager configManager)
	{
		return new BuyLimitTracker(configManager);
	}

	@Provides
	@Singleton
	PriceAlertTracker providePriceAlertTracker(ConfigManager configManager, Gson gson)
	{
		return new PriceAlertTracker(configManager, gson);
	}

	@Provides
	FlippingMastermindsConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(FlippingMastermindsConfig.class);
	}

	// ── Market favourites ────────────────────────────────────────────────────

	private static final String FAVOURITES_KEY = "favouriteItems";
	/** The player's own number for shuffling the Market tab's Recommended picks; never sent anywhere. */
	/** The newest {@link WhatsNew#VERSION} whose window has been opened. */
	private static final String WHATS_NEW_SEEN_KEY = "whatsNewSeen";
	/** The newest {@link WhatsNew#VERSION} the chat has told the player about. */
	private static final String WHATS_NEW_TOLD_KEY = "whatsNewTold";

	/**
	 * The first time a version with What's new runs: someone who used the plugin before (it has
	 * settings saved) gets the dot and the chat line for this version; a first install starts with
	 * it all read.
	 */
	private void startWhatsNew()
	{
		String group = FlippingMastermindsConfig.GROUP;
		if (configManager.getConfiguration(group, WHATS_NEW_SEEN_KEY) != null) return;
		boolean usedBefore = !configManager.getConfigurationKeys(group + ".").isEmpty();
		for (net.runelite.client.config.RuneScapeProfile profile : configManager.getRSProfiles())
		{
			if (usedBefore) break;
			usedBefore = !configManager.getRSProfileConfigurationKeys(group, profile.getKey(), "").isEmpty();
		}
		int start = usedBefore ? 0 : WhatsNew.VERSION;
		configManager.setConfiguration(group, WHATS_NEW_SEEN_KEY, start);
		configManager.setConfiguration(group, WHATS_NEW_TOLD_KEY, start);
	}

	private int whatsNewSeen()
	{
		return savedInt(WHATS_NEW_SEEN_KEY);
	}

	/** At the first login after the data folder couldn't be opened: say nothing is being saved. */
	private void tellDataFolderFailed()
	{
		if (!dataFolderFailed) return;
		dataFolderFailed = false;
		say("Couldn't open the plugin's data folder, so GE history and flips aren't being saved this session. "
				+ "Close anything that has files in .runelite/plugin-data open, then restart RuneLite.");
	}

	/** Once per version, at login: say in chat that there's something new, unless it's been read. */
	private void tellWhatsNew()
	{
		if (whatsNewSeen() >= WhatsNew.VERSION || savedInt(WHATS_NEW_TOLD_KEY) >= WhatsNew.VERSION) return;
		configManager.setConfiguration(FlippingMastermindsConfig.GROUP, WHATS_NEW_TOLD_KEY, WhatsNew.VERSION);
		say("Flipping Masterminds has been updated. Click the scroll beside the wiki button in its side panel to see what's new.");
	}

	/** A whole number saved in the settings; 0 if none or unreadable. */
	private int savedInt(String key)
	{
		String saved = configManager.getConfiguration(FlippingMastermindsConfig.GROUP, key);
		try
		{
			return saved != null ? Integer.parseInt(saved.trim()) : 0;
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	private static final String RECOMMEND_SEED_KEY = "recommendSeed";

	/** The player's own number for Recommended's shuffle, made the first time it's needed. */
	private long recommendSeed()
	{
		String saved = configManager.getConfiguration(FlippingMastermindsConfig.GROUP, RECOMMEND_SEED_KEY);
		if (saved != null)
		{
			try
			{
				return Long.parseLong(saved.trim());
			}
			catch (NumberFormatException ignored)
			{
				// Made again below
			}
		}
		long seed = new java.util.Random().nextLong();
		configManager.setConfiguration(FlippingMastermindsConfig.GROUP, RECOMMEND_SEED_KEY, seed);
		return seed;
	}
	/** The Profit tab's eye: whether Per flip, Win rate, In stock and Long-term if sold are hidden. */
	private static final String STATS_HIDDEN_KEY = "profitStatsHidden";
	/** Activity's long-term holds section is folded away. */
	private static final String LONG_TERM_COLLAPSED_KEY = "longTermCollapsed";
	/** The correct theme codes entered so far, so each stays unlocked once the box is cleared. */
	private static final String THEME_CODES_KEY = "unlockedThemeCodes";
	/** Snowfall was unlocked by a flip made in a Santa hat (see {@link SnowfallHat}). */
	private static final String SNOWFALL_HAT_KEY = "snowfallFestive";
	/** The special themes unlocked, by code or otherwise. */
	private volatile Set<ProfitTheme> themesUnlocked = EnumSet.noneOf(ProfitTheme.class);
	/** The account last looked at for Snowfall, and the number its next flip had then. Client thread. */
	private long snowfallAccount = -1;
	private long snowfallFromId = Long.MAX_VALUE;
	/** Sales recorded before this time never unlock Snowfall: they were caught up after login or start. */
	private volatile long snowfallSalesFrom = Long.MAX_VALUE;
	/** The Profit tab's Flips are added up By item. */
	private static final String BY_ITEM_KEY = "profitByItem";

	/** The items starred in the Market tab, saved with the plugin's settings as "4151,560,...". */
	private Set<Integer> loadFavourites()
	{
		Set<Integer> out = new HashSet<>();
		String raw = configManager.getConfiguration(FlippingMastermindsConfig.GROUP, FAVOURITES_KEY);
		if (raw == null || raw.isEmpty()) return out;
		for (String part : raw.split(","))
		{
			try
			{
				out.add(Integer.parseInt(part.trim()));
			}
			catch (NumberFormatException ignored)
			{
			}
		}
		return out;
	}

	private void saveFavourites(Set<Integer> favourites)
	{
		StringBuilder sb = new StringBuilder();
		for (int id : favourites)
		{
			if (sb.length() > 0) sb.append(',');
			sb.append(id);
		}
		configManager.setConfiguration(FlippingMastermindsConfig.GROUP, FAVOURITES_KEY, sb.toString());
	}

	// ── Accessors for GE overlay ─────────────────────────────────────────────

	/** The latest wiki prices for the GE in game: none on a world the wiki has no prices for. */
	Map<Integer, Long> getLatestHigh()
	{
		return showsWikiPrices() ? latestHigh : Collections.emptyMap();
	}

	Map<Integer, Long> getLatestLow()
	{
		return showsWikiPrices() ? latestLow : Collections.emptyMap();
	}

	Map<Integer, Long> getDayVolume()
	{
		return dayVolume;
	}

	/** An item's name from the wiki's item list, or null if it isn't loaded or known. Any thread. */
	String itemName(int itemId)
	{
		ItemMeta m = itemMeta.get(itemId);
		return m != null ? m.name : null;
	}

	Map<Integer, ItemMeta> getItemMeta()
	{
		return itemMeta;
	}

	/** The slot timers, saved per account in its RuneScape profile settings. */
	PriceGraphs getPriceGraphs()
	{
		return priceGraphs;
	}

	/** The game mode's market, for the GE slots' graphs. */
	Market getMarket()
	{
		return market;
	}

	synchronized SlotTimers getSlotTimers()
	{
		if (slotTimers == null) slotTimers = new SlotTimers(configManager);
		return slotTimers;
	}
}