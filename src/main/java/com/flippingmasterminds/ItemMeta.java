package com.flippingmasterminds;

public class ItemMeta
{
	public final int    id;
	public final String name;
	/** GE buy limit per 4 hours, or 0 if unknown. */
	public final int    limit;

	public ItemMeta(int id, String name)
	{
		this(id, name, 0);
	}

	public ItemMeta(int id, String name, int limit)
	{
		this.id    = id;
		this.name  = name;
		this.limit = limit;
	}
}
