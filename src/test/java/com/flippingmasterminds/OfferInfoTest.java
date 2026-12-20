package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class OfferInfoTest
{
	private static final int OURG_BONES = 22124;
	private static final String WIKI = "Latest Wiki INB: 55,000 / INS: 54,500";

	@Test
	public void aSaleShowsItsTaxBreakEvenAndProfit()
	{
		// 30 bones at 54,982 that cost 41,700 each
		OfferInfo info = OfferInfo.sale(WIKI, OURG_BONES, 54_982, 30, 41_700L, null, "Profit");
		assertEquals("Tax: 32,970 (1,099 each)", info.tax);
		assertEquals("Break-even at your cost: 42,551", info.breakEven);
		assertEquals("Profit: <col=00ff00>+365,490</col> (+12,183 each)", info.profit);
		assertEquals(WIKI + "<br>" + info.breakEven + "<br>" + info.tax + "<br>" + info.profit, info.text(4));
	}

	@Test
	public void withoutTheCostOnlyTheTaxShows()
	{
		OfferInfo info = OfferInfo.sale(WIKI, OURG_BONES, 54_982, 30, null, null, "Profit");
		assertNull(info.breakEven);
		assertNull(info.profit);
		assertEquals(WIKI + "<br>Tax: 32,970 (1,099 each)", info.text(4));
	}

	@Test
	public void aRecordedProfitIsUsedAsItIs()
	{
		OfferInfo info = OfferInfo.sale(null, OURG_BONES, 54_982, 10, 41_700L, -5_000L, "Profit");
		assertEquals("Tax: 10,990 (1,099 each)", info.tax);
		assertEquals("Profit: <col=ff3030>-5,000</col> (-500 each)", info.profit);
	}

	@Test
	public void anOfferStillSellingShowsItsProfitIfSold()
	{
		// 10 sold at 55,000 (1,100 tax each), 20 left at 54,982 (1,099 each)
		long tax = 1_100L * 10 + 1_099L * 20;
		OfferInfo info = OfferInfo.saleTotals(null, OURG_BONES, 30, tax, 41_700L, 365_670L, "Profit if sold");
		assertEquals("Tax: 32,980 (1,099 each)", info.tax);
		assertEquals("Profit if sold: <col=00ff00>+365,670</col> (+12,189 each)", info.profit);
	}

	@Test
	public void aBuyIsJudgedAtTheInstaBuyPrice()
	{
		OfferInfo info = OfferInfo.buy(WIKI, OURG_BONES, 41_700, 30, 54_982L, null);
		assertEquals("Break-even at offer price: 42,551", info.breakEven);
		assertEquals("Tax at INB: 32,970 (1,099 each)", info.tax);
		assertEquals("Profit at INB: <col=00ff00>+365,490</col> (+12,183 each)", info.profit);
	}

	@Test
	public void theBuySetupShowsTheLimitInPlaceOfTheTax()
	{
		String limit = OfferInfo.limitLine(70, 30, 2 * 3_600_000L + 13 * 60_000L);
		assertEquals("Limit: 40/70 left, resets 2h 13m", limit);
		OfferInfo info = OfferInfo.buy(WIKI, OURG_BONES, 41_700, 30, 54_982L, limit);
		assertNull(info.tax);
		assertEquals(WIKI + "<br>" + info.breakEven + "<br>" + limit + "<br>" + info.profit, info.text(4));
	}

	@Test
	public void anUntouchedLimitHasNoTimer()
	{
		assertEquals("Limit: 70/70 left", OfferInfo.limitLine(70, 0, 0));
		assertNull(OfferInfo.limitLine(0, 0, 0));
	}

	@Test
	public void untaxedItemsSaySo()
	{
		assertEquals("Tax: none on this item", OfferInfo.sale(null, 13190, 10_000_000, 1, null, null, "Profit").tax);
	}

	@Test
	public void whenTheBoxIsShortTheBreakEvenThenTheWikiLineGo()
	{
		OfferInfo info = OfferInfo.sale(WIKI, OURG_BONES, 54_982, 30, 41_700L, null, "Profit");
		assertEquals(WIKI + "<br>" + info.tax + "<br>" + info.profit, info.text(3));
		assertEquals(info.tax + "<br>" + info.profit, info.text(2));
	}
}
