package com.flippingmasterminds;

import org.junit.Test;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

public class LinkNameTest
{
	private static List<Map.Entry<String, Long>> sold(Object... nameThenAmount)
	{
		List<Map.Entry<String, Long>> out = new ArrayList<>();
		for (int i = 0; i < nameThenAmount.length; i += 2)
		{
			out.add(new AbstractMap.SimpleEntry<>((String) nameThenAmount[i], ((Number) nameThenAmount[i + 1]).longValue()));
		}
		return out;
	}

	@Test
	public void aBreakdownIsNamedAfterWhatWasBought()
	{
		assertEquals("Bronze set (lg)", LinkName.of(java.util.Collections.singletonList("Bronze set (lg)"),
				sold("Bronze platebody", 50, "Bronze platelegs", 40, "Bronze full helm", 30)));
		assertEquals("several bought: named from the sales", "Bronze set (lg)",
				LinkName.of(java.util.Arrays.asList("Bronze platebody", "Bronze platelegs"), sold("Bronze set (lg)", 100)));
	}

	@Test
	public void oneItemIsItsName()
	{
		assertEquals("Ruby", LinkName.of(sold("Ruby", 100, "Ruby", 50)));
	}

	@Test
	public void dosesOfOneItemDropTheDose()
	{
		assertEquals("Prayer potion", LinkName.of(sold("Prayer potion(4)", 900, "Prayer potion(3)", 100)));
	}

	@Test
	public void sharedFirstWordsAreKept()
	{
		assertEquals("Black d'hide", LinkName.of(sold("Black d'hide body", 10, "Black d'hide chaps", 20)));
	}

	@Test
	public void otherwiseTheBiggestSaleAndHowManyMore()
	{
		assertEquals("Diamond + 2 more", LinkName.of(sold("Ruby", 100, "Diamond", 300, "Emerald", 50)));
		assertEquals("one shared word isn't enough", "Rune platebody + 1 more",
				LinkName.of(sold("Rune platebody", 500, "Rune platelegs", 400)));
	}
}
