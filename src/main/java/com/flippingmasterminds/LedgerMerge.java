package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Claim;
import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Fee;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.Imported;
import com.flippingmasterminds.FlipTracker.Linked;
import com.flippingmasterminds.FlipTracker.Lot;
import com.flippingmasterminds.FlipTracker.Part;
import com.flippingmasterminds.FlipTracker.SlotProgress;
import com.flippingmasterminds.FlipTracker.Totals;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

import static com.flippingmasterminds.FlipTracker.FLIP_STOCK_MS;
import static com.flippingmasterminds.FlipTracker.MAX_FLIPS;
import static com.flippingmasterminds.FlipTracker.share;

/**
 * Putting trades from elsewhere into a ledger: another plugin's trades replayed for an import,
 * an imported market put in place of an account's, and what was recorded while an account's
 * file couldn't be read. Works on the ledgers it is given; {@link FlipTracker} calls it under its lock.
 */
final class LedgerMerge
{
	private LedgerMerge()
	{
	}

	/**
	 * Replay another plugin's trades and recipe flips into an empty ledger; see {@link FlipTracker#rebuild}.
	 *
	 * Sales are matched the way Flipping Utilities matches them, not the way this tracker does:
	 * per item, the buys and the sales each in time order, the first items bought going to the
	 * first items sold, whatever came first. A sale made before its buy (one with a rough time, or
	 * the buy added later) is matched all the same, and the profit comes out as it showed it. The
	 * part of a sale with no buy left for it is left out. What no sale used stays as flipping
	 * stock, however old; see {@link Imported#setHeld} to keep some as long-term holds.
	 *
	 * @param d        the empty ledger to replay into
	 * @param recipes  recipe flips, each made into a linked flip; their items are already off the trades
	 * @param names    an item's name, for naming linked flips; may be null (they are then named by their item)
	 * @param progress told after each trade; may be null
	 */
	static Imported replay(Data d, List<FuImport.Trade> trades, List<FuImport.RecipeFlip> recipes, Market market,
						   long now, IntFunction<String> names, Runnable progress)
	{
		// Oldest first; the sort is stable, so trades at the same moment keep their order
		List<FuImport.Trade> sorted = new ArrayList<>(trades);
		sorted.sort(Comparator.comparingLong(t -> t.time));

		countTrades(d, sorted, recipes, market);

		// Per item, its buys as lots and its sales, each oldest first
		Map<Integer, List<Lot>> buys = new HashMap<>();
		Map<Integer, List<Integer>> sales = new HashMap<>();
		List<Lot> allLots = new ArrayList<>();
		for (int i = 0; i < sorted.size(); i++)
		{
			FuImport.Trade t = sorted.get(i);
			if (progress != null) progress.run();
			if (t.quantity <= 0 || t.total < 0) continue;
			if (t.buy)
			{
				Lot lot = new Lot();
				lot.id = d.nextId++;
				lot.market = market;
				lot.itemId = t.itemId;
				lot.quantity = t.quantity;
				lot.bought = t.quantity;
				lot.cost = t.total;
				lot.time = t.time;
				buys.computeIfAbsent(t.itemId, k -> new ArrayList<>()).add(lot);
				allLots.add(lot);
			}
			else
			{
				sales.computeIfAbsent(t.itemId, k -> new ArrayList<>()).add(i);
			}
		}

		// Flips by the place of their sale, so they can be put back in time order
		Flip[] bySale = new Flip[sorted.size()];
		for (Map.Entry<Integer, List<Integer>> e : sales.entrySet())
		{
			List<Lot> lots = buys.getOrDefault(e.getKey(), Collections.emptyList());
			int next = 0;
			for (int i : e.getValue())
			{
				FuImport.Trade t = sorted.get(i);
				int left = t.quantity;
				Flip flip = null;
				while (left > 0 && next < lots.size())
				{
					Lot lot = lots.get(next);
					int n = Math.min(lot.quantity, left);
					long cost = share(lot.cost, n, lot.quantity);
					lot.quantity -= n;
					lot.cost -= cost;
					if (lot.quantity == 0) next++;
					if (flip == null)
					{
						flip = FlipMatching.newFlip(d, market, t.itemId, t.time);
						flip.cost = 0;
						flip.buyTime = lot.time;
					}
					flip.quantity += n;
					flip.cost += cost;
					if (lot.time > 0) flip.buyTime = flip.buyTime > 0 ? Math.min(flip.buyTime, lot.time) : lot.time;
					left -= n;
				}
				// No buy left for it: the sale (or the rest of it) can't be given a cost, so it is left out
				if (flip == null) continue;
				flip.revenue = share(t.total, flip.quantity, t.quantity);
				flip.tax = GeTax.perItem(t.itemId, t.total / t.quantity, t.time) * flip.quantity;
				flip.historyChecked = true;
				bySale[i] = flip;
			}
		}

		List<Flip> oldestFirst = new ArrayList<>();
		for (Flip f : bySale)
		{
			if (f != null) oldestFirst.add(f);
		}
		int linked = 0;
		if (recipes != null)
		{
			for (FuImport.RecipeFlip r : recipes)
			{
				Flip f = recipeFlip(d, market, r, names);
				if (f == null) continue;
				oldestFirst.add(f);
				linked++;
			}
		}
		// Recipe flips among the rest by time; the sort is stable, so ties keep their order
		oldestFirst.sort(Comparator.comparingLong(f -> f.sellTime));
		int archive = Math.max(0, oldestFirst.size() - MAX_FLIPS);
		for (int i = 0; i < archive; i++)
		{
			Flip old = oldestFirst.get(i);
			if (old.matched()) FlipMatching.archivedTotalsIn(d, old.market()).add(old);
		}
		// Newest first, as the list is kept
		List<Flip> kept = new ArrayList<>(oldestFirst.subList(archive, oldestFirst.size()));
		Collections.reverse(kept);
		d.flips.addAll(kept);

		int recentLots = 0;
		int oldLots = 0;
		long recentCost = 0;
		long oldCost = 0;
		for (Lot l : allLots)
		{
			if (l.quantity <= 0) continue;
			// All of it comes across; the import gives it a week from then (see Imported#ledger)
			d.lots.add(l);
			if (l.time > 0 && now - l.time <= FLIP_STOCK_MS)
			{
				recentLots++;
				recentCost += l.cost;
			}
			else
			{
				oldLots++;
				oldCost += l.cost;
			}
		}
		int flips = d.flips.size();
		for (Totals t : d.archived) flips += t.flips;
		Imported imported = new Imported(d, market, flips, recentLots, recentCost, oldLots, oldCost);
		imported.linked = linked;
		return imported;
	}

	/**
	 * Count each trade in {@link Data#handled} as its whole GE offer, so reading the GE history
	 * doesn't take any of them in again. What a recipe flip took off an offer is added back to the
	 * trade with the same item, side and time; a recipe part with no such trade counts as its own offer.
	 */
	private static void countTrades(Data d, List<FuImport.Trade> sorted, List<FuImport.RecipeFlip> recipes, Market market)
	{
		Map<String, Integer> used = new HashMap<>();
		if (recipes != null)
		{
			for (FuImport.RecipeFlip r : recipes)
			{
				for (FuImport.RecipePart p : r.inputs) used.merge(offerKey(true, p.itemId, p.time), p.quantity, Integer::sum);
				for (FuImport.RecipePart p : r.outputs) used.merge(offerKey(false, p.itemId, p.time), p.quantity, Integer::sum);
			}
		}
		for (FuImport.Trade t : sorted)
		{
			Integer extra = used.remove(offerKey(t.buy, t.itemId, t.time));
			int quantity = t.quantity + (extra != null ? extra : 0);
			if (quantity > 0 && t.total >= 0) d.handled.merge(LedgerRules.tradeKey(market, t.buy, t.itemId, quantity), 1, Integer::sum);
		}
		for (Map.Entry<String, Integer> e : used.entrySet())
		{
			String[] k = e.getKey().split(":");
			if (e.getValue() <= 0) continue;
			d.handled.merge(LedgerRules.tradeKey(market, k[0].equals("b"), Integer.parseInt(k[1]), e.getValue()), 1, Integer::sum);
		}
	}

	private static String offerKey(boolean buy, int itemId, long time)
	{
		return (buy ? "b" : "s") + ":" + itemId + ":" + time;
	}

	/**
	 * A Flipping Utilities recipe flip as a linked flip, as {@link LedgerEdits#link} makes one:
	 * its inputs bought, its outputs sold (with the tax of their day), and its coin cost as a fee.
	 * Dated at the recipe flip. Null if it sold nothing.
	 */
	static Flip recipeFlip(Data d, Market market, FuImport.RecipeFlip r, IntFunction<String> names)
	{
		if (r == null || r.outputs == null || r.outputs.isEmpty()) return null;
		Linked linked = new Linked();
		List<String> bought = new ArrayList<>();
		List<Map.Entry<String, Long>> sold = new ArrayList<>();
		Flip flip = new Flip();
		flip.market = market;
		flip.cost = 0;
		flip.historyChecked = true;
		flip.linked = linked;
		if (r.inputs != null)
		{
			for (FuImport.RecipePart p : r.inputs)
			{
				if (p.quantity <= 0) continue;
				Part part = new Part();
				part.itemId = p.itemId;
				part.quantity = p.quantity;
				part.amount = p.total;
				part.time = p.time;
				linked.buys.add(part);
				flip.cost += part.amount;
				if (p.time > 0) flip.buyTime = flip.buyTime > 0 ? Math.min(flip.buyTime, p.time) : p.time;
				if (names != null) bought.add(nameOf(names, p.itemId));
			}
		}
		long biggest = -1;
		for (FuImport.RecipePart p : r.outputs)
		{
			if (p.quantity <= 0) continue;
			Part part = new Part();
			part.itemId = p.itemId;
			part.quantity = p.quantity;
			part.amount = p.total;
			part.tax = GeTax.perItem(p.itemId, p.total / p.quantity, p.time) * p.quantity;
			part.time = p.time;
			linked.sells.add(part);
			flip.quantity += part.quantity;
			flip.revenue += part.amount;
			flip.tax += part.tax;
			// Pictured as the sale that brought in the most
			if (part.amount > biggest)
			{
				biggest = part.amount;
				flip.itemId = part.itemId;
			}
			if (names != null) sold.add(new AbstractMap.SimpleEntry<>(nameOf(names, p.itemId), part.amount));
		}
		if (linked.sells.isEmpty()) return null;
		// A fee can't be negative; coins that came back are left out
		if (r.coinCost > 0) linked.fees.add(new Fee("Cost", r.coinCost));
		linked.name = names != null ? LinkName.of(bought, sold) : null;
		flip.sellTime = r.time;
		if (flip.sellTime <= 0)
		{
			for (Part sp : linked.sells) flip.sellTime = Math.max(flip.sellTime, sp.time);
		}
		flip.id = d.nextId++;
		return flip;
	}

	private static String nameOf(IntFunction<String> names, int itemId)
	{
		String name = names.apply(itemId);
		return name != null ? name : "Item " + itemId;
	}

	/**
	 * Put a character's import into a ledger: in place of its trades in the market up to
	 * {@code since}, or added to them if another character's import of the same run (same
	 * {@code since}) already went in, so the second doesn't wipe the first. The same character
	 * imported again replaces its trades.
	 */
	static void importMarket(Data d, Data from, Market market, long since, String name)
	{
		String prefix = market.name() + ":";
		String key = importKey(market, name);
		boolean sameRun = false;
		for (Map.Entry<String, Long> e : d.imports.entrySet())
		{
			if (e.getKey().startsWith(prefix) && !e.getKey().equals(key) && e.getValue() == since) sameRun = true;
		}
		if (sameRun) addMarket(d, from, market);
		else replaceMarket(d, from, market, since);
		d.imports.put(key, since);
	}

	/**
	 * Move a placeholder's imported trades into the real account's ledger. The first import to
	 * reach the account replaces what it had recorded before the placeholder was made; one
	 * arriving after another import (a second placeholder, or an import straight into the
	 * account) is added to it instead, so neither is lost.
	 */
	static void mergePlaceholder(Data d, Data placeholder, Market market)
	{
		String prefix = market.name() + ":";
		Map<String, Long> brought = new HashMap<>();
		for (Map.Entry<String, Long> e : placeholder.imports.entrySet())
		{
			if (e.getKey().startsWith(prefix)) brought.put(e.getKey(), e.getValue());
		}
		// One made before imports were noted
		if (brought.isEmpty()) brought.put(importKey(market, placeholder.accountName), placeholder.trackingStart);
		boolean in = true;
		for (Map.Entry<String, Long> e : brought.entrySet())
		{
			if (!e.getValue().equals(d.imports.get(e.getKey()))) in = false;
		}
		boolean any = false;
		for (String k : d.imports.keySet())
		{
			if (k.startsWith(prefix)) any = true;
		}
		// Otherwise it is in already: merged before, and the placeholder couldn't be deleted then
		if (!in)
		{
			if (any) addMarket(d, placeholder, market);
			else replaceMarket(d, placeholder, market, placeholder.trackingStart);
		}
		for (Map.Entry<String, Long> e : brought.entrySet())
		{
			d.imports.merge(e.getKey(), e.getValue(), Math::max);
		}
	}

	/** How a character's import into a market is noted in {@link Data#imports}. */
	static String importKey(Market market, String name)
	{
		String plain = name != null ? name.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT) : "";
		return market.name() + ":" + plain;
	}

	/**
	 * Replace a ledger's trades in a market with another's, keeping what it recorded from
	 * {@code since} on. The counts of trades already in the ledger are kept as well, so reading
	 * the GE history doesn't add any of the imported trades again. Claims on other accounts'
	 * stock made by the sales it removes go with them.
	 */
	static void replaceMarket(Data d, Data from, Market market, long since)
	{
		Set<Long> gone = new HashSet<>();
		for (Flip f : d.flips)
		{
			if (f.market() == market && f.sellTime < since) gone.add(f.id);
		}
		dropClaimsOf(d, gone);
		d.flips.removeIf(f -> gone.contains(f.id));
		d.lots.removeIf(l -> l.market() == market && l.time < since);
		d.archived.removeIf(t -> t.market == market);

		// What was kept is newer than anything imported; the list is newest first
		for (Flip f : from.flips)
		{
			if (f.market() != market) continue;
			Flip copy = new Flip(f);
			copy.id = d.nextId++;
			copy.historyChecked = true;
			d.flips.add(copy);
		}
		List<Lot> lots = new ArrayList<>();
		for (Lot l : from.lots)
		{
			if (l.market() != market) continue;
			Lot copy = new Lot(l);
			copy.id = d.nextId++;
			lots.add(copy);
		}
		// Oldest first
		d.lots.addAll(0, lots);
		for (Totals t : from.archived)
		{
			if (t.market != market) continue;
			Totals copy = new Totals();
			copy.market = market;
			copy.profit = t.profit;
			copy.tax = t.tax;
			copy.flips = t.flips;
			copy.bigProfits = t.bigProfits != null ? new ArrayList<>(t.bigProfits) : null;
			d.archived.add(copy);
		}
		archiveOverflow(d);
		for (Map.Entry<String, Integer> e : from.handled.entrySet())
		{
			d.handled.merge(e.getKey(), e.getValue(), Math::max);
		}
		copyExpired(d, from, market);
	}

	/**
	 * Add another ledger's trades in a market to a ledger's, leaving what it has. The trades are
	 * another character's, or another file's, so their counts are added to the ledger's.
	 */
	static void addMarket(Data d, Data from, Market market)
	{
		for (Flip f : from.flips)
		{
			if (f.market() != market) continue;
			Flip copy = new Flip(f);
			copy.id = d.nextId++;
			copy.historyChecked = true;
			d.flips.add(copy);
		}
		d.flips.sort(Comparator.comparingLong((Flip f) -> f.sellTime).reversed());
		for (Lot l : from.lots)
		{
			if (l.market() != market) continue;
			Lot copy = new Lot(l);
			copy.id = d.nextId++;
			d.lots.add(copy);
		}
		d.lots.sort(Comparator.comparingLong(l -> l.time));
		for (Totals t : from.archived)
		{
			if (t.market != market) continue;
			Totals to = FlipMatching.archivedTotalsIn(d, market);
			to.profit += t.profit;
			to.tax += t.tax;
			to.flips += t.flips;
			if (t.bigProfits != null)
			{
				if (to.bigProfits == null) to.bigProfits = new ArrayList<>();
				to.bigProfits.addAll(t.bigProfits);
			}
		}
		archiveOverflow(d);
		for (Map.Entry<String, Integer> e : from.handled.entrySet())
		{
			d.handled.merge(e.getKey(), e.getValue(), Integer::sum);
		}
		copyExpired(d, from, market);
	}

	/** Fold the oldest flips into the archived totals while there are more than {@link FlipTracker#MAX_FLIPS}. */
	private static void archiveOverflow(Data d)
	{
		while (d.flips.size() > MAX_FLIPS)
		{
			Flip old = d.flips.remove(d.flips.size() - 1);
			if (old.matched()) FlipMatching.archivedTotalsIn(d, old.market()).add(old);
		}
	}

	/** When the market's items last had stock let go, from another ledger. */
	private static void copyExpired(Data d, Data from, Market market)
	{
		String prefix = market.name() + ":";
		for (Map.Entry<String, Long> e : from.expired.entrySet())
		{
			if (e.getKey().startsWith(prefix)) d.expired.merge(e.getKey(), e.getValue(), Math::max);
		}
	}

	/**
	 * Remove the claims on other accounts' stock made by flips about to be removed, so those
	 * accounts keep the stock. A claim isn't marked with its flip; it was numbered while its sale
	 * was recorded, so its flip is taken as the nearest one numbered at most one after it that
	 * took stock from the same account.
	 */
	private static void dropClaimsOf(Data d, Set<Long> gone)
	{
		if (d.claims.isEmpty() || gone.isEmpty()) return;
		d.claims.removeIf(c ->
		{
			Flip owner = null;
			for (Flip f : d.flips)
			{
				if (f.boughtOn == null || !f.boughtOn.contains(c.account) || f.id > c.id + 1) continue;
				if (owner == null || f.id > owner.id) owner = f;
			}
			return owner != null && gone.contains(owner.id);
		});
	}

	/**
	 * Add what was recorded while an account's file couldn't be read to the ledger read from it
	 * once it can be. Everything is numbered afresh, as the two were numbered apart. Which of an
	 * offer's items were already in the file isn't known, so one part-recorded before the file
	 * became unreadable may be counted twice.
	 */
	static void mergeRecorded(Data into, Data from)
	{
		Map<Long, Long> ids = new HashMap<>();
		for (Lot l : from.lots)
		{
			Lot copy = new Lot(l);
			copy.id = into.nextId++;
			ids.put(l.id, copy.id);
			into.lots.add(copy);
		}
		into.lots.sort(Comparator.comparingLong(l -> l.time));
		for (Flip f : from.flips)
		{
			Flip copy = new Flip(f);
			copy.id = into.nextId++;
			ids.put(f.id, copy.id);
			into.flips.add(copy);
		}
		into.flips.sort(Comparator.comparingLong((Flip f) -> f.sellTime).reversed());
		while (into.flips.size() > MAX_FLIPS)
		{
			Flip old = into.flips.remove(into.flips.size() - 1);
			if (old.matched()) FlipMatching.archivedTotalsIn(into, old.market()).add(old);
		}
		for (Totals t : from.archived)
		{
			Totals to = FlipMatching.archivedTotalsIn(into, t.market);
			to.profit += t.profit;
			to.tax += t.tax;
			to.flips += t.flips;
			if (t.bigProfits != null)
			{
				if (to.bigProfits == null) to.bigProfits = new ArrayList<>();
				to.bigProfits.addAll(t.bigProfits);
			}
		}
		// Claims on other accounts' stock; none were saved, so no other account has taken them off yet.
		// Claims on this account's stock are taken off its real lots on the next settle.
		for (Claim c : from.claims)
		{
			Claim copy = new Claim();
			copy.id = into.nextId++;
			copy.account = c.account;
			copy.lotId = c.lotId;
			copy.quantity = c.quantity;
			into.claims.add(copy);
		}
		for (Map.Entry<String, Integer> e : from.handled.entrySet())
		{
			into.handled.merge(e.getKey(), e.getValue(), Integer::sum);
		}
		mergeSlots(from.slots, into.slots, ids);
		for (Map.Entry<String, Map<Integer, SlotProgress>> e : from.marketSlots.entrySet())
		{
			mergeSlots(e.getValue(), into.marketSlots.computeIfAbsent(e.getKey(), k -> new HashMap<>()), ids);
		}
		for (Map.Entry<String, Long> e : from.expired.entrySet())
		{
			into.expired.merge(e.getKey(), e.getValue(), Math::max);
		}
		for (Map.Entry<String, Long> e : from.imports.entrySet())
		{
			into.imports.merge(e.getKey(), e.getValue(), Math::max);
		}
		if (from.accountName != null && !from.accountName.equals(into.accountName))
		{
			if (into.accountName != null && !into.placeholder)
			{
				if (into.formerNames == null) into.formerNames = new ArrayList<>();
				if (!into.formerNames.contains(into.accountName)) into.formerNames.add(into.accountName);
			}
			into.accountName = from.accountName;
		}
		into.historyRead = Math.max(into.historyRead, from.historyRead);
		for (Map.Entry<String, Long> e : from.marketHistoryRead.entrySet())
		{
			into.marketHistoryRead.merge(e.getKey(), e.getValue(), Math::max);
		}
	}

	/** Slot progress moved to another ledger, with its lot and flips under their new numbers. */
	private static void mergeSlots(Map<Integer, SlotProgress> from, Map<Integer, SlotProgress> into, Map<Long, Long> ids)
	{
		for (Map.Entry<Integer, SlotProgress> e : from.entrySet())
		{
			SlotProgress p = e.getValue();
			p.lotId = ids.getOrDefault(p.lotId, 0L);
			List<Long> flipIds = new ArrayList<>();
			for (Long id : p.flipIds)
			{
				Long to = ids.get(id);
				if (to != null) flipIds.add(to);
			}
			p.flipIds = flipIds;
			into.put(e.getKey(), p);
		}
	}
}
