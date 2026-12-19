package com.flippingmasterminds;

import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;

import java.util.HashMap;
import java.util.Map;

/**
 * Turns GE offer updates into finished trades.
 *
 * Trades are reported when they are collected, because that is when the game adds them
 * to its trade history; the collection time is the time recorded for the trade.
 * Client thread only.
 */
class GeTradeWatcher
{
	/** Finished offers waiting to be collected, by slot. */
	private final Map<Integer, GeHistoryEntry> awaitingCollection = new HashMap<>();
	private long awaitingAccount = -1;
	/** The market of the world those offers are on: Hardcore worlds have their own GE slots. */
	private Market awaitingMarket;

	/** As below, on a normal world. */
	GeHistoryEntry onOfferChanged(long account, int slot, GrandExchangeOffer offer, boolean settling)
	{
		return onOfferChanged(account, Market.OSRS, slot, offer, settling);
	}

	/**
	 * @param market   the market of the world the player is on
	 * @param settling true while the client is still replaying offer states after login
	 * @return the trade that was just collected from this slot, or null
	 */
	GeHistoryEntry onOfferChanged(long account, Market market, int slot, GrandExchangeOffer offer, boolean settling)
	{
		if (account == -1) return null;
		if (account != awaitingAccount || market != awaitingMarket)
		{
			awaitingCollection.clear();
			awaitingAccount = account;
			awaitingMarket = market;
		}

		switch (offer.getState())
		{
			case BOUGHT:
			case SOLD:
			case CANCELLED_BUY:
			case CANCELLED_SELL:
				// Finished: remember it until the slot is collected (nothing traded, nothing to record).
				int qty = offer.getQuantitySold();
				if (qty <= 0)
				{
					awaitingCollection.remove(slot);
					return null;
				}
				boolean buy = offer.getState() == GrandExchangeOfferState.BOUGHT
						|| offer.getState() == GrandExchangeOfferState.CANCELLED_BUY;
				long spent = offer.getSpent();
				awaitingCollection.put(slot, new GeHistoryEntry(buy, offer.getItemId(), qty, spent, spent / qty, 0));
				return null;
			case EMPTY:
				// Login replays EMPTY before each slot's real state; that isn't a collection.
				if (settling) return null;
				GeHistoryEntry collected = awaitingCollection.remove(slot);
				if (collected != null) collected.timestamp = System.currentTimeMillis();
				return collected;
			default:
				// A new offer is active in the slot.
				awaitingCollection.remove(slot);
				return null;
		}
	}
}
