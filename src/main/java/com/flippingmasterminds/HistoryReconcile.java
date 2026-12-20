package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.HistoryUpdate;
import com.flippingmasterminds.FlipTracker.Lot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.flippingmasterminds.FlipTracker.share;

/**
 * Fills in a ledger from the GE history, for {@link FlipTracker#reconcile}. Works on the ledger
 * it is given; the tracker calls it under its lock.
 */
final class HistoryReconcile
{
	/** How far a history row's time can be from a recorded sale's for the two to be the same trade. */
	private static final long SAME_TRADE_MS = 120_000;

	private HistoryReconcile()
	{
	}

	/** Bought items from the GE history not yet matched to a sale. */
	private static class HistoryStock
	{
		int quantity;
		long cost;
		long time;

		HistoryStock(int quantity, long cost, long time)
		{
			this.quantity = quantity;
			this.cost = cost;
			this.time = time;
		}
	}

	/**
	 * Take the GE history's trades into the ledger, the oldest first; see {@link FlipTracker#reconcile}.
	 *
	 * @param newestFirst the history as listed in game, with the archived rows after it
	 * @param update      told what changed
	 * @return whether the ledger changed and is to be saved
	 */
	static boolean apply(Data data, Market market, List<GeHistoryEntry> newestFirst, HistoryUpdate update)
	{
		boolean save = false;
		List<GeHistoryEntry> rows = new ArrayList<>(newestFirst);
		Collections.reverse(rows);
		boolean[] known = knownRows(data, market, rows);
		Map<Integer, List<Flip>> linked = linkSales(data, market, rows);
		Map<Integer, Deque<HistoryStock>> stock = new HashMap<>();

		long lastTime = 0;
		for (int i = 0; i < rows.size(); i++)
		{
			GeHistoryEntry row = rows.get(i);
			// An undated row happened some time after the last dated one before it
			long time = row.timestamp > 0 ? row.timestamp : lastTime;
			lastTime = time;

			List<Flip> sold = linked.get(i);
			if (sold != null)
			{
				for (Flip flip : sold)
				{
					fillCost(data, flip, stock.get(row.itemId), update);
				}
			}
			if (known[i]) continue;

			data.handled.merge(LedgerRules.tradeKey(market, row.buy, row.itemId, row.quantity), 1, Integer::sum);
			if (row.buy)
			{
				stock.computeIfAbsent(row.itemId, k -> new ArrayDeque<>())
						.addLast(new HistoryStock(row.quantity, row.total, time));
			}
			else if (sold == null)
			{
				addMissedSale(data, market, row, time, stock.get(row.itemId), update);
			}
		}

		for (Map.Entry<Integer, Deque<HistoryStock>> e : stock.entrySet())
		{
			for (HistoryStock s : e.getValue())
			{
				Lot lot = new Lot();
				lot.id = data.nextId++;
				lot.market = market;
				lot.itemId = e.getKey();
				lot.quantity = s.quantity;
				lot.bought = s.quantity;
				lot.cost = s.cost;
				lot.time = s.time;
				lot.fromHistory = true;
				data.lots.add(lot);
				update.buys++;
			}
		}

		for (Flip flip : data.flips)
		{
			if (flip.market() == market && !flip.matched() && !flip.historyChecked)
			{
				flip.historyChecked = true;
				save = true;
			}
		}
		if (update.any())
		{
			data.lots.sort(Comparator.comparingLong(l -> l.time));
			data.flips.sort(Comparator.comparingLong((Flip f) -> f.sellTime).reversed());
			update.time = data.historyRead(market);
			save = true;
		}
		return save;
	}

	/**
	 * Which rows (oldest first) the ledger already has. Identical trades can't be told apart,
	 * so the newest ones are taken to be those it has counted.
	 */
	private static boolean[] knownRows(Data data, Market market, List<GeHistoryEntry> rows)
	{
		boolean[] known = new boolean[rows.size()];
		Map<String, Integer> left = new HashMap<>(data.handled);
		for (int i = rows.size() - 1; i >= 0; i--)
		{
			GeHistoryEntry row = rows.get(i);
			String key = LedgerRules.tradeKey(market, row.buy, row.itemId, row.quantity);
			int count = left.getOrDefault(key, 0);
			if (count > 0) left.put(key, count - 1);
			// A ledger from before the counts were kept saw everything from when it started until they were
			boolean uncounted = row.timestamp >= data.trackingStart && row.timestamp < data.countsSince;
			known[i] = count > 0 || uncounted;
		}
		return known;
	}

	/** The history row (oldest first) of each sale with no recorded buy. */
	private static Map<Integer, List<Flip>> linkSales(Data data, Market market, List<GeHistoryEntry> rows)
	{
		Map<Integer, List<Flip>> linked = new HashMap<>();
		int[] room = new int[rows.size()];
		for (int i = 0; i < room.length; i++)
		{
			room[i] = rows.get(i).quantity;
		}
		for (Flip flip : data.flips)
		{
			if (flip.market() != market || flip.matched()) continue;
			int best = -1;
			long bestGap = SAME_TRADE_MS;
			for (int i = 0; i < room.length; i++)
			{
				GeHistoryEntry row = rows.get(i);
				if (row.buy || row.itemId != flip.itemId || room[i] < flip.quantity || row.timestamp <= 0) continue;
				long gap = Math.abs(row.timestamp - flip.sellTime);
				if (gap <= bestGap)
				{
					best = i;
					bestGap = gap;
				}
			}
			if (best >= 0)
			{
				room[best] -= flip.quantity;
				linked.computeIfAbsent(best, k -> new ArrayList<>()).add(flip);
			}
		}
		return linked;
	}

	/** Give a sale with no recorded buy its cost; any part with no stock to cover it stays unknown. */
	private static void fillCost(Data data, Flip flip, Deque<HistoryStock> stock, HistoryUpdate update)
	{
		HistoryStock taken = takeStock(stock, flip.quantity);
		if (taken.quantity == 0) return;
		if (taken.quantity < flip.quantity)
		{
			Flip rest = new Flip(flip);
			rest.id = data.nextId++;
			rest.quantity = flip.quantity - taken.quantity;
			rest.revenue = flip.revenue - share(flip.revenue, taken.quantity, flip.quantity);
			rest.tax = flip.tax - share(flip.tax, taken.quantity, flip.quantity);
			flip.revenue -= rest.revenue;
			flip.tax -= rest.tax;
			flip.quantity = taken.quantity;
			data.flips.add(rest);
		}
		flip.cost = taken.cost;
		flip.buyTime = taken.time;
		flip.fromHistory = true;
		update.sales++;
	}

	/** Add a sale that was never recorded here. The history lists sales after tax. */
	private static void addMissedSale(Data data, Market market, GeHistoryEntry row, long time, Deque<HistoryStock> stock,
									  HistoryUpdate update)
	{
		long taxEach = GeTax.perItem(row.itemId, GeTax.priceForNet(row.itemId, row.total / row.quantity));
		long revenue = row.total + taxEach * row.quantity;

		HistoryStock taken = takeStock(stock, row.quantity);
		long matchedRevenue = share(revenue, taken.quantity, row.quantity);
		if (taken.quantity > 0)
		{
			Flip flip = FlipMatching.newFlip(data, market, row.itemId, time);
			flip.quantity = taken.quantity;
			flip.cost = taken.cost;
			flip.buyTime = taken.time;
			flip.revenue = matchedRevenue;
			flip.tax = taxEach * taken.quantity;
			flip.fromHistory = true;
			data.flips.add(flip);
			update.sales++;
		}

		// The rest came out of stock already in the ledger, if there is any. A sale filled in
		// from the GE history never uses another account's stock, as it may predate the move.
		int left = row.quantity - taken.quantity;
		if (left > 0)
		{
			int before = data.flips.size();
			FlipMatching.recordSale(data, market, row.itemId, left, revenue - matchedRevenue, time, false,
					Collections.emptyList());
			if (data.flips.size() > before) update.sales++;
		}
	}

	/** Take up to {@code quantity} of the most recently bought stock; its time is the oldest taken. */
	private static HistoryStock takeStock(Deque<HistoryStock> stock, int quantity)
	{
		HistoryStock taken = new HistoryStock(0, 0, 0);
		while (stock != null && !stock.isEmpty() && taken.quantity < quantity)
		{
			HistoryStock top = stock.peekLast();
			int n = Math.min(top.quantity, quantity - taken.quantity);
			long cost = share(top.cost, n, top.quantity);
			top.quantity -= n;
			top.cost -= cost;
			if (top.quantity == 0) stock.removeLast();
			taken.quantity += n;
			taken.cost += cost;
			taken.time = top.time;
		}
		return taken;
	}
}
