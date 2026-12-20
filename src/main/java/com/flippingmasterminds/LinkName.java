package com.flippingmasterminds;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The name a linked flip is listed under. A breakdown (one item bought, several sold, such as an
 * armour set into its pieces) is named after the item bought. Otherwise it's from the items sold:
 * <ul>
 *   <li>one item: its name ("Ruby")</li>
 *   <li>doses, charges or trims of one item: the item without them ("Prayer potion" for
 *       Prayer potion(3) and Prayer potion(4))</li>
 *   <li>items sharing their first two words or more: those words ("Black d'hide" for Black
 *       d'hide body and Black d'hide chaps)</li>
 *   <li>anything else: the one that sold for the most, and how many others ("Ruby + 2 more")</li>
 * </ul>
 */
final class LinkName
{
	private LinkName()
	{
	}

	/**
	 * @param bought each buy's item name; names may repeat
	 * @param sold each sale's item name and what it sold for; names may repeat
	 */
	static String of(List<String> bought, List<Map.Entry<String, Long>> sold)
	{
		java.util.Set<String> in = new java.util.LinkedHashSet<>(bought);
		java.util.Set<String> out = new java.util.LinkedHashSet<>();
		for (Map.Entry<String, Long> e : sold) out.add(e.getKey());
		if (in.size() == 1 && out.size() > 1) return in.iterator().next();
		return of(sold);
	}

	/**
	 * @param sold each sale's item name and what it sold for; names may repeat
	 */
	static String of(List<Map.Entry<String, Long>> sold)
	{
		// Each item once, with what it sold for in all
		Map<String, Long> byName = new LinkedHashMap<>();
		for (Map.Entry<String, Long> e : sold)
		{
			byName.merge(e.getKey(), e.getValue(), Long::sum);
		}
		if (byName.isEmpty()) return "Linked flip";
		List<String> names = new ArrayList<>(byName.keySet());
		if (names.size() == 1) return names.get(0);

		// Prayer potion(4) and Prayer potion(3): the same item in different doses
		String base = base(names.get(0));
		boolean sameBase = !base.isEmpty();
		for (String n : names)
		{
			if (!base(n).equalsIgnoreCase(base)) sameBase = false;
		}
		if (sameBase) return base;

		// At least two words in common at the start
		String[] first = base(names.get(0)).split("\\s+");
		int common = first.length;
		for (String n : names)
		{
			String[] words = base(n).split("\\s+");
			int i = 0;
			while (i < common && i < words.length && words[i].equalsIgnoreCase(first[i])) i++;
			common = i;
		}
		if (common >= 2) return String.join(" ", java.util.Arrays.copyOf(first, common));

		String biggest = names.get(0);
		for (String n : names)
		{
			if (byName.get(n) > byName.get(biggest)) biggest = n;
		}
		return biggest + " + " + (names.size() - 1) + " more";
	}

	/** The name without what's in brackets at its end: "Prayer potion(4)" is "Prayer potion". */
	static String base(String name)
	{
		String s = name.trim();
		while (s.endsWith(")") && s.lastIndexOf('(') > 0)
		{
			s = s.substring(0, s.lastIndexOf('(')).trim();
		}
		return s;
	}
}
