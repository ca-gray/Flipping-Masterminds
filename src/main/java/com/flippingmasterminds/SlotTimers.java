package com.flippingmasterminds;

import net.runelite.client.config.ConfigManager;

import java.util.HashMap;
import java.util.Map;

/**
 * When each GE slot's offer last did something: when it was placed, or when it last traded.
 * Saved per account and market (Hardcore worlds have their own GE offers), so a timer carries on
 * after a restart. An offer that traded while
 * logged out is taken to have traded when it is next seen, as the game doesn't say when.
 */
class SlotTimers
{
	private static final String CONFIG_GROUP = FlippingMastermindsConfig.GROUP;
	private static final String CONFIG_KEY = "slotTimers";

	/** One slot's offer, and when it last did something. */
	static final class Timer
	{
		final boolean buy;
		final int itemId;
		final int total;
		final long price;
		int traded;
		long lastActivity;
		/** When the offer was placed, or first seen if it was already open; 0 if not known. */
		final long placed;

		Timer(boolean buy, int itemId, int total, long price, int traded, long lastActivity)
		{
			// Nothing traded yet: its last activity was being placed
			this(buy, itemId, total, price, traded, lastActivity, traded == 0 ? lastActivity : 0);
		}

		Timer(boolean buy, int itemId, int total, long price, int traded, long lastActivity, long placed)
		{
			this.buy = buy;
			this.itemId = itemId;
			this.total = total;
			this.price = price;
			this.traded = traded;
			this.lastActivity = lastActivity;
			this.placed = placed;
		}

		/** The item, side, size and price tell one offer from the next; a fill can't go backwards. */
		boolean sameOffer(boolean buy, int itemId, int total, long price, int traded)
		{
			return this.buy == buy && this.itemId == itemId && this.total == total && this.price == price
					&& traded >= this.traded;
		}
	}

	private final ConfigManager configManager;
	private final Map<Integer, Timer> timers = new HashMap<>();
	/** The market of the world the player is on; its slots are the ones timed. */
	private Market market = Market.OSRS;

	SlotTimers(ConfigManager configManager)
	{
		this.configManager = configManager;
	}

	/** Switch to the slots of another market; {@link #reload} then loads its timers. */
	synchronized void setMarket(Market m)
	{
		market = m != null ? m : Market.OSRS;
	}

	/** Load the timers of the account logged in now, in the current market. */
	synchronized void reload()
	{
		timers.clear();
		timers.putAll(parse(configManager == null || configManager.getRSProfileKey() == null ? null
				: configManager.getRSProfileConfiguration(CONFIG_GROUP, configKey(market))));
	}

	/** Normal worlds keep the key timers were always saved under; other markets have their own. */
	static String configKey(Market m)
	{
		return m == null || m == Market.OSRS ? CONFIG_KEY : CONFIG_KEY + "_" + m.name();
	}

	/**
	 * Note an offer update: a new offer starts its timer, and any more traded sets it back to zero.
	 *
	 * @param empty    the slot has been emptied (collected)
	 * @param settling true while the client replays offer states after login, when EMPTY isn't real
	 */
	synchronized void onOfferUpdate(int slot, boolean empty, boolean buy, int itemId, int total, long price,
									int traded, boolean settling, long now)
	{
		if (empty)
		{
			if (!settling && timers.remove(slot) != null) save();
			return;
		}
		Timer t = timers.get(slot);
		if (t == null || !t.sameOffer(buy, itemId, total, price, traded))
		{
			timers.put(slot, new Timer(buy, itemId, total, price, traded, now, now));
			save();
		}
		else if (traded > t.traded)
		{
			t.traded = traded;
			t.lastActivity = now;
			save();
		}
	}

	/** When the slot's offer last did something, or 0 if this offer hasn't been seen. */
	synchronized long lastActivity(int slot, boolean buy, int itemId, int total, long price, int traded)
	{
		Timer t = timers.get(slot);
		return t != null && t.sameOffer(buy, itemId, total, price, traded) && t.traded == traded ? t.lastActivity : 0;
	}

	/** When the slot's offer was placed (or first seen), or 0 if it isn't known. */
	synchronized long placed(int slot, boolean buy, int itemId, int total, long price, int traded)
	{
		Timer t = timers.get(slot);
		return t != null && t.sameOffer(buy, itemId, total, price, traded) ? t.placed : 0;
	}

	private void save()
	{
		if (configManager == null || configManager.getRSProfileKey() == null) return;
		configManager.setRSProfileConfiguration(CONFIG_GROUP, configKey(market), format(timers));
	}

	static String format(Map<Integer, Timer> timers)
	{
		StringBuilder sb = new StringBuilder();
		for (Map.Entry<Integer, Timer> e : timers.entrySet())
		{
			Timer t = e.getValue();
			if (sb.length() > 0) sb.append(';');
			sb.append(e.getKey()).append(',').append(t.buy ? 1 : 0).append(',').append(t.itemId).append(',')
					.append(t.total).append(',').append(t.price).append(',').append(t.traded).append(',')
					.append(t.lastActivity).append(',').append(t.placed);
		}
		return sb.toString();
	}

	static Map<Integer, Timer> parse(String raw)
	{
		Map<Integer, Timer> out = new HashMap<>();
		if (raw == null || raw.isEmpty()) return out;
		for (String entry : raw.split(";"))
		{
			String[] p = entry.split(",");
			// Saved before the placed time was kept: seven values
			if (p.length != 7 && p.length != 8) continue;
			try
			{
				boolean buy = "1".equals(p[1]);
				int itemId = Integer.parseInt(p[2]);
				int total = Integer.parseInt(p[3]);
				long price = Long.parseLong(p[4]);
				int traded = Integer.parseInt(p[5]);
				long last = Long.parseLong(p[6]);
				out.put(Integer.parseInt(p[0]), p.length == 8
						? new Timer(buy, itemId, total, price, traded, last, Long.parseLong(p[7]))
						: new Timer(buy, itemId, total, price, traded, last));
			}
			catch (NumberFormatException ignored)
			{
			}
		}
		return out;
	}
}
