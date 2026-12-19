package com.flippingmasterminds;

import net.runelite.api.Client;
import net.runelite.api.FontID;
import net.runelite.api.ScriptEvent;
import net.runelite.api.SoundEffectID;
import net.runelite.api.SpritePixels;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.SpriteID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetTextAlignment;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.util.ImageUtil;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.function.Supplier;

/**
 * A button with the plugin's logo at the top left of the chatbox while the GE asks which item
 * to buy. Clicking it lists the items on the Market tab's page as the search results, so one can
 * be picked without typing its name. Typing, or clicking it again, goes back to the usual search.
 *
 * It works like the search by bank tag: the search text is set to a word of its own and the
 * search run again, and {@link #fillResults} gives the results for that word.
 *
 * Client thread only.
 */
class GeSearchButton
{
	/** The chatbox is asking which item to buy. */
	static final int GE_SEARCH_MODE = 14;
	/** The search text while the Market items are listed. */
	static final String MARKER = "fmm-market";

	private static final int SIZE = 20;
	private static final int X = 12;
	private static final int Y = 0;
	private static final String ACTION = "Show Market page items";
	/** A sprite number of its own for the logo, well clear of the game's. */
	private static final int LOGO_SPRITE = -18_401;

	private final Client client;
	private final Supplier<List<Integer>> items;
	private final BufferedImage logo;

	private Widget layer;
	private Widget back;
	private Widget icon;
	private Widget title;
	private boolean active;

	/**
	 * @param items the items on the Market tab's page, in order
	 * @param logo  the plugin's logo
	 */
	GeSearchButton(Client client, Supplier<List<Integer>> items, BufferedImage logo)
	{
		this.client = client;
		this.items = items;
		this.logo = logo;
	}

	/** Each client tick: show the button while the GE item search is open, and notice typing. */
	void tick(boolean enabled)
	{
		Widget parent = client.getWidget(InterfaceID.Chatbox.MES_LAYER);
		boolean searching = enabled && parent != null && !parent.isHidden()
				&& client.getVarcIntValue(VarClientID.MESLAYERMODE) == GE_SEARCH_MODE;
		if (!searching)
		{
			clear();
			return;
		}
		if (parent != layer || !stillThere(parent))
		{
			clear();
			build(parent);
		}
		if (active && !MARKER.equals(input()))
		{
			// Typed something: search for what was typed after the word, as usual
			String typed = input();
			setActive(false, typed.startsWith(MARKER) ? typed.substring(MARKER.length()) : "");
		}
	}

	/**
	 * When the GE searches: if the Market items were asked for, give them as the results.
	 *
	 * @return whether it gave the results, so the search is to be consumed
	 */
	boolean fillResults()
	{
		if (!MARKER.equals(input())) return false;
		List<Integer> ids = items.get();
		short[] results = new short[ids.size()];
		for (int i = 0; i < results.length; i++) results[i] = (short) (int) ids.get(i);
		client.setGeSearchResultIndex(0);
		client.setGeSearchResultCount(results.length);
		client.setGeSearchResultIds(results);
		if (title != null)
		{
			title.setText(results.length > 0
					? "<col=8a5a00>Flipping Masterminds</col> Market page items"
					: "<col=8a5a00>Flipping Masterminds</col> Market page is empty");
		}
		return true;
	}

	/** Take the button away, and the search back to normal if it was showing the Market items. */
	void clear()
	{
		if (layer == null && !active) return;
		if (active && MARKER.equals(input())) client.setVarcStrValue(VarClientID.MESLAYERINPUT, "");
		active = false;
		for (Widget w : new Widget[]{back, icon, title})
		{
			if (w != null) w.setHidden(true);
		}
		Widget box = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
		if (box != null && layer != null) box.setHidden(false);
		back = icon = title = null;
		layer = null;
	}

	/** Stop using the logo's sprite, when the plugin stops. */
	void shutDown()
	{
		clear();
		client.getSpriteOverrides().remove(LOGO_SPRITE);
	}

	private String input()
	{
		String s = client.getVarcStrValue(VarClientID.MESLAYERINPUT);
		return s != null ? s : "";
	}

	private boolean stillThere(Widget parent)
	{
		Widget[] kids = parent.getDynamicChildren();
		if (kids == null || back == null) return false;
		for (Widget k : kids)
		{
			if (k == back) return !k.isHidden();
		}
		return false;
	}

	private void build(Widget parent)
	{
		if (logo != null && !client.getSpriteOverrides().containsKey(LOGO_SPRITE))
		{
			BufferedImage small = ImageUtil.resizeImage(logo, SIZE - 6, SIZE - 6);
			SpritePixels pixels = ImageUtil.getImageSpritePixels(small, client);
			client.getSpriteOverrides().put(LOGO_SPRITE, pixels);
		}
		layer = parent;
		active = false;

		back = graphic(parent, SpriteID.Miscgraphics3.UNKNOWN_BUTTON_SQUARE_SMALL, SIZE, X, Y);
		back.setName("<col=ff9040>Flipping Masterminds</col>");
		back.setAction(0, ACTION);
		back.setOnOpListener((JavaScriptCallback) this::clicked);
		back.setHasListener(true);
		back.revalidate();
		icon = graphic(parent, LOGO_SPRITE, SIZE - 6, X + 3, Y + 3);

		// In place of the search box while the Market items are listed
		Widget box = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
		title = parent.createChild(-1, WidgetType.TEXT);
		if (box != null)
		{
			title.setOriginalX(box.getOriginalX());
			title.setOriginalY(box.getOriginalY());
			title.setOriginalWidth(box.getWidth());
			title.setOriginalHeight(box.getHeight());
		}
		title.setFontId(FontID.BOLD_12);
		title.setTextColor(0x000000);
		title.setXTextAlignment(WidgetTextAlignment.CENTER);
		title.setYTextAlignment(WidgetTextAlignment.CENTER);
		title.setHidden(true);
		title.revalidate();
	}

	private static Widget graphic(Widget parent, int sprite, int size, int x, int y)
	{
		Widget w = parent.createChild(-1, WidgetType.GRAPHIC);
		w.setSpriteId(sprite);
		w.setOriginalWidth(size);
		w.setOriginalHeight(size);
		w.setOriginalX(x);
		w.setOriginalY(y);
		w.revalidate();
		return w;
	}

	private void clicked(ScriptEvent e)
	{
		setActive(!active, "");
		client.playSoundEffect(SoundEffectID.UI_BOOP);
	}

	/**
	 * List the Market items, or go back to searching for {@code text}, and run the search again.
	 */
	private void setActive(boolean on, String text)
	{
		active = on;
		if (back != null)
		{
			back.setSpriteId(on ? SpriteID.Miscgraphics3.UNKNOWN_BUTTON_SQUARE_SMALL_SELECTED
					: SpriteID.Miscgraphics3.UNKNOWN_BUTTON_SQUARE_SMALL);
			back.revalidate();
		}
		if (title != null) title.setHidden(!on);
		client.setVarcStrValue(VarClientID.MESLAYERINPUT, on ? MARKER : text);
		client.setVarcIntValue(VarClientID.MESLAYERMODE, GE_SEARCH_MODE);

		Widget box = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
		if (box == null) return;
		// The search box's own key handler runs the search for the text now set
		Object[] search = box.getOnKeyListener();
		if (search != null) client.runScript(search);
		box.setHidden(on);
	}
}
