package com.flippingmasterminds;

import com.google.gson.Gson;
import lombok.extern.slf4j.Slf4j;

import net.runelite.client.util.Filepath;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Per-account archive of GE trades that have dropped off the in-game history list.
 *
 * On each sync the native list is compared with the previous snapshot and rows that
 * fell off the bottom are archived. Live-recorded trades fill the gap when the native
 * list turned over completely between syncs.
 *
 * Each economy (see {@link Market}) has its own GE and so its own history: archive, live records
 * and last snapshot are kept apart per market, and only the current market's are used.
 *
 * Files live in the plugin's data directory (RuneLite's Filepath API), one per account, named
 * with the character's name and account hash (see {@link AccountFiles}). Normal worlds' history
 * is at the top of the file, as it always was; other markets' go in a map by market id.
 * Client thread only; disk writes go to {@code ioExecutor}.
 */
@Slf4j
class GeHistoryStore
{
	/** Cap on live records kept between syncs. */
	private static final int MAX_LIVE = 2_000;
	/** A live trade not yet in the game's list is kept for the next sync this long... */
	static final long PENDING_LIVE_MS = 10 * 60_000L;
	/** ...and only this many of them. */
	static final int MAX_PENDING_LIVE = 8;
	/** How often a file that couldn't be read is tried again. */
	static final long RETRY_MS = 30_000;

	/** The history files in the plugin's data directory; with no directory, history is kept in memory only. */
	private final AccountFiles files;
	private final Gson gson;
	private final Executor ioExecutor;
	/** The time now; tests set their own. */
	LongSupplier clock = System::currentTimeMillis;

	private volatile long accountHash = -1;
	private AccountData data;
	/** The economy whose history is used: the world the player is on. */
	private Market market = Market.OSRS;
	/** When an unreadable file was last tried. */
	private long lastTry;
	/**
	 * False while the account's file is there but couldn't be read (locked, say): saving then would
	 * write over it. History is kept in memory until a later load works.
	 */
	private volatile boolean saveable;
	/** Account data read ahead of time on the IO thread. */
	private volatile Preloaded preloaded;
	/** The newest copy waiting to be written. One write task at a time takes whatever is newest. */
	private final AtomicReference<PendingWrite> pendingWrite = new AtomicReference<>();
	/** Each account's newest copy to be written, so an older one queued before it is never written after it. */
	private final java.util.concurrent.ConcurrentHashMap<Long, PendingWrite> newest = new java.util.concurrent.ConcurrentHashMap<>();

	private static class Preloaded
	{
		final long hash;
		/** Null if the file was there but couldn't be read. */
		final AccountData data;

		Preloaded(long hash, AccountData data)
		{
			this.hash = hash;
			this.data = data;
		}
	}

	private static class PendingWrite
	{
		final long hash;
		final AccountData copy;

		PendingWrite(long hash, AccountData copy)
		{
			this.hash = hash;
			this.copy = copy;
		}
	}

	GeHistoryStore(Filepath directory, Gson gson, Executor ioExecutor)
	{
		this.files      = new AccountFiles(directory, "ge-history");
		this.gson       = gson;
		this.ioExecutor = ioExecutor;
	}

	/** Read an account's history on the IO thread so {@link #ensureAccount} doesn't touch the disk. */
	void preload(long hash)
	{
		if (hash == -1 || hash == accountHash && saveable) return;
		try
		{
			ioExecutor.execute(() ->
			{
				AccountData loaded = load(hash);
				// Skip if the client thread already loaded this account itself.
				if (accountHash != hash || !saveable) preloaded = new Preloaded(hash, loaded);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	/**
	 * Switch to the given account, using preloaded data or reading it from disk if needed. If its
	 * file couldn't be read, it is tried again every {@link #RETRY_MS} on the IO thread, and
	 * what was kept in memory meanwhile is merged in once it can be.
	 */
	boolean ensureAccount(long hash)
	{
		if (hash == -1) return false;
		if (hash == accountHash && data != null)
		{
			if (!saveable) retry(hash);
			return true;
		}

		Preloaded p = takePreloaded(hash);
		AccountData loaded = p != null ? p.data : load(hash);
		accountHash = hash;
		saveable = loaded != null;
		if (loaded == null)
		{
			lastTry = clock.getAsLong();
			loaded = new AccountData();
			loaded.fillDefaults();
		}
		data = loaded;
		applyName();
		return true;
	}

	/** Try an unreadable file again, if it's time; carry on in memory while it still can't be read. */
	private void retry(long hash)
	{
		Preloaded p = takePreloaded(hash);
		long now = clock.getAsLong();
		if (p == null && now - lastTry >= RETRY_MS)
		{
			lastTry = now;
			preload(hash);
			// Already there if the read was done straight away; otherwise picked up next time
			p = takePreloaded(hash);
		}
		if (p == null || p.data == null) return;

		AccountData loaded = p.data;
		for (Map.Entry<String, MarketData> e : data.allMarkets().entrySet())
		{
			if (e.getValue().isEmpty()) continue;
			loaded.put(e.getKey(), merge(loaded.of(e.getKey()), e.getValue()));
		}
		boolean recorded = data.hasTrades();
		data = loaded;
		saveable = true;
		applyName();
		if (recorded) save();
	}

	/** The data preloaded for this account, if any, taken so it is used once. */
	private Preloaded takePreloaded(long hash)
	{
		Preloaded p = preloaded;
		if (p == null || p.hash != hash) return null;
		preloaded = null;
		return p;
	}

	/**
	 * Fold one market's history read from the file into what was kept in memory while the file
	 * couldn't be read. Memory's rows are the newest; rows of the file's snapshot older than all
	 * of them go to the archive, ahead of the file's own archive, so nothing is lost or doubled.
	 */
	static MarketData merge(MarketData file, MarketData mem)
	{
		MarketData out = new MarketData();
		out.live = new ArrayList<>(mem.live);
		if (mem.lastNative == null)
		{
			// The game's list wasn't read meanwhile: the file's snapshot still stands
			out.live.addAll(file.live);
			out.lastNative = file.lastNative;
			out.archive = new ArrayList<>(mem.archive);
			out.archive.addAll(file.archive);
		}
		else
		{
			// Everything memory saw, newest first, and when each happened
			List<GeHistoryEntry> seen = new ArrayList<>(mem.lastNative);
			seen.addAll(mem.archive);
			long[] times = new long[seen.size()];
			for (int i = 0; i < times.length; i++) times[i] = seen.get(i).timestamp;

			List<GeHistoryEntry> prev = file.lastNative;
			List<GeHistoryEntry> fileArchive = file.archive;
			List<GeHistoryEntry> older = new ArrayList<>();
			int shift = prev == null ? -1 : findShift(seen, prev, 0);
			if (shift >= 0)
			{
				// The file's snapshot lines up with seen[shift..]; the part past the end is older
				int len = Math.min(seen.size() - shift, prev.size());
				for (int i = 0; i < len; i++)
				{
					if (times[shift + i] == 0) times[shift + i] = prev.get(i).timestamp;
				}
				older.addAll(prev.subList(len, prev.size()));
				// Rows memory saw below the file's snapshot are the head of the file's archive
				int below = seen.size() - shift - prev.size();
				int skip = 0;
				while (skip < below && skip < fileArchive.size()
						&& seen.get(shift + prev.size() + skip).sameTrade(fileArchive.get(skip)))
				{
					skip++;
				}
				fileArchive = fileArchive.subList(skip, fileArchive.size());
				// The file's live trades are newer than its snapshot, so among the rows seen
				matchLive(seen, seen.size(), file.live, times);
			}
			else
			{
				// No overlap: the file's live trades not seen are older than everything seen
				boolean[] matched = matchLive(seen, seen.size(), file.live, times);
				for (int j = lastMatch(matched) + 1; j < file.live.size(); j++) older.add(file.live.get(j));
				if (prev != null) older.addAll(prev);
			}

			int n = mem.lastNative.size();
			out.lastNative = new ArrayList<>(n);
			out.archive = new ArrayList<>();
			for (int i = 0; i < seen.size(); i++)
			{
				(i < n ? out.lastNative : out.archive).add(seen.get(i).withTime(times[i]));
			}
			out.archive.addAll(older);
			out.archive.addAll(fileArchive);
		}
		while (out.live.size() > MAX_LIVE) out.live.remove(out.live.size() - 1);
		return out;
	}

	/**
	 * Use this economy's history from now on. Client thread; call when the world's market is known
	 * or changes, before recording or syncing.
	 */
	void setMarket(Market market)
	{
		this.market = market == null ? Market.OSRS : market;
	}

	/** The economy whose history is in use. */
	Market market()
	{
		return market;
	}

	/** The current market's history for the current account. */
	private MarketData current()
	{
		return data.of(market.name());
	}

	/** Whether changes are being saved; false while the account's file couldn't be read. */
	boolean isSaveable()
	{
		return saveable;
	}

	/**
	 * The character's name, kept in the file and its name so people can tell whose it is. On a
	 * name change (or the first time, for a file from before names) it is saved under the new one.
	 */
	void setAccountName(long hash, String name)
	{
		if (name == null || name.isEmpty()) return;
		namedHash = hash;
		namedAs = name;
		applyName();
	}

	/** The account last named, and its name: kept until its history is loaded, if it isn't yet. */
	private long namedHash = -1;
	private String namedAs;

	private void applyName()
	{
		if (namedAs == null || namedHash != accountHash || data == null || namedAs.equals(data.accountName)) return;
		data.accountName = namedAs;
		// An empty history isn't written just for this; the name goes with its first trade
		if (data.hasTrades()) save();
	}

	/** Record a trade the player just collected from the GE. */
	void recordLive(GeHistoryEntry entry)
	{
		if (data == null) return;
		MarketData d = current();
		d.live.add(0, entry);
		while (d.live.size() > MAX_LIVE) d.live.remove(d.live.size() - 1);
		save();
	}

	static class SyncResult
	{
		/** When each native row happened (same order as the native list), 0 if unknown. */
		final long[] nativeTimes;
		/** Archived trades older than the oldest native row, newest first. */
		final List<GeHistoryEntry> archive;

		SyncResult(long[] nativeTimes, List<GeHistoryEntry> archive)
		{
			this.nativeTimes = nativeTimes;
			this.archive     = archive;
		}
	}

	/**
	 * Merge a snapshot of the in-game list (newest first) into the archive. Live records
	 * are matched to native rows by content, not position, since trades made outside
	 * RuneLite only appear in the native list.
	 */
	SyncResult syncNative(List<GeHistoryEntry> nativeRows, int maxArchive)
	{
		int n = nativeRows.size();
		if (data == null) return new SyncResult(new long[n], new ArrayList<>());
		MarketData d = current();
		if (n == 0)
		{
			if (trim(d, maxArchive)) save();
			return new SyncResult(new long[0], new ArrayList<>(d.archive));
		}

		List<GeHistoryEntry> prev = d.lastNative;

		// Trades collected since the last sync, newest first, and any still waiting for their row.
		List<GeHistoryEntry> live = new ArrayList<>(d.live);

		long[] times = new long[n];
		List<GeHistoryEntry> archived = new ArrayList<>();
		boolean[] matched;

		// Usually at least live.size() rows are new; trades made outside RuneLite only add to that.
		int shift = prev == null ? -1 : findShift(nativeRows, prev, live.size());
		if (shift >= 0)
		{
			// nativeRows = <shift new trades> + prev[0 .. n-shift-1]. Each new trade pushes at most
			// one old row off, so with no new trades (a shorter list, say) nothing is archived.
			int keep = n - shift;
			if (shift > 0 && keep < prev.size())
			{
				archived.addAll(prev.subList(keep, Math.min(prev.size(), keep + shift)));
			}
			for (int i = shift; i < n && i - shift < prev.size(); i++)
			{
				times[i] = prev.get(i - shift).timestamp;
			}
			// Search the whole list, not just the new rows: the game can add a trade to its
			// list a moment before the plugin records it, leaving that row without a time.
			matched = matchLive(nativeRows, n, live, times);
		}
		else
		{
			// No overlap (first sync or full turnover): live trades older than every matched
			// one are no longer in the game's list, so they go to the archive.
			matched = matchLive(nativeRows, n, live, times);
			for (int j = lastMatch(matched) + 1; j < live.size(); j++)
			{
				archived.add(live.get(j));
			}
			if (prev != null)
			{
				archived.addAll(prev);
			}
		}

		// Live trades newer than every matched one may not be in the game's list yet: keep a few
		// recent ones for the next sync. The rest are now in the snapshot or archived.
		int first = firstMatch(matched);
		int newer = first >= 0 ? first : shift >= 0 ? live.size() : 0;
		long now = clock.getAsLong();
		List<GeHistoryEntry> pending = new ArrayList<>();
		for (int j = 0; j < newer && pending.size() < MAX_PENDING_LIVE; j++)
		{
			GeHistoryEntry rec = live.get(j);
			if (!matched[j] && now - rec.timestamp <= PENDING_LIVE_MS) pending.add(rec);
		}

		List<GeHistoryEntry> snapshot = new ArrayList<>(n);
		for (int i = 0; i < n; i++)
		{
			snapshot.add(nativeRows.get(i).withTime(times[i]));
		}

		boolean changed = !archived.isEmpty() || pending.size() != d.live.size() || !sameRows(prev, snapshot);
		if (!archived.isEmpty())
		{
			archived.addAll(d.archive);
			d.archive = archived;
		}
		d.lastNative = snapshot;
		d.live = pending;

		if (trim(d, maxArchive)) changed = true;
		// Opening the history with nothing new writes nothing.
		if (changed) save();
		return new SyncResult(times, new ArrayList<>(d.archive));
	}

	/**
	 * Match live records (newest first) to the first {@code limit} native rows that have no time
	 * yet, and fill in their times. Collecting several offers at once can record them in a
	 * different order from the list's, so each record takes the matching row nearest to where
	 * the last match was, rather than only rows below it.
	 *
	 * @return for each live record, whether it matched a row
	 */
	static boolean[] matchLive(List<GeHistoryEntry> nativeRows, int limit,
							   List<GeHistoryEntry> live, long[] times)
	{
		boolean[] matched = new boolean[live.size()];
		int next = 0;
		for (int j = 0; j < live.size(); j++)
		{
			GeHistoryEntry rec = live.get(j);
			int best = -1;
			long bestCost = Long.MAX_VALUE;
			for (int k = 0; k < limit; k++)
			{
				GeHistoryEntry row = nativeRows.get(k);
				if (times[k] != 0 || !rec.sameItemAndSide(row)) continue;
				// Nearest first; then below rather than above; then the same total.
				long cost = 4L * Math.abs(k - next) + (k < next ? 2 : 0) + (rec.total == row.total ? 0 : 1);
				if (cost < bestCost)
				{
					best = k;
					bestCost = cost;
				}
			}
			if (best >= 0)
			{
				times[best] = rec.timestamp;
				matched[j] = true;
				next = best + 1;
			}
		}
		return matched;
	}

	private static int firstMatch(boolean[] matched)
	{
		for (int j = 0; j < matched.length; j++)
		{
			if (matched[j]) return j;
		}
		return -1;
	}

	private static int lastMatch(boolean[] matched)
	{
		for (int j = matched.length - 1; j >= 0; j--)
		{
			if (matched[j]) return j;
		}
		return -1;
	}

	/**
	 * Find how many new trades were pushed onto the top of the list since {@code prev}
	 * was captured, or -1 if the two lists do not overlap at all.
	 *
	 * The shift with the longest overlap wins (the smallest that lines up), so one matching row at
	 * the bottom never beats the whole list lining up. Only where the same trade repeats, so that
	 * the next shifts line up too and the rows can't tell them apart, does the number of live
	 * trades ({@code minShift}) say how many are new.
	 */
	static int findShift(List<GeHistoryEntry> current, List<GeHistoryEntry> prev, int minShift)
	{
		if (prev.isEmpty()) return -1;

		int best = -1;
		for (int k = 0; k < current.size(); k++)
		{
			if (overlaps(current, prev, k))
			{
				best = k;
				break;
			}
		}
		if (best < 0) return -1;

		int k = best;
		while (k < minShift && k + 1 < current.size() && overlaps(current, prev, k + 1)) k++;
		// The same trade lines up at every shift down to the last row, and there are at least as
		// many new trades as rows: the whole list is new. One row of overlap would lose trades.
		if (k > best && k == current.size() - 1 && minShift >= current.size()) return -1;
		return k;
	}

	private static boolean overlaps(List<GeHistoryEntry> current, List<GeHistoryEntry> prev, int shift)
	{
		int len = Math.min(current.size() - shift, prev.size());
		if (len <= 0) return false;
		for (int i = 0; i < len; i++)
		{
			if (!current.get(shift + i).sameTrade(prev.get(i))) return false;
		}
		return true;
	}

	/** Whether two snapshots hold the same rows with the same times. */
	private static boolean sameRows(List<GeHistoryEntry> a, List<GeHistoryEntry> b)
	{
		if (a == null || b == null || a.size() != b.size()) return false;
		for (int i = 0; i < a.size(); i++)
		{
			if (!a.get(i).sameTrade(b.get(i)) || a.get(i).each != b.get(i).each
					|| a.get(i).timestamp != b.get(i).timestamp)
			{
				return false;
			}
		}
		return true;
	}

	/** @return true if the archive was cut down to {@code maxArchive} */
	private static boolean trim(MarketData d, int maxArchive)
	{
		if (d.archive.size() <= maxArchive) return false;
		d.archive = new ArrayList<>(d.archive.subList(0, Math.max(0, maxArchive)));
		return true;
	}

	// ── Persistence ──────────────────────────────────────────────────────────

	/** The account's saved history (empty if it has none), or null if its file is there but couldn't be read. */
	private AccountData load(long hash)
	{
		AccountData loaded;
		try
		{
			loaded = files.read(hash, gson, AccountData.class);
		}
		catch (AccountFiles.Unreadable e)
		{
			log.warn("Could not read the GE history for this account; changes won't be saved until it can be", e);
			return null;
		}
		if (loaded == null) loaded = new AccountData();
		loaded.fillDefaults();
		return loaded;
	}

	/**
	 * Queue a write of the account's history. A burst of changes (collecting every slot at once)
	 * becomes one or two writes: while a write is waiting, later saves only swap in a newer copy.
	 */
	private void save()
	{
		if (data == null || !saveable) return;
		long hash = accountHash;
		// Copy the lists so the JSON can be built on the IO thread, off the game thread.
		AccountData copy = data.copy();
		PendingWrite w = new PendingWrite(hash, copy);
		newest.put(hash, w);

		PendingWrite old = pendingWrite.getAndSet(w);
		if (old == null)
		{
			try
			{
				ioExecutor.execute(this::writePending);
			}
			catch (RejectedExecutionException e)
			{
				pendingWrite.compareAndSet(w, null);
			}
		}
		else if (old.hash != hash)
		{
			// Another account's write was still waiting: it goes too, on its own.
			try
			{
				ioExecutor.execute(() -> write(old));
			}
			catch (RejectedExecutionException ignored)
			{
			}
		}
	}

	private void writePending()
	{
		PendingWrite w = pendingWrite.getAndSet(null);
		if (w != null) write(w);
	}

	private void write(PendingWrite w)
	{
		// A newer copy of this account is waiting or written already: this one is out of date
		if (newest.get(w.hash) != w) return;
		files.write(w.hash, w.copy.accountName, gson.toJson(w.copy));
	}

	/** One market's history for an account. */
	static class MarketData
	{
		List<GeHistoryEntry> archive;
		List<GeHistoryEntry> lastNative;
		List<GeHistoryEntry> live;

		void fillDefaults()
		{
			if (archive == null) archive = new ArrayList<>();
			if (live == null) live = new ArrayList<>();
		}

		boolean isEmpty()
		{
			return archive.isEmpty() && live.isEmpty() && lastNative == null;
		}

		void copyInto(MarketData to)
		{
			to.archive    = new ArrayList<>(archive);
			to.lastNative = lastNative == null ? null : new ArrayList<>(lastNative);
			to.live       = new ArrayList<>(live);
		}
	}

	/**
	 * An account's file. Normal worlds' history is at the top, where files from before markets
	 * kept it all; every other market's is in {@code markets}, by its id.
	 */
	private static class AccountData extends MarketData
	{
		/** The character's name when last saved; null in files from before names were kept. */
		String accountName;
		/** Other markets' history by market id; left out of the file when there is none. */
		Map<String, MarketData> markets;

		@Override
		void fillDefaults()
		{
			super.fillDefaults();
			Map<String, MarketData> read = markets;
			markets = new LinkedHashMap<>();
			if (read == null) return;
			for (Map.Entry<String, MarketData> e : read.entrySet())
			{
				Market m = Market.of(e.getKey());
				if (m == null || m == Market.OSRS || e.getValue() == null) continue;
				e.getValue().fillDefaults();
				markets.put(m.name(), e.getValue());
			}
		}

		/** A market's history, made empty if it has none yet. */
		MarketData of(String marketId)
		{
			if (Market.OSRS.name().equals(marketId)) return this;
			return markets.computeIfAbsent(marketId, k ->
			{
				MarketData d = new MarketData();
				d.fillDefaults();
				return d;
			});
		}

		void put(String marketId, MarketData d)
		{
			if (Market.OSRS.name().equals(marketId)) d.copyInto(this);
			else markets.put(marketId, d);
		}

		/** Every market's history, normal worlds first. */
		Map<String, MarketData> allMarkets()
		{
			Map<String, MarketData> all = new LinkedHashMap<>();
			all.put(Market.OSRS.name(), this);
			all.putAll(markets);
			return all;
		}

		boolean hasTrades()
		{
			for (MarketData d : allMarkets().values())
			{
				if (!d.isEmpty()) return true;
			}
			return false;
		}

		/** A copy to write on the IO thread; markets with nothing in them are left out. */
		AccountData copy()
		{
			AccountData c = new AccountData();
			copyInto(c);
			c.accountName = accountName;
			for (Map.Entry<String, MarketData> e : markets.entrySet())
			{
				if (e.getValue().isEmpty()) continue;
				if (c.markets == null) c.markets = new LinkedHashMap<>();
				MarketData d = new MarketData();
				e.getValue().copyInto(d);
				c.markets.put(e.getKey(), d);
			}
			return c;
		}
	}
}
