package com.flippingmasterminds;

import net.runelite.client.config.*;

@ConfigGroup(FlippingMastermindsConfig.GROUP)
public interface FlippingMastermindsConfig extends Config
{
	String GROUP = "flippingmasterminds";

	// ── Sections ──────────────────────────────────────────────────────────────

	@ConfigSection(
			name = "Account",
			description = "Your Flipping Masterminds account and the game mode you play",
			position = 0
	)
	String accountSection = "account";

	@ConfigSection(
			name = "Market Panel",
			description = "The Market tab of the side panel, and what each item row shows",
			position = 1
	)
	String marketSection = "market";

	@ConfigSection(
			name = "Profit Tracker",
			description = "The Profit tab: your flips, their profit after tax, and your ranks",
			position = 2
	)
	String profitSection = "profit";

	@ConfigSection(
			name = "Grand Exchange",
			description = "Extra information shown on the Grand Exchange offer screens",
			position = 3
	)
	String geSection = "grandExchange";

	@ConfigSection(
			name = "GE Trade History",
			description = "Extended trade history, search and trade details in the GE history window",
			position = 4
	)
	String historySection = "tradeHistory";

	@ConfigSection(
			name = "Notifications",
			description = "Desktop notifications for price alerts and buy limit resets",
			position = 5
	)
	String notificationSection = "notifications";

	@ConfigSection(
			name = "Import",
			description = "Bring your profit history in from another flipping plugin",
			position = 6
	)
	String importSection = "import";

	// ── Account ───────────────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "geMonitoring",
			name = "GE Monitoring (Discord Alerts)",
			description = "Get alerts about your Grand Exchange offers on Discord. While this is on, your GE offers and buy limits are sent to the Flipping Masterminds API. Needs an API token",
			position = 0,
			section = accountSection,
			warning = "This feature submits your grand exchange offers and transactions, buy limits, IP address, RSN and account hash to a 3rd party server not controlled or verified by the RuneLite Developers."
	)
	default boolean geMonitoring()
	{
		return false;
	}

	// No warning here: RuneLite would show it each time the box loses focus
	@ConfigItem(
			keyName = "apiToken",
			name = "API Token",
			description = "Links GE Monitoring to your Discord, so your GE alerts reach you. Only used while GE Monitoring is on. Run /generate_api_token in the Flipping Masterminds Discord to get your token. Join at discord.gg/VnsS2PP4Vt",
			position = 1,
			section = accountSection,
			secret = true
	)
	default String apiToken()
	{
		return "";
	}

	@ConfigItem(
			keyName = "gameMode",
			name = "Game Mode",
			description = "Which prices to use, and whose flips the Profit tab shows: regular OSRS or Hardcore Worlds. Auto follows the world you are on (or last logged in to), including Leagues and Deadman for the Profit tab",
			position = 2,
			section = accountSection
	)
	default GameMode gameMode()
	{
		return GameMode.AUTO;
	}

	// ── Market Panel ──────────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "autoRefresh",
			name = "Auto Refresh Prices",
			description = "Automatically fetch the latest prices every minute (needed for price alerts to trigger)",
			position = 0,
			section = marketSection
	)
	default boolean autoRefresh()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showIcons",
			name = "Show Item Icons",
			description = "Show the item icon at the top left of each item row",
			position = 1,
			section = marketSection
	)
	default boolean showIcons()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showChange",
			name = "Show Price Change",
			description = "Show how much the price moved over the time range, in %, next to the current price",
			position = 3,
			section = marketSection
	)
	default boolean showChange()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showMargin",
			name = "Show Margin",
			description = "Show the margin after GE tax next to the buy and sell prices",
			position = 6,
			section = marketSection
	)
	default boolean showMargin()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showOfferPrices",
			name = "Show Buy and Sell Prices",
			description = "Show where to buy and where to sell (the latest insta-sell and insta-buy prices), and under each the time it last traded: green, yellow, orange or red by how fresh that is for the item. Hover for the exact price",
			position = 4,
			section = marketSection
	)
	default boolean showOfferPrices()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showVolume",
			name = "Show Volume",
			description = "Show the number of items traded over the last 24 hours",
			position = 5,
			section = marketSection
	)
	default boolean showVolume()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showPrices",
			name = "Show Current Price",
			description = "Show the current price under the item name",
			position = 2,
			section = marketSection
	)
	default boolean showPrices()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showWikiLink",
			name = "Show Wiki Link",
			description = "Show a button on each item row that opens the item on the OSRS Wiki prices site",
			position = 7,
			section = marketSection
	)
	default boolean showWikiLink()
	{
		return true;
	}

	// ── Profit Tracker ────────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "profitTracking",
			name = "Track Flip Profit",
			description = "Record your GE trades as they fill, even before you collect them, and show your profit in the Profit tab. Saved on this computer only, never sent anywhere",
			position = 0,
			section = profitSection
	)
	default boolean profitTracking()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showRanks",
			name = "Show Ranks",
			description = "Show the Flipping Masterminds ranks your flips have earned on the Profit tab",
			position = 1,
			section = profitSection
	)
	default boolean showRanks()
	{
		return true;
	}

	@ConfigItem(
			keyName = "profitTheme",
			name = "Theme",
			description = "Colour theme for the Profit tab, named after the ranks that unlock it: reach either rank in a name (or one above) to use it. Exit Liq/Pennies is brown and open to everyone; then Mercher/Trader (blue), Elite/Broker (orange), Midas/Tycoon (yellow), Mastermind/Magnate (green), Mogul (pink) and Kingpin (black and gold, with falling coins and platinum tokens). Supreme (red and black), Snowfall (icy blue, with falling snow) and Rainbow (rainbow outlines round the cards) are unlocked by codes instead, under Theme Code. A locked theme shows the default until you unlock it",
			position = 2,
			section = profitSection
	)
	default ProfitTheme profitTheme()
	{
		return ProfitTheme.DEFAULT;
	}

	@ConfigItem(
			keyName = "themeCode",
			name = "Theme Code",
			description = "A code that unlocks a special theme, such as Supreme, Snowfall or Rainbow. Get it from the Flipping Masterminds Discord (discord.gg/VnsS2PP4Vt). A correct code is remembered, so you can clear the box and enter another. Then pick the theme under Theme",
			position = 3,
			section = profitSection,
			secret = true
	)
	default String themeCode()
	{
		return "";
	}

	@ConfigItem(
			keyName = "themeAnimations",
			name = "Theme Animations",
			description = "Let the themes move: Kingpin's falling coins and gold glints, and Snowfall's snow. "
					+ "Turn off to hold them still where they are, which also saves a little CPU",
			position = 4,
			section = profitSection
	)
	default boolean themeAnimations()
	{
		return true;
	}

	// ── Grand Exchange ────────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "geOverlay",
			name = "Offer Slot Highlights",
			description = "Highlight open GE offers green (competitive), yellow (exactly the latest wiki price) or red (outside market range)",
			position = 0,
			section = geSection
	)
	default boolean geOverlay()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geLatestPrices",
			name = "Latest Prices in Examine Text",
			description = "Show the latest wiki insta-buy (INB) and insta-sell (INS) price under the item's examine text, both when setting up an offer and on the status screen of an offer you have placed",
			position = 1,
			section = geSection
	)
	default boolean geLatestPrices()
	{
		return true;
	}

	@ConfigItem(
			keyName = "fullGeOfferValues",
			name = "Full Values on Offer Slots",
			description = "Show exact amounts on the GE offer slots (130,311,121) instead of the game's shortened values (130.3M)",
			position = 2,
			section = geSection
	)
	default boolean fullGeOfferValues()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geSlotTimers",
			name = "Offer Slot Timers",
			description = "Show beside each open offer's Buy or Sell title a small stopwatch that fills as time passes since the offer last traded (or was placed), "
					+ "and empties when it trades again. It is full once the wait is long for the item, and green, yellow, orange or red by how long that is: "
					+ "worked out from how often the item usually trades, the same way as the trade times in the Market tab",
			position = 3,
			section = geSection
	)
	default boolean geSlotTimers()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geSlotMargins",
			name = "Overcut / Undercut Text",
			description = "Write over each open offer's progress bar how far its price is from the latest wiki price: "
					+ "\"Overcut by\" when it's above, \"Undercut by\" when it's below, or \"At market\". "
					+ "Only shown while Offer Slot Highlights is on",
			position = 4,
			section = geSection
	)
	default boolean geSlotMargins()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geSlotGraphs",
			name = "Offer Slot Graphs",
			description = "Show on the right of each open offer's Buy or Sell title the Market tab's graph symbol. "
					+ "Hover it for the item's last 24 hours with your offer plotted on it: when your price would have filled, how busy the item was, "
					+ "and how your price compares with the latest trades. Prices come from the OSRS Wiki",
			position = 6,
			section = geSection
	)
	default boolean geSlotGraphs()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geOfferInfo",
			name = "Tax and Profit in Examine Text",
			description = "On the offer setup and status screens, replace the item's examine text with the wiki prices (if shown), "
					+ "the GE tax in total and each, the break-even price and the profit after tax. A sale is measured against what "
					+ "the items cost you, a buy against selling at the wiki's insta-buy price",
			position = 5,
			section = geSection
	)
	default boolean geOfferInfo()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geOfferChips",
			name = "Offer Setup Chips",
			description = "While the GE asks for a price or quantity, show clickable chips in the chatbox: the wiki's insta-buy and insta-sell prices, "
					+ "your last buy and sell of the item, the break-even sale price, and the buy limit left. Click one to type it in, then press Enter",
			position = 4,
			section = geSection
	)
	default boolean geOfferChips()
	{
		return true;
	}

	@ConfigItem(
			keyName = "geSearchButton",
			name = "Market Items in GE Search",
			description = "While searching for an item to buy at the GE, show the Flipping Masterminds logo at the top left of the chatbox. "
					+ "Click it to list the items on the Market tab's page as the search results, so you can pick one without typing. "
					+ "Type or click it again to search as usual",
			position = 7,
			section = geSection
	)
	default boolean geSearchButton()
	{
		return true;
	}

	// ── GE Trade History ──────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "extendedGeHistory",
			name = "Extended History",
			description = "Record your trades locally and show older ones below the in-game GE history list",
			position = 0,
			section = historySection
	)
	default boolean extendedGeHistory()
	{
		return true;
	}

	@Range(min = 0, max = GeHistoryExtender.MAX_EXTRA_ROWS)
	@ConfigItem(
			keyName = "extendedGeHistorySize",
			name = "Extra Rows to Keep",
			description = "Maximum number of older trades to keep beyond the in-game history, up to 10,000. The newest 2,000 "
					+ "of them are shown in the history window; all of them are used by the profit tracker. Lowering this "
					+ "permanently deletes the oldest saved trades",
			position = 1,
			section = historySection
	)
	default int extendedGeHistorySize()
	{
		return 500;
	}

	@ConfigItem(
			keyName = "showTradeAge",
			name = "Show Trade Age",
			description = "Show how long ago each trade happened (e.g. 30m ago) under Bought/Sold",
			position = 2,
			section = historySection
	)
	default boolean showTradeAge()
	{
		return true;
	}

	@ConfigItem(
			keyName = "showTradeDetails",
			name = "Trade Details on Hover",
			description = "Hovering a row shows the exact time, price per item and today's wiki price",
			position = 3,
			section = historySection
	)
	default boolean showTradeDetails()
	{
		return true;
	}

	// ── Notifications ─────────────────────────────────────────────────────────

	@ConfigItem(
			keyName = "priceAlertNotification",
			name = "Price Alerts",
			description = "Desktop notification when a price alert triggers or expires",
			position = 0,
			section = notificationSection
	)
	default Notification priceAlertNotification()
	{
		return Notification.ON;
	}

	@ConfigItem(
			keyName = "buyLimitNotification",
			name = "Buy Limit Resets",
			description = "Desktop notification when a 4-hour buy limit window resets",
			position = 1,
			section = notificationSection
	)
	default Notification buyLimitNotification()
	{
		return Notification.OFF;
	}

	// ── Import ────────────────────────────────────────────────────────────────

	String IMPORT_FLIPPING_UTILITIES = "importFlippingUtilities";

	@ConfigItem(
			keyName = IMPORT_FLIPPING_UTILITIES,
			name = "Import from Flipping Utilities",
			description = "Tick to import your Flipping Utilities profit history. You'll be shown what will be replaced "
					+ "and asked to confirm first. Copy your files from .runelite/plugin-data/flipping-utilities into "
					+ "the folder it shows you. It unticks itself",
			position = 0,
			section = importSection
	)
	default boolean importFlippingUtilities()
	{
		return false;
	}
}
