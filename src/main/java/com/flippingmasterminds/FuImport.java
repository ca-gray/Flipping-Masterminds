package com.flippingmasterminds;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;

import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Reads Flipping Utilities' saved trades, one file per character, from a folder in this
 * plugin's data folder that the player copies them into. The files are only read, never changed.
 */
@Slf4j
final class FuImport
{
	/** The folder in the plugin's data folder the files are copied into. */
	static final String FOLDER = "flipping-utilities-import";
	private static final String JSON = ".json";
	private static final String BACKUP = ".backup.json";

	/** One finished part of a GE offer: its filled quantity at its average price. */
	static final class Trade
	{
		final boolean buy;
		final int itemId;
		final int quantity;
		/** Coins paid for a buy, or received before tax for a sale. */
		final long total;
		final long time;

		/** Flipping Utilities' id for the offer, or one made up from it if it had none; null in a test. */
		final String uuid;
		/**
		 * The time is only roughly when it traded: added by hand from the GE history tab, or
		 * caught up at login. Such a trade can be matched whatever its order.
		 */
		final boolean approxTime;

		Trade(boolean buy, int itemId, int quantity, long total, long time)
		{
			this(buy, itemId, quantity, total, time, null, false);
		}

		Trade(boolean buy, int itemId, int quantity, long total, long time, String uuid, boolean approxTime)
		{
			this.buy = buy;
			this.itemId = itemId;
			this.quantity = quantity;
			this.total = total;
			this.time = time;
			this.uuid = uuid;
			this.approxTime = approxTime;
		}
	}

	/** One item going into or coming out of a recipe flip: what it took from one offer. */
	static final class RecipePart
	{
		final int itemId;
		final int quantity;
		/** That quantity at the offer's price: paid for an input, received before tax for an output. */
		final long total;
		/** When the offer traded. */
		final long time;

		RecipePart(int itemId, int quantity, long total, long time)
		{
			this.itemId = itemId;
			this.quantity = quantity;
			this.total = total;
			this.time = time;
		}
	}

	/**
	 * A Flipping Utilities recipe flip, such as herbs and vials made into unfinished potions:
	 * items bought, turned into others, and those sold. The quantities it used are already taken
	 * off its offers in {@link Account#trades}, so nothing is counted twice.
	 */
	static final class RecipeFlip
	{
		/** When Flipping Utilities made it. */
		final long time;
		final List<RecipePart> inputs;
		final List<RecipePart> outputs;
		/** Other coins spent making it, such as a fee. */
		final long coinCost;

		RecipeFlip(long time, List<RecipePart> inputs, List<RecipePart> outputs, long coinCost)
		{
			this.time = time;
			this.inputs = inputs;
			this.outputs = outputs;
			this.coinCost = coinCost;
		}
	}

	/** A character's file. */
	static final class Account
	{
		final String name;
		/** Oldest first; ties keep the file's order. */
		final List<Trade> trades;
		/** Oldest first. */
		final List<RecipeFlip> recipeFlips;
		/** The main file couldn't be read, so its backup copy was used. */
		final boolean fromBackup;

		Account(String name, List<Trade> trades, boolean fromBackup)
		{
			this(name, trades, new ArrayList<>(), fromBackup);
		}

		Account(String name, List<Trade> trades, List<RecipeFlip> recipeFlips, boolean fromBackup)
		{
			this.name = name;
			this.trades = trades;
			this.recipeFlips = recipeFlips;
			this.fromBackup = fromBackup;
		}
	}

	/** What was found in the folder. */
	static final class Found
	{
		/** Characters with trades, by name. */
		final List<Account> accounts = new ArrayList<>();
		/** Files that couldn't be read, and had no readable backup. */
		final List<String> unreadable = new ArrayList<>();
		/** Files left out, each with why, e.g. "x.json: not a character's file". */
		final List<String> skipped = new ArrayList<>();
	}

	/** One file's contents, with what was left out of it. */
	static final class Parsed
	{
		/** Oldest first; ties keep the file's order. */
		final List<Trade> trades = new ArrayList<>();
		/** Oldest first. */
		final List<RecipeFlip> recipeFlips = new ArrayList<>();
		/** Offers saved twice, once part filled and again later, of which only the fuller one is kept. */
		int sameOffer;
		/** Offers under an id already used. */
		int sameId;
		/** Recipe flip links to offers no longer in the file, as after deleting the trade. */
		int brokenLinks;
	}

	// Flipping Utilities' own names for its fields, kept short in its files. Times are read
	// as they come, since older versions saved them differently.
	private static final class FuFile
	{
		List<FuTrade> trades;
		List<FuGroup> recipeFlipGroups;
	}

	private static final class FuTrade
	{
		int id;
		FuHistory h;
	}

	private static final class FuHistory
	{
		List<FuOffer> sO;
	}

	private static final class FuOffer
	{
		String uuid;
		/** A buy. */
		boolean b;
		int id;
		/** Items filled so far. */
		int cQIT;
		/** Average price each of what has filled, before tax. */
		long p;
		JsonElement t;
		/** GE slot; -1 when added by hand from the GE history tab. */
		Integer s;
		JsonElement tradeStartedAt;
		/** Caught up at login rather than seen as it happened. */
		boolean beforeLogin;
	}

	private static final class FuGroup
	{
		List<FuRecipeFlip> recipeFlips;
	}

	private static final class FuRecipeFlip
	{
		JsonElement timeOfCreation;
		/** Item id, then offer id, to what it used of that offer. */
		Map<String, Map<String, FuPart>> inputs;
		Map<String, Map<String, FuPart>> outputs;
		/** Coins spent on top, counted as a cost. */
		long coinCost;
	}

	private static final class FuPart
	{
		String offerUuid;
		int amountConsumed;
		/** Older files kept the whole offer here instead of its id. */
		FuOffer offer;
	}

	/** An offer read from the file. */
	private static final class Event
	{
		final int itemId;
		final FuOffer offer;
		final String uuid;
		/** Null when it has none that can be read. */
		final Long time;
		boolean dropped;

		Event(int itemId, FuOffer offer)
		{
			this.itemId = itemId;
			this.offer = offer;
			this.time = millis(offer.t);
			this.uuid = offer.uuid != null && !offer.uuid.isEmpty() ? offer.uuid : madeUpId(itemId, offer, time);
		}

		long time()
		{
			return time != null ? time : 0;
		}
	}

	private FuImport()
	{
	}

	/** Read every character's file in the folder. Files without trades are left out. */
	static Found read(Filepath folder, Gson gson)
	{
		Found found = new Found();
		if (folder == null || !folder.isDirectory()) return found;
		List<Filepath> files;
		try (Stream<Filepath> listed = folder.walk(1))
		{
			files = listed.filter(Filepath::isFile).collect(Collectors.toList());
		}
		catch (IOException | UncheckedIOException e)
		{
			// Unchecked when a file goes while the folder is being listed
			log.warn("Could not list the Flipping Utilities import folder", e);
			return found;
		}
		files.sort(Comparator.comparing(Filepath::getFileName));

		// Main file and backup per character, by lower-case name
		Map<String, Filepath> main = new TreeMap<>();
		Map<String, Filepath> backup = new HashMap<>();
		Map<String, String> names = new HashMap<>();
		for (Filepath f : files)
		{
			String file = f.getFileName();
			String lower = file.toLowerCase(Locale.ROOT);
			if (!lower.endsWith(JSON))
			{
				found.skipped.add(file + (lower.contains(JSON + ".")
						? ": an old copy Flipping Utilities kept, not read"
						: ": not a Flipping Utilities file"));
				continue;
			}
			if (lower.equals("accountwide.json"))
			{
				found.skipped.add(file + ": Flipping Utilities' settings, not a character's file");
				continue;
			}
			if (lower.endsWith(".special.json") || lower.startsWith("backupcheckpoints"))
			{
				found.skipped.add(file + ": Flipping Utilities' own records, not a character's file");
				continue;
			}
			boolean isBackup = lower.endsWith(BACKUP);
			String name = file.substring(0, file.length() - (isBackup ? BACKUP.length() : JSON.length()));
			String key = name.toLowerCase(Locale.ROOT);
			if (isBackup) backup.put(key, f);
			else
			{
				main.put(key, f);
				names.put(key, name);
			}
			names.putIfAbsent(key, name);
		}
		for (String key : backup.keySet()) main.putIfAbsent(key, null);

		for (Map.Entry<String, Filepath> e : main.entrySet())
		{
			String name = names.get(e.getKey());
			Filepath file = e.getValue();
			FileResult result = file != null ? readFile(file, gson) : null;
			boolean fromBackup = false;
			if (result == null && backup.containsKey(e.getKey()))
			{
				file = backup.get(e.getKey());
				result = readFile(file, gson);
				fromBackup = result != null;
			}
			if (result == null) found.unreadable.add(name);
			else if (result.notCharacter != null) found.skipped.add(file.getFileName() + ": " + result.notCharacter);
			else if (!result.parsed.trades.isEmpty() || !result.parsed.recipeFlips.isEmpty())
			{
				found.accounts.add(new Account(name, result.parsed.trades, result.parsed.recipeFlips, fromBackup));
			}
		}
		return found;
	}

	/** A file's contents, or why it isn't a character's file. */
	private static final class FileResult
	{
		Parsed parsed;
		String notCharacter;
	}

	/** Null if the file can't be read. */
	private static FileResult readFile(Filepath file, Gson gson)
	{
		try (Reader reader = file.openReader())
		{
			JsonElement tree = gson.fromJson(reader, JsonElement.class);
			FileResult result = new FileResult();
			result.notCharacter = whyNotCharacter(tree);
			if (result.notCharacter == null) result.parsed = build(gson.fromJson(tree, FuFile.class));
			return result;
		}
		catch (Exception e)
		{
			log.debug("Could not read Flipping Utilities file {}: {}", file, e.toString());
			return null;
		}
	}

	/** Parse one file's trades; null if it isn't a character's file. For tests. */
	static List<Trade> parse(String json, Gson gson)
	{
		Parsed parsed = parseFile(json, gson);
		return parsed != null ? parsed.trades : null;
	}

	/** Parse one file; null if it isn't a character's file. */
	static Parsed parseFile(String json, Gson gson)
	{
		JsonElement tree = gson.fromJson(json, JsonElement.class);
		return whyNotCharacter(tree) == null ? build(gson.fromJson(tree, FuFile.class)) : null;
	}

	/** Why a file isn't a character's file, or null if it is one. */
	private static String whyNotCharacter(JsonElement tree)
	{
		if (tree == null || !tree.isJsonObject()) return "not a character's file";
		JsonObject o = tree.getAsJsonObject();
		if (o.has("trades") || o.has("recipeFlipGroups")) return null;
		if (o.has("h") && o.has("id")) return "a single item exported from Flipping Utilities, not a character's file";
		return "not a character's file";
	}

	private static Parsed build(FuFile fu)
	{
		Parsed out = new Parsed();
		List<Event> events = new ArrayList<>();
		if (fu.trades != null)
		{
			for (FuTrade item : fu.trades)
			{
				if (item == null || item.h == null || item.h.sO == null) continue;
				for (FuOffer o : item.h.sO)
				{
					if (o == null) continue;
					int itemId = item.id > 0 ? item.id : o.id;
					if (itemId <= 0 || o.cQIT <= 0 || o.p <= 0) continue;
					events.add(new Event(itemId, o));
				}
			}
		}

		// Each id once, at the most it filled; ids should be unique, so this is only a safety net
		Map<String, Event> byId = new HashMap<>();
		for (Event e : events)
		{
			Event seen = byId.get(e.uuid);
			if (seen == null)
			{
				byId.put(e.uuid, e);
				continue;
			}
			out.sameId++;
			if (fuller(e, seen))
			{
				seen.dropped = true;
				byId.put(e.uuid, e);
			}
			else e.dropped = true;
		}

		// The same offer saved again as more of it filled: same item, slot, side and start
		Map<String, String> replacedBy = new HashMap<>();
		Map<String, Event> byOffer = new HashMap<>();
		for (Event e : events)
		{
			Long started = millis(e.offer.tradeStartedAt);
			if (e.dropped || e.offer.s == null || e.offer.s < 0 || started == null) continue;
			String key = e.itemId + "|" + e.offer.s + "|" + e.offer.b + "|" + started;
			Event seen = byOffer.get(key);
			if (seen == null)
			{
				byOffer.put(key, e);
				continue;
			}
			out.sameOffer++;
			Event drop = fuller(e, seen) ? seen : e;
			Event keep = drop == seen ? e : seen;
			drop.dropped = true;
			replacedBy.put(drop.uuid, keep.uuid);
			byOffer.put(key, keep);
		}

		Map<String, Event> live = new HashMap<>();
		for (Event e : events)
		{
			if (!e.dropped) live.put(e.uuid, e);
		}

		// Recipe flips, taking what each used off its offers as Flipping Utilities shows them
		Map<String, Integer> used = new HashMap<>();
		if (fu.recipeFlipGroups != null)
		{
			for (FuGroup group : fu.recipeFlipGroups)
			{
				if (group == null || group.recipeFlips == null) continue;
				for (FuRecipeFlip flip : group.recipeFlips)
				{
					if (flip == null) continue;
					Map<String, Integer> flipUses = new HashMap<>();
					List<RecipePart> inputs = parts(flip.inputs, live, replacedBy, flipUses, out);
					List<RecipePart> outputs = parts(flip.outputs, live, replacedBy, flipUses, out);
					if (inputs.isEmpty() && outputs.isEmpty()) continue;
					Long time = millis(flip.timeOfCreation);
					if (time == null)
					{
						time = 0L;
						for (RecipePart p : inputs) time = Math.max(time, p.time);
						for (RecipePart p : outputs) time = Math.max(time, p.time);
					}
					out.recipeFlips.add(new RecipeFlip(time, inputs, outputs, flip.coinCost));
					flipUses.forEach((id, n) -> used.merge(id, n, Integer::sum));
				}
			}
		}

		for (Event e : events)
		{
			if (e.dropped) continue;
			int left = e.offer.cQIT - used.getOrDefault(e.uuid, 0);
			if (left <= 0) continue;
			boolean approx = e.offer.s != null && e.offer.s == -1 || e.offer.beforeLogin || e.time == null;
			out.trades.add(new Trade(e.offer.b, e.itemId, left, e.offer.p * left, e.time(), e.uuid, approx));
		}
		// Oldest first; List.sort is stable, so ties keep the file's order
		out.trades.sort(Comparator.comparingLong(t -> t.time));
		out.recipeFlips.sort(Comparator.comparingLong(f -> f.time));
		return out;
	}

	/** One side of a recipe flip; links to offers no longer in the file are left out, as Flipping Utilities does. */
	private static List<RecipePart> parts(Map<String, Map<String, FuPart>> side, Map<String, Event> live,
			Map<String, String> replacedBy, Map<String, Integer> uses, Parsed out)
	{
		List<RecipePart> parts = new ArrayList<>();
		if (side == null) return parts;
		for (Map.Entry<String, Map<String, FuPart>> item : side.entrySet())
		{
			if (item.getValue() == null) continue;
			for (Map.Entry<String, FuPart> link : item.getValue().entrySet())
			{
				FuPart part = link.getValue();
				if (part == null || part.amountConsumed <= 0) continue;
				String uuid = part.offerUuid != null ? part.offerUuid
						: link.getKey() != null ? link.getKey()
						: part.offer != null ? part.offer.uuid : null;
				for (int i = 0; i < 8 && uuid != null && replacedBy.containsKey(uuid); i++) uuid = replacedBy.get(uuid);
				Event e = uuid != null ? live.get(uuid) : null;
				int n = part.amountConsumed;
				if (e != null)
				{
					parts.add(new RecipePart(e.itemId, n, e.offer.p * n, e.time()));
					uses.merge(uuid, n, Integer::sum);
				}
				else if (part.offer != null && part.offer.p > 0)
				{
					// An older file's own copy of an offer no longer in its history
					int itemId = part.offer.id > 0 ? part.offer.id : parseId(item.getKey());
					Long time = millis(part.offer.t);
					if (itemId > 0) parts.add(new RecipePart(itemId, n, part.offer.p * n, time != null ? time : 0));
					else out.brokenLinks++;
				}
				else out.brokenLinks++;
			}
		}
		return parts;
	}

	/** Whether a has filled more than b, or as much but later. */
	private static boolean fuller(Event a, Event b)
	{
		return a.offer.cQIT > b.offer.cQIT || a.offer.cQIT == b.offer.cQIT && a.time() > b.time();
	}

	/** An id for an offer saved without one, the same each time the file is read. */
	private static String madeUpId(int itemId, FuOffer o, Long time)
	{
		return "fu:" + itemId + ":" + (o.b ? "buy" : "sell") + ":" + time + ":" + o.s;
	}

	private static int parseId(String s)
	{
		try
		{
			return Integer.parseInt(s.trim());
		}
		catch (RuntimeException e)
		{
			return 0;
		}
	}

	/**
	 * A saved time in epoch millis, or null if there's none: a number of millis, a date string,
	 * or an object of seconds and nanos as older versions saved them.
	 */
	static Long millis(JsonElement e)
	{
		try
		{
			if (e == null || e.isJsonNull()) return null;
			if (e.isJsonPrimitive())
			{
				JsonPrimitive p = e.getAsJsonPrimitive();
				if (p.isNumber()) return p.getAsLong();
				if (!p.isString()) return null;
				String s = p.getAsString().trim();
				try
				{
					return Long.parseLong(s);
				}
				catch (NumberFormatException notMillis)
				{
					try
					{
						return Instant.parse(s).toEpochMilli();
					}
					catch (DateTimeParseException notInstant)
					{
						return OffsetDateTime.parse(s).toInstant().toEpochMilli();
					}
				}
			}
			if (e.isJsonObject())
			{
				JsonObject o = e.getAsJsonObject();
				if (!o.has("seconds")) return null;
				long nanos = o.has("nanos") ? o.get("nanos").getAsLong() : 0;
				return o.get("seconds").getAsLong() * 1000 + nanos / 1_000_000;
			}
		}
		catch (RuntimeException bad)
		{
			// A time that can't be read is left out
		}
		return null;
	}

	/**
	 * Several characters' files as one, for importing them all into the same account. An offer
	 * in more than one file is taken once, at the most it filled, and so is a recipe flip.
	 */
	static Account merge(String name, List<Account> accounts)
	{
		List<Trade> all = new ArrayList<>();
		List<RecipeFlip> allFlips = new ArrayList<>();
		boolean fromBackup = false;
		for (Account a : accounts)
		{
			all.addAll(a.trades);
			allFlips.addAll(a.recipeFlips);
			fromBackup |= a.fromBackup;
		}

		Map<String, Trade> fullest = new HashMap<>();
		for (Trade t : all)
		{
			if (t.uuid == null) continue;
			Trade seen = fullest.get(t.uuid);
			if (seen == null || t.quantity > seen.quantity) fullest.put(t.uuid, t);
		}
		List<Trade> trades = new ArrayList<>();
		for (Trade t : all)
		{
			// remove(key, value) takes each kept trade only once, even if a file was given twice
			if (t.uuid == null || fullest.remove(t.uuid, t)) trades.add(t);
		}
		trades.sort(Comparator.comparingLong(t -> t.time));

		Set<String> seenFlips = new HashSet<>();
		List<RecipeFlip> flips = new ArrayList<>();
		for (RecipeFlip f : allFlips)
		{
			if (seenFlips.add(flipKey(f))) flips.add(f);
		}
		flips.sort(Comparator.comparingLong(f -> f.time));
		return new Account(name, trades, flips, fromBackup);
	}

	/** The same recipe flip in two files: same time and same parts. */
	private static String flipKey(RecipeFlip f)
	{
		StringBuilder key = new StringBuilder().append(f.time).append(';').append(f.coinCost);
		for (RecipePart p : f.inputs) key.append(";i").append(partKey(p));
		for (RecipePart p : f.outputs) key.append(";o").append(partKey(p));
		return key.toString();
	}

	private static String partKey(RecipePart p)
	{
		return p.itemId + "," + p.quantity + "," + p.total + "," + p.time;
	}
}
