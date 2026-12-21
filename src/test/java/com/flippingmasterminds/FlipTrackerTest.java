package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.client.util.Filepath;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class FlipTrackerTest
{
	private static final int WHIP = 4151;
	private static final int ARCANE = 12825;
	private static final int BOND = 13190;
	private static final Market OSRS = Market.OSRS;

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private FlipTracker tracker;
	private long clock = 1_000;

	@Before
	public void setUp()
	{
		tracker = newTracker();
		tracker.ensureAccount(42);
	}

	private FlipTracker newTracker()
	{
		FlipTracker t = new FlipTracker(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), Runnable::run);
		// The test's own clock, so stock bought at its made-up times isn't a week old
		t.setClock(() -> clock);
		return t;
	}

	private void buy(int itemId, int qty, long each)
	{
		tracker.recordTrade(OSRS, true, itemId, qty, qty * each, clock += 1_000);
	}

	private void sell(int itemId, int qty, long each)
	{
		tracker.recordTrade(OSRS, false, itemId, qty, qty * each, clock += 1_000);
	}

	private List<FlipTracker.Flip> flips()
	{
		return tracker.snapshot(OSRS).flips;
	}

	private List<FlipTracker.Position> positions()
	{
		return FlipTracker.positions(tracker.snapshot(OSRS).lots);
	}

	// ── Tax ──────────────────────────────────────────────────────────────────

	@Test
	public void taxIsTwoPercentRoundedDownAndCapped()
	{
		assertEquals(0, GeTax.perItem(WHIP, 49));
		assertEquals(1, GeTax.perItem(WHIP, 50));
		assertEquals(1, GeTax.perItem(WHIP, 99));
		assertEquals(20_000, GeTax.perItem(WHIP, 1_000_000));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 250_000_000));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 2_000_000_000));
		assertEquals("bonds are exempt", 0, GeTax.perItem(BOND, 14_000_000));
	}

	// ── Accounts and game modes ──────────────────────────────────────────────

	@Test
	public void otherAccountsCanBeViewedAloneOrTogether()
	{
		buy(WHIP, 1, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		tracker.setAccountName(42, "Main");

		tracker.ensureAccount(7);
		buy(ARCANE, 1, 80_000_000);
		sell(ARCANE, 1, 82_000_000);
		tracker.recordTrade(Market.HARDCORE, true, WHIP, 1, 1_000_000, clock += 1_000);
		tracker.setAccountName(7, "Mule");

		List<FlipTracker.AccountInfo> accounts = tracker.accounts(OSRS);
		assertEquals(2, accounts.size());
		assertEquals("Mule", accounts.get(0).name);
		assertTrue(accounts.get(0).current);
		assertEquals("Main", accounts.get(1).name);
		assertEquals("Main has no Hardcore trades", 1, tracker.accounts(Market.HARDCORE).size());

		FlipTracker.Snapshot main = tracker.snapshot(OSRS, 42);
		assertTrue(main.otherAccounts);
		assertEquals(1, main.flips.size());
		assertEquals(WHIP, main.flips.get(0).itemId);

		FlipTracker.Snapshot all = tracker.snapshot(OSRS, FlipTracker.ALL_ACCOUNTS);
		assertTrue(all.otherAccounts);
		assertEquals(2, all.flips.size());
		assertEquals("newest first across accounts", ARCANE, all.flips.get(0).itemId);

		assertFalse(tracker.snapshot(OSRS).otherAccounts);
		assertTrue("game modes are kept apart", tracker.snapshot(Market.HARDCORE).flips.isEmpty());
		assertEquals(1, tracker.snapshot(Market.HARDCORE).lots.size());

		// Another account's flips can be changed from here too
		assertTrue(tracker.deleteFlip(42, main.flips.get(0).id));
		assertTrue(tracker.snapshot(OSRS, 42).flips.isEmpty());
		assertEquals("the account logged in is untouched", 1, tracker.snapshot(OSRS).flips.size());
	}

	@Test
	public void aSaleWithNoBuyLeavesAfterAWeekButAFlipStays()
	{
		buy(WHIP, 1, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		// Bought before tracking: nothing to match
		sell(ARCANE, 1, 80_000_000);
		assertEquals(2, flips().size());

		clock += java.util.concurrent.TimeUnit.DAYS.toMillis(6);
		tracker.expireStock();
		assertEquals("not a week yet", 2, flips().size());

		clock += java.util.concurrent.TimeUnit.DAYS.toMillis(2);
		tracker.expireStock();
		List<FlipTracker.Flip> left = flips();
		assertEquals(1, left.size());
		assertEquals(WHIP, left.get(0).itemId);
		assertTrue(left.get(0).matched());
	}

	@Test
	public void oneOffersStockCanBeKeptLongTermOrRemoved()
	{
		buy(WHIP, 2, 1_400_000);
		buy(WHIP, 3, 1_450_000);
		List<FlipTracker.Lot> lots = tracker.snapshot(OSRS).lots;
		long first = lots.get(0).id;
		long second = lots.get(1).id;
		long account = tracker.currentAccount();

		assertTrue(tracker.holdLot(account, second, true));
		assertFalse("already held", tracker.holdLot(account, second, true));
		lots = tracker.snapshot(OSRS).lots;
		assertFalse(lots.get(0).hold);
		assertTrue("only that offer is held", lots.get(1).hold);
		assertEquals(3, lots.get(1).quantity);

		assertFalse(tracker.takeLot(account, first).isEmpty());
		lots = tracker.snapshot(OSRS).lots;
		assertEquals(1, lots.size());
		assertEquals(second, lots.get(0).id);
		assertTrue("gone already", tracker.takeLot(account, first).isEmpty());
	}

	// ── Linking ──────────────────────────────────────────────────────────────

	private static final int UNCUT_RUBY = 1619;
	private static final int RUBY = 1603;

	@Test
	public void linkingMakesOneFlipAndLeavesTheRestWaiting()
	{
		buy(UNCUT_RUBY, 5_000, 1_000);
		sell(RUBY, 4_000, 1_400);
		long account = tracker.currentAccount();
		FlipTracker.Snapshot s = tracker.snapshot(OSRS);
		long lot = s.lots.get(0).id;
		FlipTracker.Flip sale = s.flips.get(0);
		assertFalse("a sale with no buy", sale.matched());
		long saleTax = sale.tax;

		long id = tracker.link(account, OSRS, java.util.Arrays.asList(
						new FlipTracker.LinkSource(true, false, lot, UNCUT_RUBY, 3_000),
						new FlipTracker.LinkSource(false, false, sale.id, RUBY, 3_000)),
				java.util.Collections.singletonList(new FlipTracker.Fee("Cutting", 100_000)), "Ruby");
		assertTrue(id > 0);

		s = tracker.snapshot(OSRS);
		assertEquals("2,000 uncut rubies left", 2_000, s.lots.get(0).quantity);
		assertEquals(2_000L * 1_000, s.lots.get(0).cost);
		FlipTracker.Flip linked = null;
		FlipTracker.Flip rest = null;
		for (FlipTracker.Flip f : s.flips)
		{
			if (f.id == id) linked = f;
			else rest = f;
		}
		assertNotNull(linked);
		assertNotNull(rest);
		assertEquals("1,000 rubies still waiting", 1_000, rest.quantity);
		assertFalse(rest.matched());
		assertEquals(saleTax - saleTax * 3 / 4, rest.tax);

		assertEquals(RUBY, linked.itemId);
		assertEquals(3_000, linked.quantity);
		assertEquals(3_000L * 1_000, linked.cost);
		assertEquals(3_000L * 1_400, linked.revenue);
		assertEquals(saleTax * 3 / 4, linked.tax);
		assertEquals(100_000, linked.fees());
		assertEquals(linked.revenue - linked.tax - linked.cost - 100_000, linked.profit());
		assertEquals("Ruby", linked.linked.name);
		assertEquals(1, linked.linked.buys.size());
		assertEquals(1, linked.linked.sells.size());
		assertTrue(linked.buyTime > 0 && linked.sellTime >= linked.buyTime);
	}

	@Test
	public void linkingTakesFromALongTermHoldOldestFirst()
	{
		buy(UNCUT_RUBY, 10, 900);
		buy(UNCUT_RUBY, 10, 1_100);
		tracker.setHold(OSRS, UNCUT_RUBY, 20);
		sell(RUBY, 15, 1_500);
		long account = tracker.currentAccount();
		long saleId = tracker.snapshot(OSRS).flips.get(0).id;

		long id = tracker.link(account, OSRS, java.util.Arrays.asList(
				new FlipTracker.LinkSource(true, true, 0, UNCUT_RUBY, 15),
				new FlipTracker.LinkSource(false, false, saleId, RUBY, 15)), java.util.Collections.emptyList(), "Ruby");
		assertTrue(id > 0);
		FlipTracker.Flip linked = tracker.snapshot(OSRS).flips.get(0);
		assertEquals("all 10 at 900, then 5 at 1,100", 10L * 900 + 5L * 1_100, linked.cost);
		assertTrue(linked.hold);
		assertEquals(5, positions().get(0).quantity);
	}

	@Test
	public void linkingChangesNothingIfSomethingIsGone()
	{
		buy(UNCUT_RUBY, 100, 1_000);
		sell(RUBY, 100, 1_400);
		long account = tracker.currentAccount();
		FlipTracker.Snapshot s = tracker.snapshot(OSRS);
		long lot = s.lots.get(0).id;
		long saleId = s.flips.get(0).id;

		assertEquals("more than there is", -1, tracker.link(account, OSRS, java.util.Arrays.asList(
				new FlipTracker.LinkSource(true, false, lot, UNCUT_RUBY, 101),
				new FlipTracker.LinkSource(false, false, saleId, RUBY, 100)), java.util.Collections.emptyList(), "Ruby"));
		assertEquals("no sale", -1, tracker.link(account, OSRS, java.util.Collections.singletonList(
				new FlipTracker.LinkSource(true, false, lot, UNCUT_RUBY, 10)), java.util.Collections.emptyList(), "Ruby"));
		tracker.takeLot(account, lot);
		assertEquals("removed since", -1, tracker.link(account, OSRS, java.util.Arrays.asList(
				new FlipTracker.LinkSource(true, false, lot, UNCUT_RUBY, 10),
				new FlipTracker.LinkSource(false, false, saleId, RUBY, 10)), java.util.Collections.emptyList(), "Ruby"));
		s = tracker.snapshot(OSRS);
		assertEquals(1, s.flips.size());
		assertEquals(100, s.flips.get(0).quantity);
		assertFalse(s.flips.get(0).matched());
	}

	@Test
	public void aLinkedFlipIsSavedWithItsParts()
	{
		buy(UNCUT_RUBY, 10, 1_000);
		sell(RUBY, 10, 1_400);
		long account = tracker.currentAccount();
		FlipTracker.Snapshot s = tracker.snapshot(OSRS);
		tracker.link(account, OSRS, java.util.Arrays.asList(
						new FlipTracker.LinkSource(true, false, s.lots.get(0).id, UNCUT_RUBY, 10),
						new FlipTracker.LinkSource(false, false, s.flips.get(0).id, RUBY, 10)),
				java.util.Collections.singletonList(new FlipTracker.Fee("Fee", 500)), "Ruby");

		// Its number finds both items' trades in the GE history
		long id = tracker.snapshot(OSRS).flips.get(0).id;
		GeHistoryFilter.FlipWindow w = tracker.flipWindow(id);
		assertNotNull(w);
		assertTrue(w.test(new GeHistoryEntry(true, UNCUT_RUBY, 10, 10_000, 1_000, clock - 1_000)));
		assertTrue(w.test(new GeHistoryEntry(false, RUBY, 10, 14_000, 1_400, clock)));
		assertFalse(w.test(new GeHistoryEntry(false, WHIP, 1, 1, 1, clock)));

		FlipTracker reloaded = newTracker();
		reloaded.ensureAccount(42);
		FlipTracker.Flip f = reloaded.snapshot(OSRS).flips.get(0);
		assertNotNull(f.linked);
		assertEquals("Ruby", f.linked.name);
		assertEquals(500, f.fees());
		assertEquals(UNCUT_RUBY, f.linked.buys.get(0).itemId);
		assertTrue(reloaded.snapshot(OSRS).lots.isEmpty());
	}

	@Test
	public void aBuyRemembersHowManyItBoughtAsItSells()
	{
		buy(WHIP, 5, 1_400_000);
		sell(WHIP, 2, 1_500_000);
		FlipTracker.Lot lot = tracker.snapshot(OSRS).lots.get(0);
		assertEquals(3, lot.quantity);
		assertEquals(5, lot.bought);
	}

	@Test
	public void flippingStockUnsoldAfterAWeekLeavesTheTracker()
	{
		tracker.recordTrade(OSRS, true, WHIP, 1, 1_400_000, clock);
		tracker.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock);
		tracker.setHold(OSRS, ARCANE, 1);
		clock += java.util.concurrent.TimeUnit.DAYS.toMillis(6);
		tracker.recordTrade(OSRS, true, BOND, 1, 14_000_000, clock);
		assertEquals("nothing is a week old yet", 3, positions().size());

		clock += java.util.concurrent.TimeUnit.DAYS.toMillis(2);
		tracker.expireStock();

		List<FlipTracker.Position> left = positions();
		assertEquals("the old whip goes; the held shield and the new bond stay", 2, left.size());
		for (FlipTracker.Position p : left)
		{
			assertNotEquals(WHIP, p.itemId);
		}
	}

	@Test
	public void resettingTheSessionStartsItNow()
	{
		long before = System.currentTimeMillis();
		tracker.resetSession();
		assertTrue(tracker.sessionStart() >= before);
	}

	// ── Matching ─────────────────────────────────────────────────────────────

	@Test
	public void aBuyThenASellIsOneFlipWithProfitAfterTax()
	{
		buy(WHIP, 2, 1_000_000);
		sell(WHIP, 2, 1_100_000);

		assertEquals(1, flips().size());
		FlipTracker.Flip f = flips().get(0);
		assertEquals(2, f.quantity);
		assertEquals(2_000_000, f.cost);
		assertEquals(2_200_000, f.revenue);
		assertEquals(44_000, f.tax);
		assertEquals(156_000, f.profit());
		assertEquals(1_000, f.sellTime - f.buyTime);
		assertFalse(f.hold);
		assertTrue(positions().isEmpty());
	}

	@Test
	public void aSaleUsesTheNewestStockFirst()
	{
		buy(WHIP, 1, 1_000_000);
		buy(WHIP, 1, 1_200_000);
		sell(WHIP, 1, 1_300_000);

		assertEquals(1_200_000, flips().get(0).cost);
		assertEquals(1, positions().size());
		assertEquals(1_000_000, positions().get(0).cost);
	}

	@Test
	public void aSaleCanSpanSeveralBuysAndLeaveTheRest()
	{
		buy(WHIP, 3, 1_000_000);
		buy(WHIP, 2, 1_100_000);
		sell(WHIP, 4, 1_200_000);

		assertEquals(1, flips().size());
		FlipTracker.Flip f = flips().get(0);
		assertEquals(4, f.quantity);
		assertEquals(2 * 1_100_000 + 2 * 1_000_000, f.cost);
		assertEquals(1, positions().get(0).quantity);
		assertEquals(1_000_000, positions().get(0).cost);
	}

	@Test
	public void costsThatDontDivideEvenlyAreNeverLostOrInvented()
	{
		tracker.recordTrade(OSRS, true, WHIP, 3, 100, clock += 1_000);
		sell(WHIP, 1, 60);
		sell(WHIP, 1, 60);
		sell(WHIP, 1, 60);

		long cost = 0;
		for (FlipTracker.Flip f : flips()) cost += f.cost;
		assertEquals(100, cost);
	}

	@Test
	public void aSaleWithNothingToMatchWaitsForACost()
	{
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 3, 1_100_000);

		assertEquals(2, flips().size());
		FlipTracker.Flip matched = null;
		FlipTracker.Flip unmatched = null;
		for (FlipTracker.Flip f : flips())
		{
			if (f.matched()) matched = f;
			else unmatched = f;
		}
		assertEquals(1, matched.quantity);
		assertEquals(1_100_000, matched.revenue);
		assertEquals(2, unmatched.quantity);
		assertEquals(2_200_000, unmatched.revenue);
		assertEquals(44_000, unmatched.tax);

		// Only the matched part counts until its buy is found or it is linked.
		assertEquals(78_000, totalsSince(flips(), 0).profit);
		assertEquals(1, totalsSince(flips(), 0).flips);
	}

	@Test
	public void marketsAreKeptApart()
	{
		tracker.recordTrade(Market.HARDCORE, true, WHIP, 1, 500_000, clock += 1_000);
		sell(WHIP, 1, 1_100_000);

		assertFalse("an OSRS sale never matches Hardcore stock", flips().get(0).matched());
		assertEquals(1, tracker.snapshot(Market.HARDCORE).lots.size());
		assertTrue(tracker.snapshot(Market.HARDCORE).flips.isEmpty());
	}

	// ── Long-term holds ──────────────────────────────────────────────────────

	@Test
	public void flippingWhileHoldingLeavesTheHoldAlone()
	{
		buy(ARCANE, 100, 150_000_000);
		assertEquals(100, tracker.setHold(OSRS, ARCANE, 100));

		// Active flipping in between.
		buy(ARCANE, 2, 160_000_000);
		sell(ARCANE, 2, 165_000_000);

		FlipTracker.Flip f = flips().get(0);
		assertFalse(f.hold);
		assertEquals(2 * 160_000_000L, f.cost);
		assertEquals(2 * (165_000_000L - 3_300_000 - 160_000_000), f.profit());

		assertEquals(1, positions().size());
		FlipTracker.Position held = positions().get(0);
		assertTrue(held.hold);
		assertEquals(100, held.quantity);
		assertEquals(100 * 150_000_000L, held.cost);
	}

	@Test
	public void theHoldIsOnlySoldFromWhenFlippingStockRunsOut()
	{
		buy(ARCANE, 10, 150_000_000);
		tracker.setHold(OSRS, ARCANE, 10);
		buy(ARCANE, 1, 160_000_000);
		sell(ARCANE, 3, 170_000_000);

		assertEquals(2, flips().size());
		FlipTracker.Flip fromFlipping = null;
		FlipTracker.Flip fromHold = null;
		for (FlipTracker.Flip f : flips())
		{
			if (f.hold) fromHold = f;
			else fromFlipping = f;
		}
		assertEquals(1, fromFlipping.quantity);
		assertEquals(160_000_000, fromFlipping.cost);
		assertEquals(2, fromHold.quantity);
		assertEquals(300_000_000, fromHold.cost);
		assertEquals(340_000_000, fromHold.revenue);
		assertEquals(8, positions().get(0).quantity);

		// Buying back doesn't rejoin the hold by itself...
		buy(ARCANE, 2, 155_000_000);
		assertEquals(2, positions().size());
		// ...until it is marked again.
		assertEquals(10, tracker.setHold(OSRS, ARCANE, 10));
		assertEquals(1, positions().size());
		assertEquals(10, positions().get(0).quantity);
		assertEquals(8 * 150_000_000L + 2 * 155_000_000L, positions().get(0).cost);
	}

	@Test
	public void holdingPartOfABuyLocksTheOldestAndReleasesTheNewest()
	{
		buy(WHIP, 5, 1_000_000);
		buy(WHIP, 5, 2_000_000);

		assertEquals(7, tracker.setHold(OSRS, WHIP, 7));
		FlipTracker.Position hold = positions().get(0).hold ? positions().get(0) : positions().get(1);
		assertEquals(7, hold.quantity);
		assertEquals(5 * 1_000_000 + 2 * 2_000_000, hold.cost);

		assertEquals(4, tracker.setHold(OSRS, WHIP, 4));
		hold = positions().get(0).hold ? positions().get(0) : positions().get(1);
		assertEquals(4, hold.quantity);
		assertEquals(4 * 1_000_000, hold.cost);

		assertEquals("can't hold more than there is", 10, tracker.setHold(OSRS, WHIP, 50));
		assertEquals(0, tracker.setHold(OSRS, WHIP, 0));
		assertEquals(1, positions().size());
		assertEquals(15_000_000, positions().get(0).cost);
	}

	// ── Manual fixes ─────────────────────────────────────────────────────────

	@Test
	public void stockCanBeRemovedAndFlipsDeleted()
	{
		buy(WHIP, 5, 1_000_000);
		assertEquals(2, tracker.removeStock(OSRS, WHIP, false, 2));
		assertEquals(3, positions().get(0).quantity);
		assertEquals(3_000_000, positions().get(0).cost);
		assertEquals(0, tracker.removeStock(OSRS, WHIP, true, 2));
		assertEquals(3, tracker.removeStock(OSRS, WHIP, false, 99));
		assertTrue(positions().isEmpty());

		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_100_000);
		long id = flips().get(0).id;
		assertTrue(tracker.deleteFlip(id));
		assertFalse(tracker.deleteFlip(id));
		assertTrue(flips().isEmpty());
		assertTrue("deleting a flip doesn't bring the stock back", positions().isEmpty());
	}

	@Test
	public void aDeletedFlipCanBePutBackInItsPlace()
	{
		long account = tracker.currentAccount();
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_100_000);
		buy(BOND, 1, 5_000_000);
		sell(BOND, 1, 5_200_000);
		buy(ARCANE, 1, 20_000_000);
		sell(ARCANE, 1, 21_000_000);
		long middle = flips().get(1).id;

		FlipTracker.Removed taken = tracker.takeFlip(account, middle);
		assertEquals(1, taken.flips.size());
		assertEquals(2, flips().size());
		assertTrue(tracker.putBack(taken));
		assertEquals(3, flips().size());
		assertEquals("back between the other two", middle, flips().get(1).id);
		assertEquals(BOND, flips().get(1).itemId);
		assertFalse("already back", tracker.putBack(taken));
		assertEquals(3, flips().size());
		assertTrue("nothing left to take", tracker.takeFlip(account, -5).isEmpty());
	}

	@Test
	public void flipsDeletedTogetherCanBePutBack()
	{
		long account = tracker.currentAccount();
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_100_000);
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_050_000);
		java.util.Set<Long> ids = new java.util.HashSet<>();
		for (FlipTracker.Flip f : flips()) ids.add(f.id);

		List<FlipTracker.Removed> taken = tracker.takeFlips(java.util.Collections.singletonMap(account, ids));
		assertTrue(flips().isEmpty());
		for (FlipTracker.Removed r : taken) tracker.putBack(r);
		assertEquals(2, flips().size());
		assertTrue(flips().get(0).sellTime > flips().get(1).sellTime);
	}

	@Test
	public void removedStockCanBePutBackEvenAfterTradingOn()
	{
		long account = tracker.currentAccount();
		buy(WHIP, 2, 1_000_000);
		buy(WHIP, 3, 1_200_000);
		long firstLot = tracker.snapshot(OSRS).lots.get(0).id;

		// All of the first lot and one of the second
		FlipTracker.Removed taken = tracker.takeStock(account, OSRS, WHIP, false, 3);
		assertEquals(2, taken.lots.size());
		assertEquals(2, positions().get(0).quantity);
		// One more sells before Undo is pressed; that sale stands
		sell(WHIP, 1, 1_300_000);
		assertEquals(1, positions().get(0).quantity);

		assertTrue(tracker.putBack(taken));
		assertEquals(4, positions().get(0).quantity);
		assertEquals(2_000_000 + 1_200_000 + 1_200_000, positions().get(0).cost);
		List<FlipTracker.Lot> lots = tracker.snapshot(OSRS).lots;
		assertEquals("the whole lot is back first, as it was bought first", firstLot, lots.get(0).id);
		assertEquals(2, lots.get(0).quantity);
		assertEquals(2, lots.get(1).quantity);
	}

	@Test
	public void aRemovedLotCanBePutBack()
	{
		long account = tracker.currentAccount();
		buy(WHIP, 2, 1_400_000);
		long lot = tracker.snapshot(OSRS).lots.get(0).id;
		FlipTracker.Removed taken = tracker.takeLot(account, lot);
		assertTrue(tracker.snapshot(OSRS).lots.isEmpty());
		assertTrue(tracker.putBack(taken));
		assertEquals(lot, tracker.snapshot(OSRS).lots.get(0).id);
		assertEquals(2_800_000, tracker.snapshot(OSRS).lots.get(0).cost);
	}

	// ── Totals ───────────────────────────────────────────────────────────────

	@Test
	public void totalsCoverOnlyTheChosenPeriod()
	{
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_100_000);
		long between = clock + 500;
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 900_000);

		FlipTracker.Totals all = totalsSince(flips(), 0);
		assertEquals(2, all.flips);
		assertEquals(78_000 - 118_000, all.profit);
		assertEquals(22_000 + 18_000, all.tax);

		FlipTracker.Totals recent = totalsSince(flips(), between);
		assertEquals(1, recent.flips);
		assertEquals(-118_000, recent.profit);
	}

	// ── Persistence ──────────────────────────────────────────────────────────

	@Test
	public void theLedgerIsSavedPerAccountAndReloaded() throws Exception
	{
		buy(ARCANE, 3, 150_000_000);
		tracker.setHold(OSRS, ARCANE, 2);
		buy(WHIP, 1, 1_000_000);
		sell(WHIP, 1, 1_100_000);

		assertTrue(new File(tmp.getRoot(), "flips-42.json").exists());

		FlipTracker again = newTracker();
		assertFalse(again.snapshot(OSRS).loaded);
		again.ensureAccount(42);
		FlipTracker.Snapshot s = again.snapshot(OSRS);
		assertTrue(s.loaded);
		assertEquals(1, s.flips.size());
		assertEquals(78_000, s.flips.get(0).profit());
		List<FlipTracker.Position> positions = FlipTracker.positions(s.lots);
		assertEquals(2, positions.size());
		assertTrue(positions.get(0).hold);
		assertEquals(2, positions.get(0).quantity);

		// New trades after a reload get ids that don't clash with the saved ones.
		again.recordTrade(OSRS, false, WHIP, 1, 1_000_000, 99_000);
		List<FlipTracker.Flip> flips = again.snapshot(OSRS).flips;
		assertNotEquals(flips.get(0).id, flips.get(1).id);

		again.ensureAccount(7);
		assertTrue("another account starts empty", again.snapshot(OSRS).flips.isEmpty());
		again.ensureAccount(42);
		assertEquals(2, again.snapshot(OSRS).flips.size());
	}

	@Test
	public void theLedgerIsNamedForTheCharacterAndFollowsANameChange() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		tracker.setAccountName(42, "Woox");
		assertTrue(new File(tmp.getRoot(), "flips-Woox-42.json").exists());
		assertFalse("the old unnamed file is gone", new File(tmp.getRoot(), "flips-42.json").exists());

		tracker.setAccountName(42, "Woox Two");
		assertTrue(new File(tmp.getRoot(), "flips-Woox_Two-42.json").exists());
		assertFalse(new File(tmp.getRoot(), "flips-Woox-42.json").exists());

		FlipTracker again = newTracker();
		again.ensureAccount(42);
		assertEquals("Woox Two", again.accountName(42));
		assertEquals(1, again.snapshot(OSRS).lots.size());
	}

	@Test
	public void anUnreadableLedgerIsSetAsideNotOverwritten() throws Exception
	{
		File file = new File(tmp.getRoot(), "flips-9.json");
		Files.write(file.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));

		tracker.ensureAccount(9);
		assertTrue(tracker.snapshot(OSRS).flips.isEmpty());
		assertFalse(file.exists());
		assertEquals(1, tmp.getRoot().list((dir, name) -> name.startsWith("flips-9.json.bad-")).length);
	}

	private static final long DAY = TimeUnit.DAYS.toMillis(1);

	private File ledger(long account)
	{
		File[] found = tmp.getRoot().listFiles((dir, name) -> name.startsWith("flips-") && name.endsWith("-" + account + ".json"));
		assertNotNull(found);
		assertEquals(1, found.length);
		return found[0];
	}

	private String text(File f) throws Exception
	{
		return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
	}

	/** Make a file look saved at another time, as another client's save would be. */
	private static void touch(File f, long time) throws Exception
	{
		Files.setLastModifiedTime(f.toPath(), FileTime.fromMillis(time));
	}

	@Test
	public void aLedgerSavedByAnotherClientIsReadAgainNotWrittenOver() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		// The account then plays on another client, which saves
		FlipTracker other = newTracker();
		other.ensureAccount(42);
		other.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock += 1_000);
		touch(ledger(42), System.currentTimeMillis() - 60_000);

		// Back on this client: its copy is out of date, so it is read again
		tracker.ensureAccount(42);
		assertEquals(2, positions().size());
		buy(BOND, 1, 14_000_000);
		FlipTracker again = newTracker();
		again.ensureAccount(42);
		assertEquals("nothing lost on either client", 3, FlipTracker.positions(again.snapshot(OSRS).lots).size());
	}

	@Test
	public void aStaleLedgerIsNotSavedOverANewerOne() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		List<Runnable> queued = new ArrayList<>();
		FlipTracker slow = new FlipTracker(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), new Gson(), queued::add);
		slow.setClock(() -> clock);
		slow.ensureAccount(42);

		tracker.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock += 1_000);
		touch(ledger(42), System.currentTimeMillis() - 60_000);
		String newer = text(ledger(42));

		slow.recordTrade(OSRS, true, BOND, 1, 14_000_000, clock += 1_000);
		for (Runnable r : queued) r.run();
		assertEquals("the out of date copy isn't written over the newer file", newer, text(ledger(42)));
		assertFalse(slow.flush());

		// It is read again the next time the account is checked
		slow.ensureAccount(42);
		assertEquals(2, FlipTracker.positions(slow.snapshot(OSRS).lots).size());
	}

	@Test
	public void aLedgerThatCantBeReadIsNeverWrittenOverAndJoinsWhatWasRecordedOnceItCanBe() throws Exception
	{
		// A folder under the file's name can't be read, as a locked file can't
		File locked = new File(tmp.getRoot(), "flips-9.json");
		assertTrue(locked.mkdir());
		tracker.ensureAccount(9);
		buy(WHIP, 2, 1_000_000);
		sell(WHIP, 1, 1_100_000);
		assertEquals(1, flips().size());
		assertTrue("not written over or removed", locked.isDirectory());
		assertEquals(1, tmp.getRoot().list((dir, name) -> name.contains("-9.json")).length);

		// The file becomes readable again, holding the account's earlier trades
		assertTrue(locked.delete());
		FlipTracker earlier = newTracker();
		earlier.ensureAccount(9);
		earlier.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, 500);

		tracker.ensureAccount(9);
		assertEquals(2, positions().size());
		assertEquals(1, flips().size());
		FlipTracker again = newTracker();
		again.ensureAccount(9);
		assertEquals("saved together", 2, FlipTracker.positions(again.snapshot(OSRS).lots).size());
		assertEquals(1, again.snapshot(OSRS).flips.size());
	}

	@Test
	public void tradesOnAnAccountThatCantBeReadAreKeptWhenSwitchingAway() throws Exception
	{
		File locked = new File(tmp.getRoot(), "flips-9.json");
		assertTrue(locked.mkdir());
		tracker.ensureAccount(9);
		buy(WHIP, 2, 1_000_000);
		tracker.ensureAccount(42);
		assertTrue(locked.delete());
		tracker.ensureAccount(9);
		assertEquals(2, positions().get(0).quantity);
		assertTrue(new File(tmp.getRoot(), "flips-9.json").isFile());
	}

	@Test
	public void aFailedSaveIsTriedAgain() throws Exception
	{
		// The data folder can't be made while a file is in its place
		File blocker = new File(tmp.getRoot(), "data");
		Files.write(blocker.toPath(), new byte[0]);
		FlipTracker t = new FlipTracker(Filepath.Unchecked.getRooted(blocker.toPath()), new Gson(), Runnable::run);
		t.setClock(() -> clock);
		t.ensureAccount(42);
		t.recordTrade(OSRS, true, WHIP, 1, 1_000_000, clock += 1_000);
		assertFalse(t.flush());

		assertTrue(blocker.delete());
		t.expireStock();
		assertTrue(new File(blocker, "flips-42.json").isFile());
		assertTrue(t.flush());
	}

	@Test
	public void maybeLiveElsewhereIsAnotherClientsRecentSave() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		FlipTracker other = newTracker();
		other.ensureAccount(7);
		other.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock += 1_000);

		assertFalse("the account logged in here", tracker.maybeLiveElsewhere(42));
		assertTrue(tracker.maybeLiveElsewhere(7));
		assertFalse("no ledger", tracker.maybeLiveElsewhere(8));

		// Saved here last: nobody else has it open
		tracker.ensureAccount(7);
		tracker.ensureAccount(42);
		tracker.setHold(7, OSRS, ARCANE, 1);
		assertFalse(tracker.maybeLiveElsewhere(7));

		// Saved elsewhere, but long ago
		touch(ledger(7), System.currentTimeMillis() - FlipTracker.LIVE_MS - 60_000);
		assertFalse(tracker.maybeLiveElsewhere(7));
		touch(ledger(7), System.currentTimeMillis() - 60_000);
		assertTrue(tracker.maybeLiveElsewhere(7));
	}

	@Test
	public void historyRowsAfterANewLedgerStartedCountOnlyIfRecorded()
	{
		long now = System.currentTimeMillis();
		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Collections.singletonList(
				row(true, WHIP, 1, 1_400_000, now + 60_000)));
		assertEquals("a buy made elsewhere after the ledger started", 1, update.buys);
	}

	@Test
	public void aLedgerFromBeforeTheCountsTakesItsEarlierHistoryAsSeen() throws Exception
	{
		Files.write(new File(tmp.getRoot(), "flips-9.json").toPath(),
				"{\"version\":1,\"nextId\":1,\"trackingStart\":1000}".getBytes(StandardCharsets.UTF_8));
		tracker.ensureAccount(9);
		long now = System.currentTimeMillis();
		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(true, WHIP, 1, 1_400_000, now + 60_000),
				row(true, ARCANE, 1, 80_000_000, 5_000)));
		assertEquals("only the trade since the counts were kept", 1, update.buys);
		assertEquals(WHIP, positions().get(0).itemId);
	}

	@Test
	public void aClockSetForwardDoesNotExpireEverything()
	{
		buy(WHIP, 1, 1_000_000);
		clock += 60 * DAY;
		tracker.expireStock();
		tracker.ensureAccount(7);
		tracker.ensureAccount(42);
		assertEquals("the clock is more likely wrong", 1, positions().size());

		// A trade shows the clock is right after all
		buy(ARCANE, 1, 80_000_000);
		assertEquals(1, positions().size());
		assertEquals(ARCANE, positions().get(0).itemId);
	}

	@Test
	public void nothingIsRecordedBeforeAnAccountIsLoaded()
	{
		FlipTracker fresh = newTracker();
		fresh.recordTrade(OSRS, true, WHIP, 1, 1_000_000, 5_000);
		assertFalse(fresh.snapshot(OSRS).loaded);
		assertEquals(0, fresh.setHold(OSRS, WHIP, 1));
	}

	// ── Trade watcher ────────────────────────────────────────────────────────

	private static GrandExchangeOffer offer(GrandExchangeOfferState state, int itemId, int sold, long spent)
	{
		return (GrandExchangeOffer) Proxy.newProxyInstance(GrandExchangeOffer.class.getClassLoader(),
				new Class<?>[]{GrandExchangeOffer.class}, (proxy, method, args) ->
				{
					switch (method.getName())
					{
						case "getState":
							return state;
						case "getItemId":
							return itemId;
						case "getQuantitySold":
							return sold;
						case "getSpent":
							return spent;
						default:
							throw new UnsupportedOperationException(method.getName());
					}
				});
	}

	@Test
	public void aTradeIsReportedOnceWhenItIsCollected()
	{
		GeTradeWatcher w = new GeTradeWatcher();
		GrandExchangeOffer empty = offer(GrandExchangeOfferState.EMPTY, 0, 0, 0);

		assertNull(w.onOfferChanged(42, OSRS, 0, offer(GrandExchangeOfferState.BUYING, WHIP, 1, 1_000_000), false));
		assertNull(w.onOfferChanged(42, OSRS, 0, offer(GrandExchangeOfferState.BOUGHT, WHIP, 2, 2_000_000), false));
		// The login replay sends EMPTY and then the real state again: not a collection.
		assertNull(w.onOfferChanged(42, OSRS, 0, empty, true));
		assertNull(w.onOfferChanged(42, OSRS, 0, offer(GrandExchangeOfferState.BOUGHT, WHIP, 2, 2_000_000), true));

		GeHistoryEntry trade = w.onOfferChanged(42, OSRS, 0, empty, false);
		assertNotNull(trade);
		assertTrue(trade.buy);
		assertEquals(WHIP, trade.itemId);
		assertEquals(2, trade.quantity);
		assertEquals(2_000_000, trade.total);
		assertTrue(trade.timestamp > 0);
		assertNull("only once", w.onOfferChanged(42, OSRS, 0, empty, false));

		// A cancelled offer that sold part of its items is a trade; one that sold nothing isn't.
		w.onOfferChanged(42, OSRS, 1, offer(GrandExchangeOfferState.CANCELLED_SELL, WHIP, 1, 1_100_000), false);
		GeHistoryEntry sale = w.onOfferChanged(42, OSRS, 1, empty, false);
		assertFalse(sale.buy);
		w.onOfferChanged(42, OSRS, 2, offer(GrandExchangeOfferState.CANCELLED_BUY, WHIP, 0, 0), false);
		assertNull(w.onOfferChanged(42, OSRS, 2, empty, false));

		// Offers seen on one account are never reported for another.
		w.onOfferChanged(42, OSRS, 3, offer(GrandExchangeOfferState.SOLD, WHIP, 1, 1_100_000), false);
		assertNull(w.onOfferChanged(7, OSRS, 3, empty, false));
	}

	@Test
	public void durationsReadNaturally()
	{
		assertEquals("under 1m", ProfitPanel.formatDuration(20_000));
		assertEquals("12m", ProfitPanel.formatDuration(12 * 60_000L));
		assertEquals("3h 05m", ProfitPanel.formatDuration(185 * 60_000L));
		assertEquals("2d 4h", ProfitPanel.formatDuration(52 * 3_600_000L));
		assertEquals("1h", ProfitPanel.formatDuration(3_600_000L));
		assertEquals("30d", ProfitPanel.formatDuration(30 * 24 * 3_600_000L));
		assertEquals("+1.5M", ProfitPanel.signedGp(1_500_000));
		assertEquals("-950 gp", ProfitPanel.signedGp(-950));
		assertEquals("12,345", ProfitPanel.formatPrice(12_345));
		assertEquals("142.8K", ProfitPanel.formatPrice(142_800));
		assertEquals("950K", ProfitPanel.formatPrice(950_000));
		assertEquals("1.385M", ProfitPanel.formatPrice(1_385_000));
		assertEquals("160M", ProfitPanel.formatPrice(160_000_000));
		assertEquals("1.2B", ProfitPanel.formatPrice(1_200_000_000));
	}

	@Test
	public void breakEvenCoversTheTax()
	{
		// 2% tax: 1,000 needs 1,020 (1,020 - 20), and nothing under 50 gp is taxed
		assertEquals(1_020, ProfitPanel.breakEven(4151, 1_000));
		assertEquals(40, ProfitPanel.breakEven(4151, 40));
		// the tax stops at 5M an item
		assertEquals(505_000_000L, ProfitPanel.breakEven(4151, 500_000_000L));
		// bonds are exempt
		assertEquals(10_000_000L, ProfitPanel.breakEven(13190, 10_000_000L));
		assertEquals("+6.5%", ProfitPanel.percent(65, 1_000));
		assertEquals("-3.3%", ProfitPanel.percent(-33, 1_000));
	}

	@Test
	public void anItemsOwnPricesComeFromTheLedger()
	{
		buy(WHIP, 2, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		buy(WHIP, 1, 1_450_000);
		FlipTracker.ItemPrices p = tracker.itemPrices(OSRS, WHIP);
		assertEquals("the newest buy", 1_450_000, p.lastBuy);
		assertEquals(1_500_000, p.lastSell);
		assertEquals(2, p.held);
		assertEquals(Long.valueOf((1_400_000 + 1_450_000) / 2), p.avgCost());
		assertNull(tracker.itemPrices(OSRS, BOND).avgCost());
	}

	@Test
	public void deletingAnItemsFlipsLeavesTheOthers()
	{
		buy(WHIP, 2, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		sell(WHIP, 1, 1_510_000);
		buy(BOND, 1, 10_000_000);
		sell(BOND, 1, 10_500_000);
		FlipTracker.Snapshot s = tracker.snapshot(OSRS);
		java.util.Map<Long, java.util.Set<Long>> ids = new java.util.HashMap<>();
		for (FlipTracker.Flip f : s.flips)
		{
			if (f.itemId == WHIP) ids.computeIfAbsent(f.account, a -> new java.util.HashSet<>()).add(f.id);
		}
		assertEquals(2, tracker.takeFlips(ids).stream().mapToInt(r -> r.flips.size()).sum());
		s = tracker.snapshot(OSRS);
		assertEquals(1, s.flips.size());
		assertEquals(BOND, s.flips.get(0).itemId);
	}

	@Test
	public void wipingAnAccountClearsOnlyItsGameMode()
	{
		buy(WHIP, 2, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		long account = tracker.currentAccount();
		assertTrue(tracker.wipeAccount(account, OSRS));
		FlipTracker.Snapshot s = tracker.snapshot(OSRS);
		assertTrue(s.flips.isEmpty());
		assertTrue(s.lots.isEmpty());
		assertFalse("nothing left to wipe", tracker.wipeAccount(account, OSRS));
	}

	// ── Stock moved between accounts ─────────────────────────────────────────

	private static final int SWORD = 1305;
	private static final long A = 42, B = 43, C = 44;

	private int stockOn(long account)
	{
		int n = 0;
		for (FlipTracker.Position p : FlipTracker.positions(tracker.snapshot(OSRS, FlipTracker.ALL_ACCOUNTS).lots))
		{
			if (p.account == account && p.itemId == SWORD) n += p.quantity;
		}
		return n;
	}

	@Test
	public void swordsBoughtOnAltsAndSoldOnTheMainMakeOneFlip()
	{
		tracker.ensureAccount(B);
		buy(SWORD, 3, 100_000);
		tracker.ensureAccount(C);
		buy(SWORD, 3, 110_000);
		tracker.ensureAccount(A);
		buy(SWORD, 3, 120_000);

		sell(SWORD, 9, 150_000);
		assertEquals(1, flips().size());
		FlipTracker.Flip flip = flips().get(0);
		assertEquals(9, flip.quantity);
		assertEquals(3 * 100_000 + 3 * 110_000 + 3 * 120_000, flip.cost);
		assertTrue(flip.boughtOn.contains(B));
		assertTrue(flip.boughtOn.contains(C));
		assertEquals("nothing left on any account", 0, stockOn(A) + stockOn(B) + stockOn(C));

		// B takes the swords off its own stock when it next loads, and keeps no flip for them
		tracker.ensureAccount(B);
		assertTrue(tracker.snapshot(OSRS).lots.isEmpty());
		assertTrue(tracker.snapshot(OSRS).flips.isEmpty());
	}

	@Test
	public void theSellerUsesItsOwnStockThenTheOldestElsewhere()
	{
		tracker.ensureAccount(B);
		buy(SWORD, 3, 100_000);
		tracker.ensureAccount(C);
		buy(SWORD, 3, 110_000);
		tracker.ensureAccount(A);
		buy(SWORD, 3, 120_000);

		sell(SWORD, 5, 150_000);
		assertEquals(3 * 120_000 + 2 * 100_000, flips().get(0).cost);
		assertEquals(0, stockOn(A));
		assertEquals("B's are the oldest", 1, stockOn(B));
		assertEquals(3, stockOn(C));
	}

	@Test
	public void longTermHoldsElsewhereGoLast()
	{
		tracker.ensureAccount(B);
		buy(SWORD, 2, 100_000);
		tracker.setHold(OSRS, SWORD, 2);
		tracker.ensureAccount(C);
		buy(SWORD, 2, 110_000);
		tracker.ensureAccount(A);

		sell(SWORD, 3, 150_000);
		assertEquals("flipping stock, then the hold", 2, flips().size());
		assertEquals(1, stockOn(B));
		assertEquals(0, stockOn(C));
	}

	@Test
	public void anotherClientOpenOnTheAltDoesNotBringTheSwordsBack()
	{
		tracker.ensureAccount(B);
		buy(SWORD, 3, 100_000);
		tracker.flush();
		// B stays logged in on a second client
		FlipTracker alt = newTracker();
		alt.ensureAccount(B);

		tracker.ensureAccount(A);
		sell(SWORD, 3, 150_000);
		tracker.flush();
		assertEquals(3 * 100_000, flips().get(0).cost);

		// The alt's client picks the sale up on its next check and saves its own ledger
		alt.expireStock();
		alt.flush();
		assertTrue(alt.snapshot(OSRS).lots.isEmpty());
		tracker.ensureAccount(B);
		assertTrue(tracker.snapshot(OSRS).lots.isEmpty());
		// And A forgets the claim once B has taken it off, without B's swords coming back
		tracker.ensureAccount(A);
		assertEquals(0, stockOn(B));
	}

	@Test
	public void otherAccountsOldStockIsHiddenButOnlyTheirOwnClientLetsItGo() throws Exception
	{
		tracker.ensureAccount(B);
		buy(SWORD, 3, 100_000);
		tracker.ensureAccount(A);
		String saved = text(ledger(B));

		clock += 8 * DAY;
		tracker.expireStock();
		assertEquals("B's ledger is left for B to change", saved, text(ledger(B)));
		assertEquals("but its old stock isn't shown", 0, stockOn(B));

		// Nor sold from
		sell(SWORD, 1, 150_000);
		assertFalse(flips().get(0).matched());

		tracker.ensureAccount(B);
		assertTrue(tracker.snapshot(OSRS).lots.isEmpty());
	}

	@Test
	public void aSellerWhoseOwnStockJustExpiredDoesNotTakeAnotherAccounts()
	{
		tracker.ensureAccount(A);
		buy(SWORD, 2, 120_000);
		clock += 8 * DAY;
		tracker.ensureAccount(B);
		buy(SWORD, 2, 100_000);
		tracker.ensureAccount(A);

		sell(SWORD, 2, 150_000);
		assertFalse("A was selling its own swords", flips().get(0).matched());
		assertEquals(2, stockOn(B));

		// A week on, A's sales can use B's stock again
		clock += 3 * DAY;
		tracker.ensureAccount(B);
		buy(SWORD, 2, 100_000);
		tracker.ensureAccount(A);
		clock += 5 * DAY;
		sell(SWORD, 2, 150_000);
		assertTrue(flips().get(0).matched());
	}

	// ── Fixing a sale with no buy ────────────────────────────────────────────

	/** A sells 2 swords it had let go as too old, so the sale has no buy, while B holds {@code onB} bought before. */
	private FlipTracker.Flip saleWithNoBuyWhileBHolds(int onB)
	{
		tracker.ensureAccount(A);
		buy(SWORD, 2, 120_000);
		clock += 8 * DAY;
		tracker.ensureAccount(B);
		buy(SWORD, onB, 100_000);
		tracker.ensureAccount(A);
		sell(SWORD, 2, 150_000);
		FlipTracker.Flip sale = flips().get(0);
		assertFalse(sale.matched());
		return sale;
	}

	@Test
	public void aSaleWithNoBuyCanBeGivenWhatItCost()
	{
		sell(SWORD, 2, 150_000);
		FlipTracker.Flip sale = flips().get(0);
		assertFalse(sale.matched());

		assertTrue(tracker.setSaleCost(A, sale.id, 120_000));
		FlipTracker.Flip flip = flips().get(0);
		assertTrue(flip.matched());
		assertTrue(flip.costEntered);
		assertEquals(sale.id, flip.id);
		assertEquals(240_000, flip.cost);
		// 300K less 3K tax each, less 240K
		assertEquals(54_000, flip.profit());
		assertFalse("only once", tracker.setSaleCost(A, sale.id, 1));
	}

	@Test
	public void aSaleWithNoBuyListsTheStockOtherAccountsHoldAndCanBeMatchedToIt()
	{
		FlipTracker.Flip sale = saleWithNoBuyWhileBHolds(3);

		List<FlipTracker.StockHeld> held = tracker.stockFor(A, sale.id);
		assertEquals(1, held.size());
		assertEquals(B, held.get(0).account);
		assertEquals(3, held.get(0).quantity);
		assertEquals(300_000, held.get(0).cost);

		assertEquals(2, tracker.matchSaleTo(A, sale.id, B));
		assertEquals(1, flips().size());
		FlipTracker.Flip flip = flips().get(0);
		assertTrue(flip.matched());
		assertEquals("keeps its number", sale.id, flip.id);
		assertEquals(200_000, flip.cost);
		assertEquals(sale.revenue, flip.revenue);
		assertTrue(flip.boughtOn.contains(B));
		assertEquals(1, stockOn(B));

		// B takes them off its own stock when it next loads
		tracker.ensureAccount(B);
		assertEquals(1, tracker.snapshot(OSRS).lots.get(0).quantity);
	}

	@Test
	public void aSaleMatchedToLessStockThanItSoldLeavesTheRestToFix()
	{
		FlipTracker.Flip sale = saleWithNoBuyWhileBHolds(1);

		assertEquals(1, tracker.matchSaleTo(A, sale.id, B));
		List<FlipTracker.Flip> all = flips();
		assertEquals(2, all.size());
		FlipTracker.Flip matched = all.get(0).matched() ? all.get(0) : all.get(1);
		FlipTracker.Flip rest = matched == all.get(0) ? all.get(1) : all.get(0);
		assertEquals(1, matched.quantity);
		assertEquals(100_000, matched.cost);
		assertEquals(150_000, matched.revenue);
		assertEquals(3_000, matched.tax);
		assertFalse(rest.matched());
		assertEquals(sale.id, rest.id);
		assertEquals(1, rest.quantity);
		assertEquals(150_000, rest.revenue);
		assertEquals(3_000, rest.tax);
	}

	@Test
	public void stockBoughtAfterTheSaleIsNotOffered()
	{
		tracker.ensureAccount(A);
		sell(SWORD, 2, 150_000);
		long id = flips().get(0).id;
		tracker.ensureAccount(B);
		buy(SWORD, 2, 100_000);
		tracker.ensureAccount(A);

		assertTrue(tracker.stockFor(A, id).isEmpty());
		assertEquals(0, tracker.matchSaleTo(A, id, B));
		assertFalse(flips().get(0).matched());
	}

	@Test
	public void claimsOnAnAccountWhoseLedgerIsGoneAreLetGo() throws Exception
	{
		tracker.ensureAccount(B);
		buy(SWORD, 3, 100_000);
		tracker.ensureAccount(A);
		sell(SWORD, 3, 150_000);
		assertTrue(text(ledger(A)).contains("\"lotId\""));

		assertTrue(ledger(B).delete());
		tracker.ensureAccount(C);
		tracker.ensureAccount(A);
		assertFalse(text(ledger(A)).contains("\"lotId\""));
	}

	@Test
	public void aConfirmedFlipIsNeverRematched()
	{
		tracker.ensureAccount(A);
		buy(SWORD, 2, 120_000);
		sell(SWORD, 2, 150_000);
		tracker.ensureAccount(B);
		buy(SWORD, 2, 90_000);
		tracker.ensureAccount(A);
		assertEquals(2 * 120_000, flips().get(0).cost);
		assertNull(flips().get(0).boughtOn);
		assertEquals(2, stockOn(B));
	}

	// ── Offers recorded as they fill ─────────────────────────────────────────

	private static final int SCALES = 12934;

	private boolean offer(int slot, boolean buy, int itemId, int total, long price, int traded, boolean finished)
	{
		return tracker.recordOffer(OSRS, slot, buy, itemId, total, price, traded, traded * price, finished, clock += 1_000);
	}

	@Test
	public void stockTakenFromAnOfferStillBuyingCanBeSoldAndTracked()
	{
		// Buying 30k scales at 150, 15k in so far
		assertTrue(offer(0, true, SCALES, 30_000, 150, 15_000, false));
		assertEquals(15_000, positions().get(0).quantity);

		// Those 15k taken out and put up at 170, 5k sold
		assertTrue(offer(1, false, SCALES, 15_000, 170, 5_000, false));
		assertEquals(1, flips().size());
		assertEquals(5_000, flips().get(0).quantity);
		assertEquals(5_000 * 150L, flips().get(0).cost);

		// Later fills add to the same flip and the same stock rather than making new ones
		offer(1, false, SCALES, 15_000, 170, 9_000, false);
		offer(0, true, SCALES, 30_000, 150, 20_000, false);
		assertEquals(1, flips().size());
		FlipTracker.Flip flip = flips().get(0);
		assertEquals(9_000, flip.quantity);
		assertEquals(9_000 * 150L, flip.cost);
		assertEquals(9_000 * 170L, flip.revenue);
		assertEquals(9_000 * GeTax.perItem(SCALES, 170), flip.tax);
		assertEquals(1, positions().size());
		assertEquals(11_000, positions().get(0).quantity);
	}

	@Test
	public void anOfferSeenAgainAfterARestartIsNotCountedTwice()
	{
		offer(0, true, WHIP, 10, 2_000_000, 4, false);
		tracker = newTracker();
		tracker.ensureAccount(42);
		assertFalse(offer(0, true, WHIP, 10, 2_000_000, 4, false));
		assertTrue(offer(0, true, WHIP, 10, 2_000_000, 6, false));
		assertEquals(6, positions().get(0).quantity);
	}

	@Test
	public void aFinishedOfferIsNotTakenInAgainFromTheGeHistory()
	{
		offer(0, true, WHIP, 10, 2_000_000, 6, false);
		offer(0, true, WHIP, 10, 2_000_000, 10, true);
		tracker.clearSlot(OSRS, 0);
		assertEquals(0, tracker.reconcile(OSRS, java.util.Collections.singletonList(
				row(true, WHIP, 10, 20_000_000, clock))).buys);
		assertEquals(10, positions().get(0).quantity);
	}

	@Test
	public void aNewOfferInTheSlotStartsAfresh()
	{
		offer(0, true, WHIP, 2, 2_000_000, 2, true);
		// A smaller count than recorded can only be a new offer
		offer(0, true, WHIP, 2, 2_000_000, 1, false);
		assertEquals(3, positions().get(0).quantity);
		// So is a different price
		offer(0, true, WHIP, 2, 2_100_000, 1, false);
		assertEquals(4, positions().get(0).quantity);
	}

	private static GeHistoryEntry row(boolean buy, int itemId, int qty, long total, long time)
	{
		return new GeHistoryEntry(buy, itemId, qty, total, total / qty, time);
	}

	@Test
	public void historyFillsInTheCostOfAnUnmatchedSale()
	{
		sell(WHIP, 2, 1_500_000);
		long soldAt = flips().get(0).sellTime;
		assertFalse(flips().get(0).matched());

		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(false, WHIP, 2, 2_940_000, soldAt),
				row(true, WHIP, 2, 2_800_000, 500)));

		FlipTracker.Flip flip = flips().get(0);
		assertEquals(1, update.sales);
		assertEquals(0, update.buys);
		assertEquals(2_800_000, flip.cost);
		assertEquals(500, flip.buyTime);
		assertTrue(flip.fromHistory);
		assertTrue(positions().isEmpty());
	}

	@Test
	public void historyCoversWhatItCanOfASaleAndKeepsTheRestUnknown()
	{
		sell(WHIP, 3, 1_500_000);
		long soldAt = flips().get(0).sellTime;

		tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(false, WHIP, 3, 4_410_000, soldAt),
				row(true, WHIP, 1, 1_400_000, 500)));

		assertEquals(2, flips().size());
		long matched = flips().stream().filter(FlipTracker.Flip::matched).count();
		assertEquals(1, matched);
		assertEquals(4_500_000, flips().stream().mapToLong(f -> f.revenue).sum());
		assertTrue(flips().stream().filter(f -> !f.matched()).allMatch(f -> f.quantity == 2));
	}

	@Test
	public void unsoldHistoryBuysJoinTheHoldingsOnlyOnce()
	{
		List<GeHistoryEntry> history = java.util.Collections.singletonList(row(true, WHIP, 4, 5_600_000, 500));

		assertEquals(1, tracker.reconcile(OSRS, history).buys);
		assertEquals(0, tracker.reconcile(OSRS, history).buys);
		assertEquals(4, positions().get(0).quantity);

		tracker.removeStock(OSRS, WHIP, false, 4);
		tracker.reconcile(OSRS, history);
		assertTrue(positions().isEmpty());
	}

	@Test
	public void tradesAlreadyRecordedAreNotCountedAgain()
	{
		buy(WHIP, 1, 1_400_000);
		sell(WHIP, 1, 1_500_000);

		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(false, WHIP, 1, 1_470_000, 0),
				row(true, WHIP, 1, 1_400_000, 0)));

		assertFalse(update.any());
		assertEquals(1, flips().size());
		assertTrue(positions().isEmpty());
	}

	@Test
	public void aSaleMadeElsewhereIsAddedAfterTax()
	{
		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(false, WHIP, 1, 1_470_000, 0),
				row(true, WHIP, 1, 1_400_000, 500)));

		FlipTracker.Flip flip = flips().get(0);
		assertEquals(1, update.sales);
		assertEquals(70_000, flip.profit());
		assertEquals("the sale price is only known to within a gp", 30_000, flip.tax, 1);
		assertTrue(positions().isEmpty());
	}

	@Test
	public void aSaleMadeElsewhereOnlyCountsTheStockItCanBeMatchedTo()
	{
		buy(WHIP, 1, 1_400_000);

		tracker.reconcile(OSRS, java.util.Collections.singletonList(row(false, WHIP, 2, 2_940_000, 0)));

		FlipTracker.Flip flip = flips().get(0);
		assertEquals(1, flips().size());
		assertEquals(1, flip.quantity);
		assertEquals(70_000, flip.profit(), 1);
	}

	@Test
	public void horizonsFollowHowLongAFlipWasHeld()
	{
		assertEquals(DeskStats.Horizon.SCALP, DeskStats.Horizon.ofHeld(59 * 60_000L));
		assertEquals(DeskStats.Horizon.DAY, DeskStats.Horizon.ofHeld(3_600_000L));
		assertEquals(DeskStats.Horizon.SWING, DeskStats.Horizon.ofHeld(2 * 86_400_000L));
		assertEquals(DeskStats.Horizon.POSITION, DeskStats.Horizon.ofHeld(10 * 86_400_000L));
		assertEquals(DeskStats.Horizon.LONG, DeskStats.Horizon.ofHeld(40 * 86_400_000L));
	}

	@Test
	public void wikiPriceLineShowsWhatTheWikiHas()
	{
		assertEquals("Latest Wiki INB: 1,475,000 / INS: 1,385,000",
				FlippingMastermindsPlugin.wikiPriceLine(1_475_000L, 1_385_000L));
		assertEquals("Latest Wiki INB: 182", FlippingMastermindsPlugin.wikiPriceLine(182L, null));
		assertEquals("Latest Wiki INS: 180", FlippingMastermindsPlugin.wikiPriceLine(null, 180L));
		assertNull(FlippingMastermindsPlugin.wikiPriceLine(null, null));
	}

	@Test
	public void shortAmountsDropAZeroDecimal()
	{
		assertEquals("318K", ProfitPanel.gp(318_000));
		assertEquals("+3M", ProfitPanel.signedGp(3_000_000));
		assertEquals("-135K", ProfitPanel.signedGp(-135_000));
		assertEquals("181.5K", ProfitPanel.gp(181_500));
		assertEquals("10.5M", ProfitPanel.gp(10_500_000));
	}

	// ── Economies apart, and saving safely ───────────────────────────────────

	private static final Market LEAGUE = Market.of("RAGING_ECHOES_LEAGUE");

	@Test
	public void eachEconomysGeSlotsAreKeptApart()
	{
		// Slot 0 on a normal world and slot 0 on a Leagues world are different offers
		assertTrue(offer(0, true, WHIP, 10, 2_000_000, 4, false));
		assertTrue(tracker.recordOffer(LEAGUE, 0, true, ARCANE, 5, 1_000, 2, 2_000, false, clock += 1_000));
		assertFalse("already recorded", offer(0, true, WHIP, 10, 2_000_000, 4, false));
		assertTrue(offer(0, true, WHIP, 10, 2_000_000, 6, false));
		assertEquals(6, positions().get(0).quantity);
		assertEquals(2, tracker.snapshot(LEAGUE).lots.get(0).quantity);

		// A sale in the Leagues slot is that slot's alone
		assertTrue(tracker.recordOffer(LEAGUE, 1, false, ARCANE, 2, 1_500, 1, 1_500, false, clock += 1_000));
		assertNotNull(tracker.slotSale(LEAGUE, 1, ARCANE));
		assertNull(tracker.slotSale(OSRS, 1, ARCANE));

		// Clearing one leaves the other, and both are kept over a restart
		tracker.clearSlot(LEAGUE, 0);
		tracker = newTracker();
		tracker.ensureAccount(42);
		assertFalse(offer(0, true, WHIP, 10, 2_000_000, 6, false));
		assertTrue("a new offer in the cleared slot", tracker.recordOffer(LEAGUE, 0, true, ARCANE, 5, 1_000, 2, 2_000, false, clock += 1_000));
		assertFalse(tracker.recordOffer(LEAGUE, 1, false, ARCANE, 2, 1_500, 1, 1_500, false, clock += 1_000));
	}

	@Test
	public void slotProgressSavedBeforeEconomiesIsTheNormalWorlds() throws Exception
	{
		String old = "{\"version\":2,\"nextId\":2,\"lots\":[{\"id\":1,\"itemId\":4151,\"quantity\":4,\"bought\":4,\"cost\":8000000,\"time\":"
				+ clock + "}],\"slots\":{\"3\":{\"buy\":true,\"itemId\":4151,\"total\":10,\"price\":2000000,\"traded\":4,\"spent\":8000000,\"lotId\":1}}}";
		Files.write(new File(tmp.getRoot(), "flips-5.json").toPath(), old.getBytes(StandardCharsets.UTF_8));
		tracker.ensureAccount(5);
		assertFalse(tracker.recordOffer(OSRS, 3, true, WHIP, 10, 2_000_000, 4, 8_000_000, false, clock += 1_000));
		assertTrue(tracker.recordOffer(Market.HARDCORE, 3, true, WHIP, 10, 2_000_000, 4, 8_000_000, false, clock += 1_000));
		assertEquals(4, positions().get(0).quantity);
	}

	@Test
	public void anotherEconomyIsSavedByItsId() throws Exception
	{
		tracker.recordTrade(LEAGUE, true, WHIP, 1, 1_000, clock += 1_000);
		tracker.recordTrade(LEAGUE, false, WHIP, 1, 2_000, clock += 1_000);
		assertTrue(text(ledger(42)).contains("\"RAGING_ECHOES_LEAGUE\""));

		FlipTracker again = newTracker();
		again.ensureAccount(42);
		assertEquals(1, again.snapshot(LEAGUE).flips.size());
		assertSame(LEAGUE, again.snapshot(LEAGUE).flips.get(0).market());
		assertTrue(again.snapshot(OSRS).flips.isEmpty());
	}

	@Test
	public void anotherEconomysHistoryIsntTakenForANormalWorldTrade()
	{
		buy(WHIP, 1, 1_000_000);
		FlipTracker.HistoryUpdate update = tracker.reconcile(LEAGUE, java.util.Collections.singletonList(
				row(true, WHIP, 1, 1_000, clock + 1_000)));
		assertEquals(1, update.buys);
		assertTrue(tracker.snapshot(LEAGUE).historyRead);
		assertFalse("each economy's history is read apart", tracker.snapshot(OSRS).historyRead);
	}

	@Test
	public void theGeHistoryIsntTakenInWhileTheLedgerCantBeRead() throws Exception
	{
		File locked = new File(tmp.getRoot(), "flips-9.json");
		assertTrue(locked.mkdir());
		tracker.ensureAccount(9);
		List<GeHistoryEntry> history = java.util.Collections.singletonList(row(true, WHIP, 1, 1_000_000, clock + 1_000));
		assertEquals(0, tracker.reconcile(OSRS, history).buys);
		assertFalse(tracker.snapshot(OSRS).historyRead);

		assertTrue(locked.delete());
		tracker.ensureAccount(9);
		assertEquals(1, tracker.reconcile(OSRS, history).buys);
		assertEquals("taken in once", 1, positions().size());
		FlipTracker again = newTracker();
		again.ensureAccount(9);
		assertEquals(1, again.snapshot(OSRS).lots.size());
	}

	@Test
	public void aSaveElsewhereInTheSameMomentIsToldApartBySize() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		// Seen here at a time to the second, as a coarse file system keeps it
		long time = (System.currentTimeMillis() - 60_000) / 1_000 * 1_000;
		touch(ledger(42), time);
		tracker.ensureAccount(42);
		FlipTracker other = newTracker();
		other.ensureAccount(42);
		other.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock += 1_000);
		// A file system that keeps the time coarsely shows no change in it
		touch(ledger(42), time);

		tracker.ensureAccount(42);
		assertEquals("read again", 2, positions().size());
	}

	@Test
	public void aLedgerSavedElsewhereIsReadAgainWithoutWaitingForATrade() throws Exception
	{
		buy(WHIP, 1, 1_000_000);
		FlipTracker other = newTracker();
		other.ensureAccount(42);
		other.recordTrade(OSRS, true, ARCANE, 1, 80_000_000, clock += 1_000);
		touch(ledger(42), System.currentTimeMillis() - 60_000);

		tracker.expireStock();
		assertEquals(2, positions().size());
		// Its saves go through again
		buy(BOND, 1, 14_000_000);
		assertTrue(tracker.flush());
		FlipTracker again = newTracker();
		again.ensureAccount(42);
		assertEquals(3, FlipTracker.positions(again.snapshot(OSRS).lots).size());
	}

	@Test
	public void aFailedSaveOfAnAccountSwitchedAwayFromIsKept() throws Exception
	{
		File blocker = new File(tmp.getRoot(), "data");
		Files.write(blocker.toPath(), new byte[0]);
		FlipTracker t = new FlipTracker(Filepath.Unchecked.getRooted(blocker.toPath()), new Gson(), Runnable::run);
		t.setClock(() -> clock);
		t.ensureAccount(42);
		t.recordTrade(OSRS, true, WHIP, 1, 1_000_000, clock += 1_000);
		t.ensureAccount(7);
		assertEquals("still shown", 1, t.snapshot(OSRS, 42).lots.size());

		assertTrue(blocker.delete());
		t.expireStock();
		assertTrue(new File(blocker, "flips-42.json").isFile());
		t.ensureAccount(42);
		assertEquals(1, t.snapshot(OSRS).lots.size());
	}

	@Test
	public void aLedgerFromAnOlderVersionIsSavedOnceBroughtUpToDate() throws Exception
	{
		File file = new File(tmp.getRoot(), "flips-5.json");
		Files.write(file.toPath(), "{\"nextId\":1,\"lots\":[],\"flips\":[]}".getBytes(StandardCharsets.UTF_8));
		tracker.ensureAccount(5);
		assertTrue(text(ledger(5)).contains("\"version\":3"));
	}

	@Test
	public void currentAccountIsTheOneSwitchedTo()
	{
		assertEquals(-1, newTracker().currentAccount());
		assertEquals(42, tracker.currentAccount());
		tracker.ensureAccount(7);
		assertEquals(7, tracker.currentAccount());
	}

	/** Profit of the flips sold at or after {@code since}; flips with an unknown cost are left out. */
	private static FlipTracker.Totals totalsSince(List<FlipTracker.Flip> flips, long since)
	{
		FlipTracker.Totals t = new FlipTracker.Totals();
		for (FlipTracker.Flip f : flips)
		{
			if (f.matched() && f.sellTime >= since) t.add(f);
		}
		return t;
	}

	@Test
	public void aTradeLikeOneNoLongerListedIsStillNew()
	{
		buy(WHIP, 1, 1_400_000);
		sell(WHIP, 1, 1_500_000);
		tracker.reconcile(OSRS, java.util.Arrays.asList(row(false, WHIP, 1, 1_470_000, 0), row(true, WHIP, 1, 1_400_000, 0)));
		// Both have dropped off the history since
		tracker.reconcile(OSRS, java.util.Collections.singletonList(row(true, ARCANE, 1, 80_000_000, 0)));
		assertEquals(1, tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(true, WHIP, 1, 1_300_000, 0), row(true, ARCANE, 1, 80_000_000, 0))).buys);
		assertEquals(2, positions().size());
	}

	@Test
	public void hardcoreTradesAreCountedApartFromNormalOnes()
	{
		buy(WHIP, 1, 1_400_000);
		assertEquals(1, tracker.reconcile(Market.HARDCORE, java.util.Collections.singletonList(
				row(true, WHIP, 1, 1_300_000, 0))).buys);
	}

	@Test
	public void aFinishedOfferNotYetCollectedStaysCounted()
	{
		offer(0, true, WHIP, 10, 2_000_000, 10, true);
		tracker.reconcile(OSRS, java.util.Collections.emptyList());
		tracker.clearSlot(OSRS, 0);
		assertFalse(tracker.reconcile(OSRS, java.util.Collections.singletonList(row(true, WHIP, 10, 20_000_000, clock))).any());
		assertEquals(10, positions().get(0).quantity);
	}

	@Test
	public void anOfferFinishedOnAnotherDeviceOnlyAddsTheRest()
	{
		offer(0, true, WHIP, 100, 1_000_000, 50, false);
		tracker.clearSlot(OSRS, 0);
		List<GeHistoryEntry> bought = java.util.Collections.singletonList(row(true, WHIP, 100, 99_000_000, 0));
		assertEquals(1, tracker.reconcile(OSRS, bought).buys);
		assertEquals(100, positions().get(0).quantity);
		assertEquals(99_000_000, tracker.snapshot(OSRS).lots.stream().mapToLong(l -> l.cost).sum());
		assertFalse("only once", tracker.reconcile(OSRS, bought).any());

		// Sold the same way: 40 here, then the slot was used for something else
		offer(1, false, WHIP, 100, 1_100_000, 40, false);
		offer(1, true, ARCANE, 1, 80_000_000, 0, false);
		tracker.reconcile(OSRS, java.util.Arrays.asList(row(false, WHIP, 100, 107_800_000, 0), bought.get(0)));
		assertTrue(positions().isEmpty());
		assertEquals(100, flips().stream().mapToInt(f -> f.quantity).sum());
		assertEquals("the sale price is only known to within a gp each", 110_000_000, flips().stream().mapToLong(f -> f.revenue).sum(), 60d);
	}

	@Test
	public void anOfferCancelledOnAnotherDeviceAddsNothing()
	{
		offer(0, true, WHIP, 100, 1_000_000, 50, false);
		tracker.clearSlot(OSRS, 0);
		assertFalse(tracker.reconcile(OSRS, java.util.Collections.singletonList(row(true, WHIP, 50, 50_000_000, 0))).any());
		assertEquals(50, positions().get(0).quantity);
	}

	@Test
	public void aSaleCollectedLongAfterItSoldStillFindsItsBuy()
	{
		sell(WHIP, 2, 1_500_000);
		long soldAt = flips().get(0).sellTime;
		FlipTracker.HistoryUpdate update = tracker.reconcile(OSRS, java.util.Arrays.asList(
				row(false, WHIP, 2, 2_940_000, soldAt + 3_600_000), row(true, WHIP, 2, 2_800_000, 0)));
		assertEquals(1, update.sales);
		assertEquals(0, update.buys);
		assertEquals(2_800_000, flips().get(0).cost);
		assertTrue(positions().isEmpty());
	}

	@Test
	public void aSlowBuysWeekStartsAgainWithEachFill()
	{
		offer(0, true, WHIP, 10, 2_000_000, 1, false);
		clock += 6 * 24 * 3_600_000L;
		offer(0, true, WHIP, 10, 2_000_000, 10, true);
		clock += 2 * 24 * 3_600_000L;
		tracker.expireStock();
		assertEquals(10, positions().get(0).quantity);
		clock += 6 * 24 * 3_600_000L;
		tracker.expireStock();
		assertTrue(positions().isEmpty());
	}

	@Test
	public void aCollectedSaleIsKeptAfterTaxAsTheGameListsIt()
	{
		GeTradeWatcher w = new GeTradeWatcher();
		w.onOfferChanged(42, OSRS, 0, offer(GrandExchangeOfferState.SOLD, WHIP, 2, 2_000_000), false);
		GeHistoryEntry sale = w.onOfferChanged(42, OSRS, 0, offer(GrandExchangeOfferState.EMPTY, 0, 0, 0), false);
		assertEquals(1_960_000, sale.total);
		assertEquals(980_000, sale.each);
		assertEquals(40_000, sale.tax);
	}
}
