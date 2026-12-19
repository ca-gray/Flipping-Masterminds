package com.flippingmasterminds;

import org.junit.Test;

import static org.junit.Assert.*;

public class ThemeCodesTest
{
	/** PBKDF2-HMAC-SHA256 of "TESTCODE1234", salt 00..0f, 1000 rounds, as worked out outside Java. */
	private static final byte[] SALT = new byte[16];
	private static final String HASH = "6df995e7585d90bc58a7519ee69f160daeccb57d6db05a9e1845d2b7bf4f71a0";

	static
	{
		for (int i = 0; i < 16; i++) SALT[i] = (byte) i;
	}

	private static byte[] hash()
	{
		byte[] out = new byte[32];
		for (int i = 0; i < 32; i++) out[i] = (byte) Integer.parseInt(HASH.substring(i * 2, i * 2 + 2), 16);
		return out;
	}

	@Test
	public void theRightCodeMatchesHoweverItIsTyped()
	{
		assertTrue(ThemeCodes.matches("TESTCODE1234", SALT, hash(), 1000));
		assertTrue(ThemeCodes.matches("test-code-1234", SALT, hash(), 1000));
		assertTrue(ThemeCodes.matches(" TEST CODE 1234 ", SALT, hash(), 1000));
	}

	@Test
	public void anyOtherCodeDoesNot()
	{
		assertFalse(ThemeCodes.matches("TESTCODE1235", SALT, hash(), 1000));
		assertFalse(ThemeCodes.matches("", SALT, hash(), 1000));
		assertFalse(ThemeCodes.matches(null, SALT, hash(), 1000));
		assertNull(ThemeCodes.themeFor(""));
		assertNull(ThemeCodes.themeFor("TESTCODE1234"));
	}

	@Test
	public void theCodeThemesAreLockedUntilTheirCodesAreEntered()
	{
		for (ProfitTheme t : new ProfitTheme[]{ProfitTheme.SUPREME, ProfitTheme.SNOWFALL})
		{
			assertFalse(t.unlockedBy(Ranks.Play.MASTERMIND, Ranks.Total.KINGPIN));
			assertTrue(t.byCode);
		}
	}
}
