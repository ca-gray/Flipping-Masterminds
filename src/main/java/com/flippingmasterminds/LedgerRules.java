package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.Lot;
import com.flippingmasterminds.FlipTracker.SlotProgress;
import java.util.*;

import static com.flippingmasterminds.FlipTracker.*;

/**
 * The rules {@link FlipTracker} keeps a ledger by: how one read from file is made whole, how a
 * trade is counted as taken in, and when flipping stock and sales waiting for a buy are let go.
 */
final class LedgerRules
{
	private LedgerRules()
	{
	}

	/**
	 * Fill in what a ledger read from file leaves out, drop what is broken, and bring one from an
	 * older version up to date. Called on every ledger read, and on a new one.
	 */
	static void fillDefaults(Data d)
	{
		if (d.version < Data.COUNTED)
		{
			// Only trades from now on are sure to be counted
			if (d.countsSince <= 0) d.countsSince = System.currentTimeMillis();
			d.version = Data.COUNTED;
			d.migrated = true;
		}
		if (d.expired == null) d.expired = new HashMap<>();
		d.expired.values().removeIf(Objects::isNull);
		if (d.imports == null) d.imports = new HashMap<>();
		d.imports.values().removeIf(Objects::isNull);
		if (d.claims == null) d.claims = new ArrayList<>();
		d.claims.removeIf(c -> c == null || c.quantity <= 0);
		if (d.appliedClaims == null) d.appliedClaims = new HashSet<>();
		if (d.slots == null) d.slots = new HashMap<>();
		cleanSlots(d.slots);
		if (d.marketSlots == null) d.marketSlots = new HashMap<>();
		// The normal worlds' slots are kept in slots; an empty or unnamed economy is dropped
		d.marketSlots.keySet().removeIf(id -> Market.of(id) == null || Market.of(id) == Market.OSRS);
		d.marketSlots.values().removeIf(m -> m == null);
		for (Map<Integer, SlotProgress> m : d.marketSlots.values()) cleanSlots(m);
		d.marketSlots.values().removeIf(Map::isEmpty);
		if (d.marketHistoryRead == null) d.marketHistoryRead = new HashMap<>();
		d.marketHistoryRead.values().removeIf(Objects::isNull);
		if (d.lots == null) d.lots = new ArrayList<>();
		if (d.flips == null) d.flips = new ArrayList<>();
		if (d.archived == null) d.archived = new ArrayList<>();
		d.lots.removeIf(l -> l == null || l.quantity <= 0);
		d.flips.removeIf(f -> f == null || f.quantity <= 0);
		d.archived.removeIf(t -> t == null);
		if (d.left == null) d.left = new ArrayList<>();
		d.left.removeIf(p -> p == null || p.traded <= 0);
		if (d.handled == null) d.handled = new HashMap<>();
		if (d.version < Data.HARDCORE_APART)
		{
			// Hardcore trades were counted with the normal ones: which are which isn't known, so both
			// keep them all until their GE history is next read
			if (d.historyRead(Market.HARDCORE) > 0 || LedgerViews.hasTrades(d, Market.HARDCORE))
			{
				for (Map.Entry<String, Integer> e : new HashMap<>(d.handled).entrySet())
				{
					if (isKeyOf(Market.OSRS, e.getKey())) d.handled.put(Market.HARDCORE.name() + ":" + e.getKey(), e.getValue());
				}
			}
			d.version = Data.HARDCORE_APART;
			d.migrated = true;
		}
		if (d.nextId < 1) d.nextId = 1;
		for (Lot l : d.lots) d.nextId = Math.max(d.nextId, l.id + 1);
		for (Flip f : d.flips) d.nextId = Math.max(d.nextId, f.id + 1);
		if (d.trackingStart <= 0)
		{
			d.trackingStart = System.currentTimeMillis();
			for (Lot l : d.lots)
			{
				if (l.time > 0) d.trackingStart = Math.min(d.trackingStart, l.time);
			}
			for (Flip f : d.flips)
			{
				if (f.sellTime > 0) d.trackingStart = Math.min(d.trackingStart, f.sellTime);
				if (f.buyTime > 0) d.trackingStart = Math.min(d.trackingStart, f.buyTime);
			}
		}
	}

	private static void cleanSlots(Map<Integer, SlotProgress> slots)
	{
		slots.keySet().removeIf(Objects::isNull);
		slots.values().removeIf(Objects::isNull);
		for (SlotProgress p : slots.values())
		{
			if (p.flipIds == null) p.flipIds = new ArrayList<>();
		}
	}

	/**
	 * How a trade is counted in {@link Data#handled}. Normal worlds' trades are unmarked; every
	 * other economy's are marked with its id, so its GE history is never taken for one already
	 * counted elsewhere.
	 */
	static String tradeKey(Market market, boolean buy, int itemId, int quantity)
	{
		String key = (buy ? "b" : "s") + itemId + "x" + quantity;
		return market == null || market == Market.OSRS ? key : market.name() + ":" + key;
	}

	/** Whether a {@link #tradeKey} is of this economy. */
	static boolean isKeyOf(Market market, String key)
	{
		return market == Market.OSRS ? key.indexOf(':') < 0 : key.startsWith(market.name() + ":");
	}

	/** Count a trade as in the ledger. */
	static void count(Data d, Market market, boolean buy, int itemId, int quantity)
	{
		d.handled.merge(tradeKey(market, buy, itemId, quantity), 1, Integer::sum);
	}

	/** How an item's flipping stock leaving by expiry is noted in {@link Data#expired}. */
	static String expiredKey(Market market, int itemId)
	{
		return market.name() + ":" + itemId;
	}

	/**
	 * Drop flipping stock bought (or imported, see {@link Lot#keptFrom}) more than {@link FlipTracker#FLIP_STOCK_MS}
	 * before {@code now}, and sales
	 * that have waited that long for a buy without one being found or a cost given. Nothing is
	 * dropped while the clock is far past the ledger's newest trade (see {@link FlipTracker#CLOCK_TRUST_MS}).
	 *
	 * @param tradeTime a trade being recorded now, which shows the clock is right; 0 if none
	 */
	static boolean dropStale(Data d, long now, long tradeTime)
	{
		if (!expiring(d, now, tradeTime)) return false;
		boolean any = false;
		for (Iterator<Lot> it = d.lots.iterator(); it.hasNext(); )
		{
			Lot l = it.next();
			if (!staleLot(l, now)) continue;
			it.remove();
			// So a sale of these items soon after doesn't take another account's stock instead
			d.expired.merge(expiredKey(l.market(), l.itemId), now, Math::max);
			any = true;
		}
		any |= d.flips.removeIf(f -> staleSale(f, now));
		d.expired.values().removeIf(t -> now - t > FLIP_STOCK_MS);
		return any;
	}

	/** Whether stock is old enough to expire by {@code now}, as long as {@link #expiring} says the clock can be trusted. */
	static boolean staleLot(Lot l, long now)
	{
		return !l.hold && l.time > 0 && now - expiryStart(l) > FLIP_STOCK_MS;
	}

	/** When a lot's week as flipping stock started: when it was bought, or when it was imported if later. */
	static long expiryStart(Lot l)
	{
		return Math.max(l.time, l.keptFrom);
	}

	static boolean staleSale(Flip f, long now)
	{
		return !f.matched() && f.sellTime > 0 && now - f.sellTime > FLIP_STOCK_MS;
	}

	/** Whether {@code now} is close enough to the ledger's newest trade (or one being recorded) to expire stock by. */
	static boolean expiring(Data d, long now, long tradeTime)
	{
		long newest = tradeTime;
		for (Lot l : d.lots) newest = Math.max(newest, expiryStart(l));
		for (Flip f : d.flips) newest = Math.max(newest, Math.max(f.sellTime, f.buyTime));
		return newest > 0 && now - newest <= CLOCK_TRUST_MS;
	}
}
