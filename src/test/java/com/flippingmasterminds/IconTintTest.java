package com.flippingmasterminds;

import org.junit.Test;

import java.awt.image.BufferedImage;

import static org.junit.Assert.*;

public class IconTintTest
{
	@Test
	public void goldTurnsRedAndOtherColoursAreKept()
	{
		BufferedImage img = new BufferedImage(4, 1, BufferedImage.TYPE_INT_ARGB);
		int gold = 0x80E6B422;
		int blue = 0xFF2040E0;
		int grey = 0xFF808080;
		img.setRGB(0, 0, gold);
		img.setRGB(1, 0, blue);
		img.setRGB(2, 0, grey);
		img.setRGB(3, 0, 0);

		BufferedImage out = IconTint.goldToRed(img);

		int red = out.getRGB(0, 0);
		assertEquals("transparency is kept", 0x80, red >>> 24);
		int r = (red >> 16) & 0xff, g = (red >> 8) & 0xff, b = red & 0xff;
		assertEquals("brightness is kept", 0xE6, r);
		assertTrue("green is mostly gone: " + g, g < 0x50);
		assertTrue(b < 0x50);

		assertEquals(blue, out.getRGB(1, 0));
		assertEquals(grey, out.getRGB(2, 0));
		assertEquals(0, out.getRGB(3, 0));
		assertEquals("the original is untouched", gold, img.getRGB(0, 0));
	}

	@Test
	public void gameModeChoosesTheMarket()
	{
		assertEquals(Market.OSRS, GameMode.AUTO.market(false));
		assertEquals(Market.HARDCORE, GameMode.AUTO.market(true));
		assertEquals(Market.OSRS, GameMode.OSRS.market(true));
		assertEquals(Market.HARDCORE, GameMode.HARDCORE.market(false));
		assertEquals("https://prices.runescape.wiki/api/v2/osrs-hc/latest", Market.HARDCORE.url("latest"));
		assertEquals("https://prices.runescape.wiki/api/v2/osrs/24h", Market.OSRS.url("24h"));
	}
}
