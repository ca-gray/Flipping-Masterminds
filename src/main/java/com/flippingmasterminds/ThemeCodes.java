package com.flippingmasterminds;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * The codes that unlock the special themes, handed out in the Flipping Masterminds Discord.
 *
 * Only a salted PBKDF2 hash of each code is kept here, never the code, so reading the source
 * doesn't give it away; the slow hash and the code's length make guessing it against the hash
 * impractical. Codes are checked here, on the player's computer: nothing is sent anywhere.
 */
final class ThemeCodes
{
	private static final int ITERATIONS = 120_000;

	/** Each special theme with the salt and the hash of its code. */
	private static final Object[][] CODES = {
		{ProfitTheme.SUPREME, hex("3f94539c2d87bc863859fa768e777970"),
				hex("29cdcf24963271d155f9c62c9aa56d1c344c7ae0c9f40059b2f1d388604231c4")},
		{ProfitTheme.SNOWFALL, hex("488c9fe5cb00a774db61de414397fdb3"),
				hex("a1a0c05d254cb2147a94b4ff1f41248c2a89085f6af6973cdf51915cf241fc02")},
		{ProfitTheme.RAINBOW, hex("1793748ea2177367b7d55887e303ea2a"),
				hex("f9197e4b52388f17ab9f7a9697e0d94e4f592cb61a6d4383f883a552aa6c8a59")},
	};

	private ThemeCodes()
	{
	}

	/** The theme a code unlocks, or null if it unlocks none. */
	static ProfitTheme themeFor(String typed)
	{
		if (normalise(typed).isEmpty()) return null;
		for (Object[] c : CODES)
		{
			if (matches(typed, (byte[]) c[1], (byte[]) c[2], ITERATIONS)) return (ProfitTheme) c[0];
		}
		return null;
	}

	/**
	 * Whether a typed code hashes to the one kept. Case, spaces and dashes don't matter, so
	 * "abcd-efgh" and "ABCD EFGH" are the same code.
	 */
	static boolean matches(String typed, byte[] salt, byte[] hash, int iterations)
	{
		String code = normalise(typed);
		if (code.isEmpty()) return false;
		try
		{
			SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
			byte[] got = f.generateSecret(new PBEKeySpec(code.toCharArray(), salt, iterations, hash.length * 8)).getEncoded();
			return MessageDigest.isEqual(got, hash);
		}
		catch (GeneralSecurityException e)
		{
			return false;
		}
	}

	static String normalise(String typed)
	{
		return typed == null ? "" : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
	}

	private static byte[] hex(String s)
	{
		byte[] out = new byte[s.length() / 2];
		for (int i = 0; i < out.length; i++)
		{
			out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
		}
		return out;
	}
}
