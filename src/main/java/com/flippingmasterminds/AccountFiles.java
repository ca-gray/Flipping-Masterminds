package com.flippingmasterminds;

import com.google.gson.*;
import com.google.gson.stream.MalformedJsonException;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import java.util.stream.Stream;

/**
 * One kind of per-account file in the plugin's data folder, such as {@code flips-Woox-1234.json}.
 *
 * The account hash at the end of the name is what a file belongs to; the character name before
 * it is only there so people can tell the files apart. A character's name can change, so a file
 * is always found by its hash, and is renamed to the current name the next time it is saved.
 * Files from before names were added ({@code flips-1234.json}) are found the same way.
 */
@Slf4j
class AccountFiles
{
	private final Filepath directory;
	private final String prefix;
	/** prefix-[name-]hash.json. The name is matched as short as can be, so a negative hash keeps its sign. */
	private final Pattern pattern;
	/** A temp file a write leaves behind if it is cut off: prefix-[name-]hash.json, digits, .tmp. */
	private final Pattern tempPattern;
	/** Whether leftover temp files have been looked for yet. */
	private volatile boolean tempsCleared;

	/** Temp files older than this are left over from a write that was cut off. */
	static final long OLD_TEMP_MS = TimeUnit.HOURS.toMillis(1);

	/**
	 * A file that is there but couldn't be read just now, such as one locked by another program.
	 * It is left where it is, and must not be written over.
	 */
	static final class Unreadable extends RuntimeException
	{
		Unreadable(String message, Throwable cause)
		{
			super(message, cause);
		}
	}

	AccountFiles(Filepath directory, String prefix)
	{
		this.directory = directory;
		this.prefix = prefix;
		this.pattern = Pattern.compile(Pattern.quote(prefix) + "-(?:(.+?)-)?(-?\\d+)\\.json");
		this.tempPattern = Pattern.compile(Pattern.quote(prefix) + "-.*\\.json\\d*\\.tmp");
	}

	/** The name a file of this kind has for an account: with the character's name in it when known. */
	String fileName(long hash, String characterName)
	{
		String name = safeName(characterName);
		return prefix + "-" + (name.isEmpty() ? "" : name + "-") + hash + ".json";
	}

	/**
	 * A character name as it goes in a file name: spaces as underscores, and nothing but letters,
	 * digits, underscores and hyphens. A hyphen at the end is dropped, so the hash after it can't
	 * be mistaken for a negative one.
	 */
	static String safeName(String characterName)
	{
		if (characterName == null) return "";
		String s = characterName.replace('\u00A0', ' ').trim().replace(' ', '_').replaceAll("[^A-Za-z0-9_-]", "");
		while (s.endsWith("-")) s = s.substring(0, s.length() - 1);
		return s;
	}

	/** The account a file belongs to, or null if it isn't a file of this kind. */
	Long hashOf(String fileName)
	{
		Matcher m = pattern.matcher(fileName);
		if (!m.matches()) return null;
		try
		{
			return Long.parseLong(m.group(2));
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * Every account with a file of this kind, and its file. Should an account have two (a save cut
	 * off between writing the new name and removing the old), the newer one.
	 */
	Map<Long, Filepath> all()
	{
		Map<Long, Filepath> out = new HashMap<>();
		listed = list(out);
		return out;
	}

	/** Whether the last {@link #all} saw the whole folder; if not, an account missing from it may still have a file. */
	volatile boolean listed = true;

	/** Fill in {@link #all}; false if the folder couldn't be listed to the end. */
	boolean list(Map<Long, Filepath> out)
	{
		if (directory == null || !directory.isDirectory()) return true;
		boolean whole = true;
		List<Filepath> temps = new ArrayList<>();
		boolean clearTemps = !tempsCleared;
		tempsCleared = true;
		try (Stream<Filepath> files = directory.walk(1))
		{
			files.forEach(f ->
			{
				if (clearTemps && tempPattern.matcher(f.getFileName()).matches()) temps.add(f);
				Long hash = hashOf(f.getFileName());
				if (hash == null) return;
				Filepath had = out.get(hash);
				if (had != null)
				{
					// Only the rare second file is worth asking the disk about
					FileTime time = modified(f);
					FileTime hadTime = modified(had);
					if (time == null || hadTime != null && time.compareTo(hadTime) <= 0) return;
				}
				out.put(hash, f);
			});
		}
		catch (IOException | UncheckedIOException e)
		{
			// Unchecked when a file goes while the folder is being listed
			log.debug("Could not list {} files: {}", prefix, e.toString());
			whole = false;
		}
		if (!temps.isEmpty()) deleteOldTemps(temps);
		return whole;
	}

	/** Remove temp files left by writes that were cut off, once they are old enough not to be in use. */
	private void deleteOldTemps(List<Filepath> temps)
	{
		long now = System.currentTimeMillis();
		for (Filepath f : temps)
		{
			FileTime time = modified(f);
			if (time == null || now - time.toMillis() < OLD_TEMP_MS) continue;
			try
			{
				f.deleteIfExists();
			}
			catch (IOException e)
			{
				log.debug("Could not remove leftover temp file {}: {}", f, e.toString());
			}
		}
	}

	/** The account's file, or null if it has none (or there's no data folder). */
	Filepath find(long hash)
	{
		return all().get(hash);
	}

	/**
	 * Read the account's file, or null if it has none. A file that isn't valid JSON is moved aside
	 * as .bad-time and null returned; one that is there but can't be read just now is left alone.
	 *
	 * @throws Unreadable if the file couldn't be read (such as when it is locked), or a broken one
	 *                    couldn't be moved aside. Don't write over the account's file then.
	 */
	<T> T read(long hash, Gson gson, Class<T> type)
	{
		Map<Long, Filepath> found = new HashMap<>();
		if (!list(found) && !found.containsKey(hash)) throw new Unreadable("Could not list the data folder", null);
		return read(found.get(hash), gson, type);
	}

	<T> T read(Filepath file, Gson gson, Class<T> type)
	{
		if (file == null || !file.exists()) return null;
		try (Reader reader = file.openReader())
		{
			return gson.fromJson(reader, type);
		}
		catch (NoSuchFileException e)
		{
			// Gone since it was found
			return null;
		}
		catch (JsonIOException e)
		{
			throw new Unreadable("Could not read " + file, e);
		}
		catch (JsonParseException | IllegalStateException e)
		{
			if (readError(e)) throw new Unreadable("Could not read " + file, e);
			log.warn("Could not read {}; setting it aside", file, e);
			setAside(file);
			return null;
		}
		catch (IOException | RuntimeException e)
		{
			// Anything else is kept as it is, rather than taken for a broken file
			throw new Unreadable("Could not read " + file, e);
		}
	}

	/**
	 * Whether Gson's error is really the disk failing part way through. Gson reports those as
	 * broken JSON; broken JSON itself comes as a MalformedJsonException, and a cut-off file as an
	 * EOFException.
	 */
	private static boolean readError(RuntimeException e)
	{
		Throwable cause = e.getCause();
		return cause instanceof IOException && !(cause instanceof MalformedJsonException) && !(cause instanceof EOFException);
	}

	/** Move a broken file to a name of its own, so the next save can't replace it and an older one is kept. */
	private void setAside(Filepath file)
	{
		long time = System.currentTimeMillis();
		for (int i = 0; ; i++)
		{
			try
			{
				file.moveTo(directory.joinSegment(file.getFileName() + ".bad-" + (time + i)));
				return;
			}
			catch (FileAlreadyExistsException e)
			{
				if (i >= 100) throw new Unreadable("Could not set aside broken file " + file, e);
			}
			catch (IOException e)
			{
				throw new Unreadable("Could not set aside broken file " + file, e);
			}
		}
	}

	/**
	 * Save an account's file under the name it should have now, then remove its file under any
	 * other name. Written to a temp file first and swapped in, so a crash never leaves a
	 * half-written file and overlapping writers never share one.
	 *
	 * @return the file written, or null if it couldn't be
	 */
	Filepath write(long hash, String characterName, String json)
	{
		if (directory == null) return null;
		Filepath file = directory.joinSegment(fileName(hash, characterName));
		try
		{
			directory.createDirectories();
			Filepath tmp = directory.createTempFile(file.getFileName(), ".tmp");
			try
			{
				tmp.write(json.getBytes(StandardCharsets.UTF_8));
				tmp.moveTo(file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			}
			finally
			{
				tmp.deleteIfExists();
			}
		}
		catch (IOException e)
		{
			log.warn("Could not write {}", file, e);
			return null;
		}
		try
		{
			deleteExcept(hash, file.getFileName());
		}
		catch (RuntimeException e)
		{
			// The file is written; an old one left behind is only removed next time
			log.warn("Could not remove old {} files of {}", prefix, hash, e);
		}
		return file;
	}

	/** Remove the account's files of this kind, under whatever names. */
	void delete(long hash)
	{
		deleteExcept(hash, null);
	}

	private void deleteExcept(long hash, String keep)
	{
		if (directory == null || !directory.isDirectory()) return;
		List<Filepath> old = new ArrayList<>();
		try (Stream<Filepath> files = directory.walk(1))
		{
			files.forEach(f ->
			{
				Long h = hashOf(f.getFileName());
				if (h != null && h == hash && !f.getFileName().equals(keep)) old.add(f);
			});
		}
		catch (IOException | UncheckedIOException e)
		{
			log.debug("Could not list {} files: {}", prefix, e.toString());
		}
		for (Filepath f : old)
		{
			try
			{
				f.deleteIfExists();
			}
			catch (IOException e)
			{
				log.warn("Could not remove old file {}", f, e);
			}
		}
	}

	/**
	 * What a file looked like when last seen: when it changed and how big it is. The size is
	 * compared too, as some file systems only keep the time to a second or two, and a save made
	 * in the same moment would otherwise look unchanged.
	 */
	static final class Stamp
	{
		final long time;
		final long size;

		Stamp(long time, long size)
		{
			this.time = time;
			this.size = size;
		}

		@Override
		public boolean equals(Object o)
		{
			if (!(o instanceof Stamp)) return false;
			Stamp s = (Stamp) o;
			return time == s.time && size == s.size;
		}

		@Override
		public int hashCode()
		{
			return Long.hashCode(time) * 31 + Long.hashCode(size);
		}

		@Override
		public String toString()
		{
			return time + "/" + size;
		}
	}

	/** The file's stamp, or null if it isn't there or can't be looked at. */
	static Stamp stamp(Filepath file)
	{
		if (file == null) return null;
		try
		{
			return new Stamp(file.getLastModifiedTime().toMillis(), file.size());
		}
		catch (IOException | RuntimeException e)
		{
			return null;
		}
	}

	static FileTime modified(Filepath file)
	{
		try
		{
			return file.getLastModifiedTime();
		}
		catch (IOException e)
		{
			return null;
		}
	}
}
