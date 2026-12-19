package com.flippingmasterminds;

import lombok.extern.slf4j.Slf4j;
import okhttp3.*;

import java.io.IOException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
/**
 * Sends GE snapshots to the Flipping Masterminds API (only when an API token is set).
 * Only the newest snapshot is kept; identical snapshots are skipped, sends are spaced
 * out, failures back off, and a rejected token pauses sending until it changes.
 * All state is only touched on the scheduler thread.
 */
@Slf4j
class GEDataSender
{
	static final String API_BASE_URL = "https://api.flippingmasterminds.net";
	static final String PLUGIN_VERSION = "3.2";

	private static final MediaType JSON_MEDIA = MediaType.get("application/json; charset=utf-8");

	long minSendIntervalMs = 1_000;
	long initialBackoffMs = 2_000;
	long maxBackoffMs = 60_000;
	long defaultRetryAfterMs = 30_000;

	private final OkHttpClient httpClient;
	private final ScheduledExecutorService scheduler;
	private final String geEndpointUrl;

	private String pendingPayload;
	private String pendingKey;
	private String pendingToken;
	/** Dedupe key of the last snapshot the server accepted, and the token it went with. */
	private String lastDeliveredKey;
	private String lastDeliveredToken;
	private boolean inFlight;
	private long nextSendTimeMs;
	private long currentBackoffMs;
	private String rejectedToken;
	private ScheduledFuture<?> scheduledFlush;

	GEDataSender(OkHttpClient httpClient, ScheduledExecutorService scheduler)
	{
		this(httpClient, scheduler, API_BASE_URL);
	}

	GEDataSender(OkHttpClient httpClient, ScheduledExecutorService scheduler, String baseUrl)
	{
		this.httpClient = httpClient;
		this.scheduler = scheduler;
		while (baseUrl.endsWith("/"))
		{
			baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
		}
		this.geEndpointUrl = baseUrl + "/ge";
	}

	void submit(String jsonPayload, String token)
	{
		submit(jsonPayload, jsonPayload, token);
	}

	/**
	 * @param dedupeKey identifies the snapshot's content; a snapshot whose key matches the
	 *                  last delivered one is skipped even if the payload text differs
	 */
	void submit(String jsonPayload, String dedupeKey, String token)
	{
		// No token, nothing is sent
		if (token == null || token.isEmpty())
		{
			return;
		}
		try
		{
			scheduler.execute(() ->
			{
				if (rejectedToken != null && rejectedToken.equals(token))
				{
					return;
				}
				pendingPayload = jsonPayload;
				pendingKey = dedupeKey;
				pendingToken = token;
				scheduleFlush(0);
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	void onTokenChanged(String token)
	{
		String newToken = token == null ? "" : token;
		try
		{
			scheduler.execute(() ->
			{
				// A snapshot waiting for the old token is never sent with another one
				if (pendingPayload != null && !newToken.equals(pendingToken))
				{
					pendingPayload = null;
				}
				// A new token hasn't had any snapshot yet, so the next one is sent even if unchanged
				if (!newToken.equals(lastDeliveredToken))
				{
					lastDeliveredKey = null;
					lastDeliveredToken = null;
				}
				if (newToken.isEmpty())
				{
					// Token cleared: stop any retry or delayed send
					if (scheduledFlush != null)
					{
						scheduledFlush.cancel(false);
					}
					scheduledFlush = null;
					currentBackoffMs = 0;
				}
				if (rejectedToken != null && !rejectedToken.equals(newToken))
				{
					rejectedToken = null;
					currentBackoffMs = 0;
					scheduleFlush(0);
				}
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	void shutdown()
	{
		try
		{
			scheduler.execute(() ->
			{
				if (scheduledFlush != null)
				{
					scheduledFlush.cancel(false);
				}
				scheduledFlush = null;
				pendingPayload = null;
			});
		}
		catch (RejectedExecutionException ignored)
		{
		}
	}

	private void scheduleFlush(long pauseMs)
	{
		if (scheduledFlush != null && !scheduledFlush.isDone())
		{
			scheduledFlush.cancel(false);
		}
		long now = System.currentTimeMillis();
		long delay = Math.max(pauseMs, nextSendTimeMs - now);
		delay = Math.max(0, delay);
		scheduledFlush = scheduler.schedule(this::flush, delay, TimeUnit.MILLISECONDS);
	}

	private void flush()
	{
		scheduledFlush = null;
		if (inFlight || pendingPayload == null
				|| rejectedToken != null && rejectedToken.equals(pendingToken))
		{
			return;
		}

		String payload = pendingPayload;
		String key = pendingKey;
		String token = pendingToken;

		if (key.equals(lastDeliveredKey) && token.equals(lastDeliveredToken))
		{
			pendingPayload = null;
			return;
		}

		inFlight = true;
		nextSendTimeMs = System.currentTimeMillis() + minSendIntervalMs;

		Request request = new Request.Builder()
				.url(geEndpointUrl)
				.post(RequestBody.create(JSON_MEDIA, payload))
				.addHeader("Authorization", "Bearer " + token)
				.addHeader("X-FM-Plugin-Version", PLUGIN_VERSION)
				.build();

		httpClient.newCall(request).enqueue(new Callback()
		{
			@Override
			public void onFailure(Call call, IOException e)
			{
				try
				{
					scheduler.execute(() ->
					{
						inFlight = false;
						applyBackoff();
					});
				}
				catch (RejectedExecutionException ignored)
				{
				}
			}

			@Override
			public void onResponse(Call call, Response response)
			{
				int code = response.code();
				long retryAfterMs = code == 429 ? parseRetryAfter(response) : 0;
				response.close();

				try
				{
					scheduler.execute(() -> handleResult(code, retryAfterMs, payload, key, token));
				}
				catch (RejectedExecutionException ignored)
				{
				}
			}
		});
	}

	private void handleResult(int code, long retryAfterMs, String sentPayload, String sentKey, String sentToken)
	{
		inFlight = false;

		if (code >= 200 && code < 300)
		{
			lastDeliveredKey = sentKey;
			lastDeliveredToken = sentToken;
			// A snapshot waiting for a newer token still has to go with that token
			if (sentToken.equals(pendingToken) && sentPayload.equals(pendingPayload))
			{
				pendingPayload = null;
			}
			currentBackoffMs = 0;
			log.debug("GE data sent, server returned {}", code);
			if (pendingPayload != null)
			{
				scheduleFlush(0);
			}
			return;
		}

		if (code == 401 || code == 403)
		{
			// Only the token that was sent is rejected; a newer token waiting to send still goes
			if (sentToken.equals(pendingToken))
			{
				rejectedToken = sentToken;
				pendingPayload = null;
				log.warn("API token rejected ({}), pausing sends until token changes", code);
			}
			else if (pendingPayload != null)
			{
				scheduleFlush(0);
			}
			return;
		}

		if (code == 429)
		{
			scheduleFlush(retryAfterMs);
			return;
		}

		if (code == 400 || code == 413)
		{
			log.debug("Dropped payload: server returned {}", code);
			if (sentPayload.equals(pendingPayload))
			{
				pendingPayload = null;
			}
			else if (pendingPayload != null)
			{
				// A newer snapshot arrived while this one was in flight; it may be fine.
				scheduleFlush(0);
			}
			return;
		}

		applyBackoff();
	}

	private void applyBackoff()
	{
		currentBackoffMs = currentBackoffMs == 0
				? initialBackoffMs
				: Math.min(currentBackoffMs * 2, maxBackoffMs);
		long jitter = (long) (currentBackoffMs * Math.random() * 0.25);
		scheduleFlush(currentBackoffMs + jitter);
	}

	private long parseRetryAfter(Response response)
	{
		String header = response.header("Retry-After");
		if (header != null)
		{
			try
			{
				return Long.parseLong(header.trim()) * 1000L;
			}
			catch (NumberFormatException ignored)
			{
			}
		}
		return defaultRetryAfterMs;
	}
}
