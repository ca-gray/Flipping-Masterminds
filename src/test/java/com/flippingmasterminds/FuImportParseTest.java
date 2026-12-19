package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.client.util.Filepath;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class FuImportParseTest
{
	private static final int HERB = 207;
	private static final int VIAL = 227;
	private static final int UNF = 91;
	private static final int WHIP = 4151;

	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private final Gson gson = new Gson();

	/** An offer event as Flipping Utilities saves it; extra is more fields, e.g. ",\"s\":2". */
	private static String offer(String uuid, boolean buy, int filled, long each, String time, String extra)
	{
		return "{" + (uuid != null ? "\"uuid\":\"" + uuid + "\"," : "") + "\"b\":" + buy + ",\"cQIT\":" + filled
				+ ",\"p\":" + each + ",\"t\":" + time + ",\"st\":\"" + (buy ? "BOUGHT" : "SOLD") + "\",\"tQIT\":" + filled
				+ extra + "}";
	}

	private static String offer(String uuid, boolean buy, int filled, long each, long time)
	{
		return offer(uuid, buy, filled, each, String.valueOf(time), ",\"s\":1");
	}

	private static String item(int itemId, String... offers)
	{
		return "{\"id\":" + itemId + ",\"name\":\"x\",\"vFPI\":true,\"h\":{\"sO\":[" + String.join(",", offers) + "]}}";
	}

	private static String file(String recipeGroups, String... items)
	{
		return "{\"version\":1,\"trades\":[" + String.join(",", items) + "]"
				+ (recipeGroups != null ? ",\"recipeFlipGroups\":[" + recipeGroups + "]" : "") + "}";
	}

	private static String link(String uuid, int used)
	{
		return "\"" + uuid + "\":{\"offerUuid\":\"" + uuid + "\",\"amountConsumed\":" + used + "}";
	}

	@Test
	public void aRecipeFlipTakesWhatItUsedOffItsOffers()
	{
		String flip = "{\"recipeKey\":\"207:1,227:1|91:1\",\"recipeFlips\":[{\"timeOfCreation\":5000,"
				+ "\"inputs\":{\"207\":{" + link("herb", 4) + "},\"227\":{" + link("vial", 10) + "}},"
				+ "\"outputs\":{\"91\":{" + link("unf", 4) + "," + link("gone", 1) + "}},\"coinCost\":50}]}";
		FuImport.Parsed p = FuImport.parseFile(file(flip,
				item(HERB, offer("herb", true, 10, 100, 1000)),
				item(VIAL, offer("vial", true, 10, 5, 2000)),
				item(UNF, offer("unf", false, 10, 200, 3000))), gson);

		assertEquals("the vials were all used", 2, p.trades.size());
		assertEquals(HERB, p.trades.get(0).itemId);
		assertEquals(6, p.trades.get(0).quantity);
		assertEquals(600, p.trades.get(0).total);
		assertEquals(UNF, p.trades.get(1).itemId);
		assertEquals(6, p.trades.get(1).quantity);
		assertEquals(1200, p.trades.get(1).total);

		assertEquals(1, p.recipeFlips.size());
		FuImport.RecipeFlip f = p.recipeFlips.get(0);
		assertEquals(5000, f.time);
		assertEquals(50, f.coinCost);
		assertEquals(2, f.inputs.size());
		assertEquals(HERB, f.inputs.get(0).itemId);
		assertEquals(4, f.inputs.get(0).quantity);
		assertEquals(400, f.inputs.get(0).total);
		assertEquals(1000, f.inputs.get(0).time);
		assertEquals(50, f.inputs.get(1).total);
		assertEquals("the link to a deleted offer is left out", 1, f.outputs.size());
		assertEquals(800, f.outputs.get(0).total);
		assertEquals(1, p.brokenLinks);
	}

	@Test
	public void anOfferSavedTwiceIsKeptOnceAtTheMostItFilled()
	{
		String started = ",\"s\":2,\"tradeStartedAt\":500";
		String flip = "{\"recipeFlips\":[{\"timeOfCreation\":9000,\"inputs\":{\"4151\":{" + link("early", 2) + "}},"
				+ "\"outputs\":{},\"coinCost\":0}]}";
		FuImport.Parsed p = FuImport.parseFile(file(flip, item(WHIP,
				offer("early", true, 3, 100, "1000", started),
				offer("later", true, 7, 100, "2000", started),
				// Another offer in the same slot
				offer("next", true, 1, 100, "3000", ",\"s\":2,\"tradeStartedAt\":2500"))), gson);

		assertEquals(1, p.sameOffer);
		assertEquals(2, p.trades.size());
		assertEquals("later", p.trades.get(0).uuid);
		assertEquals("the recipe flip's use comes off the kept one", 5, p.trades.get(0).quantity);
		assertEquals(1, p.trades.get(1).quantity);
		assertEquals(0, p.brokenLinks);
	}

	@Test
	public void anIdUsedTwiceIsKeptOnce()
	{
		FuImport.Parsed p = FuImport.parseFile(file(null, item(WHIP,
				offer("a", true, 1, 100, 1000),
				offer("a", true, 3, 100, 2000))), gson);
		assertEquals(1, p.sameId);
		assertEquals(1, p.trades.size());
		assertEquals(3, p.trades.get(0).quantity);
	}

	@Test
	public void itemsHiddenFromTheFlippingTabAreStillTrades()
	{
		// Flipping Utilities takes a deleted trade out of the file; vFPI false only hides the item
		String hidden = item(WHIP, offer("a", true, 1, 100, 1000)).replace("\"vFPI\":true", "\"vFPI\":false");
		assertEquals(1, FuImport.parse(file(null, hidden), gson).size());
	}

	@Test
	public void handAddedAndLoginTradesHaveRoughTimes()
	{
		List<FuImport.Trade> trades = FuImport.parse(file(null, item(WHIP,
				offer("hand", true, 1, 100, "1000", ",\"s\":-1"),
				offer("login", true, 1, 100, "2000", ",\"s\":3,\"beforeLogin\":true"),
				offer("seen", true, 1, 100, "3000", ",\"s\":3,\"beforeLogin\":false"))), gson);
		assertTrue(trades.get(0).approxTime);
		assertTrue(trades.get(1).approxTime);
		assertFalse(trades.get(2).approxTime);
	}

	@Test
	public void filesThatArentCharactersAreSkippedWithWhy() throws Exception
	{
		Path folder = tmp.newFolder("import").toPath();
		write(folder, "Woox.json", file(null, item(WHIP, offer("a", true, 1, 100, 1000))));
		write(folder, "Whip.json", item(WHIP, offer("b", true, 1, 100, 1000)));
		write(folder, "accountwide.json", "{\"options\":[]}");
		write(folder, "backupCheckpoints.special.json", "{\"accountToBackupTime\":{}}");
		write(folder, "Woox.json.pre-migration", file(null));
		// No trades: left out without a word
		write(folder, "Zezima.json", file(null));

		FuImport.Found found = FuImport.read(Filepath.Unchecked.getRooted(folder), gson);
		assertEquals(1, found.accounts.size());
		assertEquals("Woox", found.accounts.get(0).name);
		assertTrue(found.unreadable.isEmpty());
		assertEquals(4, found.skipped.size());
		assertTrue(found.skipped.contains("Whip.json: a single item exported from Flipping Utilities, not a character's file"));
		assertTrue(found.skipped.contains("Woox.json.pre-migration: an old copy Flipping Utilities kept, not read"));
		assertTrue(found.skipped.stream().anyMatch(s -> s.startsWith("accountwide.json: ")));
		assertTrue(found.skipped.stream().anyMatch(s -> s.startsWith("backupCheckpoints.special.json: ")));
	}

	@Test
	public void olderTimeFormatsAreRead()
	{
		List<FuImport.Trade> trades = FuImport.parse(file(null, item(WHIP,
				offer("a", true, 1, 100, "{\"seconds\":1700000000,\"nanos\":250000000}", ""),
				offer("b", true, 1, 100, "\"2023-11-14T22:13:21Z\"", ""),
				offer("c", true, 1, 100, "\"1700000002000\"", ""))), gson);
		assertEquals(1_700_000_000_250L, trades.get(0).time);
		assertEquals(1_700_000_001_000L, trades.get(1).time);
		assertEquals(1_700_000_002_000L, trades.get(2).time);
		assertFalse(trades.get(0).approxTime);
	}

	@Test
	public void anOfferWithoutAnIdGetsTheSameMadeUpOneEachTime()
	{
		String json = file(null, item(WHIP,
				offer(null, true, 1, 100, 1000),
				offer(null, false, 1, 150, 2000)));
		List<FuImport.Trade> first = FuImport.parse(json, gson);
		List<FuImport.Trade> again = FuImport.parse(json, gson);
		assertEquals(2, first.size());
		assertNotNull(first.get(0).uuid);
		assertNotEquals(first.get(0).uuid, first.get(1).uuid);
		assertEquals(first.get(0).uuid, again.get(0).uuid);
		assertEquals(first.get(1).uuid, again.get(1).uuid);
	}

	@Test
	public void tradesAtTheSameMomentKeepTheFilesOrder()
	{
		List<FuImport.Trade> trades = FuImport.parse(file(null,
				item(WHIP, offer("sell", false, 1, 100, 1000)),
				item(HERB, offer("buy1", true, 1, 100, 1000), offer("old", true, 1, 100, 500)),
				item(VIAL, offer("buy2", true, 1, 100, 1000))), gson);
		List<String> ids = new ArrayList<>();
		trades.forEach(t -> ids.add(t.uuid));
		assertEquals(Arrays.asList("old", "sell", "buy1", "buy2"), ids);
	}

	@Test
	public void mergedFilesTakeEachOfferAndRecipeFlipOnce()
	{
		FuImport.RecipeFlip flip = new FuImport.RecipeFlip(4000,
				Arrays.asList(new FuImport.RecipePart(HERB, 1, 100, 1000)), new ArrayList<>(), 0);
		FuImport.RecipeFlip same = new FuImport.RecipeFlip(4000,
				Arrays.asList(new FuImport.RecipePart(HERB, 1, 100, 1000)), new ArrayList<>(), 0);
		FuImport.Account woox = new FuImport.Account("Woox", Arrays.asList(
				new FuImport.Trade(true, WHIP, 3, 300, 1000, "x", false),
				new FuImport.Trade(true, WHIP, 1, 100, 3000, "y", false)), Arrays.asList(flip), false);
		FuImport.Account copy = new FuImport.Account("Woox", Arrays.asList(
				new FuImport.Trade(true, WHIP, 5, 500, 2000, "x", false),
				new FuImport.Trade(false, WHIP, 1, 150, 2500, "z", false)), Arrays.asList(same), true);

		FuImport.Account merged = FuImport.merge("Woox", Arrays.asList(woox, copy, woox));
		assertEquals("Woox", merged.name);
		assertTrue(merged.fromBackup);
		List<String> ids = new ArrayList<>();
		merged.trades.forEach(t -> ids.add(t.uuid));
		assertEquals(Arrays.asList("x", "z", "y"), ids);
		assertEquals(5, merged.trades.get(0).quantity);
		assertEquals(1, merged.recipeFlips.size());
	}

	private static void write(Path folder, String name, String text) throws Exception
	{
		Files.write(folder.resolve(name), text.getBytes(StandardCharsets.UTF_8));
	}
}
