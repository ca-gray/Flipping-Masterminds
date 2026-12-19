package com.flippingmasterminds;

import net.runelite.api.Client;
import net.runelite.api.FontID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.JavaScriptCallback;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetPositionMode;
import net.runelite.api.widgets.WidgetSizeMode;
import net.runelite.api.widgets.WidgetTextAlignment;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.util.QuantityFormatter;

import java.util.ArrayList;
import java.util.List;

/**
 * Clickable chips either side of the chatbox prompt while the GE asks for a price or quantity:
 * the wiki's latest prices, your own last buy and sell, the break-even sale price, and the buy
 * limit left. Clicking one types it into the prompt; Enter confirms it as usual.
 *
 * Client thread only.
 */
class OfferHelper
{
	/** The chatbox is asking for a whole number, or one too big for an int. */
	static final int PROMPT_INT = 7;
	static final int PROMPT_LONG = 30;

	private static final int CHIP_HEIGHT = 16;
	private static final int CHIP_GAP = 4;
	/** Chips stacked in each column: the first column on the left, the rest on the right. */
	private static final int PER_COLUMN = 3;
	private static final int SIDE_MARGIN = 8;
	private static final int MAX_CHIP_WIDTH = 140;
	/** Kept clear in the middle for the prompt's title and the number being typed. */
	private static final int CENTRE_GAP = 220;
	private static final int TEXT = 0xFF981F;
	private static final int TEXT_HOVER = 0xFFFFFF;
	/** Widget opacity runs from 0 (solid) to 255 (clear). */
	private static final int BACK_OPACITY = 150;
	private static final int BACK_OPACITY_HOVER = 90;

	/** One chip: what it says and the number it types. */
	static final class Chip
	{
		final String label;
		final long value;

		Chip(String label, long value)
		{
			this.label = label;
			this.value = value;
		}

		String text()
		{
			return label + " " + QuantityFormatter.formatNumber(value);
		}
	}

	private final Client client;
	private final List<Widget> made = new ArrayList<>();
	private Widget madeIn;
	/** What the chips shown say, so they're only rebuilt when that changes. */
	private String shown = "";

	OfferHelper(Client client)
	{
		this.client = client;
	}

	static boolean isNumberPrompt(int mode)
	{
		return mode == PROMPT_INT || mode == PROMPT_LONG;
	}

	/** Show these chips in the chatbox prompt, or take them away if the list is empty. */
	void show(List<Chip> chips, int promptMode)
	{
		chips = forPrompt(chips, promptMode);
		Widget parent = client.getWidget(InterfaceID.Chatbox.MES_LAYER);
		if (chips.isEmpty() || parent == null || parent.isHidden())
		{
			clear();
			return;
		}
		StringBuilder key = new StringBuilder();
		for (Chip c : chips) key.append(c.text()).append('|');
		// Still there and saying the same: nothing to do. The game rebuilds the layer for each prompt.
		if (key.toString().equals(shown) && parent == madeIn && stillThere(parent)) return;
		clear();
		build(parent, chips);
		shown = key.toString();
		madeIn = parent;
	}

	/** Take the chips away. */
	void clear()
	{
		for (Widget w : made)
		{
			w.setHidden(true);
		}
		made.clear();
		madeIn = null;
		shown = "";
	}

	private boolean stillThere(Widget parent)
	{
		if (made.isEmpty()) return false;
		Widget[] kids = parent.getDynamicChildren();
		if (kids == null) return false;
		for (Widget k : kids)
		{
			if (k == made.get(0)) return !k.isHidden();
		}
		return false;
	}

	private void build(Widget parent, List<Chip> chips)
	{
		int width = parent.getWidth();
		int height = parent.getHeight();
		if (width <= 0 || height <= 0) return;
		int chipWidth = Math.min(MAX_CHIP_WIDTH, (width - 2 * SIDE_MARGIN - CENTRE_GAP) / 2);
		if (chipWidth <= 0) return;
		int count = Math.min(chips.size(), 2 * PER_COLUMN);
		// Both columns start level, the tallest centred in the chatbox
		int rows = Math.min(PER_COLUMN, count);
		int top = (height - rows * CHIP_HEIGHT - (rows - 1) * CHIP_GAP) / 2;
		for (int i = 0; i < count; i++)
		{
			Chip chip = chips.get(i);
			int x = i < PER_COLUMN ? SIDE_MARGIN : width - SIDE_MARGIN - chipWidth;
			int y = top + (i % PER_COLUMN) * (CHIP_HEIGHT + CHIP_GAP);

			Widget back = parent.createChild(-1, WidgetType.RECTANGLE);
			place(back, x, y, chipWidth);
			back.setFilled(true);
			back.setTextColor(0x000000);
			back.setOpacity(BACK_OPACITY);
			back.revalidate();

			Widget text = parent.createChild(-1, WidgetType.TEXT);
			place(text, x, y, chipWidth);
			text.setText(chip.text());
			text.setFontId(FontID.PLAIN_11);
			text.setTextColor(TEXT);
			text.setTextShadowed(true);
			text.setXTextAlignment(WidgetTextAlignment.CENTER);
			text.setYTextAlignment(WidgetTextAlignment.CENTER);
			text.setHasListener(true);
			text.setAction(0, "Use");
			text.setOnOpListener((JavaScriptCallback) ev -> type(chip.value));
			text.setOnMouseOverListener((JavaScriptCallback) ev ->
			{
				text.setTextColor(TEXT_HOVER);
				back.setOpacity(BACK_OPACITY_HOVER);
			});
			text.setOnMouseLeaveListener((JavaScriptCallback) ev ->
			{
				text.setTextColor(TEXT);
				back.setOpacity(BACK_OPACITY);
			});
			text.revalidate();

			made.add(back);
			made.add(text);
		}
	}

	private static void place(Widget w, int x, int y, int width)
	{
		w.setXPositionMode(WidgetPositionMode.ABSOLUTE_LEFT);
		w.setYPositionMode(WidgetPositionMode.ABSOLUTE_TOP);
		w.setWidthMode(WidgetSizeMode.ABSOLUTE);
		w.setHeightMode(WidgetSizeMode.ABSOLUTE);
		w.setOriginalX(x);
		w.setOriginalY(y);
		w.setOriginalWidth(width);
		w.setOriginalHeight(CHIP_HEIGHT);
	}

	/** Type a number into the prompt, as if the player had. */
	private void type(long value)
	{
		String digits = String.valueOf(value);
		client.setVarcStrValue(VarClientID.MESLAYERINPUT, digits);
		Widget input = client.getWidget(InterfaceID.Chatbox.MES_TEXT2);
		if (input != null) input.setText(digits + "*");
	}

	// ── What the chips say ──────────────────────────────────────────────────

	/**
	 * The price chips: the wiki's latest insta-buy and insta-sell prices, your last buy and
	 * sell of the item, and for a sale the lowest price that gets back what it cost.
	 * Anything not known is left out.
	 */
	static List<Chip> priceChips(boolean buy, Long instaBuy, Long instaSell, Long lastBuy, Long lastSell, Long breakEven)
	{
		List<Chip> out = new ArrayList<>();
		// The price that suits the offer first: a buy sits at the insta-sell price, a sale at the insta-buy
		if (buy)
		{
			add(out, "Insta-sell", instaSell);
			add(out, "Insta-buy", instaBuy);
		}
		else
		{
			add(out, "Insta-buy", instaBuy);
			add(out, "Insta-sell", instaSell);
		}
		add(out, "Last buy", lastBuy);
		add(out, "Last sell", lastSell);
		if (!buy) add(out, "Break-even", breakEven);
		return out;
	}

	/** The quantity chips: for a buy, what's left of the 4-hour buy limit. */
	static List<Chip> quantityChips(boolean buy, Integer limitLeft)
	{
		List<Chip> out = new ArrayList<>();
		if (buy && limitLeft != null && limitLeft > 0) out.add(new Chip("Limit left", limitLeft));
		return out;
	}

	/** The chips the prompt can take: an int prompt can't hold a number bigger than an int. */
	static List<Chip> forPrompt(List<Chip> chips, int promptMode)
	{
		if (promptMode != PROMPT_INT) return chips;
		List<Chip> out = new ArrayList<>();
		for (Chip c : chips)
		{
			if (c.value <= Integer.MAX_VALUE) out.add(c);
		}
		return out;
	}

	private static void add(List<Chip> out, String label, Long value)
	{
		if (value != null && value > 0) out.add(new Chip(label, value));
	}
}
