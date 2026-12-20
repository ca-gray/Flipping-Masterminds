package com.flippingmasterminds;

import net.runelite.api.Client;
import net.runelite.api.GrandExchangeOffer;
import net.runelite.api.GrandExchangeOfferState;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.widgets.WidgetType;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.tooltip.Tooltip;
import net.runelite.client.ui.overlay.tooltip.TooltipManager;
import net.runelite.client.util.Text;

import javax.inject.Inject;
import java.awt.*;
import java.awt.geom.Line2D;
import java.util.Map;

public class GrandExchangeOverlay extends Overlay
{
	static final int[] SLOT_WIDGETS = {
			InterfaceID.GeOffers.INDEX_0, InterfaceID.GeOffers.INDEX_1,
			InterfaceID.GeOffers.INDEX_2, InterfaceID.GeOffers.INDEX_3,
			InterfaceID.GeOffers.INDEX_4, InterfaceID.GeOffers.INDEX_5,
			InterfaceID.GeOffers.INDEX_6, InterfaceID.GeOffers.INDEX_7,
	};

	private static final Color GREEN_FILL    = new Color(0, 180, 0, 20);
	private static final Color GREEN_BORDER  = new Color(0, 180, 0, 60);
	private static final Color RED_FILL      = new Color(180, 0, 0, 20);
	private static final Color RED_BORDER    = new Color(180, 0, 0, 60);
	private static final Color YELLOW_FILL   = new Color(200, 180, 0, 20);
	private static final Color YELLOW_BORDER = new Color(200, 180, 0, 60);

	private final Client client;
	private final FlippingMastermindsPlugin plugin;
	private final FlippingMastermindsConfig config;
	private final TooltipManager tooltipManager;

	@Inject
	public GrandExchangeOverlay(Client client, FlippingMastermindsPlugin plugin,
								FlippingMastermindsConfig config, TooltipManager tooltipManager)
	{
		this.client = client;
		this.plugin = plugin;
		this.config = config;
		this.tooltipManager = tooltipManager;
		setPosition(OverlayPosition.DYNAMIC);
		// Drawn with the GE window itself, so anything opened over it (world map, bank pin,
		// menus) covers the highlights too.
		setLayer(OverlayLayer.MANUAL);
		drawAfterInterface(InterfaceID.GE_OFFERS);
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Widget geWindow = client.getWidget(InterfaceID.GeOffers.UNIVERSE);
		if (geWindow == null || geWindow.isHidden()) return null;

		// No wiki highlights or graphs on a world the wiki has no prices for
		boolean wikiPrices = plugin.showsWikiPrices();
		if (config.geOverlay() && wikiPrices) renderHighlights(graphics);
		// Over the highlights, so their tint doesn't dull the text
		boolean graphs = config.geSlotGraphs() && wikiPrices;
		if (config.geSlotTimers() || graphs)
		{
			renderSlotTimers(graphics, config.geSlotTimers(), graphs, geWindow.getBounds());
		}
		return null;
	}

	private void renderHighlights(Graphics2D graphics)
	{
		Map<Integer, Long> highPrices = plugin.getLatestHigh();
		Map<Integer, Long> lowPrices  = plugin.getLatestLow();
		if (highPrices.isEmpty() && lowPrices.isEmpty()) return;

		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (offers == null) return;
		long now = System.currentTimeMillis();
		boolean refreshBars = now - barsFoundAt > LINE_REFRESH_MS;
		if (refreshBars) barsFoundAt = now;
		// The game's own info box over a hovered slot always stays readable
		Rectangle gameTooltip = gameTooltipArea();

		for (int slot = 0; slot < offers.length && slot < SLOT_WIDGETS.length; slot++)
		{
			GrandExchangeOffer offer = offers[slot];
			if (offer == null) continue;

			// Only offers still open: a finished or cancelled one has nothing left to compete for.
			GrandExchangeOfferState state = offer.getState();
			if (state != GrandExchangeOfferState.BUYING && state != GrandExchangeOfferState.SELLING)
			{
				continue;
			}

			boolean isBuy   = state == GrandExchangeOfferState.BUYING;
			int itemId      = offer.getItemId();
			long offerPrice = offer.getPrice();

			Long market = marketPrice(isBuy, itemId, highPrices, lowPrices);
			if (market == null) continue;

			Widget slotWidget = client.getWidget(SLOT_WIDGETS[slot]);
			if (slotWidget == null || slotWidget.isHidden()) continue;

			Rectangle bounds = slotWidget.getBounds();
			if (bounds == null || bounds.width <= 0) continue;

			paintHighlight(graphics, bounds, offerPrice, isBuy, market);

			// How far the offer is from that price, written over the slot's progress bar
			if (!config.geSlotMargins()) continue;
			if (refreshBars || bars[slot] == null || !bounds.equals(barSlots[slot]))
			{
				barSlots[slot] = new Rectangle(bounds);
				Rectangle bar = findBar(slotWidget, bounds, 3, null);
				bars[slot] = bar != null ? bar : NO_BAR;
			}
			Rectangle bar = bars[slot];
			if (bar != NO_BAR && (gameTooltip == null || !gameTooltip.intersects(bar)))
			{
				drawMargin(graphics, bar, marginText(offerPrice, market), marginColor(isBuy, offerPrice, market));
			}
		}

		renderSetupHighlight(graphics, highPrices, lowPrices);
	}

	/**
	 * On each open offer, beside the game's own "Buy" or "Sell" title, a small clock face that
	 * fills clockwise from twelve as time passes since the offer last traded or was placed, and
	 * empties when it trades again. It is full once the wait is long for the item (see
	 * {@link PriceAge#staleAfter}) and takes the colour of how fresh the offer is. Always the same
	 * size, so it doesn't jump about the way changing text does.
	 */
	private void renderSlotTimers(Graphics2D graphics, boolean timers, boolean graphs, Rectangle geBounds)
	{
		GrandExchangeOffer[] offers = client.getGrandExchangeOffers();
		if (offers == null) return;
		SlotTimers slotTimers = plugin.getSlotTimers();
		long now = System.currentTimeMillis();
		net.runelite.api.Point mouse = client.getMouseCanvasPosition();
		// Where each title sits is looked up again only now and then, not every frame
		boolean refreshLines = now - linesFoundAt > LINE_REFRESH_MS;
		if (refreshLines) linesFoundAt = now;
		// One copy for every clock, with smooth edges, leaving the overlay's own settings alone
		Graphics2D g = null;
		// The game's own info box over a hovered slot always stays readable
		Rectangle gameTooltip = gameTooltipArea();
		// The graph being hovered, drawn last so it's over everything else
		OfferGraph.Offer hoveredOffer = null;
		int hoveredItem = 0;
		Rectangle hoveredSlot = null;
		long nowSec = now / 1000;

		for (int slot = 0; slot < offers.length && slot < SLOT_WIDGETS.length; slot++)
		{
			GrandExchangeOffer offer = offers[slot];
			if (offer == null) continue;
			GrandExchangeOfferState state = offer.getState();
			if (state != GrandExchangeOfferState.BUYING && state != GrandExchangeOfferState.SELLING) continue;

			Widget slotWidget = client.getWidget(SLOT_WIDGETS[slot]);
			if (slotWidget == null || slotWidget.isHidden()) continue;
			Rectangle bounds = slotWidget.getBounds();
			if (bounds == null || bounds.width <= 0) continue;

			boolean buy = state == GrandExchangeOfferState.BUYING;
			int itemId = offer.getItemId();
			long since = slotTimers.lastActivity(slot, buy, itemId, offer.getTotalQuantity(), offer.getPrice(), offer.getQuantitySold());
			if (since == 0)
			{
				// Not seen yet, e.g. the plugin was turned on with the offer already open
				plugin.timeSlot(slot, offer, true);
				since = slotTimers.lastActivity(slot, buy, itemId, offer.getTotalQuantity(), offer.getPrice(), offer.getQuantitySold());
			}

			// On the title's line, left of its words, or right of them if there isn't the room
			TitleLine line = lines[slot];
			if (refreshLines || line == null || !bounds.equals(line.slot))
			{
				line = new TitleLine(graphics, bounds, findTitle(slotWidget, 3));
				lines[slot] = line;
			}
			if (g == null)
			{
				g = (Graphics2D) graphics.create();
				g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			}

			// The stopwatch goes left of the title; the graph right of it, if the stopwatch isn't there
			int x = timers && since != 0 ? line.spot(CLOCK_SIZE) : Integer.MIN_VALUE;
			boolean clockOnRight = x != Integer.MIN_VALUE && line.isRight(x);
			if (graphs && !clockOnRight)
			{
				int gx = line.rightSpot(OfferGraph.ICON_SIZE);
				int gy = line.centreY - OfferGraph.ICON_SIZE / 2;
				boolean covered = gameTooltip != null && gameTooltip.intersects(gx - 1, gy - 1,
						OfferGraph.ICON_SIZE + 2, OfferGraph.ICON_SIZE + 2);
				if (gx != Integer.MIN_VALUE && !covered)
				{
					// The graph is fetched only once it's hovered
					OfferGraph.drawIcon(g, gx, gy);
					if (mouse != null && mouse.getX() >= gx - 2 && mouse.getX() <= gx + OfferGraph.ICON_SIZE + 2
							&& mouse.getY() >= gy - 2 && mouse.getY() <= gy + OfferGraph.ICON_SIZE + 2)
					{
						ItemMeta im = plugin.getItemMeta().get(itemId);
						String name = im != null ? im.name : client.getItemDefinition(itemId).getName();
						Map<Integer, Long> latest = buy ? plugin.getLatestLow() : plugin.getLatestHigh();
						long placed = slotTimers.placed(slot, buy, itemId, offer.getTotalQuantity(), offer.getPrice(),
								offer.getQuantitySold());
						hoveredOffer = new OfferGraph.Offer(name, buy, offer.getPrice(), offer.getQuantitySold(),
								offer.getTotalQuantity(), placed / 1000, latest.get(itemId));
						hoveredItem = itemId;
						hoveredSlot = bounds;
					}
				}
			}
			if (x == Integer.MIN_VALUE) continue;

			long age = Math.max(0, now - since) / 1000;
			ItemMeta meta = plugin.getItemMeta().get(itemId);
			int limit = meta != null ? meta.limit : 0;
			long volume = plugin.getDayVolume().getOrDefault(itemId, 0L);
			long staleAfter = PriceAge.staleAfter(volume, limit);
			double fill = Math.min(1.0, age / (double) staleAfter);
			PriceAge.Freshness fresh = PriceAge.of(age, volume, limit);
			// The face is centred on the title's line; its button sits just above
			int y = line.centreY - CLOCK_SIZE / 2;
			if (gameTooltip != null && gameTooltip.intersects(x - 1, y - BUTTON_HEIGHT - 1, CLOCK_SIZE + 2,
					CLOCK_SIZE + BUTTON_HEIGHT + 2)) continue;
			drawClock(g, x, y, fill, freshnessColor(fresh));

			// What it means, while the mouse is over the clock itself (a little leeway around it)
			if (mouse != null && mouse.getX() >= x - 2 && mouse.getX() <= x + CLOCK_SIZE + 2
					&& mouse.getY() >= y - BUTTON_HEIGHT - 2 && mouse.getY() <= y + CLOCK_SIZE + 2)
			{
				tooltipManager.add(new Tooltip(clockTip(offer.getQuantitySold() > 0, age,
						PriceAge.expectedGap(volume, limit), staleAfter, fresh)));
			}
		}
		if (hoveredOffer != null && g != null)
		{
			// Beside the GE window, level with the slot: on its right if it fits, else its left
			int cw = client.getCanvasWidth(), chh = client.getCanvasHeight();
			int px = geBounds.x + geBounds.width + 6;
			if (px + OfferGraph.PANEL_WIDTH > cw) px = geBounds.x - OfferGraph.PANEL_WIDTH - 6;
			// No room either side: over the window, just under the slot
			boolean over = px < 0;
			if (over) px = Math.max(0, Math.min(cw - OfferGraph.PANEL_WIDTH, hoveredSlot.x));
			int py = over ? hoveredSlot.y + hoveredSlot.height + 4 : hoveredSlot.y;
			py = Math.max(0, Math.min(chh - OfferGraph.PANEL_HEIGHT, py));
			OfferGraph.drawPanel(g, px, py, hoveredOffer, graphFor(hoveredItem), graphFailed(hoveredItem), nowSec);
		}
		if (g != null) g.dispose();
	}

	/** When each item's graph was last asked for, so a failed fetch isn't retried every frame. */
	private final Map<Integer, Long> graphAsked = new java.util.concurrent.ConcurrentHashMap<>();
	/** Items whose last fetch failed, until they're asked for again. */
	private final java.util.Set<Integer> graphFailed = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final long GRAPH_RETRY_MS = 60_000;

	/**
	 * The item's last 24 hours, if it's in memory; otherwise it's fetched (at most once a minute
	 * while it fails) and null is returned until it arrives.
	 */
	private PriceGraphs.Series graphFor(int itemId)
	{
		PriceGraphs graphs = plugin.getPriceGraphs();
		if (graphs == null) return null;
		Market market = plugin.getMarket();
		PriceGraphs.Series s = graphs.cached(market, itemId, PriceGraphs.Range.DAY);
		if (s != null) return s;
		long now = System.currentTimeMillis();
		Long asked = graphAsked.get(itemId);
		if (asked == null || now - asked > GRAPH_RETRY_MS || !graphFailed.contains(itemId) && now - asked > 5_000)
		{
			graphAsked.put(itemId, now);
			graphs.load(market, itemId, PriceGraphs.Range.DAY, got ->
			{
				if (got == null) graphFailed.add(itemId);
				else graphFailed.remove(itemId);
			});
		}
		return null;
	}

	private boolean graphFailed(int itemId)
	{
		return graphFailed.contains(itemId);
	}

	/**
	 * Where the game's info box for a hovered offer is showing, or null if it isn't. The box is
	 * the visible parts of the GE window's tooltip layer.
	 */
	private Rectangle gameTooltipArea()
	{
		Widget tip = client.getWidget(InterfaceID.GeOffers.TOOLTIP);
		if (tip == null || tip.isHidden()) return null;
		Rectangle area = null;
		for (Widget[] kids : new Widget[][]{tip.getStaticChildren(), tip.getDynamicChildren()})
		{
			if (kids == null) continue;
			for (Widget k : kids)
			{
				if (k == null || k.isHidden()) continue;
				Rectangle b = k.getBounds();
				if (b == null || b.width <= 0 || b.height <= 0) continue;
				area = area == null ? new Rectangle(b) : area.union(b);
			}
		}
		// The layer itself draws nothing; with no visible parts there is no box
		return area;
	}

	/** How often each slot's title is looked up again, in case the interface changed. */
	private static final long LINE_REFRESH_MS = 600;
	private final TitleLine[] lines = new TitleLine[SLOT_WIDGETS.length];
	private long linesFoundAt;

	/**
	 * The clock explained in three lines:
	 * "Last traded 12m ago" / "Recent: this item usually trades every 3m" /
	 * "The stopwatch fills in 1h 25m if nothing trades. Full means check your price".
	 */
	static String clockTip(boolean tradedYet, long ageSec, long gapSec, long staleAfterSec, PriceAge.Freshness fresh)
	{
		String ago = ageSec < 60 ? "under a minute" : ProfitPanel.formatDuration(ageSec * 1000);
		String status = fresh.label.substring(0, 1).toUpperCase() + fresh.label.substring(1);
		String hex = String.format("%06x", freshnessColor(fresh).getRGB() & 0xFFFFFF);
		return (tradedYet ? "Last traded " : "Placed ") + ago + " ago" + (tradedYet ? "" : ", nothing traded yet")
				+ "</br><col=" + hex + ">" + status + "</col>: this item usually trades every "
				+ ProfitPanel.formatDuration(gapSec * 1000)
				+ "</br>" + (ageSec >= staleAfterSec
				? "Stopwatch full: far longer than usual with no trade. Check your price"
				: "The stopwatch fills in " + inTime(staleAfterSec - ageSec) + " if nothing trades. Full means check your price");
	}

	private static String inTime(long sec)
	{
		return sec < 60 ? "under a minute" : ProfitPanel.formatDuration(sec * 1000);
	}

	/** The stopwatch face's width and height. */
	private static final int CLOCK_SIZE = 11;
	/** How far the stopwatch's button stands above its face. */
	private static final int BUTTON_HEIGHT = 2;
	/** Pad between the slot's edge and the clock. */
	private static final int SIDE_PADDING = 5;
	/** The least room kept between the clock and the title's words. */
	private static final int TITLE_GAP = 4;

	/** A slot's title line, and the room left and right of the title's words. */
	private static final class TitleLine
	{
		/** The slot it was worked out for, to tell when the slot has moved. */
		final Rectangle slot;
		private final int edgeLeft;
		private final int edgeRight;
		private final int titleLeft;
		private final int titleRight;
		final int centreY;

		TitleLine(Graphics2D graphics, Rectangle slot, Widget title)
		{
			this.slot = new Rectangle(slot);
			edgeLeft = slot.x + SIDE_PADDING;
			edgeRight = slot.x + slot.width - SIDE_PADDING;
			Rectangle tb = title != null ? title.getBounds() : null;
			if (tb != null && tb.width > 0)
			{
				int words = graphics.getFontMetrics(fontFor(title.getFontId()))
						.stringWidth(Text.removeTags(title.getText()).trim());
				int align = title.getXTextAlignment();
				int x = tb.x + (align == 1 ? (tb.width - words) / 2 : align == 2 ? tb.width - words : 0);
				titleLeft = x - TITLE_GAP;
				titleRight = x + words + TITLE_GAP;
				centreY = tb.y + tb.height / 2;
			}
			else
			{
				// No title found: the top of the slot, split down the middle
				titleLeft = titleRight = slot.x + slot.width / 2;
				centreY = slot.y + 10;
			}
		}

		/** Where something this wide goes right of the title, at the slot's edge, or MIN_VALUE if there's no room. */
		int rightSpot(int width)
		{
			return edgeRight - titleRight >= width ? edgeRight - width : Integer.MIN_VALUE;
		}

		/** Whether something at x is on the title's right. */
		boolean isRight(int x)
		{
			return x >= titleRight;
		}

		/** Where something this wide goes: left of the title, else right of it, else MIN_VALUE. */
		int spot(int width)
		{
			if (titleLeft - edgeLeft >= width) return edgeLeft;
			if (edgeRight - titleRight >= width) return edgeRight - width;
			return Integer.MIN_VALUE;
		}
	}

	/**
	 * A stopwatch, so it reads as a timer at a glance: a dark face with a black rim like the game's
	 * text shadow and a button on top, filled clockwise from twelve by {@code fill} (0 to 1) in
	 * {@code color}, with a white hand where the fill has reached. {@code y} is the face's top.
	 */
	private static void drawClock(Graphics2D graphics, int x, int y, double fill, Color color)
	{
		// The button and its stem, above twelve
		int mid = x + CLOCK_SIZE / 2;
		graphics.setColor(Color.BLACK);
		graphics.fillRect(mid - 2, y - BUTTON_HEIGHT - 1, 5, BUTTON_HEIGHT + 2);
		graphics.setColor(STOPWATCH_BUTTON);
		graphics.fillRect(mid - 1, y - BUTTON_HEIGHT - 1, 3, BUTTON_HEIGHT);

		graphics.setColor(CLOCK_FACE);
		graphics.fillOval(x, y, CLOCK_SIZE, CLOCK_SIZE);
		// A little see-through, so the hand stands out on it
		graphics.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), 190));
		// Always a sliver showing, so an offer that has just traded still shows its colour
		int sweep = (int) Math.round(360 * Math.max(fill, 0.04));
		graphics.fillArc(x, y, CLOCK_SIZE, CLOCK_SIZE, 90, -sweep);

		Stroke stroke = graphics.getStroke();
		double cx = x + CLOCK_SIZE / 2.0;
		double cy = y + CLOCK_SIZE / 2.0;
		double angle = Math.toRadians(90 - 360 * fill);
		double length = CLOCK_SIZE / 2.0 - 1.5;
		graphics.setColor(Color.WHITE);
		graphics.setStroke(new BasicStroke(1.3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		graphics.draw(new Line2D.Double(cx, cy, cx + Math.cos(angle) * length, cy - Math.sin(angle) * length));
		graphics.setStroke(new BasicStroke(1.2f));
		graphics.setColor(Color.BLACK);
		graphics.drawOval(x, y, CLOCK_SIZE, CLOCK_SIZE);
		graphics.setStroke(stroke);
	}

	private static final Color STOPWATCH_BUTTON = new Color(200, 200, 200);

	private static final Color CLOCK_FACE = new Color(0, 0, 0, 140);
	private static final Color FRESH = new Color(0x00FF00);
	private static final Color RECENT = new Color(0xFFFF00);
	private static final Color AGING = new Color(0xFF8000);
	private static final Color STALE = new Color(0xFF3030);

	/** In the game's own colours: bright green, yellow, orange and red. */
	private static Color freshnessColor(PriceAge.Freshness fresh)
	{
		switch (fresh)
		{
			case FRESH:  return FRESH;
			case RECENT: return RECENT;
			case AGING:  return AGING;
			default:     return STALE;
		}
	}

	/** The slot's "Buy" or "Sell" title, or null if it can't be found. */
	private static Widget findTitle(Widget w, int depth)
	{
		if (w == null || depth < 0 || w.isHidden()) return null;
		if (w.getType() == WidgetType.TEXT && w.getText() != null)
		{
			String text = Text.removeTags(w.getText()).trim();
			if (text.equalsIgnoreCase("Buy") || text.equalsIgnoreCase("Sell")) return w;
		}
		for (Widget[] kids : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (kids == null) continue;
			for (Widget k : kids)
			{
				Widget found = findTitle(k, depth - 1);
				if (found != null) return found;
			}
		}
		return null;
	}

	/** The RuneLite font matching a game font id: 494 small, 496 bold, 495 (and others) regular. */
	private static Font fontFor(int fontId)
	{
		switch (fontId)
		{
			case 494: return FontManager.getRunescapeSmallFont();
			case 496: return FontManager.getRunescapeBoldFont();
			default:  return FontManager.getRunescapeFont();
		}
	}

	private void renderSetupHighlight(Graphics2D graphics,
									  Map<Integer, Long> highPrices,
									  Map<Integer, Long> lowPrices)
	{
		Widget setupWidget = client.getWidget(InterfaceID.GeOffers.SETUP);
		if (setupWidget == null || setupWidget.isHidden()) return;

		int itemId = client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH);
		if (itemId <= 0) return;

		// 0 while setting up a buy offer, 1 for a sell offer
		boolean isBuy = client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE) == 0;
		Long market = marketPrice(isBuy, itemId, highPrices, lowPrices);
		if (market == null) return;

		long offerPrice = findSetupPrice(itemId, setupWidget);
		if (offerPrice <= 0) return;

		Widget confirmWidget = client.getWidget(InterfaceID.GeOffers.SETUP_CONFIRM);
		if (confirmWidget == null || confirmWidget.isHidden()) return;
		Rectangle bounds = confirmWidget.getBounds();
		if (bounds == null || bounds.width <= 0) return;

		paintHighlight(graphics, bounds, offerPrice, isBuy, market);
	}

	/**
	 * The wiki price an offer competes with: the latest insta-sell (low) price for a buy
	 * offer, the latest insta-buy (high) price for a sell offer. Null if the wiki has none.
	 */
	private static Long marketPrice(boolean isBuy, int itemId,
									Map<Integer, Long> highPrices, Map<Integer, Long> lowPrices)
	{
		return (isBuy ? lowPrices : highPrices).get(itemId);
	}

	private void paintHighlight(Graphics2D graphics, Rectangle bounds,
								long offerPrice, boolean isBuy, long market)
	{
		boolean exactMatch  = offerPrice == market;
		boolean competitive = isBuy ? offerPrice >= market : offerPrice <= market;

		Color fill, border;
		if (exactMatch)       { fill = YELLOW_FILL; border = YELLOW_BORDER; }
		else if (competitive) { fill = GREEN_FILL;  border = GREEN_BORDER;  }
		else                  { fill = RED_FILL;    border = RED_BORDER;    }

		graphics.setColor(fill);
		graphics.fillRect(bounds.x, bounds.y, bounds.width, bounds.height);
		graphics.setColor(border);
		graphics.drawRect(bounds.x, bounds.y, bounds.width - 1, bounds.height - 1);
	}

	/**
	 * How far an offer's price is from the wiki price it competes with, by whether it's over or
	 * under it: "Overcut by 1.2M", "Undercut by 12,345" or "At market". Over is good for a buy
	 * and bad for a sell; the colour says which.
	 */
	static String marginText(long offerPrice, long market)
	{
		if (offerPrice == market) return "At market";
		return (offerPrice > market ? "Overcut by " : "Undercut by ")
				+ ProfitFormat.formatPrice(Math.abs(offerPrice - market));
	}

	/** Yellow at the market price, green when the offer is ahead of it, red when behind. */
	static Color marginColor(boolean isBuy, long offerPrice, long market)
	{
		if (offerPrice == market) return RECENT;
		return (isBuy ? offerPrice > market : offerPrice < market) ? FRESH : STALE;
	}

	/** Not found: the slot's progress bar couldn't be found, so no margin is written. */
	private static final Rectangle NO_BAR = new Rectangle();
	private final Rectangle[] bars = new Rectangle[SLOT_WIDGETS.length];
	private final Rectangle[] barSlots = new Rectangle[SLOT_WIDGETS.length];
	private long barsFoundAt;

	/**
	 * The slot's progress bar: the widest short strip in the slot's lower half that isn't text,
	 * or null if there's none.
	 */
	private static Rectangle findBar(Widget w, Rectangle slot, int depth, Rectangle best)
	{
		if (w == null || depth < 0 || w.isHidden()) return best;
		Rectangle b = w.getBounds();
		if (w.getType() != WidgetType.TEXT && b != null && b.width >= slot.width * 0.6 && b.width <= slot.width
				&& b.height >= 4 && b.height <= 20 && b.y + b.height / 2 > slot.y + slot.height / 2
				&& (best == null || b.width > best.width))
		{
			best = new Rectangle(b);
		}
		for (Widget[] kids : new Widget[][]{w.getStaticChildren(), w.getDynamicChildren(), w.getNestedChildren()})
		{
			if (kids == null) continue;
			for (Widget k : kids)
			{
				best = findBar(k, slot, depth - 1, best);
			}
		}
		return best;
	}

	/** Small game-font text centred on the bar, with the game's black shadow so it reads over any fill. */
	private static void drawMargin(Graphics2D graphics, Rectangle bar, String text, Color color)
	{
		Graphics2D g = (Graphics2D) graphics.create();
		try
		{
			g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g.setFont(FontManager.getRunescapeSmallFont());
			FontMetrics fm = g.getFontMetrics();
			int x = bar.x + (bar.width - fm.stringWidth(text)) / 2;
			int y = bar.y + (bar.height - fm.getHeight()) / 2 + fm.getAscent();
			g.setColor(Color.BLACK);
			g.drawString(text, x + 1, y + 1);
			g.setColor(color);
			g.drawString(text, x, y);
		}
		finally
		{
			g.dispose();
		}
	}

	private long findSetupPrice(int itemId, Widget setupWidget)
	{
		Widget descWidget = client.getWidget(InterfaceID.GeOffers.SETUP_DESC);
		if (descWidget != null && descWidget.getText() != null)
		{
			long price = parsePriceText(descWidget.getText().replaceAll("<[^>]+>", ""));
			if (price > 0) return price;
		}

		Widget[] children = setupWidget.getChildren();
		if (children != null)
		{
			for (Widget child : children)
			{
				if (child == null) continue;
				String text = child.getText();
				if (text == null || text.isEmpty()) continue;
				long price = parsePriceText(text.replaceAll("<[^>]+>", "").trim());
				if (price > 0) return price;
			}
		}

		return -1;
	}

	private static long parsePriceText(String text)
	{
		int forIdx = text.lastIndexOf("for ");
		if (forIdx >= 0)
		{
			long price = parseNumberString(text.substring(forIdx + 4).trim());
			if (price > 0) return price;
		}

		int coinIdx = text.indexOf("coin");
		if (coinIdx < 0) coinIdx = text.indexOf("gp");
		if (coinIdx > 0)
		{
			long price = parseNumberString(text.substring(0, coinIdx).trim());
			if (price > 0) return price;
		}

		return -1;
	}

	private static long parseNumberString(String s)
	{
		StringBuilder digits = new StringBuilder();
		for (char c : s.toCharArray())
		{
			if (Character.isDigit(c)) digits.append(c);
			else if (c != ',') break;
		}
		if (digits.length() == 0) return -1;
		try { return Long.parseLong(digits.toString()); }
		catch (NumberFormatException e) { return -1; }
	}
}
