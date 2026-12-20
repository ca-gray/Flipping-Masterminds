package com.flippingmasterminds;

import com.flippingmasterminds.FlipTracker.Data;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;

/**
 * Character names as {@link FlipTracker} matches them to ledgers: the same whatever their case
 * or kind of space, and a made-up hash for a character not seen yet.
 */
final class AccountNames
{
	private AccountNames()
	{
	}

	/** Whether two character names are the same, whatever their case or kind of space. */
	static boolean sameName(String a, String b)
	{
		return a != null && b != null && plainName(a).equalsIgnoreCase(plainName(b));
	}

	/** A name with the game's non-breaking spaces made plain, runs of spaces as one, and trimmed. */
	private static String plainName(String name)
	{
		return name.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
	}

	/** Whether the account was called this before a name change. */
	static boolean hadName(Data d, String name)
	{
		if (d.formerNames == null) return false;
		for (String former : d.formerNames)
		{
			if (sameName(name, former)) return true;
		}
		return false;
	}

	/** A made-up hash for a character not seen yet, the same each time for the same name. */
	static long placeholderHash(String name)
	{
		long hash = UUID.nameUUIDFromBytes(("flipping-utilities:" + name.toLowerCase(Locale.ROOT))
				.getBytes(StandardCharsets.UTF_8)).getMostSignificantBits();
		return hash == -1 || hash == FlipTracker.ALL_ACCOUNTS ? hash + 2 : hash;
	}
}
