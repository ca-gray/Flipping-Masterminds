package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.Assert.*;

/** Flipping Utilities' history replayed into the ledger, and put into an account. */
public class FuReplayTest
{
	private static final int WHIP = 4151;
	private static final int FANG = 26219;
	private static final int GRIMY_GUAM = 199;
	private static final int VIAL = 227;
	private static final int GUAM_UNF = 91;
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

	private static FuImport.Trade buy(int item, int qty, long total, long time)
	{
		return new FuImport.Trade(true, item, qty, total, time);
	}

	private static FuImport.Trade sell(int item, int qty, long total, long time)
	{
		return new FuImport.Trade(false, item, qty, total, time);
	}

	private static FlipTracker.Data replay(List<FuImport.Trade> trades, List<FuImport.RecipeFlip> recipes)
	{
		FlipTracker.Data d = FlipTracker.Data.fresh();
		LedgerMerge.replay(d, trades, recipes, Market.OSRS, NOW, null, null);
		return d;
	}

	// ── Matching ──

	@Test
	public void aSaleRecordedBeforeItsBuyIsMatchedAsFlippingUtilitiesDoes()
	{
		FlipTracker.Data d = replay(Arrays.asList(
				sell(WHIP, 1, 1_500_000, NOW - 9 * DAY),
				buy(WHIP, 2, 2_800_000, NOW - 8 * DAY),
				sell(WHIP, 2, 3_000_000, NOW - 8 * DAY + 1)), null);
		assertEquals(2, d.flips.size());
		// Newest first
		FlipTracker.Flip second = d.flips.get(0);
		FlipTracker.Flip first = d.flips.get(1);
		assertEquals(NOW - 9 * DAY, first.sellTime);
		assertEquals(1, first.quantity);
		assertEquals(1_400_000, first.cost);
		assertEquals(1_500_000, first.revenue);
		assertEquals(30_000, first.tax);
		// Only one of the two sold had a buy left; the other is left out with its share of the coins
		assertEquals(1, second.quantity);
		assertEquals(1_400_000, second.cost);
		assertEquals(1_500_000, second.revenue);
		assertTrue(d.lots.isEmpty());
	}

	@Test
	public void theFirstBoughtGoesToTheFirstSold()
	{
		FlipTracker.Data d = replay(Arrays.asList(
				buy(WHIP, 1, 100, NOW - 3 * DAY),
				buy(WHIP, 1, 200, NOW - 2 * DAY),
				sell(WHIP, 1, 300, NOW - DAY)), null);
		assertEquals(100, d.flips.get(0).cost);
		assertEquals(NOW - 3 * DAY, d.flips.get(0).buyTime);
		assertEquals(1, d.lots.size());
		assertEquals(200, d.lots.get(0).cost);
	}

	@Test
	public void tradesAtTheSameMomentKeepTheirOrder()
	{
		long t = NOW - DAY;
		FlipTracker.Data d = replay(Arrays.asList(
				sell(WHIP, 1, 300, t), buy(WHIP, 1, 100, t), buy(WHIP, 1, 200, t)), null);
		assertEquals(100, d.flips.get(0).cost);
		d = replay(Arrays.asList(
				buy(WHIP, 1, 200, t), sell(WHIP, 1, 300, t), buy(WHIP, 1, 100, t)), null);
		assertEquals(200, d.flips.get(0).cost);
	}

	@Test
	public void eachSaleIsTaxedByTheRulesOfItsDay()
	{
		long before = GeTax.TAX_START - DAY;
		long onePercent = GeTax.TWO_PERCENT_START - DAY;
		FlipTracker.Data d = replay(Arrays.asList(
				buy(WHIP, 3, 3_000_000, before - DAY),
				sell(WHIP, 1, 1_500_000, before),
				sell(WHIP, 1, 1_500_000, onePercent),
				sell(WHIP, 1, 1_500_000, NOW - DAY)), null);
		assertEquals(30_000, d.flips.get(0).tax);
		assertEquals(15_000, d.flips.get(1).tax);
		assertEquals(0, d.flips.get(2).tax);
	}

	@Test
	public void allUnsoldStockComesAcrossHoweverOld()
	{
		List<FuImport.Trade> trades = Arrays.asList(
				buy(FANG, 1, 247_000_000, NOW - 300 * DAY),
				buy(FANG, 1, 248_000_000, NOW - 30 * DAY),
				buy(WHIP, 1, 1_400_000, NOW - DAY));
		FlipTracker.Data d = replay(trades, null);
		assertEquals(3, d.lots.size());
		for (FlipTracker.Lot l : d.lots)
		{
			assertFalse(l.hold);
			// Its week starts when it is imported, not now
			assertEquals(0, l.keptFrom);
		}
		assertEquals(NOW - 300 * DAY, d.lots.get(0).time);
		assertTrue(d.expired.isEmpty());
	}

	@Test
	public void theOldOverloadKeepsAllUnsoldStockWhenAskedTo()
	{
		List<FuImport.Trade> trades = Arrays.asList(
				buy(FANG, 1, 247_000_000, NOW - 30 * DAY),
				buy(WHIP, 1, 1_400_000, NOW - DAY));
		FlipTracker.Imported kept = FlipTracker.rebuild(trades, Market.OSRS, true, NOW, null);
		assertEquals(1, kept.heldOf(FANG));
		assertEquals(1, kept.heldOf(WHIP));
		FlipTracker.Imported not = FlipTracker.rebuild(trades, Market.OSRS, false, NOW, null);
		assertEquals(0, not.heldOf(FANG));
		assertEquals(2, not.unsoldLots());
	}

	// ── Recipe flips ──

	@Test
	public void aRecipeFlipBecomesOneLinkedFlipAndNothingIsCountedTwice()
	{
		long t1 = NOW - 3 * DAY;
		long t2 = NOW - 2 * DAY;
		long t3 = NOW - DAY;
		// 15 herbs bought, 10 of them used in the recipe: the parser has taken those off already.
		// The vials and the potions all went into it, so they have no trades left.
		List<FuImport.Trade> trades = Arrays.asList(
				buy(GRIMY_GUAM, 5, 5_000, t1),
				sell(GRIMY_GUAM, 5, 6_000, t2));
		FuImport.RecipeFlip recipe = new FuImport.RecipeFlip(t3,
				Arrays.asList(new FuImport.RecipePart(GRIMY_GUAM, 10, 10_000, t1), new FuImport.RecipePart(VIAL, 10, 50, t1)),
				Collections.singletonList(new FuImport.RecipePart(GUAM_UNF, 10, 20_000, t2)), 500);
		FuImport.Account account = new FuImport.Account("Woox", trades, Collections.singletonList(recipe), false);

		FlipTracker.Data d = FlipTracker.Data.fresh();
		FlipTracker.Imported imported = LedgerMerge.replay(d, account.trades, account.recipeFlips, Market.OSRS, NOW,
				id -> id == GUAM_UNF ? "Guam potion (unf)" : "Item " + id, null);
		assertEquals(2, imported.flips);
		assertEquals(1, imported.linked);

		FlipTracker.Flip linked = d.flips.get(0);
		assertNotNull(linked.linked);
		assertEquals("Guam potion (unf)", linked.linked.name);
		assertEquals(t3, linked.sellTime);
		assertEquals(t1, linked.buyTime);
		assertEquals(GUAM_UNF, linked.itemId);
		assertEquals(10_050, linked.cost);
		assertEquals(20_000, linked.revenue);
		assertEquals(400, linked.tax);
		assertEquals(500, linked.fees());
		assertEquals(20_000 - 400 - 10_050 - 500, linked.profit());
		assertEquals(2, linked.linked.buys.size());
		assertEquals(1, linked.linked.sells.size());

		FlipTracker.Flip herbs = d.flips.get(1);
		assertNull(herbs.linked);
		assertEquals(5, herbs.quantity);
		assertEquals(5_000, herbs.cost);
		assertEquals(6_000 - 120 - 5_000, herbs.profit());
		assertTrue(d.lots.isEmpty());

		// Each offer counted once, whole, so the GE history doesn't take any of it in again
		assertEquals(Integer.valueOf(1), d.handled.get(LedgerRules.tradeKey(Market.OSRS, true, GRIMY_GUAM, 15)));
		assertEquals(Integer.valueOf(1), d.handled.get(LedgerRules.tradeKey(Market.OSRS, true, VIAL, 10)));
		assertEquals(Integer.valueOf(1), d.handled.get(LedgerRules.tradeKey(Market.OSRS, false, GUAM_UNF, 10)));
		assertEquals(Integer.valueOf(1), d.handled.get(LedgerRules.tradeKey(Market.OSRS, false, GRIMY_GUAM, 5)));

		// The same through the tracker, with the linked flip unnamed
		assertEquals(2, FlipTracker.rebuild(account, Market.OSRS, false, NOW).flips);
	}

	// ── Putting it into an account ──

	private FlipTracker.Imported oneFlip(int item, long time)
	{
		return FlipTracker.rebuild(Arrays.asList(
				buy(item, 1, 1_000_000, time - DAY),
				sell(item, 1, 1_200_000, time)), Market.OSRS, false, NOW, null);
	}

	/** An account with a saved ledger, then logged out by switching to another. */
	private void savedAccount(long hash, String name)
	{
		tracker.ensureAccount(hash);
		tracker.setAccountName(hash, name);
		tracker.recordTrade(Market.OSRS, true, FANG, 1, 1_000, NOW - DAY);
	}

	@Test
	public void anImportGoesIntoTheAccountChosen()
	{
		savedAccount(8, "Zezima");
		savedAccount(7, "Woox");
		long to = tracker.importInto(8, "Some other name", oneFlip(WHIP, NOW - 2 * DAY), NOW);
		assertEquals(8, to);
		assertEquals(1, tracker.snapshot(Market.OSRS, 8).flips.size());
		assertTrue("its own old stock replaced", tracker.snapshot(Market.OSRS, 8).lots.isEmpty());
		assertTrue(tracker.snapshot(Market.OSRS, 7).flips.isEmpty());
	}

	@Test
	public void anImportCanMakeANewPlaceholder()
	{
		savedAccount(7, "Woox");
		long to = tracker.importInto(FlipTracker.NEW_ACCOUNT, "Woox", oneFlip(WHIP, NOW - 2 * DAY), NOW);
		assertEquals(FlipTracker.placeholderHash("Woox"), to);
		assertEquals(1, tracker.snapshot(Market.OSRS, to).flips.size());
		assertTrue(tracker.snapshot(Market.OSRS, 7).flips.isEmpty());

		List<FlipTracker.AccountInfo> all = tracker.allAccounts();
		assertEquals(2, all.size());
		assertEquals(7, all.get(0).hash);
		assertTrue(all.get(0).current);
		assertFalse(all.get(0).placeholder);
		assertEquals(to, all.get(1).hash);
		assertTrue(all.get(1).placeholder);
		assertEquals("Woox", all.get(1).name);
	}

	@Test
	public void aBackupIsNeverOverwritten() throws Exception
	{
		savedAccount(7, "Woox");
		tracker.importInto(7, "Woox", oneFlip(WHIP, NOW - 2 * DAY), NOW);
		Path dir = tmp.getRoot().toPath();
		Path first = dir.resolve("flips-Woox-7.json.before-fu-import");
		byte[] before = Files.readAllBytes(first);

		tracker.importInto(7, "Woox", oneFlip(FANG, NOW - 2 * DAY), NOW + 1);
		assertArrayEquals(before, Files.readAllBytes(first));
		List<String> backups;
		try (Stream<Path> files = Files.list(dir))
		{
			backups = files.map(p -> p.getFileName().toString()).filter(n -> n.contains(".before-fu-import"))
					.collect(Collectors.toList());
		}
		assertEquals(2, backups.size());

		AccountFiles files = new AccountFiles(Filepath.Unchecked.getRooted(dir), "flips");
		for (String b : backups) assertNull(b, files.hashOf(b));
		assertNull(files.hashOf("flips-Woox-42.json.before-fu-import-1765000000000"));
		assertEquals(1, files.all().size());
	}

	@Test
	public void importsOfTheSameRunIntoOneAccountAreAdded()
	{
		savedAccount(7, "Woox");
		tracker.importInto(7, "Woox", oneFlip(WHIP, NOW - 2 * DAY), NOW);
		tracker.importInto(7, "Woox alt file", oneFlip(FANG, NOW - 3 * DAY), NOW);
		List<FlipTracker.Flip> flips = tracker.snapshot(Market.OSRS).flips;
		assertEquals(2, flips.size());
		assertEquals(WHIP, flips.get(0).itemId);

		// A later import puts its trades in place of them
		tracker.importInto(7, "Woox", oneFlip(WHIP, NOW - 2 * DAY), NOW + 1);
		assertEquals(1, tracker.snapshot(Market.OSRS).flips.size());
	}

	@Test
	public void twoPlaceholdersJoiningOneAccountKeepBoth()
	{
		// A character that was called Zezima, now Zezima Two
		savedAccount(99, "Zezima");
		tracker.setAccountName(99, "Zezima Two");
		tracker.ensureAccount(7);

		tracker.importInto(FlipTracker.NEW_ACCOUNT, "Zezima", oneFlip(WHIP, NOW - 3 * DAY), NOW - 10);
		tracker.importInto(FlipTracker.NEW_ACCOUNT, "Zezima Two", oneFlip(FANG, NOW - 2 * DAY), NOW);

		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima Two");
		List<FlipTracker.Flip> flips = tracker.snapshot(Market.OSRS).flips;
		assertEquals(2, flips.size());
		assertEquals(FANG, flips.get(0).itemId);
		assertEquals(WHIP, flips.get(1).itemId);
		assertTrue("its own stock from before the import replaced", tracker.snapshot(Market.OSRS).lots.isEmpty());
		assertTrue("placeholders gone", tracker.allAccounts().stream().noneMatch(a -> a.placeholder));
	}

	@Test
	public void aPlaceholderJoiningAnAccountWithAnImportAddsToIt()
	{
		savedAccount(99, "Zezima");
		tracker.setAccountName(99, "Zezima Two");
		tracker.ensureAccount(7);
		tracker.importInto(99, "Zezima Two", oneFlip(WHIP, NOW - 3 * DAY), NOW - 10);
		tracker.importInto(FlipTracker.NEW_ACCOUNT, "Zezima", oneFlip(FANG, NOW - 2 * DAY), NOW);

		tracker.ensureAccount(99);
		tracker.setAccountName(99, "Zezima Two");
		assertEquals(2, tracker.snapshot(Market.OSRS).flips.size());
	}

	@Test
	public void claimsOfReplacedSalesGo()
	{
		FlipTracker.Data d = FlipTracker.Data.fresh();
		d.flips.add(flipWithClaim(d, 42, NOW + 5));
		d.flips.add(flipWithClaim(d, 42, NOW - 5));
		assertEquals(2, d.claims.size());
		long keptClaim = d.claims.get(0).id;

		LedgerMerge.replaceMarket(d, FlipTracker.Data.fresh(), Market.OSRS, NOW);
		assertEquals(1, d.flips.size());
		assertEquals(1, d.claims.size());
		assertEquals(keptClaim, d.claims.get(0).id);
	}

	/** A sale that took one item from another account, numbered as the tracker numbers it. */
	private static FlipTracker.Flip flipWithClaim(FlipTracker.Data d, long account, long time)
	{
		FlipTracker.Claim c = new FlipTracker.Claim();
		c.id = d.nextId++;
		c.account = account;
		c.lotId = 1;
		c.quantity = 1;
		d.claims.add(c);
		FlipTracker.Flip f = FlipMatching.newFlip(d, Market.OSRS, WHIP, time);
		f.quantity = 1;
		f.cost = 1;
		f.boughtOn = new ArrayList<>(Collections.singletonList(account));
		return f;
	}

	// ── Speed ──

	@Test
	public void tenThousandTradesReplayQuickly()
	{
		List<FuImport.Trade> trades = new ArrayList<>();
		for (int i = 0; i < 10_000; i++)
		{
			int item = 1000 + i % 50;
			long time = NOW - 20 * DAY + i * 60_000L;
			trades.add(i % 3 == 2 ? sell(item, 2, 2_400, time) : buy(item, 1, 1_000, time));
		}
		long start = System.nanoTime();
		FlipTracker.Imported imported = FlipTracker.rebuild(trades, Market.OSRS, true, NOW, null);
		long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
		assertTrue(imported.flips > 3_000);
		assertTrue("took " + ms + " ms", ms < 1_000);
	}

	@Test
	public void anImportThatCantBeBackedUpOrReadChangesNothingAndSaysSo() throws Exception
	{
		savedAccount(8, "Zezima");
		savedAccount(7, "Woox");
		FlipTracker noBackup = new FlipTracker(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), Runnable::run)
		{
			@Override
			synchronized boolean backup(long account)
			{
				return false;
			}
		};
		noBackup.setClock(() -> NOW);
		assertThrows(IllegalStateException.class, () -> noBackup.importInto(8, "Zezima", oneFlip(WHIP, NOW - 2 * DAY), NOW));
		assertTrue(noBackup.snapshot(Market.OSRS, 8).flips.isEmpty());
		assertEquals(1, noBackup.snapshot(Market.OSRS, 8).lots.size());
		assertThrows("no such ledger", IllegalStateException.class,
				() -> tracker.importInto(1234, "Zezima", oneFlip(WHIP, NOW - 2 * DAY), NOW));
	}
}
