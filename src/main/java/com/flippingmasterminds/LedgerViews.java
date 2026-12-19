package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.ItemPrices;
import com.flippingmasterminds.FlipTracker.Lot;
import com.flippingmasterminds.FlipTracker.Part;
import com.flippingmasterminds.FlipTracker.Position;
import com.flippingmasterminds.FlipTracker.SlotProgress;
import com.flippingmasterminds.FlipTracker.Snapshot;
import com.flippingmasterminds.FlipTracker.Totals;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.flippingmasterminds.FlipTracker.share;

/**
 * What {@link FlipTracker} reads out of a ledger for the UI: copies, counts and sums. Never
 * changes the ledger it is given; the tracker calls it under its lock.
 */
final class LedgerViews
{
	private LedgerViews()
	{
	}

	/** Whether a ledger has flips, stock or archived flips in a market. */
	static boolean hasTrades(Data d, Market market)
	{
		for (Flip f : d.flips)
		{
			if (f.market() == market) return true;
		}
		for (Lot l : d.lots)
		{
			if (l.market() == market) return true;
		}
		for (Totals t : d.archived)
		{
			if (t.market == market && t.flips > 0) return true;
		}
		return false;
	}

	/** The economies a number of ledgers have flips, stock or archived totals in, in the order of {@link Market#known()}. */
	static List<Market> markets(List<Data> ledgers)
	{
		Set<Market> found = new HashSet<>();
		for (Data d : ledgers)
		{
			for (Flip f : d.flips) found.add(f.market());
			for (Lot l : d.lots) found.add(l.market());
			for (Totals t : d.archived)
			{
				if (t.market != null && t.flips > 0) found.add(t.market);
			}
		}
		List<Market> out = new ArrayList<>();
		for (Market m : Market.known())
		{
			if (found.contains(m)) out.add(m);
		}
		return out;
	}

	/** The trades a ledger's flip was made of, by its number; null if there's no dated flip with it. */
	static GeHistoryFilter.FlipWindow flipWindow(Data data, long id)
	{
		for (Flip f : data.flips)
		{
			if (f.id != id) continue;
			if (f.sellTime <= 0) return null;
			if (f.linked == null) return new GeHistoryFilter.FlipWindow(f.itemId, f.buyTime, f.sellTime);
			// A linked flip: every item bought and sold for it
			Set<Integer> items = new HashSet<>();
			for (Part p : f.linked.buys) items.add(p.itemId);
			for (Part p : f.linked.sells) items.add(p.itemId);
			return new GeHistoryFilter.FlipWindow(items, f.buyTime, f.sellTime);
		}
		return null;
	}

	/** What the sale in one of a ledger's GE slots has made so far; see {@link FlipTracker#slotSale}. */
	static long[] slotSale(Data data, Market market, int slot, int itemId)
	{
		Map<Integer, SlotProgress> slots = data.slotsOf(market, false);
		SlotProgress p = slots != null ? slots.get(slot) : null;
		if (p == null || p.buy || p.itemId != itemId) return null;
		long profit = 0;
		long cost = 0;
		long quantity = 0;
		for (Flip f : data.flips)
		{
			if (!p.flipIds.contains(f.id) || !f.matched()) continue;
			profit += f.profit();
			cost += f.cost;
			quantity += f.quantity;
		}
		return quantity > 0 ? new long[]{profit, cost, quantity} : null;
	}

	/** A ledger's own prices for an item; see {@link FlipTracker#itemPrices}. */
	static ItemPrices itemPrices(Data data, Market market, int itemId)
	{
		ItemPrices out = new ItemPrices();
		long buyAt = 0;
		long sellAt = 0;
		for (Lot l : data.lots)
		{
			if (l.itemId != itemId || l.market() != market || l.quantity <= 0) continue;
			out.held += l.quantity;
			out.heldCost += l.cost;
			if (l.time >= buyAt)
			{
				buyAt = l.time;
				out.lastBuy = l.cost / l.quantity;
			}
		}
		for (Flip f : data.flips)
		{
			if (f.itemId != itemId || f.market() != market || f.quantity <= 0 || f.linked != null) continue;
			if (f.sellTime >= sellAt)
			{
				sellAt = f.sellTime;
				out.lastSell = f.revenue / f.quantity;
			}
			if (f.matched() && f.linked == null && f.buyTime > buyAt)
			{
				buyAt = f.buyTime;
				out.lastBuy = f.cost / f.quantity;
			}
		}
		return out;
	}

	/** A ledger's flips (kept and archived) and unsold lots in a market: {flips, lots}. */
	static int[] counts(Data d, Market market)
	{
		int flips = 0;
		int lots = 0;
		for (Flip f : d.flips)
		{
			if (f.market() == market) flips++;
		}
		for (Totals t : d.archived)
		{
			if (t.market == market) flips += t.flips;
		}
		for (Lot l : d.lots)
		{
			if (l.market() == market) lots++;
		}
		return new int[]{flips, lots};
	}

	/**
	 * Add copies of one account's lots, flips and archived totals in a market to a snapshot.
	 *
	 * @param expire  leave out stock and sales old enough to expire by {@code now}
	 * @param claimed how much of each lot other accounts' sales have claimed, by lot; left out
	 */
	static void addTo(Snapshot s, Data d, long owner, Market market, boolean expire, Map<Long, Integer> claimed, long now)
	{
		for (Lot lot : d.lots)
		{
			if (lot.market() != market || expire && LedgerRules.staleLot(lot, now)) continue;
			Lot copy = new Lot(lot);
			copy.account = owner;
			int gone = Math.min(copy.quantity, claimed.getOrDefault(lot.id, 0));
			if (gone > 0)
			{
				copy.cost -= share(copy.cost, gone, copy.quantity);
				copy.quantity -= gone;
				if (copy.quantity == 0) continue;
			}
			s.lots.add(copy);
		}
		for (Flip flip : d.flips)
		{
			if (flip.market() != market || expire && LedgerRules.staleSale(flip, now)) continue;
			Flip copy = new Flip(flip);
			copy.account = owner;
			s.flips.add(copy);
		}
		for (Totals t : d.archived)
		{
			if (t.market == market)
			{
				s.archived.profit += t.profit;
				s.archived.tax += t.tax;
				s.archived.flips += t.flips;
				if (t.bigProfits != null)
				{
					if (s.archived.bigProfits == null) s.archived.bigProfits = new ArrayList<>();
					s.archived.bigProfits.addAll(t.bigProfits);
				}
			}
		}
	}

	/** Lots added up per item, with held stock apart from flipping stock; largest cost first. */
	static List<Position> positions(List<Lot> lots)
	{
		Map<String, Position> byKey = new LinkedHashMap<>();
		for (Lot lot : lots)
		{
			String key = lot.account + ":" + lot.itemId + ":" + lot.hold;
			Position p = byKey.get(key);
			if (p == null)
			{
				p = new Position();
				p.account = lot.account;
				p.itemId = lot.itemId;
				p.hold = lot.hold;
				p.since = lot.time;
				p.expiryStart = lot.time > 0 ? LedgerRules.expiryStart(lot) : 0;
				byKey.put(key, p);
			}
			p.quantity += lot.quantity;
			p.cost += lot.cost;
			p.since = p.since > 0 && lot.time > 0 ? Math.min(p.since, lot.time) : Math.max(p.since, lot.time);
			long start = lot.time > 0 ? LedgerRules.expiryStart(lot) : 0;
			p.expiryStart = p.expiryStart > 0 && start > 0 ? Math.min(p.expiryStart, start) : Math.max(p.expiryStart, start);
			p.fromHistory |= lot.fromHistory;
		}
		List<Position> out = new ArrayList<>(byKey.values());
		out.sort((a, b) -> Long.compare(b.cost, a.cost));
		return out;
	}
}
