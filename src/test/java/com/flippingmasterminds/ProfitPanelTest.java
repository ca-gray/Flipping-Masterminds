package com.flippingmasterminds;

import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.*;

public class ProfitPanelTest
{
	@Test
	public void namesFromTheGameMatchWhatIsTyped()
	{
		// The game puts non-breaking spaces in names
		assertEquals("Woox Zezima", ProfitPanel.cleanName("Woox\u00A0Zezima"));
		assertEquals("Woox Zezima", ProfitPanel.cleanName("  Woox \u00A0\t Zezima "));
		assertTrue(ProfitPanel.namesMatch("woox zezima", "Woox\u00A0Zezima"));
		assertTrue(ProfitPanel.namesMatch(" WOOX  ZEZIMA ", "Woox\u00A0Zezima"));
		assertFalse(ProfitPanel.namesMatch("WooxZezima", "Woox\u00A0Zezima"));
		assertFalse(ProfitPanel.namesMatch("Woox", "Woox\u00A0Zezima"));
	}

	@Test
	public void noNameIsEmpty()
	{
		assertEquals("", ProfitPanel.cleanName(null));
		assertEquals("", ProfitPanel.cleanName("\u00A0 "));
		assertTrue(ProfitPanel.namesMatch("wipe", "WIPE"));
	}

	@Test
	public void aRangeEndingTodayMovesOnWithTheDays()
	{
		LocalDate monday = LocalDate.of(2026, 12, 7);
		LocalDate wednesday = monday.plusDays(2);
		assertEquals(wednesday, ProfitPanel.rolledEnd(monday, true, wednesday));
		// One set to end on an earlier day stays where it was put
		assertEquals(monday, ProfitPanel.rolledEnd(monday, false, wednesday));
		assertEquals(wednesday, ProfitPanel.rolledEnd(wednesday, true, wednesday));
		assertNull(ProfitPanel.rolledEnd(null, true, wednesday));
	}

	@Test
	public void withNoExecutorTheWorkIsDoneInPlace()
	{
		List<String> got = new ArrayList<>();
		ProfitPanel.offEdt(null, () -> "read", got::add);
		assertEquals(1, got.size());
		assertEquals("read", got.get(0));
	}

	@Test
	public void anExecutorShuttingDownStillGetsTheWorkDone()
	{
		List<Integer> got = new ArrayList<>();
		ProfitPanel.offEdt(task ->
		{
			throw new RejectedExecutionException();
		}, () -> 7, got::add);
		assertEquals(1, got.size());
		assertEquals(7, (int) got.get(0));
	}

	@Test
	public void workThatFailsStillSaysItIsDone()
	{
		List<String> got = new ArrayList<>();
		ProfitPanel.<String>offEdt(null, () ->
		{
			throw new IllegalStateException("disk gone");
		}, got::add);
		assertEquals(1, got.size());
		assertNull(got.get(0));
	}

	@Test
	public void workThatFailsOnTheExecutorStillSaysItIsDone() throws Exception
	{
		List<String> got = new ArrayList<>();
		ProfitPanel.<String>offEdt(Runnable::run, () ->
		{
			throw new IllegalStateException("disk gone");
		}, got::add);
		// done is handed to the Swing thread: wait for it to get there
		javax.swing.SwingUtilities.invokeAndWait(() -> {});
		assertEquals(1, got.size());
		assertNull(got.get(0));
	}

	@Test
	public void marketsAreNamedForWhereTheTradesWereMade()
	{
		assertEquals("on normal worlds", ProfitPanel.onMarket(Market.OSRS));
		assertEquals("on Hardcore worlds", ProfitPanel.onMarket(Market.HARDCORE));
		assertEquals("on Raging Echoes League", ProfitPanel.onMarket(Market.of("RAGING_ECHOES_LEAGUE")));
	}

	@Test
	public void amountsInTheLinkWindowKeepTheirDecimalComma()
	{
		assertEquals(5_000, LinkWindow.parseAmount("5,000"));
		assertEquals(1_500_000, LinkWindow.parseAmount("1.5m"));
		// Not 15m: a misplaced comma isn't a thousands one, so it isn't read at all
		assertEquals(-1, LinkWindow.parseAmount("1,5m"));
	}
}
