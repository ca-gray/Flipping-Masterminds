package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class ProfitThemeTest
{
	@Test
	public void everyoneStartsWithBrown()
	{
		assertTrue(ProfitTheme.DEFAULT.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.PENNIES));
		assertTrue(ProfitTheme.BROWN.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.PENNIES));
		assertFalse(ProfitTheme.BLUE.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.PENNIES));
	}

	@Test
	public void eitherLadderUnlocksAColourAndEveryOneBelowIt()
	{
		// Elite from one big flip, with little logged in total
		assertTrue(ProfitTheme.BLUE.unlockedBy(Ranks.Play.ELITE, Ranks.Total.PENNIES));
		assertTrue(ProfitTheme.ORANGE.unlockedBy(Ranks.Play.ELITE, Ranks.Total.PENNIES));
		assertFalse(ProfitTheme.YELLOW.unlockedBy(Ranks.Play.ELITE, Ranks.Total.PENNIES));
		// Tycoon from total profit alone
		assertTrue(ProfitTheme.YELLOW.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.TYCOON));
	}

	@Test
	public void pinkAndBlackComeOnlyFromTotalProfit()
	{
		assertFalse(ProfitTheme.PINK.unlockedBy(Ranks.Play.MASTERMIND, Ranks.Total.MAGNATE));
		assertTrue(ProfitTheme.PINK.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.MOGUL));
		assertFalse(ProfitTheme.BLACK.unlockedBy(Ranks.Play.MASTERMIND, Ranks.Total.MOGUL));
		assertTrue(ProfitTheme.BLACK.unlockedBy(Ranks.Play.EXIT_LIQ, Ranks.Total.KINGPIN));
		assertEquals("Kingpin", ProfitTheme.BLACK.unlockRequirement());
		assertEquals("Mercher or Trader", ProfitTheme.BLUE.unlockRequirement());
	}

	@Test
	public void onlyRankThemesWaitForTheFlipsToLoad()
	{
		assertTrue(ProfitTheme.BROWN.needsRanks());
		assertTrue(ProfitTheme.BLACK.needsRanks());
		// A code's theme shows as soon as its code is in; the default needs nothing
		assertFalse(ProfitTheme.SUPREME.needsRanks());
		assertFalse(ProfitTheme.SNOWFALL.needsRanks());
		assertFalse(ProfitTheme.DEFAULT.needsRanks());
	}

	@Test
	public void kingpinAndRainbowHaveOutlinesOfTheirOwnAndRainbowIsByCode()
	{
		assertTrue(ProfitTheme.RAINBOW.byCode);
		assertFalse("no rank unlocks it", ProfitTheme.RAINBOW.unlockedBy(Ranks.Play.MASTERMIND, Ranks.Total.KINGPIN));
		assertTrue(ProfitTheme.BLACK.glowingOutlines());
		assertTrue(ProfitTheme.RAINBOW.glowingOutlines());
		assertFalse(ProfitTheme.SUPREME.glowingOutlines());
		assertFalse(ProfitTheme.DEFAULT.glowingOutlines());
	}

	@Test
	public void rainbowsOutlineHasItsColoursAlongIt()
	{
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(100, 40, java.awt.image.BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = img.createGraphics();
		g.setPaint(ProfitStyle.rainbow(100, 40));
		g.fillRect(0, 0, 100, 40);
		g.dispose();
		assertNotEquals("more than one colour along it", img.getRGB(5, 0), img.getRGB(40, 0));
	}
}
