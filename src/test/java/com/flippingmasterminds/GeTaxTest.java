package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class GeTaxTest
{
	private static final int WHIP = 4151;
	private static final int BOND = 13190;
	private static final int LOBSTER = 379;
	private static final int GLASSBLOWING_PIPE = 1785;

	@Test
	public void noTaxBeforeItBegan()
	{
		assertEquals(0, GeTax.perItem(WHIP, 1_500_000, GeTax.TAX_START - 1));
		assertEquals(0, GeTax.perItem(WHIP, 1_500_000, 1_600_000_000_000L));
	}

	@Test
	public void onePercentCappedAt5mUntilTheRise()
	{
		long t = GeTax.TAX_START;
		assertEquals(15_000, GeTax.perItem(WHIP, 1_500_000, t));
		assertEquals(15_000, GeTax.perItem(WHIP, 1_500_000, GeTax.TWO_PERCENT_START - 1));
		// Under 100 gp paid nothing
		assertEquals(0, GeTax.perItem(WHIP, 99, t));
		assertEquals(1, GeTax.perItem(WHIP, 100, t));
		assertEquals(4_999_999, GeTax.perItem(WHIP, 499_999_999, t));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 500_000_000, t));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 2_000_000_000, t));
	}

	@Test
	public void twoPercentCappedAt5mFromTheRise()
	{
		long t = GeTax.TWO_PERCENT_START;
		assertEquals(30_000, GeTax.perItem(WHIP, 1_500_000, t));
		assertEquals(0, GeTax.perItem(WHIP, 49, t));
		assertEquals(1, GeTax.perItem(WHIP, 50, t));
		assertEquals(4_999_999, GeTax.perItem(WHIP, 249_999_999, t));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 250_000_000, t));
		assertEquals(5_000_000, GeTax.perItem(WHIP, 1_000_000_000, t));
	}

	@Test
	public void exemptItemsByEra()
	{
		long onePercent = GeTax.TAX_START + 1;
		long twoPercent = GeTax.TWO_PERCENT_START;
		// Bonds always
		assertEquals(0, GeTax.perItem(BOND, 10_000_000, onePercent));
		assertEquals(0, GeTax.perItem(BOND, 10_000_000, twoPercent));
		// Food and the like only since the rise
		assertEquals(2, GeTax.perItem(LOBSTER, 200, onePercent));
		assertEquals(0, GeTax.perItem(LOBSTER, 200, twoPercent));
		assertEquals(10, GeTax.perItem(GLASSBLOWING_PIPE, 1_000, onePercent));
		assertEquals(0, GeTax.perItem(GLASSBLOWING_PIPE, 1_000, twoPercent));
	}

	@Test
	public void unknownOrRecentTimesUseTodaysRate()
	{
		assertEquals(GeTax.perItem(WHIP, 1_500_000), GeTax.perItem(WHIP, 1_500_000, 0));
		assertEquals(GeTax.perItem(WHIP, 1_500_000), GeTax.perItem(WHIP, 1_500_000, System.currentTimeMillis()));
		assertEquals(30_000, GeTax.perItem(WHIP, 1_500_000));
	}
}
