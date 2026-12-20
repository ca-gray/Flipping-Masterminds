package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;

import java.lang.reflect.Type;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

@Slf4j
public class PriceAlertTracker
{
	private static final String CONFIG_GROUP       = FlippingMastermindsConfig.GROUP;
	private static final String CONFIG_KEY         = "priceAlerts";
	private static final String HISTORY_CONFIG_KEY = "priceAlertHistory";
	private static final long DEFAULT_EXPIRY_MS    = 24L * 60 * 60 * 1000;
	private static final int MAX_HISTORY_ENTRIES   = 50;

	private final ConfigManager configManager;
	private final Gson gson;
	private final List<PriceAlert> alerts = new CopyOnWriteArrayList<>();
	private final List<AlertHistoryEntry> history = new CopyOnWriteArrayList<>();

	public PriceAlertTracker(ConfigManager configManager, Gson gson)
	{
		this.configManager = configManager;
		this.gson          = gson;
		load();
		loadHistory();
	}

	public List<PriceAlert> getAlerts()
	{
		return Collections.unmodifiableList(alerts);
	}

	public List<AlertHistoryEntry> getHistory()
	{
		return Collections.unmodifiableList(history);
	}

	public void addAlert(int itemId, String itemName, long targetPrice, Direction direction,
						 long expiryMs, Market market)
	{
		// Alerts compare wiki prices, which only some markets have
		if (!canWatch(market))
		{
			log.warn("Not adding a price alert for {}: it has no wiki prices", market);
			return;
		}
		alerts.add(new PriceAlert(itemId, itemName, targetPrice, direction,
				false, false, System.currentTimeMillis(), expiryMs, market));
		save();
	}

	/** Whether alerts can be set for a market: only those with wiki prices. */
	static boolean canWatch(Market market)
	{
		return market != null && market.hasPrices();
	}

	/** Whether an active alert already watches this item for the same target, direction and market. */
	public boolean hasActiveDuplicate(int itemId, long targetPrice, Direction direction, Market market)
	{
		return hasActiveDuplicate(alerts, itemId, targetPrice, direction, market);
	}

	static boolean hasActiveDuplicate(Iterable<PriceAlert> alerts, int itemId, long targetPrice,
									  Direction direction, Market market)
	{
		for (PriceAlert a : alerts)
		{
			if (!a.triggered && !a.stale && a.itemId == itemId && a.targetPrice == targetPrice
					&& a.direction == direction && a.market() == market)
			{
				return true;
			}
		}
		return false;
	}

	public void removeAlert(PriceAlert alert)
	{
		if (alerts.remove(alert)) save();
	}

	public static class CheckResult
	{
		public final List<PriceAlert> newlyTriggered;
		public final List<PriceAlert> newlyStale;

		CheckResult(List<PriceAlert> triggered, List<PriceAlert> stale)
		{
			this.newlyTriggered = triggered;
			this.newlyStale     = stale;
		}
	}

	/**
	 * Check the alerts set for {@code market} against its current prices. Alerts for another
	 * market are left alone (they neither trigger nor expire) until its prices are in use again.
	 */
	public CheckResult checkPrices(Map<Integer, Long> currentPrices, Market market)
	{
		List<PriceAlert> newlyTriggered = new ArrayList<>();
		List<PriceAlert> newlyStale     = new ArrayList<>();
		long now = System.currentTimeMillis();

		for (PriceAlert alert : alerts)
		{
			if (alert.triggered || alert.stale || alert.market() != market) continue;

			// No current price (nothing traded recently): the alert can't trigger but still expires.
			Long currentPrice = currentPrices.get(alert.itemId);

			boolean met = currentPrice != null && (alert.direction == Direction.BELOW
					? currentPrice <= alert.targetPrice
					: currentPrice >= alert.targetPrice);

			if (met)
			{
				alert.triggered = true;
				alert.triggeredPrice = currentPrice;
				newlyTriggered.add(alert);
				recordHistory(alert, now, currentPrice, "TRIGGERED");
			}
			else if (now - alert.createdAt >= alert.expiryMs)
			{
				alert.stale = true;
				newlyStale.add(alert);
				recordHistory(alert, now, 0, "EXPIRED");
			}
		}

		boolean changed = !newlyTriggered.isEmpty() || !newlyStale.isEmpty();
		if (changed) save();
		return new CheckResult(newlyTriggered, newlyStale);
	}

	/** Whether any alert is still waiting to trigger or expire. */
	public boolean hasActiveAlerts()
	{
		for (PriceAlert a : alerts)
		{
			if (!a.triggered && !a.stale) return true;
		}
		return false;
	}

	public void clearCompleted()
	{
		alerts.removeIf(a -> a.triggered || a.stale);
		save();
	}

	public void removeHistoryEntry(AlertHistoryEntry entry)
	{
		synchronized (history)
		{
			if (history.remove(entry)) saveHistory();
		}
	}

	public void clearHistory()
	{
		synchronized (history)
		{
			history.clear();
			saveHistory();
		}
	}

	private void recordHistory(PriceAlert alert, long completedAt, long trigPrice, String outcome)
	{
		// The fetch thread adds while the Swing thread may remove or clear, so all history
		// changes hold the same lock and the trim can't remove a vanished entry.
		synchronized (history)
		{
			history.add(0, new AlertHistoryEntry(
					alert.itemId, alert.itemName, alert.targetPrice,
					alert.direction, alert.createdAt, completedAt, trigPrice, outcome, alert.market()));

			while (history.size() > MAX_HISTORY_ENTRIES)
			{
				history.remove(history.size() - 1);
			}
			saveHistory();
		}
	}

	// ── Alert persistence ───────────────────────────────────────────────────
	// Stored as JSON. Older versions used a hand-escaped "a,b,c|a,b,c" format,
	// which is still read once and re-saved as JSON.

	private static final Type ALERT_LIST    = new TypeToken<List<PriceAlert>>() {}.getType();
	private static final Type HISTORY_LIST  = new TypeToken<List<AlertHistoryEntry>>() {}.getType();

	private void load()
	{
		String raw = configManager.getConfiguration(CONFIG_GROUP, CONFIG_KEY);
		List<PriceAlert> loaded = parseAlerts(raw, gson);
		alerts.addAll(loaded);
		backupIfUnreadable(CONFIG_KEY, raw, loaded.isEmpty());
		if (raw != null && !raw.isEmpty() && !isJson(raw)) save();
	}

	/**
	 * Saved JSON that yields nothing is probably damaged. The next save would overwrite it,
	 * so keep a copy under a separate key where it can still be recovered.
	 */
	private void backupIfUnreadable(String key, String raw, boolean nothingLoaded)
	{
		if (raw == null || !nothingLoaded || !isJson(raw) || "[]".equals(raw.trim())) return;
		log.warn("Could not read saved {}; keeping a copy under {}Backup", key, key);
		configManager.setConfiguration(CONFIG_GROUP, key + "Backup", raw);
	}

	static boolean isJson(String raw)
	{
		return raw.trim().startsWith("[");
	}

	static List<PriceAlert> parseAlerts(String raw, Gson gson)
	{
		List<PriceAlert> out = new ArrayList<>();
		if (raw == null || raw.isEmpty()) return out;

		if (isJson(raw))
		{
			try
			{
				List<PriceAlert> parsed = gson.fromJson(raw, ALERT_LIST);
				if (parsed != null)
				{
					for (PriceAlert a : parsed)
					{
						if (a != null && a.itemName != null && a.direction != null) out.add(a);
					}
				}
			}
			catch (Exception ignored) {}
			return out;
		}

		for (String entry : raw.split("\\|"))
		{
			String[] parts = entry.split(",", 10);
			if (parts.length < 5) continue;
			try
			{
				int       itemId      = Integer.parseInt(parts[0]);
				String    itemName    = parts[1].replace("&pipe;", "|").replace("&comma;", ",");
				long      target      = Long.parseLong(parts[2]);
				Direction dir         = Direction.valueOf(parts[3]);
				boolean   triggered   = Boolean.parseBoolean(parts[4]);
				long      trigPrice   = parts.length >= 6 ? Long.parseLong(parts[5]) : 0;
				long      created     = parts.length >= 7 ? Long.parseLong(parts[6]) : System.currentTimeMillis();
				boolean   stale       = parts.length >= 8 && Boolean.parseBoolean(parts[7]);
				long      expiryMs    = parts.length >= 9 ? Long.parseLong(parts[8]) : DEFAULT_EXPIRY_MS;

				PriceAlert alert = new PriceAlert(itemId, itemName, target, dir, triggered, stale, created, expiryMs, Market.OSRS);
				alert.triggeredPrice = trigPrice;
				out.add(alert);
			}
			catch (Exception ignored) {}
		}
		return out;
	}

	private void save()
	{
		configManager.setConfiguration(CONFIG_GROUP, CONFIG_KEY, gson.toJson(new ArrayList<>(alerts), ALERT_LIST));
	}

	// ── History persistence ─────────────────────────────────────────────────

	private void loadHistory()
	{
		String raw = configManager.getConfiguration(CONFIG_GROUP, HISTORY_CONFIG_KEY);
		List<AlertHistoryEntry> loaded = parseHistory(raw, gson);
		synchronized (history)
		{
			history.addAll(loaded);
		}
		backupIfUnreadable(HISTORY_CONFIG_KEY, raw, loaded.isEmpty());
		if (raw != null && !raw.isEmpty() && !isJson(raw)) saveHistory();
	}

	static List<AlertHistoryEntry> parseHistory(String raw, Gson gson)
	{
		List<AlertHistoryEntry> out = new ArrayList<>();
		if (raw == null || raw.isEmpty()) return out;

		if (isJson(raw))
		{
			try
			{
				List<AlertHistoryEntry> parsed = gson.fromJson(raw, HISTORY_LIST);
				if (parsed != null)
				{
					for (AlertHistoryEntry h : parsed)
					{
						if (h != null && h.itemName != null && h.direction != null) out.add(h);
					}
				}
			}
			catch (Exception ignored) {}
			return out;
		}

		for (String entry : raw.split("\\|"))
		{
			String[] parts = entry.split(",", 8);
			if (parts.length < 8) continue;
			try
			{
				int       itemId      = Integer.parseInt(parts[0]);
				String    itemName    = parts[1].replace("&pipe;", "|").replace("&comma;", ",");
				long      target      = Long.parseLong(parts[2]);
				Direction dir         = Direction.valueOf(parts[3]);
				long      created     = Long.parseLong(parts[4]);
				long      completed   = Long.parseLong(parts[5]);
				long      trigPrice   = Long.parseLong(parts[6]);
				String    outcome     = parts[7];

				out.add(new AlertHistoryEntry(itemId, itemName, target, dir,
						created, completed, trigPrice, outcome, Market.OSRS));
			}
			catch (Exception ignored) {}
		}
		return out;
	}

	private void saveHistory()
	{
		configManager.setConfiguration(CONFIG_GROUP, HISTORY_CONFIG_KEY, gson.toJson(new ArrayList<>(history), HISTORY_LIST));
	}

	// ── Types ───────────────────────────────────────────────────────────────

	public enum Direction
	{
		BELOW("Falls to or below"),
		ABOVE("Rises to or above");

		public final String label;

		Direction(String label) { this.label = label; }

		@Override
		public String toString() { return label; }
	}

	public static class PriceAlert
	{
		public final int       itemId;
		public final String    itemName;
		public final long      targetPrice;
		public final Direction direction;
		public final long      expiryMs;
		public long            createdAt;
		/** Missing (null) on alerts saved before Hardcore world prices existed. */
		private final Market   market;
		// Set on the fetch thread, read by the Swing thread.
		public volatile boolean triggered;
		public volatile boolean stale;
		public volatile long    triggeredPrice;

		PriceAlert(int itemId, String itemName, long targetPrice, Direction direction,
				   boolean triggered, boolean stale, long createdAt, long expiryMs, Market market)
		{
			this.market      = market;
			this.itemId      = itemId;
			this.itemName    = itemName;
			this.targetPrice = targetPrice;
			this.direction   = direction;
			this.triggered   = triggered;
			this.stale       = stale;
			this.createdAt   = createdAt;
			this.expiryMs    = expiryMs;
		}

		/** The market whose prices this alert watches. */
		public Market market()
		{
			return market != null ? market : Market.OSRS;
		}
	}

	public static class AlertHistoryEntry
	{
		public final int       itemId;
		public final String    itemName;
		public final long      targetPrice;
		public final Direction direction;
		public final long      createdAt;
		public final long      completedAt;
		public final long      triggeredPrice;
		public final String    outcome;
		private final Market   market;

		AlertHistoryEntry(int itemId, String itemName, long targetPrice, Direction direction,
						  long createdAt, long completedAt, long triggeredPrice, String outcome,
						  Market market)
		{
			this.market         = market;
			this.itemId         = itemId;
			this.itemName       = itemName;
			this.targetPrice    = targetPrice;
			this.direction      = direction;
			this.createdAt      = createdAt;
			this.completedAt    = completedAt;
			this.triggeredPrice = triggeredPrice;
			this.outcome        = outcome;
		}

		public Market market()
		{
			return market != null ? market : Market.OSRS;
		}
	}
}
