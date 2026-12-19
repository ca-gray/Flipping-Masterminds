package com.flippingmasterminds;

import net.runelite.client.util.QuantityFormatter;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** How the Profit tab writes amounts, prices, times and durations. */
final class ProfitFormat
{
	private ProfitFormat()
	{
	}

	static final DateTimeFormatter TIME_FMT =
			DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);
	static final DateTimeFormatter DAY_FMT =
			DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);
	static final DateTimeFormatter DATE_FMT =
			DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
	static final DateTimeFormatter SHORT_DATE_FMT =
			DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
	static final DateTimeFormatter CLOCK_FMT =
			DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

	/** An amount in short form, without a needless decimal: "318K" rather than "318.0K". */
	static String gp(long gp)
	{
		return FlippingMastermindsPanel.formatGp(gp).replaceAll("\\.0(?=[KMB]$)", "");
	}

	/** "+1.5M", "-950 gp". */
	static String signedGp(long gp)
	{
		return (gp > 0 ? "+" : "") + gp(gp);
	}

	/** Profit as a share of the cost: "+6.5%", "-3.3%". */
	static String percent(long profit, long cost)
	{
		return String.format(Locale.ROOT, "%+.1f%%", profit * 100.0 / cost);
	}

	/**
	 * A price per item, precise enough to tell a buy price from a sell price:
	 * "12,345", "142.8K", "1.385M", "160M".
	 */
	static String formatPrice(long gp)
	{
		if (gp < 100_000) return QuantityFormatter.formatNumber(gp);
		String s;
		if (gp < 1_000_000) s = String.format(Locale.ROOT, "%.1f", gp / 1_000.0);
		else if (gp < 1_000_000_000) s = String.format(Locale.ROOT, "%.3f", gp / 1_000_000.0);
		else s = String.format(Locale.ROOT, "%.3f", gp / 1_000_000_000.0);
		s = s.replaceAll("0+$", "").replaceAll("\\.$", "");
		return s + (gp < 1_000_000 ? "K" : gp < 1_000_000_000 ? "M" : "B");
	}

	/** "under 1m", "12m", "3h 05m", "2d 4h". */
	static String formatDuration(long ms)
	{
		long minutes = Math.max(0, ms) / 60_000;
		if (minutes < 1) return "under 1m";
		if (minutes < 60) return minutes + "m";
		long hours = minutes / 60;
		if (hours < 24) return hours + "h" + (minutes % 60 > 0 ? String.format(" %02dm", minutes % 60) : "");
		return (hours / 24) + "d" + (hours % 24 > 0 ? " " + (hours % 24) + "h" : "");
	}

	static String formatTime(long ms)
	{
		return TIME_FMT.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()));
	}

	/** An amount written out in full: "1,234,567 gp", "+52,000 gp". */
	static String fullGp(long gp, boolean signed)
	{
		return (signed && gp > 0 ? "+" : "") + QuantityFormatter.formatNumber(gp) + " gp";
	}

	/** Profit over the time it was held, per hour: "+690.2K/h". */
	static String perHour(long profit, long heldMs)
	{
		return signedGp(Math.round(profit * (double) TimeUnit.HOURS.toMillis(1) / heldMs)) + "/h";
	}

	/**
	 * Profit per item, as "+3 gp". Under 10 gp it has one decimal, so a big profit made a
	 * fraction of a coin at a time reads "+0.5 gp" rather than "0 gp".
	 */
	static String perItem(long profit, int quantity)
	{
		if (quantity <= 0) return "";
		if (Math.abs(profit) >= 10L * quantity) return fullGp(profit / quantity, true);
		double each = (double) profit / quantity;
		if (Math.abs(each) < 0.05) return "0 gp";
		return String.format(Locale.ROOT, "%+.1f gp", each);
	}

	/** "1,180 each · 30m ago": the price each, and how long ago it traded. The quantity is on the icon. */
	static String activityLine(long each, long time)
	{
		return formatPrice(each) + " each · "
				+ (time > 0 ? GeHistoryExtender.formatAge(System.currentTimeMillis() - time) : "time unknown");
	}
}
