package com.flippingmasterminds;

/**
 * Snowfall's second way in, besides its code: a flip of 10K or more profit made while wearing
 * the original Santa hat. The hat is checked when the flip is made: as the sale completes, or as
 * a linked flip is made.
 */
final class SnowfallHat
{
	static final long MIN_PROFIT = 10_000;
	/** How recent a sale must be to count as the one just made. */
	static final long RECENT_MS = 10_000;

	private SnowfallHat()
	{
	}

	/**
	 * Whether a flip is a big one just made: a sale within the last few seconds, or a linked flip
	 * numbered from {@code fromId} on, that is, made since the flips were last looked at.
	 */
	static boolean counts(FlipTracker.Flip f, long fromId, long now)
	{
		return counts(f, fromId, Long.MIN_VALUE, now);
	}

	/**
	 * As above, but a sale recorded before {@code salesFrom} never counts: one caught up at login
	 * was made while logged out, whatever the hat says now.
	 */
	static boolean counts(FlipTracker.Flip f, long fromId, long salesFrom, long now)
	{
		if (!f.matched() || f.profit() < MIN_PROFIT) return false;
		if (f.linked != null) return f.id >= fromId;
		return f.sellTime >= salesFrom && f.sellTime >= now - RECENT_MS && f.sellTime <= now + RECENT_MS;
	}
}
