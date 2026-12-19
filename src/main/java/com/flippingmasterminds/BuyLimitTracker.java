package com.flippingmasterminds;

import net.runelite.client.config.ConfigManager;
import net.runelite.client.config.RuneScapeProfile;
import net.runelite.client.config.RuneScapeProfileType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Tracks the GE's 4-hour buy limit windows, per account (RS profile) and market. Hardcore
 * worlds have their own GE but share the account's standard profile, so theirs are saved
 * under keys of their own.
 * A window starts at an item's first buy and resets four hours later.
 * Thread-safe: called from the client thread, the scheduler and the Swing thread.
 */
public class BuyLimitTracker
{
	/** Length of a buy limit window. */
	public static final long WINDOW_MS = 4 * 60 * 60 * 1000L;

	/** One item's active buy limit window. */
	public static class Limit
	{
		public final long firstBuyTimestamp;
		public final int quantityBought;

		Limit(long firstBuyTimestamp, int quantityBought)
		{
			this.firstBuyTimestamp = firstBuyTimestamp;
			this.quantityBought    = quantityBought;
		}
	}

	private final ConfigManager configManager;
	/** The market whose GE is in use; set before {@link #reload}. */
	private Market market = Market.OSRS;
	private final Map<Integer, BuyRecord> records = new HashMap<>();
	/**
	 * Windows that had already reset when this account was loaded (e.g. while another account
	 * or no client was running). The first {@link #getAllTracked} after a reload still lists them,
	 * so a caller that compares one call with the next sees them go and can announce the reset.
	 */
	private final Map<Integer, BuyRecord> expiredOnLoad = new HashMap<>();

	public BuyLimitTracker(ConfigManager configManager)
	{
		this.configManager = configManager;
		reload();
	}

	public synchronized void recordBuy(int itemId, int quantity)
	{
		BuyRecord record = records.get(itemId);

		if (record == null || record.isExpired())
		{
			record = new BuyRecord(System.currentTimeMillis(), quantity);
			records.put(itemId, record);
		}
		else
		{
			record.addQuantity(quantity);
		}

		save();
	}

	/** One item's active buy limit window, or null if it has none; cheaper than {@link #getAllTracked} for one item. */
	public synchronized Limit get(int itemId)
	{
		BuyRecord record = records.get(itemId);
		return record == null || record.isExpired() ? null : record.toLimit();
	}

	/** Active buy limits of the current account by item id. */
	public synchronized Map<Integer, Limit> getAllTracked()
	{
		Map<Integer, Limit> trackedData = new HashMap<>();
		if (!expiredOnLoad.isEmpty())
		{
			// Listed once only; they drop out on the next call like any other reset.
			for (Map.Entry<Integer, BuyRecord> e : expiredOnLoad.entrySet())
			{
				trackedData.put(e.getKey(), e.getValue().toLimit());
			}
			expiredOnLoad.clear();
			// Saving leaves them out, so they aren't reported again after a restart.
			save();
		}

		Iterator<Map.Entry<Integer, BuyRecord>> iterator = records.entrySet().iterator();
		boolean removedAny = false;

		while (iterator.hasNext())
		{
			Map.Entry<Integer, BuyRecord> entry = iterator.next();
			BuyRecord record = entry.getValue();

			if (record.isExpired())
			{
				iterator.remove();
				removedAny = true;
			}
			else
			{
				trackedData.put(entry.getKey(), record.toLimit());
			}
		}

		if (removedAny)
		{
			save();
		}

		return trackedData;
	}

	private static final String CONFIG_GROUP = FlippingMastermindsConfig.GROUP;
	private static final String CONFIG_KEY   = "buyLimitRecords";

	/** Suffix of the keys a market's limits are saved under, beside the plain ones. */
	private static final String HARDCORE_SUFFIX = "Hardcore";

	/**
	 * Use this market's limits and slots from the next {@link #reload}. Hardcore worlds share the
	 * standard profile with normal worlds, so they are kept apart by key; every other market has
	 * a profile of its own.
	 */
	public synchronized void setMarket(Market market)
	{
		this.market = market != null ? market : Market.OSRS;
	}

	/** The key a market's limits are saved under in its RS profile. */
	static String recordsKey(Market market)
	{
		return market == Market.HARDCORE ? CONFIG_KEY + HARDCORE_SUFFIX : CONFIG_KEY;
	}

	/** The key a market's last seen slot fills are saved under in its RS profile. */
	static String slotsKey(Market market)
	{
		return market == Market.HARDCORE ? SLOTS_KEY + HARDCORE_SUFFIX : SLOTS_KEY;
	}

	/** Reload for the current RuneScape profile (account) and market. */
	public synchronized void reload()
	{
		records.clear();
		expiredOnLoad.clear();
		load();
		slots.clear();
		slots.putAll(parseSlots(configManager.getRSProfileKey() == null ? null
				: configManager.getRSProfileConfiguration(CONFIG_GROUP, slotsKey(market))));
	}

	// ── Offer slots ──────────────────────────────────────────────────────────
	// The last seen fill of each slot is saved per account, so fills that happen
	// while logged out are counted on the next login, and nothing is counted twice.

	private static final String SLOTS_KEY = "buyLimitSlots";
	/**
	 * Slot index to {itemId, quantitySold} last seen, for buy offers only, plus
	 * {totalQuantity, price} when they were known.
	 */
	private final Map<Integer, int[]> slots = new HashMap<>();

	/**
	 * Count newly filled buy quantity for an offer update, without the offer's size and price,
	 * so a replacement offer for the same item is only noticed if its fill went backwards.
	 */
	public synchronized void onOfferUpdate(int slot, int itemId, int quantitySold, boolean buy,
										   boolean empty, boolean settling)
	{
		onOfferUpdate(slot, itemId, quantitySold, 0, 0, buy, empty, settling);
	}

	/**
	 * Count newly filled buy quantity for an offer update.
	 *
	 * @param totalQuantity the offer's size, or 0 if unknown
	 * @param price         the offer's price per item, or 0 if unknown
	 * @param settling      true while the client replays offer states after login, when EMPTY
	 *                      events are not real (they arrive before each slot's actual state)
	 */
	public synchronized void onOfferUpdate(int slot, int itemId, int quantitySold, int totalQuantity, int price,
										   boolean buy, boolean empty, boolean settling)
	{
		if (empty || !buy)
		{
			// Only buy offers count towards limits. Login replays EMPTY before each slot's
			// real state, so an EMPTY then must not wipe the saved fill.
			if ((!empty || !settling) && slots.remove(slot) != null) saveSlots();
			return;
		}

		int[] last = slots.get(slot);
		// During the login replay with nothing saved for the slot (e.g. first run), we can't
		// tell when it filled, so just remember where it is now instead of counting it.
		int delta = last == null && settling ? 0 : newlyFilled(last, itemId, quantitySold, totalQuantity, price);
		if (delta > 0) recordBuy(itemId, delta);

		int[] now = totalQuantity > 0 && price > 0
				? new int[]{itemId, quantitySold, totalQuantity, price}
				: new int[]{itemId, quantitySold};
		if (last == null || !Arrays.equals(last, now))
		{
			slots.put(slot, now);
			saveSlots();
		}
	}

	/**
	 * Quantity filled since the slot was last seen. It's the same offer if the item matches
	 * and the fill hasn't gone backwards; otherwise it's a new offer and all of it is new.
	 *
	 * @param last {itemId, quantitySold} last seen for the slot, or null
	 */
	static int newlyFilled(int[] last, int itemId, int quantitySold)
	{
		return newlyFilled(last, itemId, quantitySold, 0, 0);
	}

	/**
	 * As above, but also a new offer if its size or price differs from the one last seen,
	 * e.g. the old offer was collected elsewhere and replaced. A size or price of 0, or none
	 * saved, means unknown and isn't compared.
	 *
	 * @param last {itemId, quantitySold} or {itemId, quantitySold, totalQuantity, price}, or null
	 */
	static int newlyFilled(int[] last, int itemId, int quantitySold, int totalQuantity, int price)
	{
		boolean sameOffer = last != null && last[0] == itemId && quantitySold >= last[1];
		if (sameOffer && last.length >= 4 && totalQuantity > 0 && price > 0)
		{
			sameOffer = last[2] == totalQuantity && last[3] == price;
		}
		return sameOffer ? quantitySold - last[1] : quantitySold;
	}

	static Map<Integer, int[]> parseSlots(String raw)
	{
		Map<Integer, int[]> out = new HashMap<>();
		if (raw == null || raw.isEmpty()) return out;
		for (String entry : raw.split(";"))
		{
			String[] p = entry.split(",");
			if (p.length != 3 && p.length != 5) continue;
			try
			{
				int[] v = new int[p.length - 1];
				for (int i = 0; i < v.length; i++) v[i] = Integer.parseInt(p[i + 1]);
				out.put(Integer.parseInt(p[0]), v);
			}
			catch (NumberFormatException ignored) {}
		}
		return out;
	}

	private void saveSlots()
	{
		if (configManager.getRSProfileKey() == null) return;
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, int[]> e : slots.entrySet())
		{
			if (sb.length() > 0) sb.append(';');
			sb.append(e.getKey());
			for (int v : e.getValue()) sb.append(',').append(v);
		}
		configManager.setRSProfileConfiguration(CONFIG_GROUP, slotsKey(market), sb.toString());
	}

	/**
	 * Buy limits are per account, so they are stored in the RS profile config.
	 * Older versions stored one shared list; it is moved to the first account that loads on
	 * normal worlds (old limits were all from there or a profile of its own, never told apart).
	 */
	private void load()
	{
		if (configManager.getRSProfileKey() == null) return;

		String raw = configManager.getRSProfileConfiguration(CONFIG_GROUP, recordsKey(market));
		boolean migrating = false;
		if (raw == null && market != Market.HARDCORE)
		{
			raw = configManager.getConfiguration(CONFIG_GROUP, CONFIG_KEY);
			migrating = raw != null;
		}
		sortSaved(raw, migrating, records, expiredOnLoad);
		if (migrating)
		{
			save();
			configManager.unsetConfiguration(CONFIG_GROUP, CONFIG_KEY);
		}
	}

	/**
	 * Sort saved windows into those still active and those that have reset. Windows that reset
	 * before an old shared list is moved ({@code migrating}) are dropped, not announced.
	 */
	static void sortSaved(String raw, boolean migrating, Map<Integer, BuyRecord> active, Map<Integer, BuyRecord> expired)
	{
		for (Map.Entry<Integer, BuyRecord> e : parse(raw, !migrating).entrySet())
		{
			if (e.getValue().isExpired()) expired.put(e.getKey(), e.getValue());
			else active.put(e.getKey(), e.getValue());
		}
	}

	/** Active (unexpired) records from a saved "itemId,firstBuyTimestamp,quantity;..." string. */
	private static Map<Integer, BuyRecord> parse(String raw)
	{
		return parse(raw, false);
	}

	/** Expired windows are only kept until the next save, which leaves them out. */
	private static Map<Integer, BuyRecord> parse(String raw, boolean keepExpired)
	{
		Map<Integer, BuyRecord> parsed = new HashMap<>();
		if (raw == null || raw.isEmpty()) return parsed;

		for (String entry : raw.split(";"))
		{
			String[] parts = entry.split(",");
			if (parts.length != 3) continue;
			try
			{
				int  itemId    = Integer.parseInt(parts[0]);
				long timestamp = Long.parseLong(parts[1]);
				int  qty       = Integer.parseInt(parts[2]);
				BuyRecord record = new BuyRecord(timestamp, qty);
				if (keepExpired || !record.isExpired())
				{
					parsed.put(itemId, record);
				}
			}
			catch (NumberFormatException ignored) {}
		}
		return parsed;
	}

	// ── All accounts ─────────────────────────────────────────────────────────

	public static class AccountLimits
	{
		public final String profileKey;
		/** The market these limits are for: Hardcore worlds share a profile with normal worlds. */
		public final Market market;
		public final String name;
		public final boolean current;
		/** Same shape as {@link #getAllTracked()}. */
		public final Map<Integer, Limit> limits;

		AccountLimits(String profileKey, Market market, String name, boolean current, Map<Integer, Limit> limits)
		{
			this.profileKey = profileKey;
			this.market     = market;
			this.name       = name;
			this.current    = current;
			this.limits     = limits;
		}

		/** Tells apart the entries of one profile: its normal worlds and its Hardcore worlds. */
		public String id()
		{
			return id(profileKey, market);
		}

		static String id(String profileKey, Market market)
		{
			return market == Market.HARDCORE ? profileKey + "|" + Market.HARDCORE.name() : profileKey;
		}
	}

	/**
	 * Active buy limits for every account RuneLite has a profile for, current account first. A
	 * standard profile's Hardcore world limits are listed as an entry of their own, when it has any
	 * or is in use.
	 */
	public synchronized List<AccountLimits> getAllAccounts()
	{
		List<AccountLimits> out = new ArrayList<>();
		String currentKey = configManager.getRSProfileKey();
		boolean foundCurrent = false;

		for (RuneScapeProfile p : configManager.getRSProfiles())
		{
			boolean standard = p.getType() == null || p.getType() == RuneScapeProfileType.STANDARD;
			for (Market m : standard ? new Market[]{Market.OSRS, Market.HARDCORE} : new Market[]{Market.OSRS})
			{
				boolean current = p.getKey().equals(currentKey) && (m == Market.HARDCORE) == (market == Market.HARDCORE);
				foundCurrent |= current;
				Map<Integer, Limit> limits = current
						? getAllTracked()
						: toTracked(parse(configManager.getConfiguration(CONFIG_GROUP, p.getKey(), recordsKey(m))));
				// Only list Hardcore worlds for an account that has played there
				if (m == Market.HARDCORE && !current && limits.isEmpty()) continue;
				AccountLimits a = new AccountLimits(p.getKey(), m, accountName(profileName(p), m), current, limits);
				if (current) out.add(0, a);
				else out.add(a);
			}
		}

		if (!foundCurrent && currentKey != null)
		{
			out.add(0, new AccountLimits(currentKey, market, accountName("Current account", market), true, getAllTracked()));
		}
		return out;
	}

	/** An account's name, marked when it's the account's Hardcore world limits. */
	static String accountName(String name, Market market)
	{
		return market == Market.HARDCORE ? name + " (" + Market.HARDCORE.label() + ")" : name;
	}

	private static String profileName(RuneScapeProfile p)
	{
		String name = p.getDisplayName() == null || p.getDisplayName().isEmpty()
				? "Unknown account" : p.getDisplayName();
		if (p.getType() != null && p.getType() != RuneScapeProfileType.STANDARD)
		{
			String type = p.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
			name += " (" + Character.toUpperCase(type.charAt(0)) + type.substring(1) + ")";
		}
		return name;
	}

	private static Map<Integer, Limit> toTracked(Map<Integer, BuyRecord> recs)
	{
		Map<Integer, Limit> out = new HashMap<>();
		for (Map.Entry<Integer, BuyRecord> e : recs.entrySet())
		{
			out.put(e.getKey(), e.getValue().toLimit());
		}
		return out;
	}

	private void save()
	{
		if (configManager.getRSProfileKey() == null) return;

		StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, BuyRecord> entry : records.entrySet())
		{
			BuyRecord r = entry.getValue();
			if (r.isExpired()) continue;
			if (sb.length() > 0) sb.append(';');
			sb.append(entry.getKey()).append(',')
			  .append(r.getFirstBuyTimestamp()).append(',')
			  .append(r.getQuantityBought());
		}
		configManager.setRSProfileConfiguration(CONFIG_GROUP, recordsKey(market), sb.toString());
	}

	static class BuyRecord
	{
		private final long firstBuyTimestamp;
		private int quantityBought;

		public BuyRecord(long firstBuyTimestamp, int quantityBought)
		{
			this.firstBuyTimestamp = firstBuyTimestamp;
			this.quantityBought = quantityBought;
		}

		public long getFirstBuyTimestamp()
		{
			return firstBuyTimestamp;
		}

		public int getQuantityBought()
		{
			return quantityBought;
		}

		public void addQuantity(int quantity)
		{
			this.quantityBought += quantity;
		}

		public boolean isExpired()
		{
			return System.currentTimeMillis() - firstBuyTimestamp > WINDOW_MS;
		}

		Limit toLimit()
		{
			return new Limit(firstBuyTimestamp, quantityBought);
		}
	}
}