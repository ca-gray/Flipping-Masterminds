package com.flippingmasterminds;

import net.runelite.client.util.Filepath;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link FlipTracker}'s writes of the ledger files, and what it knows of each file: as this
 * client last read or wrote it, so a save another RuneLite client made since is noticed and
 * never written over. Safe to call from any thread.
 */
final class LedgerSaves
{
	/** How a save went. */
	enum Saved
	{
		WRITTEN,
		/** A newer save of the account's ledger was written already. */
		SUPERSEDED,
		/** Another client has saved the file since this one last read or wrote it. */
		CHANGED_ELSEWHERE,
		FAILED,
	}

	/** Plugin data directory, or null if it couldn't be opened (the ledger is then kept in memory only). */
	private final Filepath directory;
	/** The ledgers in it, one per account. Writes are made one at a time, locked on this. */
	private final AccountFiles files;
	/** The count of the newest ledger written for each account. Locked on {@link #files}. */
	private final Map<Long, Long> savesWritten = new HashMap<>();
	/** Each account's ledger file as this client last read or wrote it, and its stamp then. */
	private final Map<Long, Filepath> fileOf = new ConcurrentHashMap<>();
	private final Map<Long, AccountFiles.Stamp> seen = new ConcurrentHashMap<>();
	/** Each account's ledger file's stamp when this client last wrote it. */
	private final Map<Long, AccountFiles.Stamp> wrote = new ConcurrentHashMap<>();

	LedgerSaves(Filepath directory, AccountFiles files)
	{
		this.directory = directory;
		this.files     = files;
	}

	/** The account's ledger file as this client last read or wrote it; null if none. */
	Filepath fileOf(long hash)
	{
		return fileOf.get(hash);
	}

	/** The account's ledger file's stamp when this client last read or wrote it; null if none. */
	AccountFiles.Stamp seen(long hash)
	{
		return seen.get(hash);
	}

	/** The account's ledger file's stamp when this client last wrote it; null if none. */
	AccountFiles.Stamp wrote(long hash)
	{
		return wrote.get(hash);
	}

	/** Note an account's ledger file and its stamp, as this client read or wrote it. */
	void remember(long hash, Filepath file, AccountFiles.Stamp stamp, boolean written)
	{
		fileOf.put(hash, file);
		if (stamp != null) seen.put(hash, stamp);
		else seen.remove(hash);
		if (!written) return;
		if (stamp != null) wrote.put(hash, stamp);
		else wrote.remove(hash);
	}

	void forget(long hash)
	{
		fileOf.remove(hash);
		seen.remove(hash);
	}

	/**
	 * Whether the account's ledger file has been saved by someone else since this client last read
	 * or wrote it: its time or size differ. One look at the file it had, unless it has since gone
	 * or been renamed.
	 */
	boolean changedElsewhere(long hash)
	{
		if (directory == null) return false;
		AccountFiles.Stamp stamp = AccountFiles.stamp(fileOf.get(hash));
		if (stamp == null) stamp = AccountFiles.stamp(files.find(hash));
		return !Objects.equals(stamp, seen.get(hash));
	}

	/**
	 * Write a ledger, unless a newer one of the account's has been written meanwhile.
	 *
	 * @param save  the ledger's count, from when it was turned into text
	 * @param guard don't write over a file another client has saved since this one read or wrote it
	 */
	Saved store(long hash, String name, String json, long save, boolean guard)
	{
		synchronized (files)
		{
			Long newest = savesWritten.get(hash);
			if (newest != null && newest > save) return Saved.SUPERSEDED;
			if (guard && changedElsewhere(hash)) return Saved.CHANGED_ELSEWHERE;
			Filepath file = files.write(hash, name, json);
			if (file == null) return Saved.FAILED;
			savesWritten.put(hash, save);
			remember(hash, file, AccountFiles.stamp(file), true);
			return Saved.WRITTEN;
		}
	}
}
