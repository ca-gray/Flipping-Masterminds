package com.flippingmasterminds;

import com.flippingmasterminds.FlipMatching.OtherLot;
import com.flippingmasterminds.LedgerSaves.Saved;
import com.google.gson.Gson;
import lombok.extern.slf4j.Slf4j;

import net.runelite.client.util.Filepath;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Per-account ledger of the player's GE trades, used to work out flip profit.
 *
 * Every buy becomes a "lot" of stock. A sale is matched against the most recently bought
 * lots first; whatever it uses up becomes a completed {@link Flip}. Lots marked as a
 * long-term hold are skipped until the other stock of that item runs out, so quick flips
 * of an item never eat into a position the player is sitting on. A sale with no stock to
 * match is kept as a flip with an unknown cost until the GE history supplies the buy.
 *
 * Trades are kept apart per {@link Market}. The ledger is saved in the plugin's data
 * directory, one file per account, and is never sent anywhere.
 *
 * Safe to call from any thread; disk writes go to {@code ioExecutor}.
 */
@Slf4j
class FlipTracker
{
	/** Completed flips kept in detail; older ones are folded into the all-time totals. */
	static final int MAX_FLIPS = 10_000;
	/** How often a ledger file that couldn't be read is tried again while it looks unchanged. */
	static final long RETRY_UNREAD_MS = 30_000;
	/** How far a history row's time can be from a recorded sale's for the two to be the same trade. */
	private static final long SAME_TRADE_MS = 120_000;
	/** Flipping stock unsold after this long leaves the tracker, unless it is kept as a long-term hold. */
	static final long FLIP_STOCK_MS = TimeUnit.DAYS.toMillis(7);
	/**
	 * Nothing expires while a ledger has had no trade for longer than this: the clock is more
	 * likely set wrong than all the stock left untouched for a month. The next trade puts it right.
	 */
	static final long CLOCK_TRUST_MS = TimeUnit.DAYS.toMillis(30);
	/** How recently another client must have saved an account's ledger for it to maybe still be open there. */
	static final long LIVE_MS = TimeUnit.MINUTES.toMillis(10);
	/**
	 * Where numbering starts in a ledger kept while the account's file can't be read, so its
	 * numbers never match one the file already uses.
	 */
	private static final long UNREAD_IDS = 1L << 40;
	/** Pass to {@link #snapshot(Market, long)} for every account's flips together. */
	static final long ALL_ACCOUNTS = Long.MIN_VALUE;
	/** Pass to {@link #importInto(long, String, Imported, long)} for a new placeholder under the name given. */
	static final long NEW_ACCOUNT = Long.MIN_VALUE + 1;
	/** Ends the name of the copy of a ledger file made before an import changes it. */
	static final String IMPORT_BACKUP = ".before-fu-import";

	/** An account with a saved ledger. */
	static class AccountInfo
	{
		final long hash;
		/** The character's name, or null if it was never seen. */
		final String name;
		/** The account logged in now. */
		final boolean current;
		/** Made by an import for a character not seen yet; see {@link Data#placeholder}. */
		final boolean placeholder;

		AccountInfo(long hash, String name, boolean current)
		{
			this(hash, name, current, false);
		}

		AccountInfo(long hash, String name, boolean current, boolean placeholder)
		{
			this.hash = hash;
			this.name = name;
			this.current = current;
			this.placeholder = placeholder;
		}
	}

	/** Stock bought in one GE offer that hasn't been sold yet. */
	static class Lot
	{
		long id;
		Market market;
		int itemId;
		/** Items of this lot still unsold. */
		int quantity;
		/** Items the offer bought in all, for "3,000 of 5,000 left"; 0 for stock saved before it was kept. */
		int bought;
		/** What those unsold items cost in total. */
		long cost;
		long time;
		/**
		 * When its week as flipping stock started, if later than {@link #time}: imported stock
		 * counts from the import. 0 (as in files saved before it was kept) means from {@link #time}.
		 */
		long keptFrom;
		/** Part of a long-term hold: only sold from once the item's other stock is gone. */
		boolean hold;
		/** Found in the GE history rather than recorded when it was collected. */
		boolean fromHistory;
		/** The account it belongs to; only set in snapshots, never saved. */
		transient long account;

		Lot()
		{
		}

		Lot(Lot o)
		{
			account = o.account;
			id = o.id;
			market = o.market;
			itemId = o.itemId;
			quantity = o.quantity;
			bought = o.bought;
			cost = o.cost;
			time = o.time;
			keptFrom = o.keptFrom;
			hold = o.hold;
			fromHistory = o.fromHistory;
		}

		Market market()
		{
			return market != null ? market : Market.OSRS;
		}
	}

	/** Items sold, together with what they were bought for. */
	static class Flip
	{
		long id;
		Market market;
		int itemId;
		int quantity;
		/** Total paid for the items, or -1 if no buy was recorded for them. */
		long cost = -1;
		/** Total the items sold for, before tax. */
		long revenue;
		long tax;
		/** When the oldest of the items was bought; 0 if unknown. */
		long buyTime;
		/** When the items were sold; 0 if the GE history didn't say. */
		long sellTime;
		/** Sold out of a long-term hold. */
		boolean hold;
		/** The buy price, or the whole flip, came from the GE history. */
		boolean fromHistory;
		/** The GE history has been searched for this flip's buy. */
		boolean historyChecked;
		/** The player's other accounts whose stock some of the items came from; null if none. */
		List<Long> boughtOn;
		/** Made by linking buys and sales by hand, such as a transformation; null for an ordinary flip. */
		Linked linked;
		/** Its cost was typed in by the player, as no buy was found for it. */
		boolean costEntered;
		/** The account it belongs to; only set in snapshots, never saved. */
		transient long account;

		Flip()
		{
		}

		Flip(Flip o)
		{
			account = o.account;
			boughtOn = o.boughtOn != null ? new ArrayList<>(o.boughtOn) : null;
			id = o.id;
			market = o.market;
			itemId = o.itemId;
			quantity = o.quantity;
			cost = o.cost;
			revenue = o.revenue;
			tax = o.tax;
			buyTime = o.buyTime;
			sellTime = o.sellTime;
			hold = o.hold;
			fromHistory = o.fromHistory;
			historyChecked = o.historyChecked;
			costEntered = o.costEntered;
			// Never changed once made, so it is shared
			linked = o.linked;
		}

		Market market()
		{
			return market != null ? market : Market.OSRS;
		}

		/** Coins paid out besides the items, such as a decanting fee; only a linked flip has any. */
		long fees()
		{
			return linked != null ? linked.fees() : 0;
		}

		/** False while the cost is unknown; such flips don't count towards profit. */
		boolean matched()
		{
			return cost >= 0;
		}

		/** Profit after tax and fees; only meaningful when {@link #matched()}. */
		long profit()
		{
			return revenue - tax - cost - fees();
		}
	}

	/** What a linked flip was made of: the buys and sales put together by hand, and any fees. */
	static final class Linked
	{
		/** The name it is listed under, such as "Ruby" or "Prayer potion". */
		String name;
		List<Part> buys = new ArrayList<>();
		List<Part> sells = new ArrayList<>();
		List<Fee> fees = new ArrayList<>();

		long fees()
		{
			long total = 0;
			for (Fee f : fees) total += f.amount;
			return total;
		}
	}

	/** One buy or sale in a linked flip, or the part of it that was used. */
	static final class Part
	{
		int itemId;
		int quantity;
		/** What it cost (a buy) or sold for before tax (a sale). */
		long amount;
		/** A sale's GE tax. */
		long tax;
		long time;
		/** Came out of a long-term hold. */
		boolean hold;
	}

	/** A cost of a linked flip that isn't an item, such as a coin fee. */
	static final class Fee
	{
		String label;
		long amount;

		Fee()
		{
		}

		Fee(String label, long amount)
		{
			this.label = label;
			this.amount = amount;
		}
	}

	/**
	 * Something to put in a linked flip: some of one offer's unsold stock, some of an item's
	 * long-term hold, or some of a sale with no buy.
	 */
	static final class LinkSource
	{
		final boolean buy;
		/** For a buy: from the item's long-term hold rather than one offer. */
		final boolean hold;
		/** The lot's or the sale's number; unused for a hold. */
		final long id;
		final int itemId;
		final int quantity;

		LinkSource(boolean buy, boolean hold, long id, int itemId, int quantity)
		{
			this.buy = buy;
			this.hold = hold;
			this.id = id;
			this.itemId = itemId;
			this.quantity = quantity;
		}
	}

	/** Profit added up over a number of flips. */
	static class Totals
	{
		Market market;
		long profit;
		long tax;
		int flips;
		/** Profits of the flips big enough to count towards a play rank; null if none. */
		List<Long> bigProfits;

		void add(Flip f)
		{
			profit += f.profit();
			tax += f.tax;
			flips++;
			if (f.profit() >= Ranks.MIN_PLAY_PROFIT)
			{
				if (bigProfits == null) bigProfits = new ArrayList<>();
				bigProfits.add(f.profit());
			}
		}
	}

	/** All unsold stock of one item, either the held part or the flipping part. */
	static class Position
	{
		/** The account holding it. */
		long account;
		int itemId;
		boolean hold;
		int quantity;
		long cost;
		/** When the oldest of it was bought; 0 if unknown. */
		long since;
		/** When the first of it started its week as flipping stock (see {@link Lot#keptFrom}); 0 if unknown. */
		long expiryStart;
		/** Some of it was found in the GE history. */
		boolean fromHistory;
	}

	/** What reading the GE history changed in the ledger. */
	static class HistoryUpdate
	{
		/** Sales given their buy price, or added because they had not been recorded. */
		int sales;
		/** Purchases added to the stock. */
		int buys;
		long time;

		boolean any()
		{
			return sales > 0 || buys > 0;
		}
	}

	/** A copy of one market's ledger for the UI. */
	static class Snapshot
	{
		/** False until an account's ledger has been loaded (nobody has logged in yet). */
		boolean loaded;
		/** Unsold stock, oldest first. */
		List<Lot> lots = new ArrayList<>();
		/** Completed flips, newest first. */
		List<Flip> flips = new ArrayList<>();
		/** Flips too old to be kept in detail. */
		Totals archived = new Totals();
		/** Whether the GE history has ever been read for this account. */
		boolean historyRead;
		/** What the GE history last changed, or null if it changed nothing this session. */
		HistoryUpdate historyUpdate;
		/** Includes another account's flips, whose GE history can't be read from here. */
		boolean otherAccounts;
	}

	/**
	 * What has been recorded from the offer in one GE slot. Items are recorded as they trade,
	 * not when collected, so stock taken out of an offer still going (and sold) is counted.
	 * Saved, so a fill already recorded isn't counted again after a restart.
	 */
	static class SlotProgress
	{
		boolean buy;
		int itemId;
		/** The offer's size and price: with the item, what tells one offer from the next. */
		int total;
		long price;
		/** Items traded and coins spent (or received) recorded so far. */
		int traded;
		long spent;
		/** Whether the offer's end has been seen, and its trade counted against the GE history. */
		boolean finished;
		/** For a buy, the lot its items go into. */
		long lotId;
		/** For a sale, the flips its items made, so later fills add to them. */
		List<Long> flipIds = new ArrayList<>();

		boolean sameOffer(boolean buy, int itemId, int total, long price, int traded)
		{
			return this.buy == buy && this.itemId == itemId && this.total == total && this.price == price
					&& traded >= this.traded;
		}
	}

	/**
	 * Stock one account's sale took from another of the player's accounts: items bought on a GE
	 * alt and moved over to be sold. Kept in the seller's ledger, never written into the other
	 * account's: that account takes the items off its own stock when it next loads, so two
	 * RuneLite clients open at once never overwrite each other's ledger.
	 */
	static class Claim
	{
		long id;
		long account;
		long lotId;
		int quantity;

		/** How the account the stock came from knows it has already taken this claim off. */
		String key(long claimant)
		{
			return claimant + ":" + id;
		}
	}

	static class Data
	{
		/** Ledgers made since {@link #handled} has counted every trade. */
		static final int COUNTED = 2;

		/** 1 for a ledger from before the counts were kept, as old files are read. */
		int version = 1;
		/** For a ledger from before the counts were kept, when they started being; 0 if they always were. */
		long countsSince;
		long nextId = 1;
		/** Oldest first. */
		List<Lot> lots;
		/** Newest first. */
		List<Flip> flips;
		List<Totals> archived;
		/** When this ledger started recording; earlier trades can only come from the GE history. */
		long trackingStart;
		/** When the normal worlds' GE history was last read; 0 if never. */
		long historyRead;
		/** The same for every other economy, by its id. */
		Map<String, Long> marketHistoryRead;
		/** How many trades of each kind are already in the ledger; see {@link LedgerRules#tradeKey}. */
		Map<String, Integer> handled;
		/** The character's name, for telling accounts apart; null until it is seen. */
		String accountName;
		/** Names the character had before, oldest first; null if it has never changed. */
		List<String> formerNames;
		/** How much of the offer in each normal-world GE slot is already recorded, by slot. */
		Map<Integer, SlotProgress> slots;
		/**
		 * The same for every other economy (Hardcore, Leagues and so on), which has GE slots of
		 * its own: by its id, then by slot. Kept apart from {@link #slots} so older versions of the
		 * plugin can still read the file.
		 */
		Map<String, Map<Integer, SlotProgress>> marketSlots;
		/** Stock this account's sales took from the player's other accounts. */
		List<Claim> claims;
		/** Other accounts' claims on this account's stock that have been taken off it. */
		Set<String> appliedClaims;
		/**
		 * Made by an import for a character not seen yet, under a made-up hash. It is merged into
		 * the real account the first time that character logs in.
		 */
		boolean placeholder;
		/** When each item's flipping stock last left by expiry, by {@link LedgerRules#expiredKey}; only kept for a week. */
		Map<String, Long> expired;
		/**
		 * When each character's trades were last imported into each economy, by
		 * {@link LedgerMerge#importKey}: the moment the import replaced trades up to. Another
		 * character's import landing here later is added, not put in place.
		 */
		Map<String, Long> imports;
		/** Brought up to date from an older version when read, so it is to be saved. Never saved. */
		transient boolean migrated;

		/** A ledger for an account with none yet. */
		static Data fresh()
		{
			Data d = new Data();
			d.version = COUNTED;
			d.fillDefaults();
			return d;
		}

		void fillDefaults()
		{
			LedgerRules.fillDefaults(this);
		}

		/** An economy's GE slots; null if it has none yet and {@code create} is false. */
		Map<Integer, SlotProgress> slotsOf(Market market, boolean create)
		{
			if (market == null || market == Market.OSRS) return slots;
			Map<Integer, SlotProgress> m = marketSlots.get(market.name());
			if (m == null && create)
			{
				m = new HashMap<>();
				marketSlots.put(market.name(), m);
			}
			return m;
		}

		/** When an economy's GE history was last read; 0 if never. */
		long historyRead(Market market)
		{
			if (market == null || market == Market.OSRS) return historyRead;
			return marketHistoryRead.getOrDefault(market.name(), 0L);
		}

		void setHistoryRead(Market market, long time)
		{
			if (market == null || market == Market.OSRS) historyRead = time;
			else marketHistoryRead.put(market.name(), time);
		}
	}

	/** Plugin data directory, or null if it couldn't be opened (the ledger is then kept in memory only). */
	private final Filepath directory;
	/** The ledgers in it, one per account: flips-[name-]hash.json. Writes are made one at a time, locked on this. */
	private final AccountFiles files;
	/** Counts the ledgers turned into text, so an older one finishing its write late never replaces a newer. */
	private long savesStarted;
	private final Gson gson;
	private final Executor ioExecutor;
	private volatile long sessionStart = System.currentTimeMillis();
	/** The time, for telling how old stock is; replaceable for tests. */
	private LongSupplier clock = System::currentTimeMillis;
	/** Other accounts' ledgers, read for viewing only, and each file's stamp when read. */
	private final Map<Long, Data> others = new HashMap<>();
	private final Map<Long, AccountFiles.Stamp> othersRead = new HashMap<>();
	/** What this client knows of each ledger file, and its writes of them. */
	private final LedgerSaves saves;
	/**
	 * Whole ledgers of accounts no longer logged in whose save failed, to be written once it can
	 * be. Read in place of the file meanwhile.
	 */
	private final Map<Long, Data> pendingSaves = new HashMap<>();
	/** The ledger files in the folder, listed at most once per call; null until needed. */
	private Map<Long, Filepath> listing;
	/** Trades recorded on accounts whose file couldn't be read, to be added to it once it can. */
	private final Map<Long, Data> unread = new HashMap<>();

	private long accountHash = -1;
	/** The account logged in, for reading without the lock; -1 for none. */
	private volatile long current = -1;
	private Data data;
	private boolean dirty;
	/** The logged-in account's file couldn't be read: the ledger holds only what was recorded since, and is never saved over it. */
	private boolean blocked;
	/** A save of the logged-in account's ledger failed, and is to be tried again. */
	private boolean unsaved;
	/** Saves of the logged-in account's ledger being written outside the lock. */
	private int writing;
	/** While blocked: when its file was last tried, and how it looked then, so it isn't tried on every trade. */
	private long unreadTried;
	private AccountFiles.Stamp unreadStamp;
	private HistoryUpdate historyUpdate;
	/** The economy whose GE history {@link #historyUpdate} is of. */
	private Market historyUpdateMarket;
	private volatile Runnable listener;

	FlipTracker(Filepath directory, Gson gson, Executor ioExecutor)
	{
		this.directory  = directory;
		this.files      = new AccountFiles(directory, "flips");
		this.saves      = new LedgerSaves(directory, files);
		this.gson       = gson;
		this.ioExecutor = ioExecutor;
	}

	/** Where the ledger's disk work runs; long jobs on the ledger, such as an import, can run there too. */
	Executor ioExecutor()
	{
		return ioExecutor;
	}

	/** Called (on whichever thread made the change) whenever the ledger changes. */
	void setListener(Runnable listener)
	{
		this.listener = listener;
	}

	/** When the session started: when RuneLite did, or when it was last reset. */
	long sessionStart()
	{
		return sessionStart;
	}

	void setClock(LongSupplier clock)
	{
		this.clock = clock;
	}

	/** Start a new session from now. */
	void resetSession()
	{
		sessionStart = System.currentTimeMillis();
		changed(false);
	}

	/** The account logged in now, or -1 for none. Doesn't wait for the lock, so safe on the Swing thread. */
	long currentAccount()
	{
		return current;
	}

	/**
	 * The number the logged-in account's next flip or lot will get, or -1 if none is loaded.
	 * Numbers only go up, so everything made from now on is numbered at least this.
	 */
	synchronized long nextId()
	{
		return data != null ? data.nextId : -1;
	}

	/** Whether any of the logged-in account's flips in the market passes the test, looked at in place rather than copied. */
	synchronized boolean anyFlip(Market market, Predicate<Flip> test)
	{
		if (data == null) return false;
		for (Flip f : data.flips)
		{
			if (f.market() == market && test.test(f)) return true;
		}
		return false;
	}

	/** The trades a flip of the account logged in was made of, by its number; null if there's no dated flip with it. */
	synchronized GeHistoryFilter.FlipWindow flipWindow(long id)
	{
		if (data == null) return null;
		return LedgerViews.flipWindow(data, id);
	}

	/**
	 * Remember the account's character name, for telling accounts apart. A ledger with nothing in
	 * it yet isn't written just for this; the name is saved with its first trade.
	 */
	void setAccountName(long hash, String name)
	{
		if (name == null || name.isEmpty() || !ensureAccount(hash)) return;
		boolean merged = mergePlaceholder(hash, name);
		boolean save;
		synchronized (this)
		{
			if (hash != accountHash || data == null || name.equals(data.accountName))
			{
				save = false;
			}
			else
			{
				// A name change: the old name is kept, and the file takes the new one when saved
				if (data.accountName != null && !data.placeholder)
				{
					if (data.formerNames == null) data.formerNames = new ArrayList<>();
					if (!data.formerNames.contains(data.accountName)) data.formerNames.add(data.accountName);
				}
				data.accountName = name;
				save = !data.flips.isEmpty() || !data.lots.isEmpty() || !data.archived.isEmpty();
			}
		}
		if (save || merged) changed(true);
	}

	/**
	 * The accounts with flips or stock in a game mode, the one logged in first. The logged-in
	 * account is always included, as its next trades are of that mode.
	 */
	synchronized List<AccountInfo> accounts(Market market)
	{
		listing = null;
		List<AccountInfo> out = new ArrayList<>();
		if (data != null) out.add(new AccountInfo(accountHash, data.accountName, true));
		for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
		{
			long hash = e.getKey();
			if (data != null && hash == accountHash) continue;
			Data d = readOther(hash, e.getValue());
			if (d != null && LedgerViews.hasTrades(d, market)) out.add(new AccountInfo(hash, d.accountName, false));
		}
		return out;
	}

	/**
	 * Every economy with flips, stock or archived totals in any of the player's ledgers, in the
	 * order of {@link Market#known()}. Reads the other accounts' ledgers, so not for the Swing thread.
	 */
	synchronized List<Market> marketsWithData()
	{
		listing = null;
		List<Data> ledgers = new ArrayList<>();
		if (data != null) ledgers.add(data);
		for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
		{
			long hash = e.getKey();
			if (data != null && hash == accountHash) continue;
			Data d = readOther(hash, e.getValue());
			if (d != null) ledgers.add(d);
		}
		// Ledgers whose save is waiting aren't always in the folder
		for (Map.Entry<Long, Data> e : pendingSaves.entrySet())
		{
			if (!ledgers.contains(e.getValue())) ledgers.add(e.getValue());
		}
		return LedgerViews.markets(ledgers);
	}

	/**
	 * The accounts with a ledger file in the data folder, and their files. The folder is listed
	 * once per call into the tracker: each call that can need it starts by clearing {@link #listing}.
	 */
	private Map<Long, Filepath> savedAccounts()
	{
		if (listing == null) listing = files.all();
		return listing;
	}

	/** Another account's ledger, read again only when its file has changed; null if it can't be read. */
	private Data readOther(long hash)
	{
		return readOther(hash, savedAccounts().get(hash), false);
	}

	private Data readOther(long hash, Filepath file)
	{
		return readOther(hash, file, false);
	}

	/**
	 * @param fresh read the file even if it looks unchanged, as before changing it: a save made
	 *              elsewhere within the file system's time step may leave the stamp as it was
	 */
	private Data readOther(long hash, Filepath file, boolean fresh)
	{
		// A ledger whose save failed is newer than its file
		Data pending = pendingSaves.get(hash);
		if (pending != null) return pending;
		if (file == null || !file.exists()) return null;
		AccountFiles.Stamp stamp = AccountFiles.stamp(file);
		if (!fresh && stamp != null && stamp.equals(othersRead.get(hash)) && others.containsKey(hash)) return others.get(hash);
		try (Reader reader = file.openReader())
		{
			Data d = gson.fromJson(reader, Data.class);
			if (d == null) return null;
			d.fillDefaults();
			others.put(hash, d);
			if (stamp != null) othersRead.put(hash, stamp);
			else othersRead.remove(hash);
			return d;
		}
		catch (Exception e)
		{
			log.debug("Could not read flip ledger {}: {}", file, e.toString());
			return null;
		}
	}

	/** Load an account's ledger on the IO thread so the first trade doesn't wait for the disk. */
	void preload(long hash)
	{
		if (hash == -1) return;
		try
		{
			ioExecutor.execute(() -> ensureAccount(hash));
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	/**
	 * Switch to the given account, reading its ledger from disk if it isn't loaded, or if another
	 * RuneLite client has saved it since this one last read or wrote it.
	 */
	boolean ensureAccount(long hash)
	{
		if (hash == -1) return false;
		boolean save;
		synchronized (this)
		{
			listing = null;
			if (hash == accountHash && data != null)
			{
				if (!refreshCurrent()) return true;
			}
			else
			{
				flush();
				if (blocked && data != null && hasAnything(data))
				{
					// Kept until the account's file can be read again, rather than lost
					unread.put(accountHash, data);
				}
				else if (unsaved && data != null)
				{
					// Kept and saved later, rather than lost
					log.warn("The flip ledger of {} could not be saved; it is kept and tried again", accountHash);
					pendingSaves.put(accountHash, data);
				}
				dirty = false;
				unsaved = false;
				accountHash = hash;
				historyUpdate = null;
				historyUpdateMarket = null;
				loadCurrent(hash);
				current = hash;
			}
			save = unsaved;
			save |= LedgerRules.dropStale(data, clock.getAsLong(), 0);
			save |= settleClaims();
		}
		changed(save);
		return true;
	}

	/**
	 * Bring the logged-in account's ledger up to date with its file: try again to read one that
	 * couldn't be read, or read again one another RuneLite client has saved since. Under the lock.
	 *
	 * @return whether it was read
	 */
	private boolean refreshCurrent()
	{
		if (blocked) return retryUnread();
		if (writing > 0 || !saves.changedElsewhere(accountHash)) return false;
		// Another client has saved this account since: what's here is out of date
		if (dirty || unsaved)
		{
			log.warn("The flip ledger of {} was saved by another RuneLite client; changes made here since this client last saved it are dropped", accountHash);
		}
		dirty = false;
		unsaved = false;
		loadCurrent(accountHash);
		return true;
	}

	/** Read the logged-in account's ledger into {@link #data}, adding anything kept for it while its file couldn't be read. */
	private void loadCurrent(long hash)
	{
		Data pending = pendingSaves.remove(hash);
		if (pending != null)
		{
			if (!saves.changedElsewhere(hash))
			{
				// Its last save failed, so what was kept is newer than the file
				blocked = false;
				data = pending;
				unsaved = true;
				return;
			}
			log.warn("The flip ledger of {} was saved by another RuneLite client after a save here failed; the changes made here are dropped", hash);
		}
		Data loaded = readOwn(hash, false);
		Data kept = unread.remove(hash);
		if (loaded == null)
		{
			blocked = true;
			unreadTried = System.currentTimeMillis();
			unreadStamp = AccountFiles.stamp(savedAccounts().get(hash));
			data = kept != null ? kept : unreadLedger();
			return;
		}
		blocked = false;
		data = loaded;
		if (loaded.migrated)
		{
			// Brought up to date from an older version: saved so it isn't done again
			loaded.migrated = false;
			unsaved = true;
		}
		if (kept != null)
		{
			LedgerMerge.mergeRecorded(data, kept);
			unsaved = true;
		}
	}

	/** An empty ledger to record into while the account's file can't be read. */
	private static Data unreadLedger()
	{
		Data d = Data.fresh();
		d.nextId = UNREAD_IDS;
		return d;
	}

	/**
	 * Try again to read the logged-in account's file, which couldn't be read before. Once it can
	 * be, what was recorded meanwhile is added to it, and it is to be saved. A file that looks as
	 * it did is only tried every {@link #RETRY_UNREAD_MS}, as this runs on every trade.
	 *
	 * @return whether it could be read
	 */
	private boolean retryUnread()
	{
		listing = null;
		long now = System.currentTimeMillis();
		AccountFiles.Stamp stamp = AccountFiles.stamp(savedAccounts().get(accountHash));
		if (stamp != null && stamp.equals(unreadStamp) && now - unreadTried >= 0 && now - unreadTried < RETRY_UNREAD_MS) return false;
		unreadTried = now;
		unreadStamp = stamp;
		Data loaded = readOwn(accountHash, true);
		if (loaded == null) return false;
		loaded.migrated = false;
		LedgerMerge.mergeRecorded(loaded, data);
		data = loaded;
		blocked = false;
		unsaved = true;
		log.info("The flip ledger of {} could be read again; trades recorded meanwhile were added to it", accountHash);
		return true;
	}

	private static boolean hasAnything(Data d)
	{
		return !d.lots.isEmpty() || !d.flips.isEmpty() || !d.archived.isEmpty() || !d.claims.isEmpty()
				|| !d.handled.isEmpty() || !d.slots.isEmpty() || !d.marketSlots.isEmpty();
	}

	/**
	 * Read an account's own ledger from its file: a new one if it has none (or it was broken and
	 * has been set aside), or null if the file is there but couldn't be read just now.
	 *
	 * @param retry a read tried again: the error was logged in full the first time
	 */
	private Data readOwn(long hash, boolean retry)
	{
		Filepath file = directory != null ? savedAccounts().get(hash) : null;
		AccountFiles.Stamp stamp = AccountFiles.stamp(file);
		Data d;
		try
		{
			d = files.read(file, gson, Data.class);
		}
		catch (AccountFiles.Unreadable e)
		{
			if (retry) log.debug("Still can't read the flip ledger of {}: {}", hash, e.toString());
			else log.warn("Could not read the flip ledger of {}; it won't be saved over until it can be", hash, e);
			return null;
		}
		// Gone if it was set aside as broken
		if (file != null && file.exists()) saves.remember(hash, file, stamp, false);
		else saves.forget(hash);
		if (d == null) return Data.fresh();
		d.fillDefaults();
		return d;
	}

	/**
	 * Whether another RuneLite client may have this account logged in now: its ledger was saved
	 * in the last {@link #LIVE_MS}, and not by this client. A change made to it from here could
	 * then be written over when that client next saves.
	 */
	synchronized boolean maybeLiveElsewhere(long hash)
	{
		if (data != null && hash == accountHash) return false;
		listing = null;
		AccountFiles.Stamp stamp = AccountFiles.stamp(savedAccounts().get(hash));
		if (stamp == null || stamp.equals(saves.wrote(hash))) return false;
		return System.currentTimeMillis() - stamp.time < LIVE_MS;
	}

	// ── Recording trades ─────────────────────────────────────────────────────

	/**
	 * Record a finished GE trade. The game's offers come in through {@link #recordOffer}, which
	 * records them as they fill; this records a whole trade at once, as the tests do.
	 *
	 * @param total coins paid for a buy, or received before tax for a sale
	 */
	void recordTrade(Market market, boolean buy, int itemId, int quantity, long total, long time)
	{
		synchronized (this)
		{
			if (data == null || quantity <= 0 || total < 0) return;
			listing = null;
			data.handled.merge(LedgerRules.tradeKey(market, buy, itemId, quantity), 1, Integer::sum);
			LedgerRules.dropStale(data, clock.getAsLong(), time);
			settleClaims();
			if (buy)
			{
				Lot lot = new Lot();
				lot.id = data.nextId++;
				lot.market = market;
				lot.itemId = itemId;
				lot.quantity = quantity;
				lot.bought = quantity;
				lot.cost = total;
				lot.time = time;
				data.lots.add(lot);
			}
			else
			{
				recordSale(market, itemId, quantity, total, time, true);
			}
		}
		changed(true);
	}

	/**
	 * Record what an offer has traded since it was last seen. Each fill is recorded as it
	 * happens: a buy's items all go into one lot, and a sale's into the same flips, so an offer
	 * that fills bit by bit still makes one card. When the offer ends, its whole trade is
	 * counted against the GE history, which lists the offer once, so it isn't taken in again.
	 *
	 * @param total   the offer's size
	 * @param traded  items traded so far
	 * @param spent   coins paid so far for a buy, or received before tax for a sale
	 * @param finished whether the offer is complete or cancelled
	 * @return whether any items were recorded
	 */
	boolean recordOffer(Market market, int slot, boolean buy, int itemId, int total, long price,
						int traded, long spent, boolean finished, long time)
	{
		boolean recorded = false;
		boolean save = false;
		synchronized (this)
		{
			if (data == null || traded < 0) return false;
			// Each economy has GE slots of its own
			Map<Integer, SlotProgress> slots = data.slotsOf(market, true);
			SlotProgress p = slots.get(slot);
			if (p == null || !p.sameOffer(buy, itemId, total, price, traded))
			{
				p = new SlotProgress();
				p.buy = buy;
				p.itemId = itemId;
				p.total = total;
				p.price = price;
				slots.put(slot, p);
			}

			int n = traded - p.traded;
			long coins = spent - p.spent;
			if (n > 0 && coins >= 0)
			{
				listing = null;
				LedgerRules.dropStale(data, clock.getAsLong(), time);
				settleClaims();
				if (buy) FlipMatching.addToLot(data, market, p, n, coins, time);
				else FlipMatching.addToSale(data, p, recordSale(market, p.itemId, n, coins, time, true));
				p.traded = traded;
				p.spent = spent;
				recorded = true;
			}
			if (finished && !p.finished)
			{
				p.finished = true;
				if (traded > 0) data.handled.merge(LedgerRules.tradeKey(market, buy, itemId, traded), 1, Integer::sum);
				save = true;
			}
		}
		// The progress is saved too, so nothing is counted twice after a restart
		if (recorded || save) changed(true);
		return recorded;
	}

	/**
	 * What the sale in one of an economy's GE slots has made so far, from the flips it recorded
	 * with a known cost: {profit, cost, quantity}. Null if it isn't a sale of this item or none of
	 * it has a known cost.
	 */
	synchronized long[] slotSale(Market market, int slot, int itemId)
	{
		if (data == null) return null;
		return LedgerViews.slotSale(data, market, slot, itemId);
	}

	/** Forget the offer in one of an economy's GE slots once it has been collected and the slot is empty. */
	void clearSlot(Market market, int slot)
	{
		boolean removed = false;
		synchronized (this)
		{
			Map<Integer, SlotProgress> slots = data != null ? data.slotsOf(market, false) : null;
			if (slots != null)
			{
				removed = slots.remove(slot) != null;
				if (slots.isEmpty() && slots != data.slots) data.marketSlots.remove(market.name());
			}
		}
		if (removed) changed(true);
	}

	/**
	 * @param keepUnmatched keep the part of the sale with no stock to match as a flip of unknown cost
	 * @return the flips made
	 */
	private List<Flip> recordSale(Market market, int itemId, int quantity, long total, long time, boolean keepUnmatched)
	{
		// A sale as it happens can use stock moved over from the player's other accounts; one
		// filled in from the GE history can't, as it may have been made before the move
		List<OtherLot> others = keepUnmatched && mayBorrow(market, itemId, time)
				? otherStock(market, itemId) : Collections.emptyList();
		return FlipMatching.recordSale(data, market, itemId, quantity, total, time, keepUnmatched, others);
	}

	/**
	 * Whether a sale can use stock from the player's other accounts. Not when the seller's own
	 * flipping stock of the item expired within the last {@link #FLIP_STOCK_MS}: the sale is more
	 * likely of those items, which the seller still had, than of another account's.
	 */
	private boolean mayBorrow(Market market, int itemId, long time)
	{
		Long gone = data.expired.get(LedgerRules.expiredKey(market, itemId));
		long now = time > 0 ? time : clock.getAsLong();
		return gone == null || now - gone > FLIP_STOCK_MS;
	}

	/** The item's stock on the player's other accounts in the market; see {@link ClaimSettlement#otherStock}. */
	private List<OtherLot> otherStock(Market market, int itemId)
	{
		long now = clock.getAsLong();
		return ClaimSettlement.otherStock(accountHash, data, savedAccounts(), this::readOther, market, itemId, now);
	}

	/**
	 * How much of each of an account's lots other accounts' sales have claimed that it hasn't
	 * taken off yet, by lot.
	 */
	private Map<Long, Integer> pendingClaims(long owner, Data ownerData)
	{
		return ClaimSettlement.pendingClaims(accountHash, data, savedAccounts(), this::readOther, owner, ownerData);
	}

	/**
	 * Bring the logged-in account up to date with the player's other accounts; see
	 * {@link ClaimSettlement#settle}. Only this account's ledger is changed.
	 *
	 * @return whether anything changed
	 */
	private boolean settleClaims()
	{
		if (data == null) return false;
		return ClaimSettlement.settle(accountHash, data, savedAccounts(), this::readOther);
	}

	/** What the logged-in account last paid and got for an item, and what its held stock cost. */
	static final class ItemPrices
	{
		/** Price each of the newest buy and sale; 0 if none. */
		long lastBuy;
		long lastSell;
		/** Held stock of the item, flipping and long-term, and what it cost in all. */
		int held;
		long heldCost;

		Long avgCost()
		{
			return held > 0 ? heldCost / held : null;
		}
	}

	/** The logged-in account's own prices for an item, without copying the ledger. */
	synchronized ItemPrices itemPrices(Market market, int itemId)
	{
		if (data == null) return new ItemPrices();
		return LedgerViews.itemPrices(data, market, itemId);
	}

	/** The character name saved for an account, or null. */
	synchronized String accountName(long hash)
	{
		if (data != null && hash == accountHash) return data.accountName;
		listing = null;
		Data d = readOther(hash);
		return d != null ? d.accountName : null;
	}

	/** {@code part} out of {@code whole} items' share of {@code amount}, rounded down, without overflowing. */
	static long share(long amount, int part, int whole)
	{
		if (part >= whole) return amount;
		return amount / whole * part + amount % whole * part / whole;
	}

	// ── GE history ───────────────────────────────────────────────────────────

	/**
	 * Fill in the ledger from the GE history. Going through the trades from the oldest:
	 * purchases the ledger never saw become stock, sales with no recorded buy take their cost
	 * from that stock, and sales the ledger never saw (made on another device) are added. What
	 * remains unsold is added to the holdings. Every trade is only ever taken in once, so stock
	 * the player has removed doesn't come back.
	 *
	 * @param newestFirst the history as listed in game, with the archived rows after it
	 * @return what changed
	 */
	HistoryUpdate reconcile(Market market, List<GeHistoryEntry> newestFirst)
	{
		HistoryUpdate update = new HistoryUpdate();
		boolean save;
		synchronized (this)
		{
			// A ledger kept while the account's file can't be read has none of the trades already
			// counted: everything would be taken in, and again once it joins the file
			if (data == null || blocked) return update;
			save = data.historyRead(market) == 0;
			data.setHistoryRead(market, System.currentTimeMillis());
			save |= HistoryReconcile.apply(data, market, newestFirst, update);
			if (update.any())
			{
				historyUpdate = update;
				historyUpdateMarket = market;
			}
		}
		if (save) changed(true);
		return update;
	}

	// ── Manual changes ───────────────────────────────────────────────────────

	/**
	 * Apply a change to an account's ledger, the logged-in one or another of the player's, and
	 * save it.
	 *
	 * @param edit makes the change; returns false if there was nothing to change
	 * @return false if the ledger couldn't be read or nothing changed
	 */
	private boolean change(long account, Predicate<Data> edit)
	{
		boolean current;
		synchronized (this)
		{
			listing = null;
			current = data != null && account == accountHash;
			// Another account's file is read afresh, so a save made elsewhere a moment ago isn't missed
			Data d = current ? data : readOther(account, savedAccounts().get(account), true);
			if (d == null || !edit.test(d)) return false;
			if (!current) saveOther(account, d);
		}
		changed(current);
		return true;
	}

	/** Write another account's ledger, and remember it as read so it isn't read again. */
	private boolean saveOther(long account, Data d)
	{
		boolean written = saves.store(account, d.accountName, gson.toJson(d), ++savesStarted, false) == Saved.WRITTEN;
		Filepath file = saves.fileOf(account);
		AccountFiles.Stamp stamp = written && file != null ? saves.seen(account) : null;
		if (stamp != null) othersRead.put(account, stamp);
		else othersRead.remove(account);
		if (written && listing != null && file != null) listing.put(account, file);
		if (written)
		{
			pendingSaves.remove(account);
		}
		else
		{
			log.warn("Could not save the flip ledger of {}; it is kept and tried again", account);
			pendingSaves.put(account, d);
		}
		return written;
	}

	/** Try again to write the ledgers of accounts not logged in whose save failed. Under the lock. */
	private void savePending()
	{
		for (Iterator<Map.Entry<Long, Data>> it = pendingSaves.entrySet().iterator(); it.hasNext(); )
		{
			Map.Entry<Long, Data> e = it.next();
			long hash = e.getKey();
			Saved result = saves.store(hash, e.getValue().accountName, gson.toJson(e.getValue()), ++savesStarted, true);
			if (result == Saved.FAILED) continue;
			if (result == Saved.CHANGED_ELSEWHERE)
			{
				log.warn("Not saving the flip ledger of {}: another RuneLite client has saved it since; the changes made here are dropped", hash);
			}
			it.remove();
			// Read from its file from now on
			others.remove(hash);
			othersRead.remove(hash);
		}
	}

	/**
	 * Stop tracking flipping stock of the logged-in account that was bought more than
	 * {@link #FLIP_STOCK_MS} ago and never sold or kept as a long-term hold. No profit or loss is
	 * counted for it. The player's other accounts let theirs go when they next load, so a ledger
	 * another RuneLite client has open is never written from here; until then it is only left out
	 * of what is shown. A save that failed is tried again.
	 */
	void expireStock()
	{
		long now = clock.getAsLong();
		boolean save;
		synchronized (this)
		{
			if (data == null) return;
			listing = null;
			savePending();
			// Read again if another client has saved it, so saves aren't refused until the next trade
			refreshCurrent();
			save = unsaved || blocked;
			save |= LedgerRules.dropStale(data, now, 0);
			// Picks up what the player's other accounts have sold of this one's stock
			save |= settleClaims();
		}
		if (save) changed(true);
	}

	/**
	 * Set how many of an item are a long-term hold. Raising it locks the oldest flipping
	 * stock; lowering it releases the newest held stock.
	 *
	 * @return the quantity now held (limited by the stock there is)
	 */
	int setHold(Market market, int itemId, int target)
	{
		return setHold(accountHash, market, itemId, target);
	}

	/** {@link #setHold(Market, int, int)} on any of the player's accounts. */
	int setHold(long account, Market market, int itemId, int target)
	{
		int[] result = {0};
		change(account, data ->
		{
			result[0] = LedgerEdits.setHold(data, market, itemId, target);
			return true;
		});
		return result[0];
	}

	/**
	 * Stop tracking stock that is no longer there to sell (used, traded away, sold elsewhere),
	 * oldest first. No profit or loss is recorded for it.
	 *
	 * @param hold take it from the long-term hold rather than the flipping stock
	 * @return how many items were removed
	 */
	int removeStock(Market market, int itemId, boolean hold, int quantity)
	{
		return removeStock(accountHash, market, itemId, hold, quantity);
	}

	/** {@link #removeStock(Market, int, boolean, int)} on any of the player's accounts. */
	int removeStock(long account, Market market, int itemId, boolean hold, int quantity)
	{
		int removed = 0;
		for (Lot part : takeStock(account, market, itemId, hold, quantity).lots) removed += part.quantity;
		return removed;
	}

	/** {@link #removeStock(long, Market, int, boolean, int)}, saying what was taken so it can be put back. */
	Removed takeStock(long account, Market market, int itemId, boolean hold, int quantity)
	{
		Removed r = new Removed(account);
		change(account, data -> LedgerEdits.removeStock(data, market, itemId, hold, quantity, r.lots) > 0);
		return r;
	}

	/**
	 * Keep one offer's stock as a long-term hold, or put it back to flipping.
	 *
	 * @return false if the stock is no longer there
	 */
	boolean holdLot(long account, long lotId, boolean hold)
	{
		return change(account, data ->
		{
			for (Lot lot : data.lots)
			{
				if (lot.id != lotId) continue;
				if (lot.hold == hold) return false;
				lot.hold = hold;
				return true;
			}
			return false;
		});
	}

	/**
	 * Stop tracking one offer's unsold stock. No profit or loss is recorded for it.
	 *
	 * @return false if the stock is no longer there
	 */
	boolean removeLot(long account, long lotId)
	{
		return !takeLot(account, lotId).isEmpty();
	}

	/** {@link #removeLot}, saying what was taken so it can be put back. */
	Removed takeLot(long account, long lotId)
	{
		Removed r = new Removed(account);
		change(account, data ->
		{
			for (Lot l : data.lots)
			{
				if (l.id == lotId) r.lots.add(new Lot(l));
			}
			return data.lots.removeIf(l -> l.id == lotId);
		});
		return r;
	}

	/**
	 * Make one flip out of buys and sales put together by hand, such as uncut gems bought and the
	 * cut gems sold. What is used comes out of the stock and sales waiting for a match; anything
	 * left of them stays. The fees are taken off its profit.
	 *
	 * @param name what the flip is listed under
	 * @return the new flip's number, or -1 if something to be used is no longer there (nothing changes)
	 */
	long link(long account, Market market, List<LinkSource> sources, List<Fee> fees, String name)
	{
		long[] made = {-1};
		if (!LedgerEdits.canLink(sources, fees)) return -1;
		change(account, d ->
		{
			made[0] = LedgerEdits.link(d, market, sources, fees, name, pendingClaims(account, d));
			return made[0] != -1;
		});
		return made[0];
	}

	// ── Fixing a sale with no buy ────────────────────────────────────────────

	/** How much of a sale's item one of the player's other accounts holds that the sale could be matched to. */
	static final class StockHeld
	{
		final long account;
		/** Its character name, or null if not known. */
		final String name;
		int quantity;
		/** What those items cost in all. */
		long cost;

		StockHeld(long account, String name)
		{
			this.account = account;
			this.name = name;
		}
	}

	/**
	 * What each of the player's other accounts holds of a sale's item, bought before the sale and
	 * not yet claimed by another sale, that the sale could be matched to; accounts with none are
	 * left out. Reads their ledgers, so call it off the Swing thread.
	 *
	 * @param account the account the sale is on
	 */
	List<StockHeld> stockFor(long account, long flipId)
	{
		synchronized (this)
		{
			listing = null;
			Data d = ledgerOf(account);
			Flip sale = d != null ? saleWithNoBuy(d, flipId) : null;
			if (sale == null) return Collections.emptyList();
			Map<Long, StockHeld> by = new LinkedHashMap<>();
			for (OtherLot o : stockOthers(account, d, sale))
			{
				if (sale.sellTime > 0 && o.lot.time > sale.sellTime) continue;
				StockHeld h = by.get(o.account);
				if (h == null)
				{
					Data owner = ledgerOf(o.account);
					h = new StockHeld(o.account, owner != null ? owner.accountName : null);
					by.put(o.account, h);
				}
				h.quantity += o.available;
				h.cost += share(o.lot.cost, o.available, o.lot.quantity);
			}
			return new ArrayList<>(by.values());
		}
	}

	/**
	 * Match a sale with no buy found to stock on another of the player's accounts, as far as that
	 * stock goes; see {@link LedgerEdits#matchSaleTo}.
	 *
	 * @param account the account the sale is on
	 * @param from    the account whose stock it came from
	 * @return how many of the sale were matched; 0 if none
	 */
	int matchSaleTo(long account, long flipId, long from)
	{
		int[] matched = {0};
		change(account, d ->
		{
			Flip sale = saleWithNoBuy(d, flipId);
			if (sale == null || from == account) return false;
			List<OtherLot> stock = new ArrayList<>();
			for (OtherLot o : stockOthers(account, d, sale))
			{
				if (o.account == from) stock.add(o);
			}
			matched[0] = LedgerEdits.matchSaleTo(d, flipId, stock);
			return matched[0] > 0;
		});
		return matched[0];
	}

	/**
	 * Give a sale with no buy found the cost the player says they paid each; see
	 * {@link LedgerEdits#setSaleCost}.
	 *
	 * @return false if the sale is gone or already has a cost
	 */
	boolean setSaleCost(long account, long flipId, long costEach)
	{
		return change(account, d -> LedgerEdits.setSaleCost(d, flipId, costEach));
	}

	/** An account's ledger, the logged-in one as it is in memory. Under the lock. */
	private Data ledgerOf(long account)
	{
		if (data != null && account == accountHash) return data;
		return readOther(account, savedAccounts().get(account), true);
	}

	private static Flip saleWithNoBuy(Data d, long flipId)
	{
		for (Flip f : d.flips)
		{
			if (f.id == flipId) return !f.matched() && f.linked == null ? f : null;
		}
		return null;
	}

	/** The sale's item's stock on the player's accounts other than {@code account}. Under the lock. */
	private List<OtherLot> stockOthers(long account, Data d, Flip sale)
	{
		// The logged-in account as it is in memory, which may be newer than its file
		java.util.function.BiFunction<Long, Filepath, Data> read =
				(hash, file) -> data != null && hash == accountHash ? data : readOther(hash, file);
		return ClaimSettlement.otherStock(account, d, savedAccounts(), read, sale.market(), sale.itemId, clock.getAsLong());
	}

	/** Remove a flip from the record. The stock it sold is not put back. */
	boolean deleteFlip(long flipId)
	{
		return deleteFlip(accountHash, flipId);
	}

	/** {@link #deleteFlip(long)} on any of the player's accounts. */
	boolean deleteFlip(long account, long flipId)
	{
		return !takeFlips(Collections.singletonMap(account, Collections.singleton(flipId))).isEmpty();
	}

	/**
	 * Remove several flips, each from whichever of the player's accounts it belongs to. The
	 * stock they sold is not put back.
	 *
	 * @param idsByAccount flip numbers, by the account holding them
	 * @return how many flips were removed
	 */
	int deleteFlips(Map<Long, Set<Long>> idsByAccount)
	{
		int removed = 0;
		for (Removed r : takeFlips(idsByAccount)) removed += r.flips.size();
		return removed;
	}

	/** {@link #deleteFlip(long, long)}, saying what was taken so it can be put back. */
	Removed takeFlip(long account, long flipId)
	{
		List<Removed> taken = takeFlips(Collections.singletonMap(account, Collections.singleton(flipId)));
		return taken.isEmpty() ? new Removed(account) : taken.get(0);
	}

	/** {@link #deleteFlips}, saying what was taken from each account so it can be put back. */
	List<Removed> takeFlips(Map<Long, Set<Long>> idsByAccount)
	{
		List<Removed> all = new ArrayList<>();
		for (Map.Entry<Long, Set<Long>> e : idsByAccount.entrySet())
		{
			Set<Long> ids = e.getValue();
			Removed r = new Removed(e.getKey());
			change(e.getKey(), data ->
			{
				for (Flip f : data.flips)
				{
					if (ids.contains(f.id)) r.flips.add(new Flip(f));
				}
				return data.flips.removeIf(f -> ids.contains(f.id));
			});
			if (!r.isEmpty()) all.add(r);
		}
		return all;
	}

	/** What a delete took out of one account's ledger, to put back with {@link #putBack}. */
	static final class Removed
	{
		final long account;
		final List<Flip> flips = new ArrayList<>();
		/** Whole lots, or the part of a lot taken (its items and cost), under the lot's number. */
		final List<Lot> lots = new ArrayList<>();

		Removed(long account)
		{
			this.account = account;
		}

		boolean isEmpty()
		{
			return flips.isEmpty() && lots.isEmpty();
		}
	}

	/**
	 * Undo a delete: the flips go back in their place, and the stock back into its lots. What has
	 * happened since (new trades, sales from that stock) is kept.
	 *
	 * @return false if nothing could be put back
	 */
	boolean putBack(Removed removed)
	{
		return change(removed.account, data -> LedgerEdits.putBack(data, removed.flips, removed.lots));
	}

	/**
	 * Clear an account's profit record in one game mode: its flips, the stock it holds and its
	 * archived totals. What has already been read from the GE (its history and slots) stays
	 * marked as read, so those trades aren't brought back.
	 *
	 * @return false if there was nothing to clear
	 */
	boolean wipeAccount(long account, Market market)
	{
		return change(account, data ->
		{
			boolean any = data.flips.removeIf(f -> f.market() == market);
			any |= data.lots.removeIf(l -> l.market() == market);
			any |= data.archived.removeIf(t -> t.market == market);
			return any;
		});
	}

	// ── Importing from Flipping Utilities ────────────────────────────────────

	/** Another plugin's trades replayed into a ledger of their own, ready to replace an account's. */
	static final class Imported
	{
		private final Data data;
		final Market market;
		/** Completed flips; sales with no buy before them are left out. */
		final int flips;
		/** Unsold stock bought within {@link #FLIP_STOCK_MS}: lots, and what they cost. All of it comes across. */
		final int recentLots;
		final long recentCost;
		/** Unsold stock older than that, which comes across too: lots, and what they cost. */
		final int oldLots;
		final long oldCost;
		/** Of the flips, how many are recipe flips made into linked flips. */
		int linked;
		/** Every unsold lot as the replay left it, oldest first; the ledger's lots are these with the holds taken out. */
		private final List<Lot> unsoldLots = new ArrayList<>();
		/** Per item, how many of its oldest unsold items are long-term holds. */
		private final Map<Integer, Integer> held = new HashMap<>();

		Imported(Data data, Market market, int flips, int recentLots, long recentCost, int oldLots, long oldCost)
		{
			this.data = data;
			this.market = market;
			this.flips = flips;
			this.recentLots = recentLots;
			this.recentCost = recentCost;
			this.oldLots = oldLots;
			this.oldCost = oldCost;
			for (Lot l : data.lots) unsoldLots.add(new Lot(l));
			unsoldLots.sort(Comparator.comparingLong(l -> l.time));
		}

		/** Unsold lots, whatever their age. */
		int unsoldLots()
		{
			return recentLots + oldLots;
		}

		/** What all the unsold stock cost. */
		long unsoldCost()
		{
			return recentCost + oldCost;
		}

		/** The unsold stock per item, in the order each item was first bought. */
		synchronized List<UnsoldItem> unsold()
		{
			Map<Integer, long[]> byItem = new LinkedHashMap<>();
			for (Lot l : unsoldLots)
			{
				// {quantity, cost, oldest, newest}
				long[] a = byItem.computeIfAbsent(l.itemId, k -> new long[]{0, 0, 0, 0});
				a[0] += l.quantity;
				a[1] += l.cost;
				if (l.time > 0)
				{
					a[2] = a[2] > 0 ? Math.min(a[2], l.time) : l.time;
					a[3] = Math.max(a[3], l.time);
				}
			}
			List<UnsoldItem> out = new ArrayList<>();
			for (Map.Entry<Integer, long[]> e : byItem.entrySet())
			{
				long[] a = e.getValue();
				out.add(new UnsoldItem(e.getKey(), (int) a[0], a[1], a[2], a[3]));
			}
			return out;
		}

		/**
		 * Keep the oldest {@code quantity} unsold items of the item as long-term holds; 0 for none.
		 * More than is unsold keeps all of it. The last call for an item counts.
		 */
		synchronized void setHeld(int itemId, int quantity)
		{
			int unsold = 0;
			for (Lot l : unsoldLots)
			{
				if (l.itemId == itemId) unsold += l.quantity;
			}
			int n = Math.max(0, Math.min(quantity, unsold));
			if (n > 0) held.put(itemId, n);
			else held.remove(itemId);
			applyHolds();
		}

		/** All the unsold stock as long-term holds; what keeping old stock meant before. */
		synchronized void holdAll()
		{
			for (UnsoldItem u : unsold()) held.put(u.itemId, u.quantity);
			applyHolds();
		}

		/** How many of the item's unsold items are held; for tests. */
		synchronized int heldOf(int itemId)
		{
			return held.getOrDefault(itemId, 0);
		}

		/** Make the ledger's lots the unsold lots with each item's oldest held items marked so, splitting a lot where needed. */
		private void applyHolds()
		{
			Map<Integer, Integer> left = new HashMap<>(held);
			data.lots.clear();
			for (Lot l : unsoldLots)
			{
				Lot copy = new Lot(l);
				int hold = left.getOrDefault(l.itemId, 0);
				if (hold <= 0)
				{
					data.lots.add(copy);
					continue;
				}
				if (hold >= copy.quantity)
				{
					copy.hold = true;
					left.put(l.itemId, hold - copy.quantity);
					data.lots.add(copy);
					continue;
				}
				// Only part of the lot is held: it is split in two
				Lot part = new Lot(copy);
				part.id = data.nextId++;
				part.quantity = hold;
				part.bought = hold;
				part.cost = share(copy.cost, hold, copy.quantity);
				part.hold = true;
				copy.quantity -= hold;
				copy.cost -= part.cost;
				left.put(l.itemId, 0);
				data.lots.add(part);
				data.lots.add(copy);
			}
		}

		/** The ledger to import, its flipping stock's week counted from {@code since}. */
		synchronized Data ledger(long since)
		{
			for (Lot l : data.lots) l.keptFrom = l.hold ? 0 : since;
			return data;
		}
	}

	/** One item's unsold stock in an import. */
	static final class UnsoldItem
	{
		final int itemId;
		final int quantity;
		/** What it cost in total. */
		final long cost;
		/** When the oldest and the newest of it were bought; 0 if unknown. */
		final long oldest;
		final long newest;

		UnsoldItem(int itemId, int quantity, long cost, long oldest, long newest)
		{
			this.itemId = itemId;
			this.quantity = quantity;
			this.cost = cost;
			this.oldest = oldest;
			this.newest = newest;
		}
	}

	/**
	 * Old: keepOld now keeps all the unsold stock as long-term holds. Use
	 * {@link #rebuild(FuImport.Account, Market, long, IntFunction, Runnable)} and {@link Imported#setHeld}.
	 * No recipe flips.
	 */
	static Imported rebuild(List<FuImport.Trade> oldestFirst, Market market, boolean keepOld, long now,
							Runnable progress)
	{
		return keepAll(rebuild(oldestFirst, Collections.emptyList(), market, now, null, progress), keepOld);
	}

	/** Old: see {@link #rebuild(List, Market, boolean, long, Runnable)} for keepOld. */
	static Imported rebuild(FuImport.Account account, Market market, boolean keepOld, long now)
	{
		return keepAll(rebuild(account, market, now, null, null), keepOld);
	}

	/** Old: see {@link #rebuild(List, Market, boolean, long, Runnable)} for keepOld. */
	static Imported rebuild(FuImport.Account account, Market market, boolean keepOld, long now,
							IntFunction<String> names, Runnable progress)
	{
		return keepAll(rebuild(account, market, now, names, progress), keepOld);
	}

	private static Imported keepAll(Imported imported, boolean keepOld)
	{
		if (keepOld) imported.holdAll();
		return imported;
	}

	/**
	 * Replay a character's Flipping Utilities file into a ledger of its own: its trades matched
	 * as Flipping Utilities matches them (see {@link LedgerMerge#replay}) with the tax of each
	 * sale's day, and each recipe flip made into a linked flip. All unsold stock comes across as
	 * flipping stock; {@link Imported#setHeld} makes some of it long-term holds. Nothing is read or written.
	 *
	 * @param names    an item's name, for naming linked flips as a link made by hand is; may be null
	 * @param progress told after each trade; may be null
	 */
	static Imported rebuild(FuImport.Account account, Market market, long now, IntFunction<String> names,
							Runnable progress)
	{
		return rebuild(account.trades, account.recipeFlips, market, now, names, progress);
	}

	private static Imported rebuild(List<FuImport.Trade> trades, List<FuImport.RecipeFlip> recipes, Market market,
									long now, IntFunction<String> names, Runnable progress)
	{
		return LedgerMerge.replay(Data.fresh(), trades, recipes, market, now, names, progress);
	}

	/**
	 * The account with a ledger under this character name: one named so now first, then one that
	 * was named so before a name change, then a placeholder; null if none.
	 */
	synchronized Long accountNamed(String name)
	{
		if (data != null && !data.placeholder && sameName(name, data.accountName)) return accountHash;
		listing = null;
		Long formerly = data != null && !data.placeholder && AccountNames.hadName(data, name) ? Long.valueOf(accountHash) : null;
		Long placeholder = null;
		for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
		{
			long hash = e.getKey();
			if (data != null && hash == accountHash) continue;
			Data d = readOther(hash, e.getValue());
			if (d == null) continue;
			if (d.placeholder)
			{
				if (sameName(name, d.accountName)) placeholder = hash;
			}
			else if (sameName(name, d.accountName)) return hash;
			else if (formerly == null && AccountNames.hadName(d, name)) formerly = hash;
		}
		return formerly != null ? formerly : placeholder;
	}

	/** Whether two character names are the same, whatever their case or kind of space. */
	static boolean sameName(String a, String b)
	{
		return AccountNames.sameName(a, b);
	}

	/** An account's flips (kept and archived) and unsold lots in a market: {flips, lots}. */
	synchronized int[] counts(long account, Market market)
	{
		listing = null;
		Data d = data != null && account == accountHash ? data : readOther(account);
		if (d == null) return new int[]{0, 0};
		return LedgerViews.counts(d, market);
	}

	/**
	 * Put imported trades into the account with that character name, or a placeholder for a
	 * character not seen yet; see {@link #importInto(long, String, Imported, long)}.
	 *
	 * @return the account written to
	 */
	long importInto(String name, Imported imported, long since)
	{
		Long existing = accountNamed(name);
		return importInto(existing != null ? existing : NEW_ACCOUNT, name, imported, since);
	}

	/**
	 * Put imported trades in place of an account's trades in the market. The account's ledger is
	 * copied aside first. Its other game mode is left alone, as is anything it has recorded since
	 * {@code since}, so trades made while the import runs aren't lost. A second import of the
	 * same run (same {@code since}) into the account is added to the first. Imported flipping
	 * stock gets a week from {@code since} before it expires, whenever it was bought.
	 *
	 * @param target an account with a ledger, or {@link #NEW_ACCOUNT} for a placeholder under
	 *               {@code name} that joins the character's account when it first logs in
	 * @return the account written to
	 */
	long importInto(long target, String name, Imported imported, long since)
	{
		Data from = imported.ledger(since);
		if (target != NEW_ACCOUNT)
		{
			backup(target);
			change(target, d ->
			{
				LedgerMerge.importMarket(d, from, imported.market, since, name);
				return true;
			});
			return target;
		}
		long hash = placeholderHash(name);
		synchronized (this)
		{
			listing = null;
			// One made before keeps its other game mode
			Data d = readOther(hash, savedAccounts().get(hash), true);
			if (d == null || !d.placeholder)
			{
				d = Data.fresh();
				d.placeholder = true;
				// What it holds is from before the import; the account it joins keeps what it recorded since
				d.trackingStart = since;
			}
			d.accountName = name;
			LedgerMerge.importMarket(d, from, imported.market, since, name);
			saveOther(hash, d);
			others.put(hash, d);
		}
		changed(false);
		return hash;
	}

	/**
	 * Every account with a ledger, the one logged in first, with placeholders marked; for
	 * choosing where an import goes. Lists the folder once; not for the Swing thread.
	 */
	synchronized List<AccountInfo> allAccounts()
	{
		listing = null;
		List<AccountInfo> out = new ArrayList<>();
		if (data != null) out.add(new AccountInfo(accountHash, data.accountName, true, data.placeholder));
		Map<Long, Data> found = new HashMap<>();
		for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
		{
			if (data != null && e.getKey() == accountHash) continue;
			Data d = readOther(e.getKey(), e.getValue());
			if (d != null) found.put(e.getKey(), d);
		}
		// Ledgers whose save is waiting aren't always in the folder
		for (Map.Entry<Long, Data> e : pendingSaves.entrySet())
		{
			if (data == null || e.getKey() != accountHash) found.putIfAbsent(e.getKey(), e.getValue());
		}
		List<AccountInfo> rest = new ArrayList<>();
		for (Map.Entry<Long, Data> e : found.entrySet())
		{
			rest.add(new AccountInfo(e.getKey(), e.getValue().accountName, false, e.getValue().placeholder));
		}
		// Real accounts first, then by name, unnamed last
		rest.sort(Comparator.<AccountInfo, Boolean>comparing(a -> a.placeholder)
				.thenComparing(a -> a.name == null)
				.thenComparing(a -> a.name != null ? a.name.toLowerCase(Locale.ROOT) : "")
				.thenComparingLong(a -> a.hash));
		out.addAll(rest);
		return out;
	}

	/** A made-up hash for a character not seen yet, the same each time for the same name. */
	static long placeholderHash(String name)
	{
		return AccountNames.placeholderHash(name);
	}

	/**
	 * When a character logs in for the first time since it was imported, move its placeholders'
	 * trades into its real ledger and delete them. Several (one per name the character had) each
	 * add to what the others brought; see {@link LedgerMerge#mergePlaceholder}.
	 *
	 * @return whether anything was merged
	 */
	private boolean mergePlaceholder(long hash, String name)
	{
		synchronized (this)
		{
			if (hash != accountHash || data == null || data.placeholder) return false;
			List<Long> found = new ArrayList<>();
			for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
			{
				long other = e.getKey();
				if (other == hash) continue;
				Data d = readOther(other, e.getValue());
				// Imported under this name, or under one this account had before a name change
				if (d != null && d.placeholder && (sameName(name, d.accountName) || AccountNames.hadName(data, d.accountName))) found.add(other);
			}
			if (found.isEmpty()) return false;
			// Oldest first, so the first replaces what the account had recorded before it
			found.sort(Comparator.comparingLong((Long h) -> others.get(h).trackingStart).thenComparingLong(h -> h));
			backup(hash);
			for (long placeholder : found)
			{
				Data from = others.get(placeholder);
				for (Market market : Market.known())
				{
					// Keeps what this account recorded after the import
					if (LedgerViews.hasTrades(from, market)) LedgerMerge.mergePlaceholder(data, from, market);
				}
			}
			if (data.accountName == null) data.accountName = name;
			// The merged ledger is saved before the placeholders go, so a failed save loses nothing
			dirty = true;
			if (!flush())
			{
				log.warn("Could not save the flip ledger of {}; its imported trades stay in the placeholder until it can be", hash);
				return true;
			}
			for (long placeholder : found)
			{
				files.delete(placeholder);
				others.remove(placeholder);
				othersRead.remove(placeholder);
				if (listing != null) listing.remove(placeholder);
			}
			return true;
		}
	}

	/**
	 * Copy an account's ledger file aside before an import changes it. A copy made before is
	 * never replaced: a later one gets the time in its name.
	 */
	private synchronized void backup(long account)
	{
		if (account == accountHash) flush();
		// The save may have renamed the file
		listing = null;
		Filepath file = savedAccounts().get(account);
		if (file == null) return;
		String name = file.getFileName() + IMPORT_BACKUP;
		Filepath copy = directory.joinSegment(name);
		for (long stamp = System.currentTimeMillis(); copy.exists(); stamp++)
		{
			copy = directory.joinSegment(name + "-" + stamp);
		}
		try
		{
			file.copyTo(copy);
		}
		catch (IOException e)
		{
			log.warn("Could not back up flip ledger {}", file, e);
		}
	}

	// ── Reading ──────────────────────────────────────────────────────────────

	/** The logged-in account's flips of one market. */
	synchronized Snapshot snapshot(Market market)
	{
		return snapshot(market, accountHash);
	}

	/** One account's flips of one market, or every account's with {@link #ALL_ACCOUNTS}. */
	synchronized Snapshot snapshot(Market market, long account)
	{
		listing = null;
		long now = clock.getAsLong();
		boolean current = data != null && account == accountHash;
		List<Data> sources = new ArrayList<>();
		List<Long> owners = new ArrayList<>();
		if (account == ALL_ACCOUNTS)
		{
			if (data != null)
			{
				sources.add(data);
				owners.add(accountHash);
			}
			for (Map.Entry<Long, Filepath> e : savedAccounts().entrySet())
			{
				long hash = e.getKey();
				if (data != null && hash == accountHash) continue;
				Data d = readOther(hash, e.getValue());
				if (d == null) continue;
				sources.add(d);
				owners.add(hash);
			}
		}
		else if (current)
		{
			sources.add(data);
			owners.add(accountHash);
		}
		else
		{
			Data d = readOther(account);
			if (d != null)
			{
				sources.add(d);
				owners.add(account);
			}
		}

		Snapshot s = new Snapshot();
		if (sources.isEmpty()) return s;
		s.loaded = true;
		s.otherAccounts = !current;
		// Only the logged-in account's GE history can be read
		s.historyRead = !current || data.historyRead(market) > 0;
		if (current && historyUpdateMarket == market) s.historyUpdate = historyUpdate;
		for (int i = 0; i < sources.size(); i++)
		{
			Data d = sources.get(i);
			long owner = owners.get(i);
			// Another account lets its old stock go when it next loads; until then it isn't shown
			boolean expire = d != data && LedgerRules.expiring(d, now, 0);
			// Stock another account has sold but this one hasn't taken off yet doesn't show
			Map<Long, Integer> claimed = pendingClaims(owner, d);
			LedgerViews.addTo(s, d, owner, market, expire, claimed, now);
		}
		if (sources.size() > 1)
		{
			// Newest first, with flips of unknown date last
			s.flips.sort(Comparator.comparingLong((Flip f) -> f.sellTime > 0 ? -f.sellTime : Long.MAX_VALUE));
			s.lots.sort(Comparator.comparingLong((Lot l) -> l.time));
		}
		return s;
	}

	/** Lots added up per item, with held stock apart from flipping stock; largest cost first. */
	static List<Position> positions(List<Lot> lots)
	{
		return LedgerViews.positions(lots);
	}

	// ── Persistence ──────────────────────────────────────────────────────────

	private void changed(boolean save)
	{
		if (save)
		{
			synchronized (this)
			{
				boolean queued = dirty;
				dirty = true;
				if (!queued)
				{
					try
					{
						ioExecutor.execute(this::flush);
					}
					catch (RejectedExecutionException e)
					{
						// Shutting down: write it here rather than lose it.
						flush();
					}
				}
			}
		}
		Runnable l = listener;
		if (l != null) l.run();
	}

	/**
	 * Write the ledger to disk if it has changed since the last write, or the last write failed.
	 * It is turned into text under the lock, but written outside it, so nothing waits on the disk
	 * to read the flips. It is not written over a file that couldn't be read, or that another
	 * RuneLite client has saved since this one last read or wrote it.
	 *
	 * @return false if there was something to write and it wasn't written
	 */
	boolean flush()
	{
		long hash;
		String name;
		String json;
		long save;
		Data saving;
		synchronized (this)
		{
			if (!dirty && !unsaved) return true;
			dirty = false;
			if (data == null || directory == null)
			{
				unsaved = false;
				return true;
			}
			if (blocked && !retryUnread())
			{
				unsaved = true;
				return false;
			}
			hash = accountHash;
			saving = data;
			name = data.accountName;
			json = gson.toJson(data);
			save = ++savesStarted;
			writing++;
		}
		Saved result = Saved.FAILED;
		try
		{
			result = saves.store(hash, name, json, save, true);
		}
		finally
		{
			synchronized (this)
			{
				writing--;
				if (hash == accountHash)
				{
					// A newer save has been written in its place: nothing is lost
					if (result == Saved.WRITTEN || result == Saved.SUPERSEDED) unsaved = false;
					else unsaved = true;
				}
				else if (result == Saved.FAILED && !unread.containsKey(hash))
				{
					// Switched to another account while it was written: kept and tried again
					log.warn("Could not save the flip ledger of {}; it is kept and tried again", hash);
					pendingSaves.putIfAbsent(hash, saving);
				}
			}
		}
		if (result == Saved.CHANGED_ELSEWHERE)
		{
			log.warn("Not saving the flip ledger of {}: another RuneLite client has saved it since; it is read again on the next trade", hash);
		}
		return result == Saved.WRITTEN || result == Saved.SUPERSEDED;
	}
}
