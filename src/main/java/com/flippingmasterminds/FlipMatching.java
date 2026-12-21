package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Claim;
import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Flip;
import com.flippingmasterminds.FlipTracker.Lot;
import com.flippingmasterminds.FlipTracker.SlotProgress;
import com.flippingmasterminds.FlipTracker.Totals;
import java.util.ArrayList;
import java.util.List;

import static com.flippingmasterminds.FlipTracker.*;

/**
 * How {@link FlipTracker} matches trades against a ledger's stock: buys go into lots, and a
 * sale uses up the most recently bought lots, making flips. Works on the ledger it is given;
 * the tracker calls it under its lock.
 */
final class FlipMatching
{
	private FlipMatching()
	{
	}

	/** Another account's lot, and how much of it no sale has claimed yet. */
	static final class OtherLot
	{
		final long account;
		final Lot lot;
		int available;

		OtherLot(long account, Lot lot, int available)
		{
			this.account = account;
			this.lot = lot;
			this.available = available;
		}
	}

	/** Add an offer's newly bought items to its lot, starting one if it has none yet. */
	static void addToLot(Data data, Market market, SlotProgress p, int n, long coins, long time)
	{
		Lot lot = null;
		for (Lot l : data.lots)
		{
			// Not into a lot that has since been kept long-term
			if (l.id == p.lotId && !l.hold) lot = l;
		}
		if (lot == null)
		{
			lot = new Lot();
			lot.id = data.nextId++;
			lot.market = market;
			lot.itemId = p.itemId;
			lot.time = time;
			data.lots.add(lot);
			p.lotId = lot.id;
		}
		// Its week starts again with each fill
		else lot.keptFrom = time;
		lot.quantity += n;
		lot.bought += n;
		lot.cost += coins;
	}

	/** Fold the flips an offer's newest fill made into the flips it made before. */
	static void addToSale(Data data, SlotProgress p, List<Flip> fill)
	{
		for (Flip made : fill)
		{
			Flip into = null;
			for (Flip f : data.flips)
			{
				if (p.flipIds.contains(f.id) && f.hold == made.hold && f.matched() == made.matched()) into = f;
			}
			if (into == null)
			{
				p.flipIds.add(made.id);
				continue;
			}
			into.quantity += made.quantity;
			if (made.matched()) into.cost += made.cost;
			into.revenue += made.revenue;
			into.tax += made.tax;
			if (made.boughtOn != null)
			{
				if (into.boughtOn == null) into.boughtOn = new ArrayList<>();
				for (Long a : made.boughtOn)
				{
					if (!into.boughtOn.contains(a)) into.boughtOn.add(a);
				}
			}
			if (made.buyTime > 0) into.buyTime = into.buyTime > 0 ? Math.min(into.buyTime, made.buyTime) : made.buyTime;
			into.sellTime = made.sellTime;
			data.flips.remove(made);
			// Newest first: the flip has just sold more
			data.flips.remove(into);
			data.flips.add(0, into);
		}
	}

	/**
	 * Match a sale against the ledger's stock, and against stock of the player's other accounts.
	 *
	 * @param keepUnmatched keep the part of the sale with no stock to match as a flip of unknown cost
	 * @param others        the item's stock on the player's other accounts the sale may use, oldest first
	 * @return the flips made
	 */
	static List<Flip> recordSale(Data data, Market market, int itemId, int quantity, long total, long time,
								 boolean keepUnmatched, List<OtherLot> others)
	{
		long taxEach = GeTax.perItem(itemId, total / quantity);
		int left = quantity;
		long revenueLeft = total;
		List<Flip> made = new ArrayList<>();

		// Flipping stock first, then the long-term hold. Within each, this account's own stock
		// first (newest lots first), then what the player's other accounts bought (oldest first).
		for (int pass = 0; pass < 2 && left > 0; pass++)
		{
			boolean hold = pass == 1;
			Flip flip = null;
			for (int i = data.lots.size() - 1; i >= 0 && left > 0; i--)
			{
				Lot lot = data.lots.get(i);
				if (lot.itemId != itemId || lot.market() != market || lot.hold != hold) continue;
				// A trade from the GE history can be older than stock bought since
				if (time > 0 && lot.time > time) continue;

				int n = Math.min(lot.quantity, left);
				long cost = share(lot.cost, n, lot.quantity);
				lot.quantity -= n;
				lot.cost -= cost;
				if (lot.quantity == 0) data.lots.remove(i);

				if (flip == null)
				{
					flip = newFlip(data, market, itemId, time);
					flip.hold = hold;
					flip.cost = 0;
					flip.buyTime = lot.time;
				}
				flip.quantity += n;
				flip.cost += cost;
				flip.buyTime = Math.min(flip.buyTime, lot.time);
				left -= n;
			}
			for (OtherLot o : others)
			{
				if (left <= 0) break;
				if (o.lot.hold != hold || o.available <= 0) continue;
				if (time > 0 && o.lot.time > time) continue;

				int n = Math.min(o.available, left);
				long cost = share(o.lot.cost, n, o.lot.quantity);
				o.available -= n;
				Claim claim = new Claim();
				claim.id = data.nextId++;
				claim.account = o.account;
				claim.lotId = o.lot.id;
				claim.quantity = n;
				data.claims.add(claim);

				if (flip == null)
				{
					flip = newFlip(data, market, itemId, time);
					flip.hold = hold;
					flip.cost = 0;
					flip.buyTime = o.lot.time;
				}
				flip.quantity += n;
				flip.cost += cost;
				flip.buyTime = flip.buyTime > 0 && o.lot.time > 0 ? Math.min(flip.buyTime, o.lot.time) : Math.max(flip.buyTime, o.lot.time);
				if (flip.boughtOn == null) flip.boughtOn = new ArrayList<>();
				if (!flip.boughtOn.contains(o.account)) flip.boughtOn.add(o.account);
				left -= n;
			}
			if (flip != null) made.add(flip);
		}

		if (left > 0 && keepUnmatched)
		{
			// Nothing (more) to match: bought before tracking started, or outside the GE.
			Flip flip = newFlip(data, market, itemId, time);
			flip.quantity = left;
			made.add(flip);
		}

		int unshared = quantity;
		if (!keepUnmatched)
		{
			// The part left out takes its share of the coins with it
			revenueLeft = share(total, quantity - left, quantity);
			unshared = quantity - left;
		}
		for (Flip flip : made)
		{
			flip.revenue = share(revenueLeft, flip.quantity, unshared);
			flip.tax = taxEach * flip.quantity;
			revenueLeft -= flip.revenue;
			unshared -= flip.quantity;
			data.flips.add(0, flip);
		}

		while (data.flips.size() > MAX_FLIPS)
		{
			Flip old = data.flips.remove(data.flips.size() - 1);
			if (old.matched()) archivedTotalsIn(data, old.market()).add(old);
		}
		return made;
	}

	/** Take items off a lot, with their share of its cost; the lot may have gone already. */
	static void takeOff(Data d, long lotId, int quantity)
	{
		for (int i = 0; i < d.lots.size(); i++)
		{
			Lot lot = d.lots.get(i);
			if (lot.id != lotId) continue;
			int n = Math.min(quantity, lot.quantity);
			lot.cost -= share(lot.cost, n, lot.quantity);
			lot.quantity -= n;
			if (lot.quantity <= 0) d.lots.remove(i);
			return;
		}
	}

	static Flip newFlip(Data data, Market market, int itemId, long time)
	{
		Flip flip = new Flip();
		flip.id = data.nextId++;
		flip.market = market;
		flip.itemId = itemId;
		flip.sellTime = time;
		return flip;
	}

	/** A ledger's archived totals of a market, added if it has none yet. */
	static Totals archivedTotalsIn(Data d, Market market)
	{
		for (Totals t : d.archived)
		{
			if (t.market == market) return t;
		}
		Totals t = new Totals();
		t.market = market;
		d.archived.add(t);
		return t;
	}
}
