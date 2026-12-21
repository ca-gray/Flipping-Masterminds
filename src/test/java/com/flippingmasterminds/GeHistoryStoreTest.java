package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class GeHistoryStoreTest
{
	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private GeHistoryStore store;
	private long clock = 1_000;

	@Before
	public void setUp()
	{
		store = newStore();
		store.ensureAccount(42);
	}

	private GeHistoryStore newStore()
	{
		return new GeHistoryStore(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), Runnable::run);
	}

	/** Trade with a distinct total so rows are distinguishable. */
	private static GeHistoryEntry t(int id)
	{
		return new GeHistoryEntry(true, id, 1, id * 10L, id * 10L, 0);
	}

	/** Native list (newest first) holding trades hi..lo. */
	private static List<GeHistoryEntry> nativeList(int hi, int lo)
	{
		List<GeHistoryEntry> l = new ArrayList<>();
		for (int i = hi; i >= lo; i--) l.add(t(i));
		return l;
	}

	private static List<Integer> ids(List<GeHistoryEntry> l)
	{
		List<Integer> out = new ArrayList<>();
		for (GeHistoryEntry e : l) out.add(e.itemId);
		return out;
	}

	private GeHistoryStore.SyncResult sync(List<GeHistoryEntry> rows)
	{
		return store.syncNative(rows, 100);
	}

	private List<Integer> archiveIds(List<GeHistoryEntry> rows)
	{
		return ids(sync(rows).archive);
	}

	/** Record a trade made in RuneLite; returns its timestamp. */
	private long live(int id)
	{
		GeHistoryEntry e = t(id);
		e.timestamp = ++clock;
		store.recordLive(e);
		return e.timestamp;
	}

	@Test
	public void unreadableFileIsSetAsideInsteadOfOverwritten() throws Exception
	{
		File file = new File(tmp.getRoot(), "ge-history-7.json");
		Files.write(file.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));

		GeHistoryStore s = newStore();
		s.ensureAccount(7);

		// Set aside as ge-history-7.json.bad (with a time after it, so earlier ones are kept)
		File[] bad = tmp.getRoot().listFiles((dir, name) -> name.startsWith("ge-history-7.json.bad"));
		assertNotNull(bad);
		assertEquals(1, bad.length);
		assertEquals("{not json", new String(Files.readAllBytes(bad[0].toPath()), StandardCharsets.UTF_8));
		assertFalse(file.exists());
		assertTrue("a corrupt file is replaced by a fresh history", s.isSaveable());
	}

	@Test
	public void fileThatCannotBeReadIsNeverSavedOverAndIsTriedAgain() throws Exception
	{
		// A folder where the file should be: it is there, but reading it fails
		File blocked = new File(tmp.getRoot(), "ge-history-7.json");
		assertTrue(blocked.mkdir());
		assertTrue(new File(blocked, "keep").createNewFile());

		GeHistoryStore s = newStore();
		s.clock = () -> clock;
		s.ensureAccount(7);
		assertFalse(s.isSaveable());
		s.setAccountName(7, "Woox");
		GeHistoryEntry first = t(3);
		first.timestamp = ++clock;
		s.recordLive(first);
		s.syncNative(nativeList(3, 1), 100);
		assertFalse("nothing written while the real file can't be read",
				new File(tmp.getRoot(), "ge-history-Woox-7.json").exists());
		assertTrue(blocked.isDirectory());

		// Readable again: the next switch loads it and saving resumes
		assertTrue(new File(blocked, "keep").delete());
		assertTrue(blocked.delete());
		Files.write(new File(tmp.getRoot(), "ge-history-7.json").toPath(),
				"{\"archive\":[{\"buy\":true,\"itemId\":99,\"quantity\":1,\"total\":990,\"each\":990,\"timestamp\":5}],\"live\":[]}"
						.getBytes(StandardCharsets.UTF_8));
		// Not tried again straight away...
		s.ensureAccount(7);
		assertFalse(s.isSaveable());
		// ...but once the wait is up
		clock += GeHistoryStore.RETRY_MS;
		s.ensureAccount(7);
		assertTrue(s.isSaveable());
		assertEquals(Arrays.asList(99), ids(s.syncNative(nativeList(3, 1), 100).archive));
		assertTrue(new File(tmp.getRoot(), "ge-history-Woox-7.json").exists());
	}

	@Test
	public void firstViewWithNoLiveTradesArchivesNothing()
	{
		assertTrue(archiveIds(nativeList(5, 1)).isEmpty());
	}

	@Test
	public void rowsThatScrollOffAreArchived()
	{
		sync(nativeList(5, 1));
		// Two new trades pushed 1 and 2 off a 5-row list.
		assertEquals(Arrays.asList(2, 1), archiveIds(nativeList(7, 3)));
		assertEquals(Arrays.asList(4, 3, 2, 1), archiveIds(nativeList(9, 5)));
	}

	@Test
	public void reopeningWithoutNewTradesChangesNothing()
	{
		sync(nativeList(5, 1));
		sync(nativeList(7, 3));
		assertEquals(Arrays.asList(2, 1), archiveIds(nativeList(7, 3)));
	}

	@Test
	public void growingListArchivesNothing()
	{
		sync(nativeList(3, 1));
		assertTrue(archiveIds(nativeList(5, 1)).isEmpty());
	}

	@Test
	public void liveTradesFillGapWhenListFullyTurnedOver()
	{
		sync(nativeList(3, 1));
		// Five trades between views; the 3-row list only shows the newest three.
		for (int id = 4; id <= 8; id++) live(id);
		assertEquals(Arrays.asList(5, 4, 3, 2, 1), archiveIds(nativeList(8, 6)));
	}

	@Test
	public void liveTradesBackfillOnFirstView()
	{
		for (int id = 1; id <= 6; id++) live(id);
		assertEquals(Arrays.asList(2, 1), archiveIds(nativeList(6, 3)));
	}

	@Test
	public void repeatedTradesUseLiveCountAsMinimumShift()
	{
		// Same trade repeated: shifts 0, 1 and 2 all line up; two live trades means at least 2.
		sync(Arrays.asList(t(1), t(1), t(1)));
		live(1);
		GeHistoryEntry again = t(1);
		again.timestamp = ++clock;
		store.recordLive(again);
		assertEquals(2, sync(Arrays.asList(t(1), t(1), t(1))).archive.size());
	}

	// ── Trades made outside RuneLite ─────────────────────────────────────────

	@Test
	public void tradesOutsideRuneLiteWithinWindowAreNotLostOrDuplicated()
	{
		sync(nativeList(5, 1));
		live(6);                 // in RuneLite
		// 7 and 8 made on mobile, never recorded live
		assertEquals(Arrays.asList(3, 2, 1), archiveIds(nativeList(8, 4)));
	}

	@Test
	public void mixedTradesAcrossFullTurnoverNeverDuplicate()
	{
		sync(nativeList(3, 1));
		live(4);                 // RuneLite
		// 5 on mobile
		live(6);                 // RuneLite
		// 7 on mobile
		live(8);                 // RuneLite
		// Game now shows 8, 7, 6. Live 8 and 6 are in that list, 4 is older; 5 is unrecoverable.
		assertEquals(Arrays.asList(4, 3, 2, 1), archiveIds(nativeList(8, 6)));
	}

	@Test
	public void firstViewWithOnlyMobileTradesArchivesNothing()
	{
		live(1);
		live(2);
		// Lots of mobile trades since; neither live trade is visible any more, both are older.
		assertEquals(Arrays.asList(2, 1), archiveIds(nativeList(20, 11)));
	}

	// ── Timestamps ───────────────────────────────────────────────────────────

	@Test
	public void nativeRowsGetLiveTimesAndKeepThem()
	{
		sync(nativeList(3, 1));
		long t4 = live(4);
		// 5 on mobile
		long t6 = live(6);

		long[] times = sync(nativeList(6, 2)).nativeTimes;
		assertArrayEquals(new long[]{t6, 0, t4, 0, 0}, times);

		// Next view: those rows have shifted down two places and keep their times.
		live(7);
		live(8);
		times = sync(nativeList(8, 4)).nativeTimes;
		assertEquals(t6, times[2]);
		assertEquals(t4, times[4]);

		// And they keep them once archived.
		for (int id = 9; id <= 13; id++) live(id);
		GeHistoryStore.SyncResult r = sync(nativeList(13, 9));
		assertEquals(Arrays.asList(8, 7, 6, 5, 4, 3, 2, 1), ids(r.archive));
		assertEquals(t6, r.archive.get(2).timestamp);
		assertEquals(0, r.archive.get(3).timestamp);
		assertEquals(t4, r.archive.get(4).timestamp);
	}

	@Test
	public void unmatchedLiveRecordDoesNotArchiveVisibleTrades()
	{
		live(1);
		live(2);
		live(9); // newest, but not (yet) in the game's list
		// Trades 2 and 1 are still visible, so nothing should be archived.
		GeHistoryStore.SyncResult r = sync(nativeList(2, 1));
		assertTrue(r.archive.isEmpty());
		assertTrue(r.nativeTimes[0] > 0 && r.nativeTimes[1] > 0);
	}

	@Test
	public void liveRecordArrivingAfterTheRowStillGetsItsTime()
	{
		sync(nativeList(3, 1));
		// The game adds trade 4 to its list before the plugin has recorded it...
		assertEquals(0, sync(nativeList(4, 1)).nativeTimes[0]);
		// ...then the live record arrives; the next sync fills in the time.
		long t4 = live(4);
		GeHistoryStore.SyncResult r = sync(nativeList(4, 1));
		assertEquals(t4, r.nativeTimes[0]);
		assertTrue(r.archive.isEmpty());
	}

	@Test
	public void formatsAge()
	{
		assertEquals("just now", GeHistoryExtender.formatAge(20_000));
		assertEquals("30m ago", GeHistoryExtender.formatAge(30 * 60_000L));
		assertEquals("21h ago", GeHistoryExtender.formatAge(21 * 3_600_000L + 59 * 60_000L));
		assertEquals("10d ago", GeHistoryExtender.formatAge(10 * 86_400_000L));
		assertEquals("2y ago", GeHistoryExtender.formatAge(800 * 86_400_000L));
	}

	// ── Persistence / formatting ─────────────────────────────────────────────

	@Test
	public void archiveIsCappedAndPersisted()
	{
		sync(nativeList(5, 1));
		sync(nativeList(10, 6));
		assertEquals(Arrays.asList(5, 4, 3), ids(store.syncNative(nativeList(10, 6), 3).archive));

		GeHistoryStore reloaded = newStore();
		reloaded.ensureAccount(42);
		assertEquals(Arrays.asList(5, 4, 3), ids(reloaded.syncNative(nativeList(10, 6), 100).archive));

		GeHistoryStore otherAccount = newStore();
		otherAccount.ensureAccount(7);
		assertTrue(otherAccount.syncNative(nativeList(10, 6), 100).archive.isEmpty());
	}

	@Test
	public void loggingIntoAnotherAccountKeepsEachHistoryApart()
	{
		// Account 42 archives trades 1 and 2
		sync(nativeList(5, 1));
		sync(nativeList(7, 3));
		live(50);

		// The same client logs into account 7, which has its own trades
		store.ensureAccount(7);
		assertTrue("account 42's trades don't show on 7", sync(nativeList(25, 21)).archive.isEmpty());
		assertEquals(Arrays.asList(22, 21), ids(sync(nativeList(27, 23)).archive));

		// Back on 42: only its own archive
		store.ensureAccount(42);
		assertEquals(Arrays.asList(2, 1), ids(sync(nativeList(7, 3)).archive));

		// Each saved to its own file
		java.nio.file.Path dir = tmp.getRoot().toPath();
		assertTrue(java.nio.file.Files.exists(dir.resolve("ge-history-42.json")));
		assertTrue(java.nio.file.Files.exists(dir.resolve("ge-history-7.json")));
	}

	@Test
	public void theFileIsNamedForTheCharacterOnceKnownAndFollowsANameChange()
	{
		// Nothing saved yet: the name goes with the first trade
		store.setAccountName(42, "Woox");
		live(50);
		java.nio.file.Path dir = tmp.getRoot().toPath();
		assertTrue(java.nio.file.Files.exists(dir.resolve("ge-history-Woox-42.json")));

		store.setAccountName(42, "Woox Two");
		assertTrue(java.nio.file.Files.exists(dir.resolve("ge-history-Woox_Two-42.json")));
		assertFalse(java.nio.file.Files.exists(dir.resolve("ge-history-Woox-42.json")));
		assertFalse(java.nio.file.Files.exists(dir.resolve("ge-history-42.json")));
	}

	@Test
	public void preloadedAccountDataIsUsed()
	{
		sync(nativeList(5, 1));
		sync(nativeList(7, 3));

		GeHistoryStore fresh = newStore();
		fresh.preload(42);
		fresh.ensureAccount(42);
		assertEquals(Arrays.asList(2, 1), ids(fresh.syncNative(nativeList(7, 3), 100).archive));

		// A preload for another account is ignored rather than mixed in.
		GeHistoryStore other = newStore();
		other.preload(42);
		other.ensureAccount(7);
		assertTrue(other.syncNative(nativeList(7, 3), 100).archive.isEmpty());
	}

	@Test
	public void parsesPriceText()
	{
		assertArrayEquals(new long[]{12_345, 12_345},
				GeHistoryExtender.parsePrices("12,345 coins", 1));
		assertArrayEquals(new long[]{1_250, 125},
				GeHistoryExtender.parsePrices("1,250 coins<br><col=ff9040>= 125 each</col>", 10));
		assertArrayEquals(new long[]{1_250, 125},
				GeHistoryExtender.parsePrices("<col=ff9040>= 125 each</col>", 10));
	}

	@Test
	public void rewritesPriceTextKeepingFormatting()
	{
		GeHistoryEntry e = new GeHistoryEntry(false, 1, 4, 2_000_000, 500_000, 0);
		assertEquals("2,000,000 coins<br><col=ff9040>= 500,000 each</col>",
				GeHistoryExtender.rewritePrices("1,250 coins<br><col=ff9040>= 125 each</col>", e, null));
	}

	@Test
	public void tooltipForBuyComparesAgainstWikiHigh()
	{
		// 21 Oct 2026 14:32 UTC
		long time = java.time.ZonedDateTime.of(2026, 10, 21, 14, 32, 0, 0, java.time.ZoneOffset.UTC)
				.toInstant().toEpochMilli();
		GeHistoryEntry whips = new GeHistoryEntry(true, 4151, 3, 4_500_000, 1_500_000, time);
		assertEquals("Abyssal whip"
						+ "</br>Bought 3 x 1,500,000 ea = 4,500,000"
						+ "</br><col=9f9f9f>21 Oct 2026, 14:32</col>"
						+ "</br>Now: 1,450,000 <col=ff3030>(-3.3%)</col>"
						+ "</br><col=9f9f9f>Wiki buy 1,450,000 / sell 1,440,000</col>",
				GeHistoryExtender.tooltipText(whips, "Abyssal whip", 1_450_000L, 1_440_000L, java.time.ZoneOffset.UTC));
	}

	@Test
	public void tooltipForSaleUsesWikiLowAndHandlesUnknowns()
	{
		GeHistoryEntry bow = new GeHistoryEntry(false, 20997, 1, 1_000_000_000, 1_000_000_000, 0);
		assertEquals("Twisted bow"
						+ "</br>Sold 1 x 1,000,000,000 ea"
						+ "</br><col=9f9f9f>Time unknown</col>"
						+ "</br>Now: 1,100,000,000 <col=00ff00>(+10.0%)</col>"
						+ "</br><col=9f9f9f>Wiki buy - / sell 1,100,000,000</col>",
				GeHistoryExtender.tooltipText(bow, "Twisted bow", null, 1_100_000_000L, java.time.ZoneOffset.UTC));

		// No wiki price at all: just the trade.
		assertEquals("Twisted bow</br>Sold 1 x 1,000,000,000 ea</br><col=9f9f9f>Time unknown</col>",
				GeHistoryExtender.tooltipText(bow, "Twisted bow", null, null, java.time.ZoneOffset.UTC));
	}

	@Test
	public void templatePrefersParityThenSide()
	{
		List<GeHistoryEntry> rows = Arrays.asList(
				new GeHistoryEntry(true, 1, 1, 1, 1, 0),
				new GeHistoryEntry(false, 1, 1, 1, 1, 0),
				new GeHistoryEntry(false, 1, 1, 1, 1, 0),
				new GeHistoryEntry(true, 1, 1, 1, 1, 0));
		GeHistoryEntry sell = new GeHistoryEntry(false, 2, 1, 1, 1, 0);
		// Row 4 is even: rows 0 and 2 qualify, row 2 is a sell.
		assertEquals(2, GeHistoryExtender.pickTemplate(rows, 4, sell));
		// Row 5 is odd: row 1 is the odd sell.
		assertEquals(1, GeHistoryExtender.pickTemplate(rows, 5, sell));
	}

	// ── Overlap, matching and saving ─────────────────────────────────────────

	@Test
	public void wholeListLiningUpBeatsOneRowMatchingAtTheBottom()
	{
		// 20 rows; the oldest is the same trade as the newest (one item at a fixed price)
		GeHistoryEntry x = new GeHistoryEntry(true, 500, 1, 5_000, 5_000, 0);
		List<GeHistoryEntry> rows = new ArrayList<>();
		rows.add(x);
		rows.addAll(nativeList(18, 1));
		rows.add(x);
		sync(rows);

		// The newest trade's live record arrives after the row did: nothing is new
		GeHistoryEntry rec = x.withTime(++clock);
		store.recordLive(rec);
		GeHistoryStore.SyncResult r = sync(rows);
		assertTrue("rows still in the list aren't archived", r.archive.isEmpty());
		assertEquals(rec.timestamp, r.nativeTimes[0]);
		assertEquals(0, r.nativeTimes[19]);
		assertEquals(0, GeHistoryStore.findShift(rows, rows, 1));
	}

	@Test
	public void collectingInADifferentOrderFromTheListDoesNotDuplicate()
	{
		sync(nativeList(3, 1));
		// Collect-all recorded 6, 4, 5; the game lists them 6, 5, 4
		long t6 = live(6);
		long t4 = live(4);
		long t5 = live(5);
		GeHistoryStore.SyncResult r = sync(nativeList(6, 4));
		assertEquals(Arrays.asList(3, 2, 1), ids(r.archive));
		assertArrayEquals(new long[]{t6, t5, t4}, r.nativeTimes);
	}

	@Test
	public void shorterListWithNoNewTradesArchivesNothing()
	{
		sync(nativeList(5, 1));
		assertTrue(archiveIds(nativeList(5, 3)).isEmpty());
	}

	@Test
	public void onlyAsManyRowsAsNewTradesAreArchived()
	{
		sync(nativeList(5, 1));
		// One new trade, and the list is two rows shorter: only one row was pushed off
		assertEquals(Arrays.asList(3), archiveIds(nativeList(6, 4)));
	}

	@Test
	public void liveRecordNotYetInTheListIsKeptForTheNextSync()
	{
		store.clock = () -> clock;
		sync(nativeList(2, 1));
		long t3 = live(3);
		// The game hasn't listed trade 3 yet
		GeHistoryStore.SyncResult r = sync(nativeList(2, 1));
		assertTrue(r.archive.isEmpty());
		// Now it has: the kept record gives it its time
		r = sync(nativeList(3, 1));
		assertEquals(t3, r.nativeTimes[0]);
		assertTrue(r.archive.isEmpty());
	}

	@Test
	public void keptLiveRecordsExpire()
	{
		store.clock = () -> clock;
		sync(nativeList(2, 1));
		live(3);
		sync(nativeList(2, 1));
		clock += GeHistoryStore.PENDING_LIVE_MS + 1;
		sync(nativeList(2, 1));
		assertEquals(0, sync(nativeList(3, 1)).nativeTimes[0]);
	}

	@Test
	public void savesOnlyWhenSomethingChangedAndBurstsBecomeOneWrite() throws Exception
	{
		List<Runnable> queued = new ArrayList<>();
		GeHistoryStore s = new GeHistoryStore(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), queued::add);
		s.ensureAccount(9);
		s.syncNative(nativeList(5, 1), 100);
		assertEquals(1, queued.size());
		runAll(queued);

		// Opening the history again with nothing new writes nothing
		s.syncNative(nativeList(5, 1), 100);
		assertTrue(queued.isEmpty());

		// Collecting all eight slots: one write, holding all eight
		for (int id = 10; id < 18; id++)
		{
			GeHistoryEntry e = t(id);
			e.timestamp = ++clock;
			s.recordLive(e);
		}
		assertEquals(1, queued.size());
		runAll(queued);
		String json = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-9.json")), StandardCharsets.UTF_8);
		assertTrue(json.contains("\"itemId\":10,") && json.contains("\"itemId\":17,"));
	}

	@Test
	public void anOlderSaleShowsItsTaxLikeTheGamesRows()
	{
		String template = "3,836,152 coins<br><col=9f9f9f>(3,914,440 - 78,288)</col><br><col=ff9040>= 959,038 each</col>";
		// Tax read from the game's row when it was saved
		GeHistoryEntry bones = new GeHistoryEntry(false, 22124, 500, 10_134_500, 20_269, 0);
		bones.tax = 206_500;
		assertEquals("10,134,500 coins<br><col=9f9f9f>(10,341,000 - 206,500)</col><br><col=ff9040>= 20,269 each</col>",
				GeHistoryExtender.rewritePrices(template, bones, null));
		// Saved before the tax was kept: worked out per item, 2% rounded down
		bones.tax = 0;
		assertEquals(206_500, GeHistoryExtender.taxOf(bones));
		GeHistoryEntry handles = new GeHistoryEntry(false, 24229, 4, 3_836_152, 959_038, 0);
		assertEquals(78_288, GeHistoryExtender.taxOf(handles));
		// A buy has no tax line, even when cloned from a sale
		GeHistoryEntry buy = new GeHistoryEntry(true, 22124, 500, 10_000_000, 20_000, 0);
		assertEquals("10,000,000 coins<br><col=ff9040>= 20,000 each</col>",
				GeHistoryExtender.rewritePrices(template, buy, null));
		// A sale cloned from a buy gets the game's tax line
		assertEquals("10,134,500 coins<br><col=9f9f9f>(10,341,000 - 206,500)</col><br><col=ff9040>= 20,269 each</col>",
				GeHistoryExtender.rewritePrices("1,250 coins<br><col=ff9040>= 125 each</col>", bones,
						"<col=9f9f9f>(1 - 2)</col>"));
	}

	@Test
	public void theTaxIsReadFromTheGamesRow()
	{
		assertEquals(78_288, GeHistoryExtender.parseTax("3,836,152 coins<br><col=9f9f9f>(3,914,440 - 78,288)</col><br>= 959,038 each"));
		assertEquals(0, GeHistoryExtender.parseTax("372 coins"));
	}

	@Test
	public void anOlderTradesNameShowsItsOwnQuantity()
	{
		assertEquals("Sapphire necklace<br>x 2,424",
				GeHistoryExtender.rewriteName("Rune scimitar<br>x 4", "Rune scimitar", "Sapphire necklace", 2424));
		assertEquals("Raw lobster",
				GeHistoryExtender.rewriteName("Shark<br>x 500", "Shark", "Raw lobster", 1));
		assertEquals("Raw lobster<br>x 5,873",
				GeHistoryExtender.rewriteName("Shark", "Shark", "Raw lobster", 5873));
	}

	@Test
	public void addsCommasToTheGamesPriceText()
	{
		assertEquals("1,234,567 coins<br><col=ff9040>= 1,234 each</col>",
				GeHistoryExtender.withCommas("1234567 coins<br><col=ff9040>= 1234 each</col>"));
		assertEquals("999 coins", GeHistoryExtender.withCommas("999 coins"));
		assertEquals("2,500,000 coins", GeHistoryExtender.withCommas("2,500,000 coins"));
	}

	@Test
	public void anOlderCopyOfAnAccountNeverOverwritesANewerOne() throws Exception
	{
		List<Runnable> queued = new ArrayList<>();
		GeHistoryStore s = new GeHistoryStore(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), queued::add);
		// A saves, then B, then A again, all before the writer gets to any of them
		s.ensureAccount(9);
		s.syncNative(nativeList(1, 1), 100);
		s.ensureAccount(8);
		s.syncNative(nativeList(2, 2), 100);
		s.ensureAccount(9);
		s.syncNative(nativeList(3, 1), 100);
		runAll(queued);

		String json = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-9.json")), StandardCharsets.UTF_8);
		assertTrue("the newest of A's saves is the one kept", json.contains("\"itemId\":3,"));
		String b = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-8.json")), StandardCharsets.UTF_8);
		assertTrue(b.contains("\"itemId\":2,"));
	}

	private static void runAll(List<Runnable> queued)
	{
		while (!queued.isEmpty()) queued.remove(0).run();
	}

	@Test
	public void archivedRowGetsAnEachLineOnlyForMoreThanOneItem()
	{
		GeHistoryEntry four = new GeHistoryEntry(false, 1, 4, 2_000_000, 500_000, 0);
		assertEquals("2,000,000 coins<br><col=ff9040>= 500,000 each</col>",
				GeHistoryExtender.rewritePrices("1,250 coins", four, null));
		GeHistoryEntry one = new GeHistoryEntry(false, 1, 1, 9_000, 9_000, 0);
		assertEquals("9,000 coins",
				GeHistoryExtender.rewritePrices("1,250 coins<br><col=ff9040>= 125 each</col>", one, null));
	}

	@Test
	public void ourWidgetsAreRemovedWhereverTheyAre()
	{
		net.runelite.api.widgets.Widget a = widget(), b = widget(), ours1 = widget(), ours2 = widget(), other = widget();
		net.runelite.api.widgets.Widget[] all = {a, b, ours1, ours2, other};
		net.runelite.api.widgets.Widget[] left = GeHistoryExtender.withoutOurs(all, Arrays.asList(ours1, ours2));
		assertArrayEquals(new net.runelite.api.widgets.Widget[]{a, b, null, null, other}, left);
		// The game's rows are the run at the start
		assertEquals(0, GeHistoryExtender.nativeCount(left));

		net.runelite.api.widgets.Widget[] trailing = {a, b, ours1, ours2};
		assertArrayEquals(new net.runelite.api.widgets.Widget[]{a, b},
				GeHistoryExtender.withoutOurs(trailing, Arrays.asList(ours1, ours2)));
		assertSame(trailing, GeHistoryExtender.withoutOurs(trailing, Arrays.asList(other)));
	}

	@Test
	public void nativeCountIsWholeRowsBeforeAnyGap()
	{
		net.runelite.api.widgets.Widget[] kids = new net.runelite.api.widgets.Widget[15];
		for (int i = 0; i < 13; i++) kids[i] = widget();
		kids[14] = widget();
		assertEquals(12, GeHistoryExtender.nativeCount(kids));
	}

	// ── Identical trades ─────────────────────────────────────────────────────

	private void identicalNewTradesAreAllKept(int newTrades)
	{
		List<GeHistoryEntry> list = new ArrayList<>();
		for (int i = 0; i < 20; i++) list.add(t(1));
		sync(list);
		for (int i = 0; i < newTrades; i++) live(1);
		GeHistoryStore.SyncResult r = sync(list);
		// The list shows 20 of the 20 + newTrades trades; the rest are archived
		assertEquals(newTrades, r.archive.size());
		assertEquals(-1, GeHistoryStore.findShift(list, list, newTrades));
	}

	@Test
	public void twentyIdenticalNewTradesOnTwentyIdenticalRowsLoseNothing()
	{
		identicalNewTradesAreAllKept(20);
	}

	@Test
	public void thirtyIdenticalNewTradesOnTwentyIdenticalRowsLoseNothing()
	{
		identicalNewTradesAreAllKept(30);
	}

	// ── Markets ──────────────────────────────────────────────────────────────

	@Test
	public void eachMarketKeepsItsOwnHistory() throws Exception
	{
		Market deadman = Market.of("DEADMAN");
		sync(nativeList(5, 1));
		sync(nativeList(7, 3));

		store.setMarket(deadman);
		assertTrue("normal worlds' trades don't show on Deadman", sync(nativeList(25, 21)).archive.isEmpty());
		assertEquals(Arrays.asList(22, 21), ids(sync(nativeList(27, 23)).archive));
		long t28 = live(28);

		// Back on normal worlds: their own archive, and Deadman's live trade isn't used
		store.setMarket(Market.OSRS);
		GeHistoryStore.SyncResult r = sync(nativeList(7, 3));
		assertEquals(Arrays.asList(2, 1), ids(r.archive));
		assertArrayEquals(new long[5], r.nativeTimes);

		store.setMarket(deadman);
		r = sync(nativeList(28, 24));
		assertEquals(t28, r.nativeTimes[0]);
		assertEquals(Arrays.asList(23, 22, 21), ids(r.archive));

		// Both saved in the one file, and read back apart
		String json = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-42.json")), StandardCharsets.UTF_8);
		assertTrue(new Gson().fromJson(json, com.google.gson.JsonObject.class).getAsJsonObject("markets").has("DEADMAN"));
		GeHistoryStore reloaded = newStore();
		reloaded.ensureAccount(42);
		assertEquals(Arrays.asList(2, 1), ids(reloaded.syncNative(nativeList(7, 3), 100).archive));
		reloaded.setMarket(deadman);
		assertEquals(Arrays.asList(23, 22, 21), ids(reloaded.syncNative(nativeList(28, 24), 100).archive));
	}

	@Test
	public void historyFromBeforeMarketsIsNormalWorlds() throws Exception
	{
		Files.write(new File(tmp.getRoot(), "ge-history-7.json").toPath(),
				"{\"archive\":[{\"buy\":true,\"itemId\":99,\"quantity\":1,\"total\":990,\"each\":990,\"timestamp\":5}],\"live\":[]}"
						.getBytes(StandardCharsets.UTF_8));
		GeHistoryStore s = newStore();
		s.setMarket(Market.HARDCORE);
		s.ensureAccount(7);
		assertTrue(s.syncNative(nativeList(3, 1), 100).archive.isEmpty());
		s.setMarket(Market.OSRS);
		assertEquals(Arrays.asList(99), ids(s.syncNative(nativeList(3, 1), 100).archive));

		// Normal worlds stay at the top of the file, where older versions read them
		String json = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-7.json")), StandardCharsets.UTF_8);
		com.google.gson.JsonObject o = new Gson().fromJson(json, com.google.gson.JsonObject.class);
		assertEquals(99, o.getAsJsonArray("archive").get(0).getAsJsonObject().get("itemId").getAsInt());
		assertTrue(o.getAsJsonObject("markets").has("HARDCORE"));
	}

	@Test
	public void emptyMarketsAreNotWritten() throws Exception
	{
		store.setMarket(Market.of("BETA"));
		store.syncNative(new ArrayList<>(), 100);
		store.setMarket(Market.OSRS);
		sync(nativeList(3, 1));
		String json = new String(Files.readAllBytes(tmp.getRoot().toPath().resolve("ge-history-42.json")), StandardCharsets.UTF_8);
		assertFalse(json.contains("markets"));
	}

	// ── A file that couldn't be read ─────────────────────────────────────────

	@Test
	public void historyKeptWhileTheFileWasUnreadableIsMergedNotLost() throws Exception
	{
		File blocked = new File(tmp.getRoot(), "ge-history-7.json");
		assertTrue(blocked.mkdir());
		GeHistoryStore s = newStore();
		s.clock = () -> clock;
		s.ensureAccount(7);
		assertFalse(s.isSaveable());

		// Meanwhile: the list showed 7..3, then five trades turned it over
		s.syncNative(nativeList(7, 3), 100);
		for (int id = 8; id <= 12; id++)
		{
			GeHistoryEntry e = t(id);
			e.timestamp = ++clock;
			s.recordLive(e);
		}
		assertEquals(Arrays.asList(7, 6, 5, 4, 3), ids(s.syncNative(nativeList(12, 8), 100).archive));
		// A Hardcore trade too
		s.setMarket(Market.HARDCORE);
		GeHistoryEntry hc = t(70);
		hc.timestamp = ++clock;
		s.recordLive(hc);
		s.setMarket(Market.OSRS);

		// The file, last saved when the list showed 5..1, becomes readable
		assertTrue(blocked.delete());
		Files.write(blocked.toPath(), ("{\"archive\":[{\"buy\":true,\"itemId\":99,\"quantity\":1,\"total\":990,\"each\":990,\"timestamp\":5}],"
				+ "\"lastNative\":" + new Gson().toJson(nativeList(5, 1)) + ",\"live\":[]}").getBytes(StandardCharsets.UTF_8));
		clock += GeHistoryStore.RETRY_MS;
		s.ensureAccount(7);
		assertTrue(s.isSaveable());

		// Everything once, newest first: what memory archived, the file's older rows, its archive
		assertEquals(Arrays.asList(7, 6, 5, 4, 3, 2, 1, 99), ids(s.syncNative(nativeList(12, 8), 100).archive));
		s.setMarket(Market.HARDCORE);
		assertEquals(hc.timestamp, s.syncNative(nativeList(70, 70), 100).nativeTimes[0]);

		// And saved
		GeHistoryStore reloaded = newStore();
		reloaded.ensureAccount(7);
		assertEquals(Arrays.asList(7, 6, 5, 4, 3, 2, 1, 99), ids(reloaded.syncNative(nativeList(12, 8), 100).archive));
	}

	@Test
	public void unreadableFileIsTriedAgainOnTheIoThread() throws Exception
	{
		File blocked = new File(tmp.getRoot(), "ge-history-7.json");
		assertTrue(blocked.mkdir());
		List<Runnable> queued = new ArrayList<>();
		GeHistoryStore s = new GeHistoryStore(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), queued::add);
		s.clock = () -> clock;
		s.ensureAccount(7);
		assertFalse(s.isSaveable());
		assertTrue(blocked.delete());

		// Too soon: nothing is read
		s.ensureAccount(7);
		assertTrue(queued.isEmpty());
		// Time's up: read on the IO thread, used on the next call
		clock += GeHistoryStore.RETRY_MS;
		s.ensureAccount(7);
		assertFalse(s.isSaveable());
		assertEquals(1, queued.size());
		runAll(queued);
		s.ensureAccount(7);
		assertTrue(s.isSaveable());
	}

	/** A bare widget for identity checks. */
	private static net.runelite.api.widgets.Widget widget()
	{
		return (net.runelite.api.widgets.Widget) java.lang.reflect.Proxy.newProxyInstance(
				GeHistoryStoreTest.class.getClassLoader(), new Class<?>[]{net.runelite.api.widgets.Widget.class},
				(proxy, method, args) ->
				{
					switch (method.getName())
					{
						case "hashCode": return System.identityHashCode(proxy);
						case "equals": return proxy == args[0];
						default: return null;
					}
				});
	}
}
