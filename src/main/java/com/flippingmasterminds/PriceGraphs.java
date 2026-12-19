package com.flippingmasterminds;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.extern.slf4j.Slf4j;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Price history for the Market tab's graphs, from the OSRS Wiki's timeseries endpoint: the same
 * one Flipping Utilities uses. Nothing is fetched until a graph is opened.
 *
 * At most {@link #KEPT_IN_MEMORY} graphs are kept in memory, the least recently used dropped first.
 * Each is forgotten once the wiki's next point is due (the time to its next interval, plus a
 * little leeway), so opening it again after that fetches it fresh.
 */
@Slf4j
class PriceGraphs
{
	/** How many graphs the Market tab can have open at once. */
	static final int MAX_KEPT = 10;
	/** Room for the GE slots' graphs as well, so they and the Market tab's don't push each other out. */
	static final int KEPT_IN_MEMORY = MAX_KEPT + 8;
	/** Leeway after the next interval before a graph counts as out of date, for the wiki to publish it. */
	static final long BUFFER_SECONDS = 15;

	/** The spans a graph can cover; each matches a time range of the Market tab. */
	enum Range
	{
		DAY("24h", 300),
		WEEK("7d", 3600),
		MONTH("30d", 21600),
		YEAR("1y", 86400);

		/** The endpoint's lookback parameter. */
		final String lookback;
		/** The spacing of its points, in seconds, if the wiki doesn't say. */
		final long step;

		Range(String lookback, long step)
		{
			this.lookback = lookback;
			this.step = step;
		}
	}

	/**
	 * One point: average insta-buy (high) and insta-sell (low) prices, either of which can be
	 * missing, and how many traded at each.
	 */
	static final class Point
	{
		final long time;
		final Long high;
		final Long low;
		final long highVolume;
		final long lowVolume;

		Point(long time, Long high, Long low)
		{
			this(time, high, low, 0, 0);
		}

		Point(long time, Long high, Long low, long highVolume, long lowVolume)
		{
			this.time = time;
			this.high = high;
			this.low = low;
			this.highVolume = highVolume;
			this.lowVolume = lowVolume;
		}
	}

	/** A fetched graph and when it goes out of date. */
	static final class Series
	{
		final List<Point> points;
		final long fetchedAt;
		final long expiresAt;

		Series(List<Point> points, long fetchedAt, long step)
		{
			this.points = points;
			this.fetchedAt = fetchedAt;
			this.expiresAt = fetchedAt + expirySeconds(fetchedAt, step);
		}

		boolean stale(long nowSec)
		{
			return nowSec > expiresAt;
		}
	}

	private final OkHttpClient http;
	private final Map<String, Series> kept = new LinkedHashMap<String, Series>(16, 0.75f, true)
	{
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Series> eldest)
		{
			return size() > KEPT_IN_MEMORY;
		}
	};
	/** Graphs being fetched, with everyone waiting for each, so one isn't fetched twice at once. */
	private final Map<String, List<Consumer<Series>>> pending = new HashMap<>();

	PriceGraphs(OkHttpClient http)
	{
		this.http = http;
	}

	/** A graph already in memory and still up to date, or null. */
	synchronized Series cached(Market market, int itemId, Range range)
	{
		forgetStale(now());
		return kept.get(key(market, itemId, range));
	}

	/**
	 * Get a graph, from memory if it's still up to date, otherwise from the wiki. {@code done}
	 * runs on the Swing thread, with null if the graph couldn't be fetched.
	 */
	void load(Market market, int itemId, Range range, Consumer<Series> done)
	{
		// Only markets with wiki prices have graphs
		if (market == null || !market.hasPrices())
		{
			SwingUtilities.invokeLater(() -> done.accept(null));
			return;
		}
		String key = key(market, itemId, range);
		synchronized (this)
		{
			forgetStale(now());
			Series have = kept.get(key);
			if (have != null)
			{
				SwingUtilities.invokeLater(() -> done.accept(have));
				return;
			}
			List<Consumer<Series>> waiting = pending.get(key);
			if (waiting != null)
			{
				waiting.add(done);
				return;
			}
			waiting = new ArrayList<>();
			waiting.add(done);
			pending.put(key, waiting);
		}

		HttpUrl url = HttpUrl.parse(market.url("timeseries")).newBuilder()
				.addQueryParameter("id", String.valueOf(itemId))
				.addQueryParameter("lookback", range.lookback)
				.build();
		Request request = new Request.Builder().url(url).header("User-Agent", PriceDataFetcher.USER_AGENT).build();
		http.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				log.debug("Price graph for {} not fetched: {}", itemId, e.toString());
				finish(key, null);
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				Series series = null;
				try (ResponseBody body = response.body())
				{
					if (response.isSuccessful() && body != null) series = parse(body.string(), now(), range.step);
				}
				catch (Exception e)
				{
					log.debug("Price graph for {} not read: {}", itemId, e.toString());
				}
				finish(key, series);
			}
		});
	}

	private void finish(String key, Series series)
	{
		List<Consumer<Series>> waiting;
		synchronized (this)
		{
			if (series != null) kept.put(key, series);
			waiting = pending.remove(key);
		}
		if (waiting == null) return;
		SwingUtilities.invokeLater(() ->
		{
			for (Consumer<Series> done : waiting)
			{
				done.accept(series);
			}
		});
	}

	/** Drop every graph that has gone out of date, so memory clears itself. */
	synchronized void forgetStale()
	{
		forgetStale(now());
	}

	private void forgetStale(long nowSec)
	{
		for (Iterator<Series> it = kept.values().iterator(); it.hasNext(); )
		{
			if (it.next().stale(nowSec)) it.remove();
		}
	}

	synchronized int size()
	{
		return kept.size();
	}

	/** Keep a graph as if it had just been fetched; for tests. */
	synchronized void keep(Market market, int itemId, Range range, Series series)
	{
		kept.put(key(market, itemId, range), series);
	}

	/**
	 * Seconds until a graph fetched at {@code fetchedAt} is out of date: until the wiki's next
	 * point of {@code step} seconds is due, plus {@link #BUFFER_SECONDS}.
	 */
	static long expirySeconds(long fetchedAt, long step)
	{
		if (step <= 0) step = Range.DAY.step;
		return step - Math.floorMod(fetchedAt, step) + BUFFER_SECONDS;
	}

	/**
	 * Read the endpoint's JSON. Prices can be decimals or missing; points come oldest first.
	 *
	 * @param fallbackStep the point spacing to assume if the response doesn't say
	 * @return the graph, or null if the response isn't one
	 */
	static Series parse(String json, long nowSec, long fallbackStep)
	{
		JsonElement root = new JsonParser().parse(json);
		if (!root.isJsonObject()) return null;
		JsonObject obj = root.getAsJsonObject();
		JsonElement data = obj.get("data");
		if (data == null || !data.isJsonArray()) return null;
		long step = obj.has("timestep") && !obj.get("timestep").isJsonNull() ? obj.get("timestep").getAsLong() : fallbackStep;

		List<Point> points = new ArrayList<>();
		for (JsonElement e : (JsonArray) data)
		{
			if (e == null || !e.isJsonObject()) continue;
			JsonObject p = e.getAsJsonObject();
			if (!p.has("timestamp")) continue;
			Long highVolume = price(p, "highPriceVolume");
			Long lowVolume = price(p, "lowPriceVolume");
			points.add(new Point(p.get("timestamp").getAsLong(), price(p, "avgHighPrice"), price(p, "avgLowPrice"),
					highVolume != null ? highVolume : 0, lowVolume != null ? lowVolume : 0));
		}
		points.sort((a, b) -> Long.compare(a.time, b.time));
		return new Series(Collections.unmodifiableList(points), nowSec, step);
	}

	private static Long price(JsonObject p, String field)
	{
		JsonElement v = p.get(field);
		if (v == null || v.isJsonNull()) return null;
		try
		{
			return (long) v.getAsDouble();
		}
		catch (RuntimeException e)
		{
			return null;
		}
	}

	private static String key(Market market, int itemId, Range range)
	{
		return market + ":" + itemId + ":" + range;
	}

	private static long now()
	{
		return System.currentTimeMillis() / 1000;
	}
}
