package com.flippingmasterminds;

import java.awt.Color;
import java.awt.image.BufferedImage;

/** Recolours the plugin's gold icons red, to show that Hardcore world prices are in use. */
final class IconTint
{
	// Hues as a fraction of the colour wheel: gold sits at about 0.13 (45 degrees).
	private static final float GOLD_HUE_MIN = 0.06f;
	private static final float GOLD_HUE_MAX = 0.20f;
	private static final float HUE_SHIFT = 0.115f;
	private static final float MIN_SATURATION = 0.2f;

	private IconTint()
	{
	}

	/**
	 * A copy of the image with its gold and yellow pixels turned red. Shading, transparency
	 * and every other colour are kept.
	 */
	static BufferedImage goldToRed(BufferedImage src)
	{
		BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
		float[] hsb = new float[3];
		for (int y = 0; y < src.getHeight(); y++)
		{
			for (int x = 0; x < src.getWidth(); x++)
			{
				int argb = src.getRGB(x, y);
				Color.RGBtoHSB((argb >> 16) & 0xff, (argb >> 8) & 0xff, argb & 0xff, hsb);
				if (hsb[1] >= MIN_SATURATION && hsb[0] >= GOLD_HUE_MIN && hsb[0] <= GOLD_HUE_MAX)
				{
					float hue = hsb[0] - HUE_SHIFT;
					if (hue < 0) hue += 1;
					argb = (argb & 0xff000000) | (Color.HSBtoRGB(hue, hsb[1], hsb[2]) & 0x00ffffff);
				}
				out.setRGB(x, y, argb);
			}
		}
		return out;
	}
}
