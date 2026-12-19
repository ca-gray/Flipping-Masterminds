package com.flippingmasterminds;

import com.flippingmasterminds.FlipMatching.OtherLot;
import com.flippingmasterminds.FlipTracker.Claim;
import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Fee;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.LinkSource;
import com.flippingmasterminds.FlipTracker.Linked;
import com.flippingmasterminds.FlipTracker.Lot;
import com.flippingmasterminds.FlipTracker.Part;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.flippingmasterminds.FlipTracker.MAX_FLIPS;
import static com.flippingmasterminds.FlipTracker.share;

/**
 * The changes the player makes to a ledger by hand: long-term holds, stock removed, and flips
 * linked together. Works on the ledger it is given; {@link FlipTracker} calls it under its lock
 * and saves the ledger after.
 */
final class LedgerEdits
{
	private LedgerEdits()
	{
	}

	/**
	 * Set how many of an item are a long-term hold; see {@link FlipTracker#setHold(Market, int, int)}.
	 *
	 * @return the quantity now held
	 */
	static int setHold(Data data, Market market, int itemId, int target)
	{
		int held = 0;
		for (Lot lot : data.lots)
		{
			if (lot.itemId == itemId && lot.market() == market && lot.hold) held += lot.quantity;
		}

		if (target > held)
		{
			int need = target - held;
			for (int i = 0; i < data.lots.size() && need > 0; i++)
			{
				Lot lot = data.lots.get(i);
				if (lot.itemId != itemId || lot.market() != market || lot.hold) continue;
				if (lot.quantity > need)
				{
					// Lock only part of the lot: the rest stays behind it as flipping stock.
					data.lots.add(i + 1, split(data, lot, lot.quantity - need));
				}
				lot.hold = true;
				need -= lot.quantity;
				held += lot.quantity;
			}
		}
		else if (target < held)
		{
			int release = held - Math.max(0, target);
			for (int i = data.lots.size() - 1; i >= 0 && release > 0; i--)
			{
				Lot lot = data.lots.get(i);
				if (lot.itemId != itemId || lot.market() != market || !lot.hold) continue;
				if (lot.quantity > release)
				{
					Lot freed = split(data, lot, release);
					freed.hold = false;
					data.lots.add(i + 1, freed);
					held -= release;
					release = 0;
				}
				else
				{
					lot.hold = false;
					held -= lot.quantity;
					release -= lot.quantity;
				}
			}
		}
		return held;
	}

	/** Take {@code quantity} items (and their share of the cost) out of a lot as a new lot. */
	private static Lot split(Data data, Lot lot, int quantity)
	{
		Lot part = new Lot(lot);
		part.id = data.nextId++;
		part.quantity = quantity;
		part.bought = quantity;
		part.cost = share(lot.cost, quantity, lot.quantity);
		lot.quantity -= quantity;
		lot.cost -= part.cost;
		return part;
	}

	/**
	 * Stop tracking stock, oldest first; see {@link FlipTracker#removeStock(Market, int, boolean, int)}.
	 *
	 * @return how many items were removed
	 */
	static int removeStock(Data data, Market market, int itemId, boolean hold, int quantity)
	{
		return removeStock(data, market, itemId, hold, quantity, null);
	}

	/**
	 * {@link #removeStock(Data, Market, int, boolean, int)}, adding what was taken from each lot to
	 * {@code taken} (if given): a copy of the lot holding just the items and cost removed.
	 */
	static int removeStock(Data data, Market market, int itemId, boolean hold, int quantity, List<Lot> taken)
	{
		int removed = 0;
		for (int i = 0; i < data.lots.size() && removed < quantity; i++)
		{
			Lot lot = data.lots.get(i);
			if (lot.itemId != itemId || lot.market() != market || lot.hold != hold) continue;
			int n = Math.min(lot.quantity, quantity - removed);
			long part = share(lot.cost, n, lot.quantity);
			if (taken != null)
			{
				Lot t = new Lot(lot);
				t.quantity = n;
				t.cost = part;
				taken.add(t);
			}
			lot.cost -= part;
			lot.quantity -= n;
			removed += n;
			if (lot.quantity == 0) data.lots.remove(i--);
		}
		return removed;
	}

	/** Whether a link has at least one buy and one sale, no empty part and no negative fee. */
	static boolean canLink(List<LinkSource> sources, List<Fee> fees)
	{
		boolean anyBuy = false;
		boolean anySell = false;
		for (LinkSource src : sources)
		{
			if (src.quantity <= 0) return false;
			if (src.buy) anyBuy = true;
			else anySell = true;
		}
		if (!anyBuy || !anySell) return false;
		for (Fee f : fees)
		{
			if (f.amount < 0) return false;
		}
		return true;
	}

	/**
	 * Make one flip out of buys and sales put together by hand; see {@link FlipTracker#link}.
	 *
	 * @param claimed how much of each lot other accounts' sales have claimed, by lot
	 * @return the new flip's number, or -1 if something to be used is no longer there (nothing changes)
	 */
	static long link(Data d, Market market, List<LinkSource> sources, List<Fee> fees, String name,
					 Map<Long, Integer> claimed)
	{
		// Check everything is still there before changing anything
		Map<Long, Integer> lotUse = new HashMap<>();
		Map<Integer, Integer> holdUse = new HashMap<>();
		Map<Long, Integer> saleUse = new HashMap<>();
		for (LinkSource src : sources)
		{
			if (!src.buy) saleUse.merge(src.id, src.quantity, Integer::sum);
			else if (src.hold) holdUse.merge(src.itemId, src.quantity, Integer::sum);
			else lotUse.merge(src.id, src.quantity, Integer::sum);
		}
		for (Map.Entry<Long, Integer> e : lotUse.entrySet())
		{
			Lot lot = findLot(d, e.getKey());
			if (lot == null || lot.market() != market || lot.hold
					|| lot.quantity - claimed.getOrDefault(lot.id, 0) < e.getValue()) return -1;
		}
		for (Map.Entry<Integer, Integer> e : holdUse.entrySet())
		{
			int held = 0;
			for (Lot lot : d.lots)
			{
				if (lot.hold && lot.itemId == e.getKey() && lot.market() == market)
				{
					held += Math.max(0, lot.quantity - claimed.getOrDefault(lot.id, 0));
				}
			}
			if (held < e.getValue()) return -1;
		}
		for (Map.Entry<Long, Integer> e : saleUse.entrySet())
		{
			Flip sale = null;
			for (Flip f : d.flips)
			{
				if (f.id == e.getKey()) sale = f;
			}
			if (sale == null || sale.market() != market || sale.matched() || sale.quantity < e.getValue()) return -1;
		}

		Linked linked = new Linked();
		linked.name = name;
		for (Fee f : fees) linked.fees.add(new Fee(f.label, f.amount));
		Flip flip = new Flip();
		flip.id = d.nextId++;
		flip.market = market;
		flip.cost = 0;
		flip.historyChecked = true;
		flip.linked = linked;
		long biggest = -1;
		for (LinkSource src : sources)
		{
			if (src.buy && src.hold)
			{
				// Oldest held stock first
				int left = src.quantity;
				for (Lot lot : new ArrayList<>(d.lots))
				{
					if (left == 0) break;
					if (!lot.hold || lot.itemId != src.itemId || lot.market() != market) continue;
					int free = Math.max(0, lot.quantity - claimed.getOrDefault(lot.id, 0));
					int n = Math.min(free, left);
					if (n == 0) continue;
					linked.buys.add(takeFromLot(d, lot, n));
					left -= n;
				}
			}
			else if (src.buy)
			{
				linked.buys.add(takeFromLot(d, findLot(d, src.id), src.quantity));
			}
			else
			{
				Flip sale = null;
				for (Flip f : d.flips)
				{
					if (f.id == src.id) sale = f;
				}
				Part part = new Part();
				part.itemId = sale.itemId;
				part.quantity = src.quantity;
				part.amount = share(sale.revenue, src.quantity, sale.quantity);
				part.tax = share(sale.tax, src.quantity, sale.quantity);
				part.time = sale.sellTime;
				sale.quantity -= src.quantity;
				sale.revenue -= part.amount;
				sale.tax -= part.tax;
				if (sale.quantity == 0) d.flips.remove(sale);
				linked.sells.add(part);
				flip.fromHistory |= sale.fromHistory;
				// Pictured as the sale that brought in the most
				if (part.amount > biggest)
				{
					biggest = part.amount;
					flip.itemId = part.itemId;
				}
			}
		}
		for (Part b : linked.buys)
		{
			flip.cost += b.amount;
			flip.hold |= b.hold;
			if (b.time > 0) flip.buyTime = flip.buyTime > 0 ? Math.min(flip.buyTime, b.time) : b.time;
		}
		for (Part sp : linked.sells)
		{
			flip.quantity += sp.quantity;
			flip.revenue += sp.amount;
			flip.tax += sp.tax;
			flip.sellTime = Math.max(flip.sellTime, sp.time);
		}
		// Newest sale first, as the list is kept
		insertFlip(d, flip);
		return flip.id;
	}

	/** Put a flip in its place in the list, newest sale first, folding the oldest into the totals if it's full. */
	static void insertFlip(Data d, Flip flip)
	{
		int at = 0;
		while (at < d.flips.size() && d.flips.get(at).sellTime > flip.sellTime) at++;
		d.flips.add(at, flip);
		while (d.flips.size() > MAX_FLIPS)
		{
			Flip old = d.flips.remove(d.flips.size() - 1);
			if (old.matched()) FlipMatching.archivedTotalsIn(d, old.market()).add(old);
		}
	}

	/**
	 * Put back what a delete took out; see {@link FlipTracker#putBack}. A flip already there is
	 * left as it is. Stock goes back into its lot if the lot is still there, else back in as a lot
	 * of its own in its place by when it was bought.
	 *
	 * @return whether anything was put back
	 */
	static boolean putBack(Data d, List<Flip> flips, List<Lot> lots)
	{
		boolean any = false;
		for (Flip f : flips)
		{
			boolean there = false;
			for (Flip o : d.flips) there |= o.id == f.id;
			if (there) continue;
			insertFlip(d, new Flip(f));
			any = true;
		}
		for (Lot part : lots)
		{
			Lot lot = findLot(d, part.id);
			if (lot != null && lot.itemId == part.itemId && lot.market() == part.market() && lot.hold == part.hold)
			{
				lot.quantity += part.quantity;
				lot.cost += part.cost;
			}
			else
			{
				int at = 0;
				while (at < d.lots.size() && d.lots.get(at).time <= part.time) at++;
				d.lots.add(at, new Lot(part));
			}
			any = true;
		}
		return any;
	}

	private static Lot findLot(Data d, long lotId)
	{
		for (Lot lot : d.lots)
		{
			if (lot.id == lotId) return lot;
		}
		return null;
	}

	/** Take {@code n} items out of a lot, removing it once empty; what was taken, as a part. */
	private static Part takeFromLot(Data d, Lot lot, int n)
	{
		Part part = new Part();
		part.itemId = lot.itemId;
		part.quantity = n;
		part.amount = share(lot.cost, n, lot.quantity);
		part.time = lot.time;
		part.hold = lot.hold;
		lot.quantity -= n;
		lot.cost -= part.amount;
		if (lot.quantity == 0) d.lots.remove(lot);
		return part;
	}

	// ── Fixing a sale with no buy ────────────────────────────────────────────

	/**
	 * Give a sale with no buy found the cost the player says they paid each; it then counts as a
	 * flip. When the items were bought stays unknown.
	 *
	 * @return false if the sale is gone or already has a cost
	 */
	static boolean setSaleCost(Data d, long flipId, long costEach)
	{
		if (costEach < 0) return false;
		for (Flip f : d.flips)
		{
			if (f.id != flipId) continue;
			if (f.matched() || f.linked != null || f.quantity <= 0) return false;
			f.cost = costEach * f.quantity;
			f.costEntered = true;
			return true;
		}
		return false;
	}

	/**
	 * Match a sale with no buy found to stock on another of the player's accounts: flipping stock
	 * first, then the long-term hold, oldest first, as far as it goes. Each part used is claimed
	 * from that account the same way a sale borrowing its stock as it happens is. What is matched
	 * becomes a flip (keeping the sale's number if all of it is); the rest stays a sale with no buy.
	 *
	 * @param stock that account's stock of the item, less what's already claimed, oldest first
	 * @return how many of the sale were matched; 0 if none (nothing changes)
	 */
	static int matchSaleTo(Data d, long flipId, List<OtherLot> stock)
	{
		int at = -1;
		for (int i = 0; i < d.flips.size(); i++)
		{
			if (d.flips.get(i).id == flipId) at = i;
		}
		if (at < 0) return 0;
		Flip sale = d.flips.get(at);
		if (sale.matched() || sale.linked != null || sale.quantity <= 0) return 0;

		List<Flip> made = new ArrayList<>();
		List<Claim> claims = new ArrayList<>();
		int left = sale.quantity;
		for (int pass = 0; pass < 2 && left > 0; pass++)
		{
			boolean hold = pass == 1;
			Flip flip = null;
			for (OtherLot o : stock)
			{
				if (left <= 0) break;
				if (o.lot.hold != hold || o.available <= 0) continue;
				// Not stock bought after the sale
				if (sale.sellTime > 0 && o.lot.time > sale.sellTime) continue;

				int n = Math.min(o.available, left);
				o.available -= n;
				Claim claim = new Claim();
				claim.account = o.account;
				claim.lotId = o.lot.id;
				claim.quantity = n;
				claims.add(claim);

				if (flip == null)
				{
					flip = new Flip();
					flip.market = sale.market;
					flip.itemId = sale.itemId;
					flip.sellTime = sale.sellTime;
					flip.fromHistory = sale.fromHistory;
					flip.historyChecked = sale.historyChecked;
					flip.hold = hold;
					flip.cost = 0;
					flip.buyTime = o.lot.time;
					flip.boughtOn = new ArrayList<>();
					flip.boughtOn.add(o.account);
					made.add(flip);
				}
				flip.quantity += n;
				flip.cost += share(o.lot.cost, n, o.lot.quantity);
				flip.buyTime = flip.buyTime > 0 && o.lot.time > 0 ? Math.min(flip.buyTime, o.lot.time) : Math.max(flip.buyTime, o.lot.time);
				left -= n;
			}
		}
		if (made.isEmpty()) return 0;

		for (Claim c : claims)
		{
			c.id = d.nextId++;
			d.claims.add(c);
		}
		// The matched parts take their share of the coins and tax; the rest stays with the sale
		long revenueLeft = sale.revenue;
		long taxLeft = sale.tax;
		int unshared = sale.quantity;
		for (Flip f : made)
		{
			f.revenue = share(revenueLeft, f.quantity, unshared);
			f.tax = share(taxLeft, f.quantity, unshared);
			revenueLeft -= f.revenue;
			taxLeft -= f.tax;
			unshared -= f.quantity;
		}
		int matched = sale.quantity - left;
		if (left == 0)
		{
			// All of it: the first part keeps the sale's number, so a search for it still finds it
			made.get(0).id = sale.id;
			for (int i = 1; i < made.size(); i++) made.get(i).id = d.nextId++;
			d.flips.remove(at);
		}
		else
		{
			for (Flip f : made) f.id = d.nextId++;
			sale.quantity = left;
			sale.revenue = revenueLeft;
			sale.tax = taxLeft;
		}
		d.flips.addAll(at, made);
		return matched;
	}
}
