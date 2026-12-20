package com.flippingmasterminds;

/** The "Game Mode" setting: which market's prices the plugin shows. */
public enum GameMode
{
	AUTO("Auto"),
	OSRS("OSRS"),
	HARDCORE("Hardcore Worlds");

	private final String label;

	GameMode(String label)
	{
		this.label = label;
	}

	/**
	 * @param onHardcoreWorld whether the world last logged in to is a Hardcore world;
	 *                        only used by {@link #AUTO}
	 */
	Market market(boolean onHardcoreWorld)
	{
		return market(onHardcoreWorld ? Market.HARDCORE : Market.OSRS, Market.OSRS);
	}

	/**
	 * The market whose prices are shown.
	 *
	 * @param world      the market of the world the player is on, or null if not known yet
	 * @param lastPriced the last market with prices the player was on, used by {@link #AUTO}
	 *                   on a world whose market has no prices (Leagues, Deadman and so on)
	 */
	Market market(Market world, Market lastPriced)
	{
		switch (this)
		{
			case OSRS:
				return Market.OSRS;
			case HARDCORE:
				return Market.HARDCORE;
			default:
				if (world != null && world.hasPrices()) return world;
				return lastPriced != null && lastPriced.hasPrices() ? lastPriced : Market.OSRS;
		}
	}

	@Override
	public String toString()
	{
		return label;
	}
}
