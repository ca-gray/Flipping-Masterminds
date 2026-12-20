package com.flippingmasterminds;

import org.junit.Test;

import java.awt.Color;

import static org.junit.Assert.*;

public class GrandExchangeOverlayTest
{
	@Test
	public void theWordSaysWhetherThePriceIsOverOrUnderTheMarket()
	{
		assertEquals("Overcut by 1.2M", GrandExchangeOverlay.marginText(11_200_000, 10_000_000));
		assertEquals("Undercut by 1.2M", GrandExchangeOverlay.marginText(10_000_000, 11_200_000));
		assertEquals("Undercut by 5", GrandExchangeOverlay.marginText(95, 100));
		assertEquals("Overcut by 12,345", GrandExchangeOverlay.marginText(112_345, 100_000));
		assertEquals("At market", GrandExchangeOverlay.marginText(500, 500));
	}

	@Test
	public void theColourSaysWhetherThatIsGoodForTheSide()
	{
		Color buyOver = GrandExchangeOverlay.marginColor(true, 110, 100);
		Color buyUnder = GrandExchangeOverlay.marginColor(true, 90, 100);
		Color sellUnder = GrandExchangeOverlay.marginColor(false, 90, 100);
		Color sellOver = GrandExchangeOverlay.marginColor(false, 110, 100);
		assertEquals("a buy over the market is ahead", buyOver, sellUnder);
		assertEquals("a buy under the market is behind", buyUnder, sellOver);
		assertNotEquals(buyOver, buyUnder);
		Color level = GrandExchangeOverlay.marginColor(true, 100, 100);
		assertNotEquals(level, buyOver);
		assertNotEquals(level, buyUnder);
		assertEquals(level, GrandExchangeOverlay.marginColor(false, 100, 100));
	}
}
