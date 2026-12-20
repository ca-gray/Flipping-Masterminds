package com.flippingmasterminds;

import net.runelite.api.widgets.Widget;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Walking the game's widget trees. */
final class Widgets
{
	private Widgets()
	{
	}

	/** Every child of a widget: static, dynamic and nested, in that order. Some may be null. */
	static List<Widget> children(Widget w)
	{
		List<Widget> all = new ArrayList<>();
		for (Widget[] kids : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (kids != null) Collections.addAll(all, kids);
		}
		return all;
	}
}
