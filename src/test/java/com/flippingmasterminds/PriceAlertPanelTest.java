package com.flippingmasterminds;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class PriceAlertPanelTest
{
	private static PriceAlertPanel.DiscordCommand parse(String cmd)
	{
		return PriceAlertPanel.parseDiscordCommand(cmd);
	}

	private static long priceOf(String price)
	{
		PriceAlertPanel.DiscordCommand c = parse("/track_price price:" + price + " movement:Rises To item_id:4151");
		assertNull(c.error, c.error);
		return c.price;
	}

	@Test
	public void readsPricesInEveryFormat()
	{
		assertEquals(1_500_000, priceOf("1.5m"));
		assertEquals(1_500_000, priceOf("1.5M"));
		assertEquals(250_000, priceOf("250k"));
		assertEquals(2_000_000_000, priceOf("2b"));
		assertEquals(1_234_567, priceOf("1,234,567"));
		assertEquals(346_465, priceOf("346465"));
	}

	@Test
	public void rejectsBadPrices()
	{
		for (String bad : new String[]{"1.5mx", "abc", "0", "1,5m", "12,34", "3b", "99999999999999999999", "-5", ""})
		{
			PriceAlertPanel.DiscordCommand c = parse("/track_price price:" + bad + " movement:Rises To item_id:4151");
			assertNotNull("accepted price:" + bad, c.error);
		}
		assertNotNull(parse("/track_price movement:Rises To item_id:4151").error);
	}

	@Test
	public void readsTheRestOfTheCommand()
	{
		PriceAlertPanel.DiscordCommand c = parse("/track_price price:346465 movement:Falls To item_id:28834 fs_hours:24");
		assertNull(c.error);
		assertEquals(PriceAlertTracker.Direction.BELOW, c.direction);
		assertEquals(28834, c.itemId);
		assertEquals(24L * 60 * 60 * 1000, c.expiryMs);

		c = parse("/track_price item_name:Abyssal whip price:2m movement:Rises To");
		assertNull(c.error);
		assertEquals(PriceAlertTracker.Direction.ABOVE, c.direction);
		assertEquals("Abyssal whip", c.itemName);
		assertEquals(0, c.itemId);
		assertEquals(PriceAlertPanel.DEFAULT_DISCORD_EXPIRY_MS, c.expiryMs);
		assertNotNull(parse("/track_price price:2m item_id:4151").error);
	}

	@Test
	public void hoursCanBeFractionsAndAreKeptInRange()
	{
		assertEquals(90L * 60 * 1000, parse("price:1m movement:Rises To item_id:4151 fs_hours:1.5").expiryMs);
		assertEquals(60L * 60 * 1000, parse("price:1m movement:Rises To item_id:4151 fs_hours:0.1").expiryMs);
		assertEquals(8760L * 60 * 60 * 1000, parse("price:1m movement:Rises To item_id:4151 fs_hours:100000").expiryMs);
		assertNotNull(parse("price:1m movement:Rises To item_id:4151 fs_hours:soon").error);
	}

	@Test
	public void rejectsItemIdsOutOfRange()
	{
		assertNotNull(parse("price:1m movement:Rises To item_id:0").error);
		assertNotNull(parse("price:1m movement:Rises To item_id:4294971447").error);
		assertNotNull(parse("price:1m movement:Rises To item_id:12x").error);
		assertEquals(Integer.MAX_VALUE, parse("price:1m movement:Rises To item_id:2147483647").itemId);
	}

	@Test
	public void formPriceAcceptsThousandsSeparators()
	{
		assertEquals(1_234_567, PriceAlertPanel.parseShorthandPrice("1,234,567"));
		assertEquals(1_500, PriceAlertPanel.parseShorthandPrice("1,500"));
		assertEquals(-1, PriceAlertPanel.parseShorthandPrice("1,5"));
	}

	@Test
	public void bestNameMatchPrefersExactThenStart()
	{
		List<ItemMeta> items = Arrays.asList(
				new ItemMeta(1, "Abyssal whip", 70),
				new ItemMeta(2, "Abyssal whip (or)", 70),
				new ItemMeta(3, "Frozen abyssal whip", 70));
		assertEquals(1, PriceAlertPanel.bestNameMatch(items, "abyssal WHIP").id);
		// Found as the closest, but only an exact name is taken from a Discord command
		assertEquals(1, PriceAlertPanel.bestNameMatch(items, "Abyssal wh").id);
		// Only a word match: found, but the panel won't add it without the exact name
		ItemMeta best = PriceAlertPanel.bestNameMatch(items, "frozen");
		assertEquals(3, best.id);
		assertEquals(1, PriceAlertPanel.matchRank(best.name, "frozen"));
		assertTrue(PriceAlertPanel.matchRank("Frozen abyssal whip", "whip") > 1);
		assertNull(PriceAlertPanel.bestNameMatch(items, "dragon"));
	}

	@Test
	public void discordItemNamesMustBeExact()
	{
		List<ItemMeta> items = Arrays.asList(
				new ItemMeta(1, "Abyssal whip", 70),
				new ItemMeta(2, "Abyssal whip (or)", 70),
				new ItemMeta(3, "Frozen abyssal whip", 70));
		assertNull(PriceAlertPanel.itemNameError(items, "abyssal WHIP"));
		String error = PriceAlertPanel.itemNameError(items, "Abyssal wh");
		assertNotNull(error);
		assertTrue(error, error.contains("closest is Abyssal whip") && error.contains("item_id:1"));
		assertNotNull(PriceAlertPanel.itemNameError(items, "frozen"));
		assertTrue(PriceAlertPanel.itemNameError(items, "dragon").contains("No item is called"));
	}

	@Test
	public void readsPricesStartingWithAPoint()
	{
		assertEquals(500_000, PriceAlertPanel.parseShorthandPrice(".5m"));
		assertEquals(500, PriceAlertPanel.parseShorthandPrice(".5k"));
		assertEquals(500_000, priceOf(".5m"));
		assertEquals(-1, PriceAlertPanel.parseShorthandPrice("."));
		assertEquals(-1, PriceAlertPanel.parseShorthandPrice("m"));
	}

	@Test
	public void neverRoundsAFractionOfACoin()
	{
		assertEquals(-1, PriceAlertPanel.parseShorthandPrice("1.5"));
		assertEquals(-1, PriceAlertPanel.parseShorthandPrice("1.2345k"));
		assertEquals(1_234, PriceAlertPanel.parseShorthandPrice("1.234k"));
		assertEquals(1, PriceAlertPanel.parseShorthandPrice("1.0"));
		assertTrue(PriceAlertPanel.readPrice("1.5").error.contains("fraction"));
		assertTrue(PriceAlertPanel.readPrice("1.2345k").error.contains("1234.5"));
		assertNotNull(parse("/track_price price:1.5 movement:Rises To item_id:4151").error);
		assertNotNull(parse("/track_price price:1.2345k movement:Rises To item_id:4151").error);
	}

	@Test
	public void aSuffixAfterASpaceIsPartOfTheDiscordPrice()
	{
		assertEquals(1_500_000, priceOf("1.5 m"));
		assertEquals(250_000, priceOf("250 K"));
		// "m" of the next key isn't taken as a suffix
		assertEquals(2, parse("/track_price price:2 movement:Rises To item_id:4151").price);
	}

	@Test
	public void alertPricesMustBeInRange()
	{
		assertNull(PriceAlertPanel.alertPriceError("1"));
		assertNull(PriceAlertPanel.alertPriceError("2,147,483,647"));
		assertNotNull(PriceAlertPanel.alertPriceError("0"));
		assertNotNull(PriceAlertPanel.alertPriceError("3b"));
		assertNotNull(PriceAlertPanel.alertPriceError("99999999999999999999"));
		// Filters can still be 0
		assertEquals(0, PriceAlertPanel.parseShorthandPrice("0"));
	}
}
