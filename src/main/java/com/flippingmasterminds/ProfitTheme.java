package com.flippingmasterminds;

import net.runelite.client.ui.ColorScheme;

import java.awt.Color;

/**
 * Colour themes for the Profit tab, unlocked by the ranks a player has reached. Each rank
 * colour becomes available once any rank of that colour is reached on either ladder, lower
 * ranks included, so everyone starts with brown (Exit Liq and Pennies).
 *
 * A theme recolours the whole tab: a deep background in its colour with a glow of it across
 * the top, cards in a lighter shade edged in the colour, and every button, highlight, line and
 * title in it. Profit stays green, loss red, and rank badges keep their own colours, so the
 * figures read the same in every theme.
 */
public enum ProfitTheme
{
	DEFAULT("Default", null, null, null, null, null),
	BROWN("Exit Liq/Pennies", new Color(30, 22, 16), new Color(50, 37, 27), new Color(225, 168, 108),
			Ranks.Play.EXIT_LIQ, Ranks.Total.PENNIES),
	BLUE("Mercher/Trader", new Color(13, 19, 33), new Color(22, 34, 56), new Color(105, 170, 255),
			Ranks.Play.MERCHER, Ranks.Total.TRADER),
	ORANGE("Elite/Broker", new Color(31, 19, 9), new Color(52, 32, 15), new Color(255, 160, 60),
			Ranks.Play.ELITE, Ranks.Total.BROKER),
	YELLOW("Midas/Tycoon", new Color(29, 26, 9), new Color(48, 43, 15), new Color(250, 215, 80),
			Ranks.Play.MIDAS, Ranks.Total.TYCOON),
	GREEN("Mastermind/Magnate", new Color(9, 27, 20), new Color(16, 44, 32), new Color(85, 215, 150),
			Ranks.Play.MASTERMIND, Ranks.Total.MAGNATE),
	PINK("Mogul", new Color(31, 11, 25), new Color(52, 19, 42), new Color(250, 130, 200),
			null, Ranks.Total.MOGUL),
	// Black: near-black with gold, like the Kingpin badge's edge, as a black accent wouldn't show
	BLACK("Kingpin", new Color(7, 7, 8), new Color(20, 19, 17), new Color(236, 196, 90),
			null, Ranks.Total.KINGPIN),
	// Red on black, unlocked by the code from the Discord rather than by a rank. Its red is
	// deeper than a loss's, so a loss still reads as one
	SUPREME("Supreme", new Color(10, 5, 6), new Color(28, 11, 13), new Color(220, 30, 48), true),
	// Icy blue and white on a winter night's navy, with snow falling behind the header; by code too
	SNOWFALL("Snowfall", new Color(9, 15, 28), new Color(19, 30, 50), new Color(185, 222, 255), true),
	// Near-black and a soft white, with the colours of the rainbow round every card's outline; by code too
	RAINBOW("Rainbow", new Color(8, 8, 10), new Color(21, 21, 25), new Color(228, 228, 238), true);

	private final String label;
	/** The tab's background. */
	private final Color background;
	/** Cards and buttons; a little lighter under the mouse. */
	private final Color surface;
	private final Color surfaceHover;
	/** Card edges. */
	private final Color edge;
	/** Dividers, tracks and the selected period's chip. */
	private final Color line;
	/** Buttons, highlights and the title; bright enough to read on the background. */
	private final Color accent;
	private final Color title;
	/** The small headings over a card's details: the theme's colour, a little softer than its buttons. */
	private final Color heading;
	/** The glow across the top of the tab; null for none. */
	private final Color glow;
	/** Kingpin's gold: the light top and the deep bottom of its gold-foil rims and selections. */
	static final Color GOLD_LIGHT = new Color(255, 226, 140);
	static final Color GOLD_DEEP = new Color(176, 124, 38);
	/** Unlocked by a code typed in the settings (see {@link ThemeCodes}), not by a rank. */
	final boolean byCode;
	/** The play rank that unlocks it, or null if only a profit rank does. */
	private final Ranks.Play play;
	/** The profit rank that unlocks it, or null if none does. */
	private final Ranks.Total total;

	ProfitTheme(String label, Color background, Color surface, Color accent, boolean byCode)
	{
		this(label, background, surface, accent, null, null, byCode);
	}

	ProfitTheme(String label, Color background, Color surface, Color accent, Ranks.Play play, Ranks.Total total)
	{
		this(label, background, surface, accent, play, total, false);
	}

	ProfitTheme(String label, Color background, Color surface, Color accent, Ranks.Play play, Ranks.Total total,
			boolean byCode)
	{
		this.label = label;
		this.byCode = byCode;
		this.play = play;
		this.total = total;
		if (background == null)
		{
			// RuneLite's own look, as before themes
			this.background = ColorScheme.DARK_GRAY_COLOR;
			this.surface = ColorScheme.DARKER_GRAY_COLOR;
			this.surfaceHover = ColorScheme.DARKER_GRAY_HOVER_COLOR;
			this.edge = ColorScheme.DARK_GRAY_COLOR;
			this.line = ColorScheme.MEDIUM_GRAY_COLOR;
			this.accent = ColorScheme.BRAND_ORANGE;
			this.title = Color.WHITE;
			// A soft gold, warmer than RuneLite's orange buttons
			this.heading = new Color(214, 178, 100);
			this.glow = null;
			return;
		}
		this.background = background;
		this.surface = surface;
		this.surfaceHover = mix(surface, accent, 0.10);
		this.edge = alpha(accent, 90);
		this.line = mix(background, accent, 0.35);
		this.accent = accent;
		this.title = accent;
		// Kingpin's are its light gold, as on its foil
		this.heading = total == Ranks.Total.KINGPIN ? new Color(255, 226, 140) : mix(accent, surface, 0.15);
		// Kingpin's black needs a stronger glow to read as gold-lit rather than plain dark
		// Supreme's near-black too
		this.glow = mix(background, accent, total == Ranks.Total.KINGPIN || byCode ? 0.45 : 0.30);
	}

	/** The tab's background. */
	Color background()
	{
		return background;
	}

	/** Cards and buttons. */
	Color surface()
	{
		return surface;
	}

	/** A card or button under the mouse. */
	Color surfaceHover()
	{
		return surfaceHover;
	}

	/** Card edges. */
	Color edge()
	{
		return edge;
	}

	/** Dividers, tracks and the selected period's chip. */
	Color line()
	{
		return line;
	}

	/** Buttons, highlights and the title; bright enough to read on the background. */
	Color accent()
	{
		return accent;
	}

	Color title()
	{
		return title;
	}

	/** The small headings over a card's details. */
	Color heading()
	{
		return heading;
	}

	/** The glow across the top of the tab; null for none. */
	Color glow()
	{
		return glow;
	}

	/**
	 * Whether its cards have outlines of their own: Kingpin's engraved gold frame, Rainbow's
	 * colours round them.
	 */
	boolean glowingOutlines()
	{
		return this == BLACK || this == RAINBOW;
	}

	/** Whether gold coins and platinum tokens drift down the tab behind the cards. */
	boolean coinShower()
	{
		return this == BLACK;
	}

	/**
	 * Whether it's dressed in gold foil: the top rank's theme, so it's set well apart from the
	 * default dark look rather than being only a little darker.
	 */
	boolean gilded()
	{
		return this == BLACK;
	}

	/** Whether snow falls behind the tab's header. */
	boolean snowy()
	{
		return this == SNOWFALL;
	}

	/** Whether the player's ranks unlock it: reaching either rank of its colour, or one above. */
	boolean unlockedBy(Ranks.Play playRank, Ranks.Total totalRank)
	{
		// No rank unlocks a code's theme: only its code
		if (byCode) return false;
		if (play == null && total == null) return true;
		return (play != null && playRank != null && playRank.ordinal() >= play.ordinal())
				|| (total != null && totalRank != null && totalRank.ordinal() >= total.ordinal());
	}

	/**
	 * Whether it's unlocked by a rank, so whether it's shown can't be known until the player's
	 * flips are loaded. A code's theme and the default don't wait for them.
	 */
	boolean needsRanks()
	{
		return !byCode && (play != null || total != null);
	}

	/** "Mercher or Trader": the ranks that unlock it. */
	String unlockRequirement()
	{
		if (play != null && total != null) return play.label + " or " + total.label;
		if (total != null) return total.label;
		return play != null ? play.label : "";
	}

	/** The selected view button and period chip: the surface lit with the accent. */
	Color selected()
	{
		return this == DEFAULT ? ColorScheme.DARKER_GRAY_HOVER_COLOR : mix(surface, accent(), 0.28);
	}

	static Color mix(Color a, Color b, double t)
	{
		return new Color((int) Math.round(a.getRed() + (b.getRed() - a.getRed()) * t),
				(int) Math.round(a.getGreen() + (b.getGreen() - a.getGreen()) * t),
				(int) Math.round(a.getBlue() + (b.getBlue() - a.getBlue()) * t));
	}

	static Color alpha(Color c, int alpha)
	{
		return new Color(c.getRed(), c.getGreen(), c.getBlue(), alpha);
	}

	@Override
	public String toString()
	{
		return label;
	}
}
