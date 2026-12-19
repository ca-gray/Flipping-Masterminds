package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class MarketMarginTest
{
	private static final int WHIP = 4151;
	private static final int BOND = 13190;
	private static final long NOW = 1_000_000;

	@Test
	public void marginIsTheSalePriceLessTaxAndTheBuyPrice()
	{
		// 2% of 1.5M is 30K
		assertEquals(1_500_000 - 30_000 - 1_450_000, GeTax.margin(WHIP, 1_450_000, 1_500_000));
		assertEquals("cheap items pay no tax", 9, GeTax.margin(WHIP, 40, 49));
		assertEquals("bonds pay no tax", 200_000, GeTax.margin(BOND, 14_000_000, 14_200_000));
		assertTrue("a margin the tax eats is a loss", GeTax.margin(WHIP, 1_000_000, 1_010_000) < 0);
	}

	@Test
	public void marginNeedsBothPricesTradedRecently()
	{
		long recent = NOW - 60;
		long stale = NOW - FlippingMastermindsPanel.MARGIN_MAX_AGE_S - 1;

		// 1,530,000 less 30,600 tax less 1,480,000
		assertEquals(Long.valueOf(19_400),FlippingMastermindsPanel.marginOf(WHIP, 1_480_000, 1_530_000, recent, recent, NOW));
		assertNull(FlippingMastermindsPanel.marginOf(WHIP, 1_480_000, 1_530_000, stale, recent, NOW));
		assertNull(FlippingMastermindsPanel.marginOf(WHIP, 1_480_000, 1_530_000, recent, stale, NOW));
		assertNull("no buy price", FlippingMastermindsPanel.marginOf(WHIP, 0, 1_530_000, recent, recent, NOW));
		assertNotNull("unknown times count as recent",
				FlippingMastermindsPanel.marginOf(WHIP, 1_480_000, 1_530_000, null, null, NOW));
	}
}
