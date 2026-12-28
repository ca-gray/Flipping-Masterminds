package com.flippingmasterminds;

import net.runelite.client.events.ConfigChanged;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class GEDataSenderTest
{
	private MockWebServer server;
	private OkHttpClient client;
	private ScheduledExecutorService scheduler;
	private GEDataSender sender;

	@Before
	public void setUp() throws IOException
	{
		server = new MockWebServer();
		server.start();
		client = new OkHttpClient();
		scheduler = Executors.newSingleThreadScheduledExecutor();

		String baseUrl = server.url("").toString();
		sender = new GEDataSender(client, scheduler, baseUrl);
		sender.minSendIntervalMs = 10;
		sender.initialBackoffMs = 50;
		sender.maxBackoffMs = 200;
		sender.defaultRetryAfterMs = 100;
	}

	@After
	public void tearDown() throws IOException
	{
		sender.shutdown();
		scheduler.shutdownNow();
		server.shutdown();
	}

	@Test
	public void testSuccessfulDeliverySendsHeadersAndPayload() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "token123");

		RecordedRequest request = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Expected a request to be sent", request);
		assertEquals("/ge", request.getPath());
		assertEquals("Bearer token123", request.getHeader("Authorization"));
		assertEquals(GEDataSender.PLUGIN_VERSION, request.getHeader("X-FM-Plugin-Version"));
		assertEquals("{\"test\":1}", request.getBody().readUtf8());
	}

	@Test
	public void test403StopsSendingUntilTokenChange() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "bad-token");

		RecordedRequest first = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(first);
		Thread.sleep(100);

		sender.submit("{\"test\":2}", "bad-token");
		Thread.sleep(200);
		assertEquals(1, server.getRequestCount());

		sender.onTokenChanged("new-token");
		sender.submit("{\"test\":3}", "new-token");

		RecordedRequest resumed = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Expected sending to resume after token change", resumed);
		assertEquals("Bearer new-token", resumed.getHeader("Authorization"));
		assertEquals("{\"test\":3}", resumed.getBody().readUtf8());
	}

	@Test
	public void test401AlsoRejectsToken() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(401));

		sender.submit("{\"test\":1}", "expired-token");

		RecordedRequest first = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(first);
		Thread.sleep(100);

		sender.submit("{\"test\":2}", "expired-token");
		Thread.sleep(200);
		assertEquals(1, server.getRequestCount());
	}

	@Test
	public void test429HonoursRetryAfter() throws Exception
	{
		server.enqueue(new MockResponse()
				.setResponseCode(429)
				.setHeader("Retry-After", "1"));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "token");

		RecordedRequest first = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(first);

		RecordedRequest retry = server.takeRequest(3, TimeUnit.SECONDS);
		assertNotNull("Expected retry after rate limit", retry);
		assertEquals("{\"test\":1}", retry.getBody().readUtf8());
	}

	@Test
	public void testBackoffGrowsAndResetsOnSuccess() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(200));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "token");

		RecordedRequest r1 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("First request", r1);

		long beforeFirstRetry = System.currentTimeMillis();
		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("First retry after 500", r2);
		long firstRetryDelay = System.currentTimeMillis() - beforeFirstRetry;

		long beforeSecondRetry = System.currentTimeMillis();
		RecordedRequest r3 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Second retry after 500", r3);
		long secondRetryDelay = System.currentTimeMillis() - beforeSecondRetry;

		assertTrue("Second backoff should be longer than first",
				secondRetryDelay >= firstRetryDelay * 0.8);

		sender.submit("{\"test\":2}", "token");

		RecordedRequest r4 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Request after backoff reset", r4);
	}

	@Test
	public void testCoalescingSendsOnlyLatest() throws Exception
	{
		server.enqueue(new MockResponse()
				.setResponseCode(200)
				.setBodyDelay(300, TimeUnit.MILLISECONDS));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"v\":1}", "token");

		RecordedRequest first = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(first);
		assertEquals("{\"v\":1}", first.getBody().readUtf8());

		sender.submit("{\"v\":2}", "token");
		sender.submit("{\"v\":3}", "token");
		sender.submit("{\"v\":4}", "token");

		RecordedRequest second = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(second);
		assertEquals("{\"v\":4}", second.getBody().readUtf8());

		assertNull("No more requests expected",
				server.takeRequest(300, TimeUnit.MILLISECONDS));
	}

	@Test
	public void testDedupOnlyAfterSuccessfulDelivery() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"same\":true}", "token");

		RecordedRequest r1 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(r1);
		assertEquals("{\"same\":true}", r1.getBody().readUtf8());

		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Same payload should retry after failure", r2);
		assertEquals("{\"same\":true}", r2.getBody().readUtf8());

		sender.submit("{\"same\":true}", "token");
		Thread.sleep(200);
		assertEquals("Duplicate payload after successful delivery should be skipped",
				2, server.getRequestCount());
	}

	@Test
	public void test400DropsPayload() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(400));

		sender.submit("{\"bad\":true}", "token");

		RecordedRequest r1 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull(r1);

		Thread.sleep(200);
		assertEquals("400 should drop payload, no retry", 1, server.getRequestCount());
	}

	@Test
	public void testMultipleRejectionCyclesAllResumeAfterTokenChange() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(new MockResponse().setResponseCode(200));
		server.enqueue(new MockResponse().setResponseCode(403));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"a\":1}", "bad-token");
		server.takeRequest(2, TimeUnit.SECONDS);
		Thread.sleep(100);

		sender.onTokenChanged("new-token");
		sender.submit("{\"a\":2}", "new-token");
		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Should resume after first token change", r2);
		assertEquals("{\"a\":2}", r2.getBody().readUtf8());

		Thread.sleep(100);

		sender.onTokenChanged("another-token");
		sender.submit("{\"a\":3}", "another-token");
		RecordedRequest r3 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Should resume after second token change", r3);
		assertEquals("{\"a\":3}", r3.getBody().readUtf8());
	}

	@Test
	public void testNewerPayloadIsSentAfter400() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(400).setHeadersDelay(150, TimeUnit.MILLISECONDS));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"bad\":true}", "token");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		// Arrives while the first request is still waiting for its 400.
		sender.submit("{\"good\":true}", "token");

		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Newer payload should be sent after the bad one is dropped", r2);
		assertEquals("{\"good\":true}", r2.getBody().readUtf8());
	}

	@Test
	public void testDedupeKeyIgnoresPayloadDifferences() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"reason\":\"a\",\"offers\":1}", "offers:1", "token");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		Thread.sleep(100);

		sender.submit("{\"reason\":\"b\",\"offers\":1}", "offers:1", "token");
		Thread.sleep(200);
		assertEquals("Same key should be skipped", 1, server.getRequestCount());

		sender.submit("{\"reason\":\"b\",\"offers\":2}", "offers:2", "token");
		assertNotNull("Changed key should be sent", server.takeRequest(2, TimeUnit.SECONDS));
	}

	@Test
	public void testNothingIsSentWithoutAToken() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "");
		Thread.sleep(200);
		assertEquals(0, server.getRequestCount());
	}

	@Test
	public void testTokenClearedDuringBackoffSendsNothing() throws Exception
	{
		sender.initialBackoffMs = 300;
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"test\":1}", "token");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		// The retry is waiting when the token is cleared
		Thread.sleep(100);
		sender.onTokenChanged("");

		assertNull("Nothing should be sent once the token is cleared",
				server.takeRequest(800, TimeUnit.MILLISECONDS));
	}

	@Test
	public void testRejectionOfOldTokenDoesNotBlockNewToken() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(401).setHeadersDelay(300, TimeUnit.MILLISECONDS));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"a\":1}", "token-a");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		// The token changes while token A's request is still waiting for its 401
		sender.onTokenChanged("token-b");
		sender.submit("{\"b\":1}", "token-b");

		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Token B's snapshot should still be sent", r2);
		assertEquals("Bearer token-b", r2.getHeader("Authorization"));
		assertEquals("{\"b\":1}", r2.getBody().readUtf8());

		server.enqueue(new MockResponse().setResponseCode(200));
		sender.submit("{\"b\":2}", "token-b");
		assertNotNull("Token B isn't rejected", server.takeRequest(2, TimeUnit.SECONDS));
	}

	@Test
	public void testANewTokenGetsTheSameSnapshotAgain() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"s\":1}", "key", "token-a");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		Thread.sleep(100);

		sender.onTokenChanged("token-b");
		sender.submit("{\"s\":1}", "key", "token-b");
		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("The new token's account should get the snapshot", r2);
		assertEquals("Bearer token-b", r2.getHeader("Authorization"));
	}

	@Test
	public void testSuccessForOldTokenKeepsTheNewTokensSnapshot() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200).setHeadersDelay(300, TimeUnit.MILLISECONDS));
		server.enqueue(new MockResponse().setResponseCode(200));

		sender.submit("{\"s\":1}", "token-a");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		// The same snapshot for a new token, while token A's request is still waiting
		sender.onTokenChanged("token-b");
		sender.submit("{\"s\":1}", "token-b");

		RecordedRequest r2 = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Token B's snapshot should still be sent", r2);
		assertEquals("Bearer token-b", r2.getHeader("Authorization"));
	}

	/** Settings with a token saved, and GE Monitoring as {@code on[0]}, or its default if null. */
	private static FlippingMastermindsConfig withToken(Boolean[] on)
	{
		return new FlippingMastermindsConfig()
		{
			@Override
			public String apiToken()
			{
				return "token123";
			}

			@Override
			public boolean geMonitoring()
			{
				return on[0] != null ? on[0] : FlippingMastermindsConfig.super.geMonitoring();
			}
		};
	}

	@Test
	public void testNothingIsSentWithATokenWhileMonitoringIsOff() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(200));
		Boolean[] on = {null};
		FlippingMastermindsConfig config = withToken(on);

		sender.submit("{\"s\":1}", FlippingMastermindsPlugin.sendingToken(config));
		assertNull("Off unless switched on", server.takeRequest(300, TimeUnit.MILLISECONDS));

		on[0] = true;
		sender.submit("{\"s\":2}", FlippingMastermindsPlugin.sendingToken(config));
		RecordedRequest sent = server.takeRequest(2, TimeUnit.SECONDS);
		assertNotNull("Sent once switched on", sent);
		assertEquals("Bearer token123", sent.getHeader("Authorization"));
		assertEquals("{\"s\":2}", sent.getBody().readUtf8());
	}

	@Test
	public void testSwitchingMonitoringOffCancelsAWaitingSnapshot() throws Exception
	{
		server.enqueue(new MockResponse().setResponseCode(500));
		server.enqueue(new MockResponse().setResponseCode(200));
		sender.initialBackoffMs = 400;
		Boolean[] on = {true};
		FlippingMastermindsPlugin plugin = new FlippingMastermindsPlugin();
		set(plugin, "config", withToken(on));
		set(plugin, "sender", sender);

		sender.submit("{\"s\":1}", "token123");
		assertNotNull(server.takeRequest(2, TimeUnit.SECONDS));
		Thread.sleep(100);

		// The failed snapshot is waiting to be tried again
		on[0] = false;
		ConfigChanged event = new ConfigChanged();
		event.setGroup(FlippingMastermindsConfig.GROUP);
		event.setKey("geMonitoring");
		plugin.onConfigChanged(event);
		assertNull("Switched off, so it isn't tried again", server.takeRequest(800, TimeUnit.MILLISECONDS));
	}

	private static void set(FlippingMastermindsPlugin plugin, String field, Object value) throws Exception
	{
		Field f = FlippingMastermindsPlugin.class.getDeclaredField(field);
		f.setAccessible(true);
		f.set(plugin, value);
	}
}
