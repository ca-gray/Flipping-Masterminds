package com.flippingmasterminds;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class OfferHelperTest
{
	private static final int WHIP = 4151;

	private static String labels(List<OfferHelper.Chip> chips)
	{
		StringBuilder sb = new StringBuilder();
		for (OfferHelper.Chip c : chips) sb.append(c.text()).append(" | ");
		return sb.toString();
	}

	@Test
	public void aBuyOffersTheInstaSellPriceFirst()
	{
		List<OfferHelper.Chip> chips = OfferHelper.priceChips(true, 2_421_000L, 2_390_000L, 2_385_000L, 2_430_000L, 2_450_000L);
		assertEquals("Insta-sell 2,390,000 | Insta-buy 2,421,000 | Last buy 2,385,000 | Last sell 2,430,000 | ", labels(chips));
	}

	@Test
	public void aSaleOffersTheInstaBuyPriceFirstAndTheBreakEven()
	{
		List<OfferHelper.Chip> chips = OfferHelper.priceChips(false, 2_421_000L, 2_390_000L, 0L, null, 2_450_000L);
		assertEquals("Insta-buy 2,421,000 | Insta-sell 2,390,000 | Break-even 2,450,000 | ", labels(chips));
	}

	@Test
	public void theBuyLimitLeftIsOfferedForBuysOnly()
	{
		assertEquals("Limit left 70 | ", labels(OfferHelper.quantityChips(true, 70)));
		assertTrue(OfferHelper.quantityChips(true, 0).isEmpty());
		assertTrue(OfferHelper.quantityChips(true, null).isEmpty());
		assertTrue(OfferHelper.quantityChips(false, 70).isEmpty());
	}

	@Test
	public void onlyNumberPromptsGetChips()
	{
		assertTrue(OfferHelper.isNumberPrompt(7));
		assertTrue(OfferHelper.isNumberPrompt(30));
		assertFalse(OfferHelper.isNumberPrompt(0));
	}

	@Test
	public void anIntPromptDropsChipsTooBigForIt()
	{
		List<OfferHelper.Chip> chips = OfferHelper.priceChips(true, 3_000_000_000L, 2_100_000_000L, null, null, null);
		assertEquals("Insta-sell 2,100,000,000 | ", labels(OfferHelper.forPrompt(chips, OfferHelper.PROMPT_INT)));
		assertEquals("Insta-sell 2,100,000,000 | Insta-buy 3,000,000,000 | ",
				labels(OfferHelper.forPrompt(chips, OfferHelper.PROMPT_LONG)));
	}
}
