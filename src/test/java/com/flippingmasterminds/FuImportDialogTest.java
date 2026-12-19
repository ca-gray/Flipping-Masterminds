package com.flippingmasterminds;

import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.IntFunction;

import static org.junit.Assert.*;

public class FuImportDialogTest
{
	private static final FuImportDialog.Target WOOX = FuImportDialog.Target.existing(11, "Woox", false);
	private static final FuImportDialog.Target ZEZIMA = FuImportDialog.Target.existing(22, "Zezima", false);

	private static FuImportDialog.Row row(int index, String name, FuImportDialog.Target target)
	{
		FuImport.Account account = new FuImport.Account(name, new ArrayList<>(), false);
		List<FuImportDialog.Target> choices = FuImportDialog.choices(Arrays.asList(WOOX, ZEZIMA), name);
		return new FuImportDialog.Row(index, account, choices, target);
	}

	@Test
	public void choicesOfferANewAccountUnlessOneIsWaiting()
	{
		List<FuImportDialog.Target> choices = FuImportDialog.choices(Arrays.asList(WOOX, ZEZIMA), "Lynx Titan");
		assertEquals(3, choices.size());
		assertTrue(choices.get(2).isNew());
		assertEquals("New: Lynx Titan", choices.get(2).toString());

		// A placeholder already made for the name is offered instead of another new one
		FuImportDialog.Target waiting = FuImportDialog.Target.existing(FlipTracker.placeholderHash("Lynx Titan"), "Lynx Titan", true);
		choices = FuImportDialog.choices(Arrays.asList(WOOX, waiting), "Lynx Titan");
		assertEquals(2, choices.size());
		assertEquals("Lynx Titan (not logged in yet)", choices.get(1).toString());
	}

	@Test
	public void defaultIsTheNamedAccountElseNew()
	{
		List<FuImportDialog.Target> choices = FuImportDialog.choices(Arrays.asList(WOOX, ZEZIMA), "Zezima");
		assertSame(ZEZIMA, FuImportDialog.defaultTarget(choices, 22L, "Zezima"));
		assertTrue(FuImportDialog.defaultTarget(choices, null, "Zezima").isNew());
		// A hash not offered falls back to new
		assertTrue(FuImportDialog.defaultTarget(choices, 99L, "Zezima").isNew());
	}

	@Test
	public void rowsIntoTheSameAccountAndModeAreGrouped()
	{
		FuImportDialog.Row a = row(0, "Woox", WOOX);
		FuImportDialog.Row b = row(1, "Zezima", WOOX);
		FuImportDialog.Row c = row(2, "Zezima", ZEZIMA);
		FuImportDialog.Row d = row(3, "Woox", WOOX);
		d.hardcore = true;
		List<FuImportDialog.Group> groups = FuImportDialog.groups(Arrays.asList(a, b, c, d));
		assertEquals(3, groups.size());
		assertEquals(Arrays.asList(a, b), groups.get(0).rows);
		assertEquals("Woox and Zezima", groups.get(0).names());
		assertEquals(Market.OSRS, groups.get(0).market);
		assertEquals(Collections.singletonList(c), groups.get(1).rows);
		assertEquals(Market.HARDCORE, groups.get(2).market);

		// Unticked rows are left out
		b.include = false;
		groups = FuImportDialog.groups(Arrays.asList(a, b, c, d));
		assertEquals(Collections.singletonList(a), groups.get(0).rows);
	}

	@Test
	public void newAccountsForTheSameNameAreOne()
	{
		FuImportDialog.Row a = row(0, "Woox", FuImportDialog.Target.fresh("Woox"));
		FuImportDialog.Row b = row(1, "woox", FuImportDialog.Target.fresh("woox"));
		assertEquals(1, FuImportDialog.groups(Arrays.asList(a, b)).size());
	}

	@Test
	public void keyChangesWithEveryOptionThatChangesTheReplay()
	{
		FuImportDialog.Row a = row(0, "Woox", WOOX);
		FuImportDialog.Row b = row(1, "Zezima", ZEZIMA);
		List<FuImportDialog.Row> rows = Arrays.asList(a, b);
		List<Object> before = FuImportDialog.groups(rows).get(0).key();
		assertEquals(before, FuImportDialog.groups(rows).get(0).key());

		a.hardcore = true;
		assertNotEquals(before, FuImportDialog.groups(rows).get(0).key());
		a.hardcore = false;

		// Another file joining changes it too
		b.target = WOOX;
		assertNotEquals(before, FuImportDialog.groups(rows).get(0).key());
	}

	@Test
	public void groupFilesAreJoinedWithPlus()
	{
		FuImportDialog.Row a = row(0, "Woox", WOOX);
		FuImportDialog.Row b = row(1, "Zezima", WOOX);
		assertEquals("Woox + Zezima", FuImportDialog.groups(Arrays.asList(a, b)).get(0).files());
		assertEquals("Woox", FuImportDialog.groups(Collections.singletonList(a)).get(0).files());
		assertEquals("", FuStockList.characters(Collections.emptyList()));
	}

	@Test
	public void unsoldColumnText()
	{
		assertEquals("None", FuImportDialog.unsoldText(0, 0));
		assertEquals("1 item (500)", FuImportDialog.unsoldText(1, 500));
		assertEquals("12 items (4.5M)", FuImportDialog.unsoldText(12, 4_500_000));
	}

	@Test
	public void itemNamesFallBackToTheId()
	{
		IntFunction<String> names = id -> id == 4151 ? "Abyssal whip" : id == 2 ? " " : null;
		assertEquals("Abyssal whip", FuStockList.itemName(names, 4151));
		assertEquals("Item 1234", FuStockList.itemName(names, 1234));
		assertEquals("Item 2", FuStockList.itemName(names, 2));
		assertEquals("Item 7", FuStockList.itemName(null, 7));
	}

	@Test
	public void heldBoxAcceptsZeroToUnsold()
	{
		assertEquals(0, FuStockList.parseHeld("", 10));
		assertEquals(0, FuStockList.parseHeld("   ", 10));
		assertEquals(0, FuStockList.parseHeld(null, 10));
		assertEquals(0, FuStockList.parseHeld("0", 10));
		assertEquals(7, FuStockList.parseHeld(" 7 ", 10));
		assertEquals(10, FuStockList.parseHeld("10", 10));
		assertEquals(1500, FuStockList.parseHeld("1,500", 2000));
		assertEquals(-1, FuStockList.parseHeld("11", 10));
		assertEquals(-1, FuStockList.parseHeld("-1", 10));
		assertEquals(-1, FuStockList.parseHeld("1.5", 10));
		assertEquals(-1, FuStockList.parseHeld("abc", 10));
		assertEquals(-1, FuStockList.parseHeld("5k", 10000));
		assertEquals(-1, FuStockList.parseHeld("99999999999999999999", Integer.MAX_VALUE));
	}

	private static FuStockList.Item item(String character, String name, int unsold, long cost, long oldest, long newest)
	{
		return new FuStockList.Item(character, name.length(), name, unsold, cost, oldest, newest);
	}

	@Test
	public void stockListSearchesAndSorts()
	{
		FuStockList.Item whip = item("Woox", "Abyssal whip", 2, 3_000_000, 300, 400);
		FuStockList.Item bones = item("Woox + Zezima", "Dragon bones", 5000, 12_000_000, 100, 900);
		FuStockList.Item rune = item("Zezima", "Rune platebody", 10, 380_000, 500, 500);
		FuStockList.Item tent = item("Zezima", "Abyssal tentacle", 1, 900_000, 200, 200);
		List<FuStockList.Item> all = Arrays.asList(whip, bones, rune, tent);

		assertEquals(Arrays.asList(bones, whip, tent, rune), FuStockList.visible(all, "", FuStockList.Sort.VALUE));
		assertEquals(Arrays.asList(bones, rune, whip, tent), FuStockList.visible(all, null, FuStockList.Sort.QUANTITY));
		assertEquals(Arrays.asList(tent, whip, bones, rune), FuStockList.visible(all, "", FuStockList.Sort.NAME));
		assertEquals(Arrays.asList(bones, tent, whip, rune), FuStockList.visible(all, "", FuStockList.Sort.OLDEST));
		assertEquals(Arrays.asList(bones, rune, whip, tent), FuStockList.visible(all, "", FuStockList.Sort.NEWEST));

		// Any case, anywhere in the name
		assertEquals(Arrays.asList(tent, whip), FuStockList.visible(all, " ABYSSAL ", FuStockList.Sort.NAME));
		assertEquals(Collections.singletonList(rune), FuStockList.visible(all, "plate", FuStockList.Sort.VALUE));
		assertTrue(FuStockList.visible(all, "twisted bow", FuStockList.Sort.VALUE).isEmpty());

		// The numbers stay with the items through searching and sorting
		whip.held = 2;
		FuStockList.visible(all, "bones", FuStockList.Sort.NAME);
		assertEquals(2, FuStockList.visible(all, "whip", FuStockList.Sort.NEWEST).get(0).held);
		assertEquals(1, FuStockList.heldItems(all));
	}

	@Test
	public void averageCostEach()
	{
		assertEquals(1_500_000, item("Woox", "Abyssal whip", 2, 3_000_000, 0, 0).each());
		assertEquals(33, item("Woox", "Feather", 3, 100, 0, 0).each());
		assertEquals(0, item("Woox", "Feather", 0, 0, 0, 0).each());
	}

	@Test
	public void boughtShowsOneDateOrARange()
	{
		ZoneId utc = ZoneOffset.UTC;
		long day = 86_400_000L;
		long mar3 = LocalDate.of(2026, 3, 3).atStartOfDay(utc).toInstant().toEpochMilli();
		assertEquals("3 Mar 2026", FuStockList.bought(mar3, mar3 + 3_600_000, utc));
		assertEquals("3 Mar 2026 \u2013 5 Mar 2026", FuStockList.bought(mar3, mar3 + 2 * day, utc));
		assertEquals("3 Mar 2026", FuStockList.bought(0, mar3, utc));
		assertEquals("Unknown", FuStockList.bought(0, 0, utc));
	}

	@Test
	public void namesAndEscaping()
	{
		assertEquals("", FuImportDialog.joinNames(Collections.emptyList()));
		assertEquals("Woox", FuImportDialog.joinNames(Collections.singletonList("Woox")));
		assertEquals("Woox, Zezima and Lynx Titan", FuImportDialog.joinNames(Arrays.asList("Woox", "Zezima", "Lynx Titan")));
		assertEquals("a &lt;b&gt; &amp; c", FuImportDialog.escape("a <b> & c"));
	}
}
