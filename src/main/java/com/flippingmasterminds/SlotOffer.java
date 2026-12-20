package com.flippingmasterminds;

import java.util.Objects;

/**
 * One GE slot's offer as it stood when last read, for the Market tab's GE slots list: what was
 * set (side, price, quantity), how far it has got, when it last traded and, for a sale, what the
 * stock being sold cost. Read on the client thread and handed to the Swing thread as it is.
 */
final class SlotOffer
{
	enum Status
	{
		/** Still buying or selling. */
		OPEN,
		/** Filled, waiting to be collected. */
		DONE,
		/** Cancelled, waiting to be collected. */
		CANCELLED
	}

	final int slot;
	final int itemId;
	final boolean buy;
	final Status status;
	/** The price set on the offer, each. */
	final long price;
	/** How many have bought or sold, out of how many were offered. */
	final int traded;
	final int total;
	/** When it last traded, or was placed if nothing has yet, in epoch ms; 0 if not known. */
	final long lastActivity;
	/** For a sale: what the stock being sold cost each, from the Profit tab; null if not known. */
	final Long costEach;

	SlotOffer(int slot, int itemId, boolean buy, Status status, long price, int traded, int total,
			  long lastActivity, Long costEach)
	{
		this.slot = slot;
		this.itemId = itemId;
		this.buy = buy;
		this.status = status;
		this.price = price;
		this.traded = traded;
		this.total = total;
		this.lastActivity = lastActivity;
		this.costEach = costEach;
	}

	@Override
	public boolean equals(Object o)
	{
		if (!(o instanceof SlotOffer)) return false;
		SlotOffer s = (SlotOffer) o;
		return slot == s.slot && itemId == s.itemId && buy == s.buy && status == s.status && price == s.price
				&& traded == s.traded && total == s.total && lastActivity == s.lastActivity
				&& Objects.equals(costEach, s.costEach);
	}

	@Override
	public int hashCode()
	{
		return Objects.hash(slot, itemId, buy, status, price, traded, total, lastActivity, costEach);
	}
}
