package com.flippingmasterminds;

import com.google.gson.Gson;
import net.runelite.client.util.Filepath;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;

import static org.junit.Assert.*;

public class AccountFilesTest
{
	@Rule
	public TemporaryFolder tmp = new TemporaryFolder();

	private AccountFiles files()
	{
		return new AccountFiles(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), "flips");
	}

	@Test
	public void theNameMakesASafeFileName()
	{
		AccountFiles f = files();
		assertEquals("flips-Woox-42.json", f.fileName(42, "Woox"));
		assertEquals("flips-Iron_Woox-42.json", f.fileName(42, "Iron\u00A0Woox"));
		assertEquals("flips-42.json", f.fileName(42, null));
		assertEquals("flips-42.json", f.fileName(42, "  "));
		assertEquals("flips-ab-42.json", f.fileName(42, "a/b-"));
	}

	@Test
	public void theHashIsReadBackWhateverTheName()
	{
		AccountFiles f = files();
		assertEquals(Long.valueOf(42), f.hashOf("flips-42.json"));
		assertEquals(Long.valueOf(-42), f.hashOf("flips--42.json"));
		assertEquals(Long.valueOf(42), f.hashOf("flips-Woox-42.json"));
		assertEquals(Long.valueOf(-42), f.hashOf("flips-Woox--42.json"));
		assertEquals(Long.valueOf(42), f.hashOf("flips-a-1-b-42.json"));
		assertEquals(Long.valueOf(42), f.hashOf("flips-007-42.json"));
		assertEquals(Long.valueOf(42), f.hashOf(f.fileName(42, "x-1")));
		assertNull(f.hashOf("flips-Woox-42.json.bad"));
		assertNull(f.hashOf("flips-Woox-42.json.bad-1765000000000"));
		assertNull(f.hashOf("flips-Woox-42.json1234567890.tmp"));
		assertNull(f.hashOf("flips-Woox-42.json.before-fu-import"));
		assertNull(f.hashOf("ge-history-42.json"));
		assertNull(f.hashOf("flips-Woox.json"));
	}

	@Test
	public void aNameChangeRenamesTheFile() throws Exception
	{
		AccountFiles f = files();
		f.write(42, "Woox", "{\"v\":1}");
		f.write(42, "Woox_Two", "{\"v\":2}");
		assertFalse(new File(tmp.getRoot(), "flips-Woox-42.json").exists());
		assertTrue(new File(tmp.getRoot(), "flips-Woox_Two-42.json").exists());
		assertEquals("flips-Woox_Two-42.json", f.find(42).getFileName());
	}

	@Test
	public void aFileFromBeforeNamesIsFoundAndRenamedOnSave() throws Exception
	{
		Files.write(new File(tmp.getRoot(), "flips-42.json").toPath(), "{\"v\":1}".getBytes(StandardCharsets.UTF_8));
		Files.write(new File(tmp.getRoot(), "flips-7.json").toPath(), "{\"v\":1}".getBytes(StandardCharsets.UTF_8));
		AccountFiles f = files();
		assertEquals("flips-42.json", f.find(42).getFileName());
		f.write(42, "Woox", "{\"v\":2}");
		assertFalse(new File(tmp.getRoot(), "flips-42.json").exists());
		assertTrue("another account's file is left alone", new File(tmp.getRoot(), "flips-7.json").exists());
		assertEquals(2, f.all().size());
	}

	private String[] setAside()
	{
		String[] names = tmp.getRoot().list((dir, name) -> name.startsWith("flips-Woox-9.json.bad-"));
		Arrays.sort(names);
		return names;
	}

	@Test
	public void aBrokenFileIsSetAsideWithoutReplacingAnOlderOne() throws Exception
	{
		File file = new File(tmp.getRoot(), "flips-Woox-9.json");
		Files.write(file.toPath(), "{not json".getBytes(StandardCharsets.UTF_8));
		assertNull(files().read(9, new Gson(), Object.class));
		assertFalse(file.exists());
		assertEquals(1, setAside().length);

		Files.write(file.toPath(), "[1, oops".getBytes(StandardCharsets.UTF_8));
		assertNull(files().read(9, new Gson(), Object.class));
		assertEquals("the older broken file is kept", 2, setAside().length);
		assertNull("set-aside files aren't the account's", files().find(9));
	}

	@Test
	public void aFileThatCantBeReadIsLeftWhereItIs() throws Exception
	{
		// A folder under the file's name can't be read, as a locked file can't
		File file = new File(tmp.getRoot(), "flips-Woox-9.json");
		assertTrue(file.mkdir());
		try
		{
			files().read(9, new Gson(), Object.class);
			fail("expected Unreadable");
		}
		catch (AccountFiles.Unreadable expected)
		{
		}
		assertTrue(file.isDirectory());
		assertEquals(0, setAside().length);
	}

	@Test
	public void noFileReadsAsNull()
	{
		assertNull(files().read(9, new Gson(), Object.class));
	}

	@Test
	public void leftoverTempFilesAreRemovedOnceAnHourOld() throws Exception
	{
		File old = new File(tmp.getRoot(), "flips-Woox-9.json123456.tmp");
		File fresh = new File(tmp.getRoot(), "flips-Woox-9.json654321.tmp");
		File other = new File(tmp.getRoot(), "ge-history-9.json123456.tmp");
		for (File f : new File[]{old, fresh, other})
		{
			Files.write(f.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
		}
		FileTime twoHoursAgo = FileTime.fromMillis(System.currentTimeMillis() - 2 * AccountFiles.OLD_TEMP_MS);
		Files.setLastModifiedTime(old.toPath(), twoHoursAgo);
		Files.setLastModifiedTime(other.toPath(), twoHoursAgo);

		files().all();
		assertFalse(old.exists());
		assertTrue("may still be being written", fresh.exists());
		assertTrue("another kind of file's", other.exists());
	}

	@Test
	public void deleteRemovesTheAccountsFilesOnly() throws Exception
	{
		AccountFiles f = files();
		f.write(42, "Woox", "{}");
		f.write(-42, "Other", "{}");
		f.delete(42);
		assertNull(f.find(42));
		assertNotNull(f.find(-42));
	}

	@Test
	public void aStampTellsSavesInTheSameMomentApartBySize() throws Exception
	{
		File file = tmp.newFile("flips-42.json");
		Filepath path = Filepath.Unchecked.getRooted(file.toPath());
		Files.write(file.toPath(), "{}".getBytes(StandardCharsets.UTF_8));
		Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(1_700_000_000_000L));
		AccountFiles.Stamp before = AccountFiles.stamp(path);
		assertNotNull(before);
		assertEquals(before, AccountFiles.stamp(path));

		Files.write(file.toPath(), "{\"a\":1}".getBytes(StandardCharsets.UTF_8));
		Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(1_700_000_000_000L));
		assertNotEquals(before, AccountFiles.stamp(path));
		assertTrue(file.delete());
		assertNull(AccountFiles.stamp(path));
	}

	@Test
	public void anAccountMissingFromHalfAListingIsNotTakenForANewOne()
	{
		AccountFiles f = new AccountFiles(Filepath.Unchecked.getRooted(tmp.getRoot().toPath()), "flips")
		{
			@Override
			boolean list(java.util.Map<Long, Filepath> out)
			{
				return false;
			}
		};
		assertThrows(AccountFiles.Unreadable.class, () -> f.read(42, new Gson(), Object.class));
		f.all();
		assertFalse(f.listed);
		assertNull("really has none", files().read(42, new Gson(), Object.class));
	}
}
