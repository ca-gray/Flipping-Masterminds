package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

import java.io.IOException;
import java.io.Reader;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

@Slf4j
class PriceDataFetcher
{
	static final String USER_AGENT = "Discord: Lindor. (FMM Plugin)";

	/** Historical snapshots only move hourly; item names rarely change. */
	private static final long SNAPSHOT_TTL_MS = 60 * 60 * 1000L;
	private static final long META_TTL_MS     = 24 * 60 * 60 * 1000L;
	/** After the history or item names fail to refresh, how long before each is tried again. */
	static final long RETRY_MS = 5 * 60 * 1000L;
	/** A side that last traded longer ago than this no longer counts towards the current price. */
	static final long MAX_PRICE_AGE_S = 24 * 60 * 60L;

	private final OkHttpClient httpClient;
	private final Gson gson;

	// Cached between refreshes; only touched from the single fetch thread.
	/** The market the cached data below belongs to. */
	private Market cachedMarket;
	private PriceAndVolume day, week, month, year;
	private long snapshotsFetchedAt;
	private Map<Integer, ItemMeta> meta;
	private long metaFetchedAt;
	/** When each last failed to refresh, or 0 if it hasn't since it last worked. */
	private long snapshotsFailedAt, metaFailedAt;

	PriceDataFetcher(OkHttpClient httpClient, Gson gson)
	{
		this.httpClient = httpClient;
		this.gson = gson;
	}

	/**
	 * Fetch the market's latest prices, refreshing the historical snapshots and item names when they
	 * are due. If only those fail, the latest prices are still returned with whatever was
	 * cached before (possibly nothing) and {@link FetchResult#complete} is false. Each that failed
	 * is tried again at most every {@link #RETRY_MS}, not on every fetch.
	 *
	 * A market without wiki prices is never fetched: it gets an empty, incomplete result.
	 *
	 * @throws IOException if the latest prices themselves could not be fetched
	 */
	FetchResult fetchAll(Market market) throws IOException
	{
		return fetchAll(market, System.currentTimeMillis());
	}

	FetchResult fetchAll(Market market, long nowMs) throws IOException
	{
		if (market == null || !market.hasPrices())
		{
			log.warn("Not fetching prices for {}: it has no wiki prices", market);
			Map<Integer, Long> none = new HashMap<>();
			return new FetchResult(market, new LatestPriceResult(none, none, none, none, none),
					null, null, null, null, null, false);
		}

		if (market != cachedMarket)
		{
			// Nothing cached for another market applies to this one.
			day = week = month = year = null;
			meta = null;
			snapshotsFailedAt = metaFailedAt = 0;
			cachedMarket = market;
		}

		LatestPriceResult latestResult = fetchLatestPrices(market.url("latest"));

		// The snapshots and item names are fetched separately, so one failing doesn't hold up the other.
		boolean complete = true;
		if (day == null || nowMs - snapshotsFetchedAt >= SNAPSHOT_TTL_MS)
		{
			if (canRetry(snapshotsFailedAt, nowMs))
			{
				try
				{
					refreshSnapshots(market);
					snapshotsFetchedAt = nowMs;
					snapshotsFailedAt = 0;
				}
				catch (IOException | RuntimeException e)
				{
					log.warn("Could not refresh price history: {}", e.toString());
					snapshotsFailedAt = nowMs;
					complete = false;
				}
			}
			else
			{
				complete = false;
			}
		}
		if (meta == null || nowMs - metaFetchedAt >= META_TTL_MS)
		{
			if (canRetry(metaFailedAt, nowMs))
			{
				try
				{
					meta = fetchItemMeta(market.url("mapping"));
					metaFetchedAt = nowMs;
					metaFailedAt = 0;
				}
				catch (IOException | RuntimeException e)
				{
					log.warn("Could not refresh item names: {}", e.toString());
					metaFailedAt = nowMs;
					complete = false;
				}
			}
			else
			{
				complete = false;
			}
		}

		return new FetchResult(market, latestResult, day, week, month, year, meta, complete);
	}

	/** Whether something that last failed at {@code failedAt} (0 for never) may be tried again. */
	static boolean canRetry(long failedAt, long nowMs)
	{
		return failedAt == 0 || nowMs - failedAt >= RETRY_MS;
	}

	private void refreshSnapshots(Market market) throws IOException
	{
		long now = Instant.now().getEpochSecond();
		PriceAndVolume d = fetchPricesAndVolume(makeUrl1h(market, now, 86_400));
		PriceAndVolume w = fetchPricesAndVolume(makeUrl1h(market, now, 604_800));
		PriceAndVolume m = fetchPricesAndVolume(makeUrl24h(market, now, 2_629_743));
		PriceAndVolume y = fetchPricesAndVolume(makeUrl24h(market, now, 31_556_926));
		// The snapshots above only cover a single bucket at the start of each window,
		// so every range uses the trailing 24h volume instead.
		Map<Integer, Long> dailyVolume = fetchPricesAndVolume(market.url("24h")).volume;
		day   = new PriceAndVolume(d.prices, dailyVolume);
		week  = new PriceAndVolume(w.prices, dailyVolume);
		month = new PriceAndVolume(m.prices, dailyVolume);
		year  = new PriceAndVolume(y.prices, dailyVolume);
	}

	LatestPriceResult fetchLatestPrices(String urlStr) throws IOException
	{
		Request request = new Request.Builder()
				.url(urlStr)
				.header("User-Agent", USER_AGENT)
				.build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful() || response.body() == null)
			{
				throw new IOException("Failed to fetch latest prices: " + response.code());
			}

			try (Reader reader = response.body().charStream())
			{
				JsonObject root = gson.fromJson(reader, JsonObject.class);
				return parseLatest(root.getAsJsonObject("data"), Instant.now().getEpochSecond());
			}
		}
	}

	/**
	 * Parse the wiki {@code /latest} data, one {@code high, highTime, low, lowTime} object
	 * per item id. The high and low maps hold every known price, however old. The baseline
	 * (current price) is the average of the sides traded within {@link #MAX_PRICE_AGE_S},
	 * so an item nobody has traded recently has no baseline. The times each side last traded
	 * are kept where the wiki gives them.
	 */
	static LatestPriceResult parseLatest(JsonObject data, long nowSec)
	{
		Map<Integer, Long> map      = new HashMap<>();
		Map<Integer, Long> high     = new HashMap<>();
		Map<Integer, Long> low      = new HashMap<>();
		Map<Integer, Long> highTime = new HashMap<>();
		Map<Integer, Long> lowTime  = new HashMap<>();
		if (data == null) return new LatestPriceResult(map, high, low, highTime, lowTime);

		for (String key : data.keySet())
		{
			try
			{
				int id  = Integer.parseInt(key);
				JsonObject obj = data.getAsJsonObject(key);
				Long h = longOrNull(obj, "high");
				Long l = longOrNull(obj, "low");
				Long ht = longOrNull(obj, "highTime");
				Long lt = longOrNull(obj, "lowTime");
				if (h != null) high.put(id, h);
				if (l != null) low.put(id, l);
				if (h != null && ht != null) highTime.put(id, ht);
				if (l != null && lt != null) lowTime.put(id, lt);

				boolean freshHigh = h != null && isFresh(ht, nowSec);
				boolean freshLow  = l != null && isFresh(lt, nowSec);
				if (freshHigh && freshLow) map.put(id, (h + l) / 2);
				else if (freshHigh)        map.put(id, h);
				else if (freshLow)         map.put(id, l);
			}
			catch (Exception e)
			{
				log.debug("Skipping item {} in latest prices: {}", key, e.getMessage());
			}
		}

		return new LatestPriceResult(map, high, low, highTime, lowTime);
	}

	private static Long longOrNull(JsonObject obj, String field)
	{
		return obj.has(field) && !obj.get(field).isJsonNull() ? obj.get(field).getAsLong() : null;
	}

	/** A missing trade time counts as fresh. */
	private static boolean isFresh(Long timeSec, long nowSec)
	{
		return timeSec == null || nowSec - timeSec <= MAX_PRICE_AGE_S;
	}

	PriceAndVolume fetchPricesAndVolume(String urlStr) throws IOException
	{
		Request request = new Request.Builder()
				.url(urlStr)
				.header("User-Agent", USER_AGENT)
				.build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful() || response.body() == null)
			{
				throw new IOException("Failed to fetch prices: " + response.code());
			}

			try (Reader reader = response.body().charStream())
			{
				Map<Integer, Long> prices = new HashMap<>();
				Map<Integer, Long> volume = new HashMap<>();
				JsonObject root = gson.fromJson(reader, JsonObject.class);
				JsonObject data = root.getAsJsonObject("data");

				for (String key : data.keySet())
				{
					try
					{
						int id  = Integer.parseInt(key);
						JsonObject obj = data.getAsJsonObject(key);

						if (obj.has("avgHighPrice") && obj.has("avgLowPrice")
								&& !obj.get("avgHighPrice").isJsonNull()
								&& !obj.get("avgLowPrice").isJsonNull())
						{
							double h = obj.get("avgHighPrice").getAsDouble();
							double l = obj.get("avgLowPrice").getAsDouble();
							prices.put(id, Math.round((h + l) / 2.0));
						}

						long vol = 0;
						if (obj.has("highPriceVolume") && !obj.get("highPriceVolume").isJsonNull())
						{
							vol += obj.get("highPriceVolume").getAsLong();
						}
						if (obj.has("lowPriceVolume") && !obj.get("lowPriceVolume").isJsonNull())
						{
							vol += obj.get("lowPriceVolume").getAsLong();
						}
						if (vol > 0) volume.put(id, vol);
					}
					catch (Exception e)
					{
						log.debug("Skipping item {} in timestamped prices: {}", key, e.getMessage());
					}
				}
				return new PriceAndVolume(prices, volume);
			}
		}
	}

	Map<Integer, ItemMeta> fetchItemMeta(String urlStr) throws IOException
	{
		Request request = new Request.Builder()
				.url(urlStr)
				.header("User-Agent", USER_AGENT)
				.build();

		try (Response response = httpClient.newCall(request).execute())
		{
			if (!response.isSuccessful() || response.body() == null)
			{
				throw new IOException("Failed to fetch item meta: " + response.code());
			}

			try (Reader reader = response.body().charStream())
			{
				return parseMapping(gson.fromJson(reader, JsonArray.class));
			}
		}
	}

	/** Parse the wiki {@code /mapping} response: an array of {@code {id, name, limit, ...}} objects. */
	static Map<Integer, ItemMeta> parseMapping(JsonArray items)
	{
		Map<Integer, ItemMeta> map = new HashMap<>();
		if (items == null) return map;
		for (JsonElement el : items)
		{
			try
			{
				JsonObject obj = el.getAsJsonObject();
				int id = obj.get("id").getAsInt();
				String name = obj.has("name") && !obj.get("name").isJsonNull()
						? obj.get("name").getAsString() : "Item " + id;
				int limit = obj.has("limit") && !obj.get("limit").isJsonNull()
						? obj.get("limit").getAsInt() : 0;
				map.put(id, new ItemMeta(id, name, limit));
			}
			catch (Exception e)
			{
				log.debug("Skipping item in mapping: {}", e.getMessage());
			}
		}
		return map;
	}

	static String makeUrl1h(Market market, long now, long offset)
	{
		long ts = now - offset;
		ts -= ts % 3600;
		return market.url("1h?timestamp=" + ts);
	}

	static String makeUrl24h(Market market, long now, long offset)
	{
		long ts = now - offset;
		ts -= ts % 86400;
		return market.url("24h?timestamp=" + ts);
	}

	// ── Result types ─────────────────────────────────────────────────────────

	static class FetchResult
	{
		final LatestPriceResult latest;
		final PriceAndVolume day;
		final PriceAndVolume week;
		final PriceAndVolume month;
		final PriceAndVolume year;
		final Map<Integer, ItemMeta> itemMeta;
		/** False if the snapshots or item names could not be refreshed; they may then be old or null. */
		final boolean complete;

		/** The market these prices are for. */
		final Market market;

		FetchResult(Market market, LatestPriceResult latest,
					PriceAndVolume day, PriceAndVolume week,
					PriceAndVolume month, PriceAndVolume year,
					Map<Integer, ItemMeta> itemMeta, boolean complete)
		{
			this.market = market;
			this.complete = complete;
			this.latest   = latest;
			this.day      = day;
			this.week     = week;
			this.month    = month;
			this.year     = year;
			this.itemMeta = itemMeta;
		}
	}

	static class LatestPriceResult
	{
		final Map<Integer, Long> baseline;
		/** The latest insta-buy price: what a sell offer gets. */
		final Map<Integer, Long> high;
		/** The latest insta-sell price: what a buy offer pays. */
		final Map<Integer, Long> low;
		/** When each side last traded, in epoch seconds. */
		final Map<Integer, Long> highTime;
		final Map<Integer, Long> lowTime;

		LatestPriceResult(Map<Integer, Long> baseline, Map<Integer, Long> high, Map<Integer, Long> low,
						  Map<Integer, Long> highTime, Map<Integer, Long> lowTime)
		{
			this.baseline = baseline;
			this.high     = high;
			this.low      = low;
			this.highTime = highTime;
			this.lowTime  = lowTime;
		}
	}

	static class PriceAndVolume
	{
		final Map<Integer, Long> prices;
		final Map<Integer, Long> volume;

		PriceAndVolume(Map<Integer, Long> prices, Map<Integer, Long> volume)
		{
			this.prices = prices;
			this.volume = volume;
		}
	}
}
