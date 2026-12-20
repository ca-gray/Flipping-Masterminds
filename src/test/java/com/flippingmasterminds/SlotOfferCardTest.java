package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class SlotOfferCardTest
{
	private static final int WHIP = 4151;

	private static SlotOffer offer(boolean buy, SlotOffer.Status status, long price, int traded, int total, Long cost)
	{
		return new SlotOffer(0, WHIP, buy, status, price, traded, total, 0, cost);
	}

	@Test
	public void theHeadlineSaysTheSideAndWhereItGot()
	{
		assertEquals("Buying at 1.45M", SlotOfferCard.headline(offer(true, SlotOffer.Status.OPEN, 1_450_000, 0, 10, null)));
		assertEquals("Sold at 1.45M", SlotOfferCard.headline(offer(false, SlotOffer.Status.DONE, 1_450_000, 10, 10, null)));
		assertEquals("Buy cancelled at 1.45M", SlotOfferCard.headline(offer(true, SlotOffer.Status.CANCELLED, 1_450_000, 3, 10, null)));
	}

	@Test
	public void aFoldedCardSaysTheOfferInOneLine()
	{
		String open = SlotOfferCard.summary(offer(true, SlotOffer.Status.OPEN, 1_460_000, 3, 10, null), 1_449_000, 1_500_000);
		assertEquals("Buying 1.46M · <font color='#33dd33'>Overcut 11K</font> · 3/10",
				open.replaceAll("#[0-9a-f]{6}", "#33dd33"));
		assertEquals("Sold 1.46M · Collect",
				SlotOfferCard.summary(offer(false, SlotOffer.Status.DONE, 1_460_000, 10, 10, null), 0, 0));
		assertEquals("Buy cancelled · 3/10",
				SlotOfferCard.summary(offer(true, SlotOffer.Status.CANCELLED, 1_460_000, 3, 10, null), 1_449_000, 0));
		assertTrue(SlotOfferCard.summary(offer(false, SlotOffer.Status.OPEN, 1_500_000, 0, 5, null), 0, 1_500_000)
				.contains(">At market<"));
	}

	@Test
	public void theProgressSaysHowManyOfHowMany()
	{
		assertEquals("3 / 10 bought", SlotOfferCard.progressText(offer(true, SlotOffer.Status.OPEN, 100, 3, 10, null)));
		assertEquals("All 1,000 sold, ready to collect", SlotOfferCard.progressText(offer(false, SlotOffer.Status.DONE, 100, 1000, 1000, null)));
		assertEquals("Cancelled at 3 / 10 sold", SlotOfferCard.progressText(offer(false, SlotOffer.Status.CANCELLED, 100, 3, 10, null)));
	}

	@Test
	public void theActivitySaysWhenItLastTradedOrWasPlaced()
	{
		assertEquals("Last traded 12m ago", SlotOfferCard.activityText(true, 12 * 60));
		assertEquals("Placed <1m ago, none traded", SlotOfferCard.activityText(false, 20));
	}

	@Test
	public void aBuyIsWorthWhatItWouldMakeSoldAtTheLatestInstaBuy()
	{
		// Bought at 1.40M, sold at 1.45M less 2% tax (29K): 21K
		assertEquals(Long.valueOf(21_000), SlotOfferCard.profitEach(offer(true, SlotOffer.Status.OPEN, 1_400_000, 0, 5, null), 1_450_000));
		assertNull("no insta-buy price", SlotOfferCard.profitEach(offer(true, SlotOffer.Status.OPEN, 1_400_000, 0, 5, null), 0));
	}

	@Test
	public void aSaleIsWorthItsPriceAfterTaxAgainstWhatTheStockCost()
	{
		assertEquals(Long.valueOf(21_000), SlotOfferCard.profitEach(offer(false, SlotOffer.Status.OPEN, 1_450_000, 0, 5, 1_400_000L), 0));
		assertNull("cost not known", SlotOfferCard.profitEach(offer(false, SlotOffer.Status.OPEN, 1_450_000, 0, 5, null), 1_500_000));
	}

	@Test
	public void offersAreTheSameOnlyWhenEverythingMatches()
	{
		SlotOffer a = offer(true, SlotOffer.Status.OPEN, 100, 3, 10, null);
		assertEquals(a, offer(true, SlotOffer.Status.OPEN, 100, 3, 10, null));
		assertNotEquals(a, offer(true, SlotOffer.Status.OPEN, 100, 4, 10, null));
		assertNotEquals(a, offer(true, SlotOffer.Status.DONE, 100, 3, 10, null));
	}
}
