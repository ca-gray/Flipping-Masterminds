package com.flippingmasterminds;

import com.flippingmasterminds.FlipMatching.OtherLot;
import com.flippingmasterminds.FlipTracker.Claim;
import com.flippingmasterminds.FlipTracker.Data;
import com.flippingmasterminds.FlipTracker.Lot;
import net.runelite.client.util.Filepath;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Stock shared between the player's accounts: what one account's sales may take from another's
 * stock, and how those claims are settled. Each account only ever changes its own ledger.
 *
 * {@link FlipTracker} calls these under its lock, with the logged-in account's hash and ledger,
 * the ledger files in the folder, and how it reads another account's ledger from its file.
 */
final class ClaimSettlement
{
	private ClaimSettlement()
	{
	}

	/**
	 * The item's stock on the player's other accounts in the market, oldest first, less what's
	 * claimed. Imported placeholders aren't anyone's stock yet, and stock the account would let
	 * go as too old when it next loads is left out.
	 */
	static List<OtherLot> otherStock(long accountHash, Data data, Map<Long, Filepath> savedAccounts,
									 BiFunction<Long, Filepath, Data> readOther, Market market, int itemId, long now)
	{
		List<OtherLot> out = new ArrayList<>();
		for (Map.Entry<Long, Filepath> saved : savedAccounts.entrySet())
		{
			long hash = saved.getKey();
			if (hash == accountHash) continue;
			Data d = readOther.apply(hash, saved.getValue());
			if (d == null || d.placeholder) continue;
			boolean expiring = LedgerRules.expiring(d, now, 0);
			Map<Long, Integer> claimed = pendingClaims(accountHash, data, savedAccounts, readOther, hash, d);
			for (Lot lot : d.lots)
			{
				if (lot.itemId != itemId || lot.market() != market) continue;
				if (expiring && LedgerRules.staleLot(lot, now)) continue;
				int available = lot.quantity - claimed.getOrDefault(lot.id, 0);
				if (available > 0) out.add(new OtherLot(hash, lot, available));
			}
		}
		// Stock of unknown age counts as the oldest
		out.sort(Comparator.comparingLong(o -> o.lot.time));
		return out;
	}

	/**
	 * How much of each of an account's lots other accounts' sales have claimed that it hasn't
	 * taken off yet, by lot.
	 */
	static Map<Long, Integer> pendingClaims(long accountHash, Data data, Map<Long, Filepath> savedAccounts,
											BiFunction<Long, Filepath, Data> readOther, long owner, Data ownerData)
	{
		Map<Long, Integer> out = new HashMap<>();
		if (data != null && owner != accountHash) addPending(out, accountHash, data, owner, ownerData);
		for (Map.Entry<Long, Filepath> saved : savedAccounts.entrySet())
		{
			long hash = saved.getKey();
			if (hash == owner || hash == accountHash) continue;
			Data d = readOther.apply(hash, saved.getValue());
			if (d != null) addPending(out, hash, d, owner, ownerData);
		}
		return out;
	}

	private static void addPending(Map<Long, Integer> out, long claimant, Data claimantData, long owner, Data ownerData)
	{
		for (Claim c : claimantData.claims)
		{
			if (c.account == owner && !ownerData.appliedClaims.contains(c.key(claimant)))
			{
				out.merge(c.lotId, c.quantity, Integer::sum);
			}
		}
	}

	/**
	 * Bring the logged-in account up to date with the player's other accounts: take off its stock
	 * what their sales claimed, and forget claims of its own once the account they're on has
	 * taken them off. Only this account's ledger is changed.
	 *
	 * @return whether anything changed
	 */
	static boolean settle(long accountHash, Data data, Map<Long, Filepath> savedAccounts,
						  BiFunction<Long, Filepath, Data> readOther)
	{
		boolean changed = false;
		Set<String> stillClaimed = new HashSet<>();
		boolean allRead = true;
		for (Map.Entry<Long, Filepath> saved : savedAccounts.entrySet())
		{
			long hash = saved.getKey();
			if (hash == accountHash) continue;
			Data d = readOther.apply(hash, saved.getValue());
			if (d == null)
			{
				allRead = false;
				continue;
			}
			// Claims on this account's stock
			for (Claim c : d.claims)
			{
				if (c.account != accountHash) continue;
				String key = c.key(hash);
				stillClaimed.add(key);
				if (data.appliedClaims.add(key))
				{
					FlipMatching.takeOff(data, c.lotId, c.quantity);
					changed = true;
				}
			}
			// This account's claims that account has taken off
			changed |= data.claims.removeIf(c -> c.account == hash && d.appliedClaims.contains(c.key(accountHash)));
		}
		// A claim the other account no longer lists has been settled on both sides
		if (allRead) changed |= data.appliedClaims.retainAll(stillClaimed);
		// Claims on an account whose ledger is gone can never be settled. An empty listing may
		// only mean the folder couldn't be read, so nothing is let go then.
		Map<Long, Filepath> saved = savedAccounts;
		if (!saved.isEmpty()) changed |= data.claims.removeIf(c -> !saved.containsKey(c.account));
		return changed;
	}
}
