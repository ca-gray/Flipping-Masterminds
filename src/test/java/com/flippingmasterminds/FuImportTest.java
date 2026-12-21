package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class FuImportTest
{
	private static final int WHIP = 4151;
	private static final int FANG = 26219;
	private static final long DAY = TimeUnit.DAYS.toMillis(1);
	private static final long NOW = 1_800_000_000_000L;

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private final Gson gson = new Gson();
	private FlipTracker tracker;

	@Before
	public void setUp()
	{
		tracker = new FlipTracker(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), gson, Runnable::run);
		tracker.setClock(() -> NOW);
	}

	/** One Flipping Utilities offer event, as it saves them. */
	private static String offer(String uuid, boolean buy, int filled, long each, long time)
	{
		return "{\"uuid\":\"" + uuid + "\",\"b\":" + buy + ",\"cQIT\":" + filled + ",\"p\":" + each
				+ ",\"t\":" + time + ",\"st\":\"" + (buy ? "BOUGHT" : "SOLD") + "\",\"tQIT\":" + filled + "}";
	}

	private static String file(int itemId, String... offers)
	{
		return "{\"version\":1,\"trades\":[{\"id\":" + itemId + ",\"name\":\"x\",\"h\":{\"sO\":["
				+ String.join(",", offers) + "]}}]}";
	}

	@Test
	public void eachOfferIsTakenOnceAtTheMostItFilled()
	{
		List<FuImport.Trade> trades = FuImport.parse(file(WHIP,
				offer("a", true, 1, 1_400_000, 100),
				offer("a", true, 3, 1_400_000, 200),
				offer("b", false, 3, 1_500_000, 300),
				// Nothing filled: not a trade
				offer("c", true, 0, 0, 400)), gson);
		assertEquals(2, trades.size());
		assertTrue(trades.get(0).buy);
		assertEquals(3, trades.get(0).quantity);
		assertEquals(4_200_000, trades.get(0).total);
		assertFalse(trades.get(1).buy);
		assertEquals(4_500_000, trades.get(1).total);
	}

	@Test
	public void tradesAreReplayedLikeFlippingUtilitiesWithTaxAndSalesBeyondTheBuysLeftOut()
	{
		// As Flipping Utilities pairs them: the first items bought go to the first sold, whatever
		// their order, so the sale recorded before its buy still gets one; the last item sold has none
		List<FuImport.Trade> trades = Arrays.asList(
				new FuImport.Trade(false, WHIP, 1, 1_500_000, NOW - 9 * DAY),
				new FuImport.Trade(true, WHIP, 2, 2_800_000, NOW - 8 * DAY),
				new FuImport.Trade(false, WHIP, 2, 3_000_000, NOW - 8 * DAY + 1));
		FlipTracker.Imported imported = FlipTracker.rebuild(trades, Market.OSRS, false, NOW, null);
		assertEquals(2, imported.flips);

		long account = 7;
		tracker.ensureAccount(account);
		tracker.setAccountName(account, "Woox");
		tracker.importInto("Woox", imported, NOW);
		List<FlipTracker.Flip> flips = tracker.snapshot(Market.OSRS).flips;
		assertEquals(2, flips.size());
		for (FlipTracker.Flip flip : flips)
		{
			// One whip each, bought at 1.4M and sold at 1.5M, taxed 2%
			assertEquals(1, flip.quantity);
			assertEquals(1_400_000, flip.cost);
			assertEquals(30_000, flip.tax);
			assertEquals(1_500_000 - 30_000 - 1_400_000, flip.profit());
		}
	}

	@Test
	public void allUnsoldStockComesAcrossWithItsBuyDate()
	{
		List<FuImport.Trade> trades = Arrays.asList(
				new FuImport.Trade(true, FANG, 1, 247_000_000, NOW - 30 * DAY),
				new FuImport.Trade(true, WHIP, 1, 1_400_000, NOW - DAY));
		FlipTracker.Imported imported = FlipTracker.rebuild(account(trades), Market.OSRS, NOW, null, null);
		assertEquals(1, imported.recentLots);
		assertEquals(1, imported.oldLots);
		assertEquals(2, imported.unsoldLots());
		assertEquals(248_400_000, imported.recentCost + imported.oldCost);

		tracker.ensureAccount(7);
		tracker.setAccountName(7, "Woox");
		tracker.importInto("Woox", imported, NOW);
		List<FlipTracker.Lot> lots = tracker.snapshot(Market.OSRS).lots;
		assertEquals(2, lots.size());
		assertEquals(FANG, lots.get(0).itemId);
		assertEquals("bought then", NOW - 30 * DAY, lots.get(0).time);
		assertFalse(lots.get(0).hold);
		assertEquals("its week starts at the import", NOW, lots.get(0).keptFrom);
	}

	@Test
	public void unsoldIsGivenPerItem()
	{
		FlipTracker.Imported imported = FlipTracker.rebuild(account(Arrays.asList(
				new FuImport.Trade(true, FANG, 1, 247_000_000, NOW - 30 * DAY),
				new FuImport.Trade(true, WHIP, 2, 2_800_000, NOW - 20 * DAY),
				new FuImport.Trade(true, WHIP, 3, 4_500_000, NOW - 2 * DAY),
				new FuImport.Trade(false, WHIP, 1, 1_500_000, NOW - DAY))), Market.OSRS, NOW, null, null);
		List<FlipTracker.UnsoldItem> unsold = imported.unsold();
		assertEquals(2, unsold.size());
		FlipTracker.UnsoldItem whip = unsold.get(0).itemId == WHIP ? unsold.get(0) : unsold.get(1);
		// The first whip bought went to the sale
		assertEquals(4, whip.quantity);
		assertEquals(1_400_000 + 4_500_000, whip.cost);
		assertEquals(NOW - 20 * DAY, whip.oldest);
		assertEquals(NOW - 2 * DAY, whip.newest);
	}

	@Test
	public void heldStockIsTakenFromTheOldestBuysSplittingALot()
	{
		FlipTracker.Imported imported = FlipTracker.rebuild(account(Arrays.asList(
				new FuImport.Trade(true, WHIP, 2, 2_000_000, NOW - 20 * DAY),
				new FuImport.Trade(true, WHIP, 4, 8_000_000, NOW - 10 * DAY),
				new FuImport.Trade(true, FANG, 1, 247_000_000, NOW - 5 * DAY))), Market.OSRS, NOW, null, null);
		imported.setHeld(WHIP, 99);
		// The last call counts; more than there is is all of it
		assertEquals(6, imported.heldOf(WHIP));
		imported.setHeld(WHIP, 3);

		tracker.ensureAccount(7);
		tracker.setAccountName(7, "Woox");
		tracker.importInto("Woox", imported, NOW);
		int held = 0;
		long heldCost = 0;
		int flipping = 0;
		for (FlipTracker.Lot l : tracker.snapshot(Market.OSRS).lots)
		{
			if (l.itemId != WHIP) continue;
			if (l.hold)
			{
				held += l.quantity;
				heldCost += l.cost;
				assertEquals("a hold never expires, so its week isn't set", 0, l.keptFrom);
			}
			else
			{
				flipping += l.quantity;
				assertEquals("the rest of the second buy", NOW - 10 * DAY, l.time);
				assertEquals(3 * 2_000_000, l.cost);
			}
		}
		assertEquals(3, held);
		assertEquals(2_000_000 + 2_000_000, heldCost);
		assertEquals(3, flipping);

		imported.setHeld(WHIP, 0);
		assertEquals(0, imported.heldOf(WHIP));
	}

	@Test
	public void importedFlippingStockLastsAWeekFromTheImportAndHoldsStay()
	{
		long[] clock = {NOW};
		tracker.setClock(() -> clock[0]);
		FlipTracker.Imported imported = FlipTracker.rebuild(account(Arrays.asList(
				new FuImport.Trade(true, FANG, 1, 247_000_000, NOW - 300 * DAY),
				new FuImport.Trade(true, WHIP, 2, 2_800_000, NOW - 30 * DAY))), Market.OSRS, NOW, null, null);
		imported.setHeld(FANG, 1);

		tracker.ensureAccount(7);
		tracker.setAccountName(7, "Woox");
		tracker.importInto("Woox", imported, NOW);
		tracker.expireStock();
		assertEquals(2, tracker.snapshot(Market.OSRS).lots.size());

		clock[0] = NOW + 6 * DAY;
		tracker.expireStock();
		assertEquals("still within the week", 2, tracker.snapshot(Market.OSRS).lots.size());

		clock[0] = NOW + 8 * DAY;
		tracker.expireStock();
		List<FlipTracker.Lot> lots = tracker.snapshot(Market.OSRS).lots;
		assertEquals("only the hold is left", 1, lots.size());
		assertEquals(FANG, lots.get(0).itemId);
		assertTrue(lots.get(0).hold);

		clock[0] = NOW + 25 * DAY;
		tracker.expireStock();
		assertEquals(1, tracker.snapshot(Market.OSRS).lots.size());
	}

	@Test
	public void theImportsWeekIsSavedAndAFileWithoutItStillLoads() throws Exception
	{
		FlipTracker.Imported imported = FlipTracker.rebuild(account(Arrays.asList(
				new FuImport.Trade(true, WHIP, 1, 1_400_000, NOW - 30 * DAY))), Market.OSRS, NOW, null, null);
		tracker.ensureAccount(7);
		tracker.setAccountName(7, "Woox");
		tracker.importInto("Woox", imported, NOW);
		assertTrue(tracker.flush());

		Path dir = tmp.getRoot().toPath();
		FlipTracker again = new FlipTracker(Filepath.Unchecked.getRooted(dir), gson, Runnable::run);
		again.setClock(() -> NOW + DAY);
		again.ensureAccount(7);
		List<FlipTracker.Lot> lots = again.snapshot(Market.OSRS).lots;
		assertEquals(1, lots.size());
		assertEquals(NOW, lots.get(0).keptFrom);
		assertEquals(NOW - 30 * DAY, lots.get(0).time);

		// A ledger saved before the field was kept: its stock counts from when it was bought
		FlipTracker.Data old = gson.fromJson("{\"lots\":[{\"id\":1,\"itemId\":" + WHIP
				+ ",\"quantity\":1,\"cost\":100,\"time\":" + (NOW - DAY) + "}]}", FlipTracker.Data.class);
		LedgerRules.fillDefaults(old);
		assertEquals(1, old.lots.size());
		assertEquals(0, old.lots.get(0).keptFrom);
		assertFalse(LedgerRules.staleLot(old.lots.get(0), NOW));
		assertTrue(LedgerRules.staleLot(old.lots.get(0), NOW + 7 * DAY));
	}

	private static FuImport.Account account(List<FuImport.Trade> trades)
	{
		return new FuImport.Account("Woox", trades, java.util.Collections.emptyList(), false);
	}

	@Test
	public void importReplacesOnlyThatGameModeAndKeepsTradesMadeSinceItStarted()
	{
		tracker.ensureAccount(7);
		tracker.setAccountName(7, "Woox");
		tracker.recordTrade(Market.OSRS, true, WHIP, 5, 7_000_000, NOW - DAY);
		tracker.recordTrade(Market.HARDCORE, true, WHIP, 1, 1_400_000, NOW - DAY);
		// Bought while the import was running
		tracker.recordTrade(Market.OSRS, true, FANG, 1, 250_000_000, NOW + 1);

		FlipTracker.Imported imported = FlipTracker.rebuild(Arrays.asList(
				new FuImport.Trade(true, WHIP, 1, 1_300_000, NOW - 2 * DAY)), Market.OSRS, false, NOW, null);
		tracker.importInto("Woox", imported, NOW);

		List<FlipTracker.Lot> lots = tracker.snapshot(Market.OSRS).lots;
		assertEquals(2, lots.size());
		assertEquals(1_300_000, lots.get(0).cost);
		assertEquals(FANG, lots.get(1).itemId);
		assertEquals("Hardcore left alone", 1, tracker.snapshot(Market.HARDCORE).lots.size());
		assertTrue("backed up first", Files.exists(tmp.getRoot().toPath().resolve("flips-Woox-7.json.before-fu-import")));
	}

	@Test
	public void aCharacterNotSeenYetJoinsItsAccountOnFirstLogin()
	{
		FlipTracker.Imported imported = FlipTracker.rebuild(Arrays.asList(
				new FuImport.Trade(true, WHIP, 1, 1_400_000, NOW - 3 * DAY),
				new FuImport.Trade(false, WHIP, 1, 1_500_000, NOW - 2 * DAY)), Market.OSRS, false, NOW, null);
		long placeholder = tracker.importInto("Zezima", imported, NOW);
		assertEquals(FlipTracker.placeholderHash("Zezima"), placeholder);
		assertEquals(1, tracker.snapshot(Market.OSRS, placeholder).flips.size());

		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima");
		assertEquals(1, tracker.snapshot(Market.OSRS).flips.size());
		Path dir = tmp.getRoot().toPath();
		assertFalse("placeholder removed", Files.exists(dir.resolve("flips-Zezima-" + placeholder + ".json")));
		assertNull(new AccountFiles(net.runelite.client.util.Filepath.Unchecked.getRooted(dir), "flips").find(placeholder));
		assertEquals("the name now finds the real account", Long.valueOf(99), tracker.accountNamed("zezima"));
	}

	@Test
	public void anImportUnderAFormerNameGoesToTheRenamedAccount()
	{
		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima");
		tracker.recordTrade(Market.OSRS, true, FANG, 1, 1_000, NOW - DAY);
		tracker.setAccountName(99, "Zezima Two");

		// Flipping Utilities still has the character under its old name
		assertEquals(Long.valueOf(99), tracker.accountNamed("Zezima"));
		FlipTracker.Imported imported = FlipTracker.rebuild(Arrays.asList(
				new FuImport.Trade(true, WHIP, 1, 1_400_000, NOW - 3 * DAY),
				new FuImport.Trade(false, WHIP, 1, 1_500_000, NOW - 2 * DAY)), Market.OSRS, false, NOW, null);
		assertEquals("no placeholder", 99, tracker.importInto("Zezima", imported, NOW));
		assertEquals(1, tracker.snapshot(Market.OSRS).flips.size());
	}

	@Test
	public void namesMatchWhateverTheirSpaces()
	{
		// The game puts non-breaking spaces in names; a name typed or saved elsewhere has plain ones
		assertTrue(FlipTracker.sameName("Big\u00A0Flipper", "big  flipper "));
		assertFalse(FlipTracker.sameName("Big Flipper", "BigFlipper"));
		assertFalse(FlipTracker.sameName(null, "Woox"));
	}

	@Test
	public void aPlaceholdersStockIsNotSoldFromByAnotherAccount()
	{
		FlipTracker.Imported imported = FlipTracker.rebuild(Arrays.asList(
				new FuImport.Trade(true, WHIP, 2, 2_800_000, NOW - DAY)), Market.OSRS, false, NOW, null);
		tracker.importInto("Zezima", imported, NOW);

		tracker.ensureAccount(7);
		tracker.recordTrade(Market.OSRS, false, WHIP, 1, 1_500_000, NOW);
		FlipTracker.Flip flip = tracker.snapshot(Market.OSRS).flips.get(0);
		assertFalse(flip.matched());
		assertNull(flip.boughtOn);
	}

	@Test
	public void aPlaceholderIsKeptUntilItsAccountsLedgerIsSaved() throws Exception
	{
		// Imported trades are from before the import, as they really are
		long now = System.currentTimeMillis();
		FlipTracker.Imported imported = FlipTracker.rebuild(Arrays.asList(
				new FuImport.Trade(true, WHIP, 1, 1_400_000, now - 3 * DAY),
				new FuImport.Trade(false, WHIP, 1, 1_500_000, now - 2 * DAY)), Market.OSRS, false, now, null);
		long placeholder = tracker.importInto("Zezima", imported, NOW);
		Path dir = tmp.getRoot().toPath();
		Path placeholderFile = dir.resolve("flips-Zezima-" + placeholder + ".json");
		assertTrue(Files.exists(placeholderFile));

		// The account's own file can't be read (a folder in its place), so it can't be saved
		Path locked = Files.createDirectory(dir.resolve("flips-99.json"));
		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima");
		assertTrue("kept until its trades are saved", Files.exists(placeholderFile));

		// Once it can be, the merge is saved and the placeholder goes
		Files.delete(locked);
		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima");
		assertFalse(Files.exists(placeholderFile));
		FlipTracker again = new FlipTracker(Filepath.Unchecked.getRooted(dir), gson, Runnable::run);
		again.setClock(() -> NOW);
		again.ensureAccount(99);
		assertEquals(1, again.snapshot(Market.OSRS).flips.size());
	}

	@Test
	public void filesAreReadFromTheImportFolderWithBackupsAsAFallback() throws Exception
	{
		Path folder = tmp.newFolder("import").toPath();
		Files.write(folder.resolve("Woox.json"), file(WHIP, offer("a", true, 1, 100, 1)).getBytes(StandardCharsets.UTF_8));
		// Half written while Flipping Utilities was saving it
		Files.write(folder.resolve("Zezima.json"), "{\"trades\":[{\"id\":".getBytes(StandardCharsets.UTF_8));
		Files.write(folder.resolve("Zezima.backup.json"), file(WHIP, offer("b", true, 2, 100, 1)).getBytes(StandardCharsets.UTF_8));
		Files.write(folder.resolve("Broken.json"), "not json".getBytes(StandardCharsets.UTF_8));
		Files.write(folder.resolve("accountwide.json"), "{\"options\":[]}".getBytes(StandardCharsets.UTF_8));

		FuImport.Found found = FuImport.read(Filepath.Unchecked.getRooted(folder), gson);
		assertEquals(2, found.accounts.size());
		assertEquals("Woox", found.accounts.get(0).name);
		assertFalse(found.accounts.get(0).fromBackup);
		assertEquals("Zezima", found.accounts.get(1).name);
		assertTrue(found.accounts.get(1).fromBackup);
		assertEquals(Arrays.asList("Broken"), found.unreadable);
	}
}
