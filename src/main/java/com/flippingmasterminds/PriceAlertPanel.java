package com.flippingmasterminds;

import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;

import javax.swing.*;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PriceAlertPanel extends JPanel
{
	private PriceAlertTracker tracker;
	private Map<Integer, ItemMeta> meta;
	private Map<Integer, Long> currentPrices;
	/** The market in use: new alerts are set for it, and currentPrices belong to it. */
	private Market market = Market.OSRS;

	private JTextField searchField;
	private JPanel searchResultsPanel;
	private JTextField targetPriceField;
	private JComboBox<PriceAlertTracker.Direction> directionDropdown;
	private JTextField expiresField;
	private JButton addButton;
	private JPanel alertListPanel;
	private JScrollPane alertScroll;

	private JTextField discordCommandField;
	private StatusBox discordStatus;
	private StatusBox formStatus;

	private int selectedItemId = -1;
	private String selectedItemName = "";
	private boolean suppressSearchListener = false;

	private final Timer countdownTimer;

	private final ConcurrentMap<Integer, ImageIcon> imageCache;
	private final Set<Integer> loadingSet;
	private final ItemManager itemManager;
	private final ImageIcon placeholderIcon;

	private Border defaultFieldBorder;
	private Border invalidFieldBorder;

	private static final int ICON_SIZE = 32;
	private static final int MAX_SEARCH_RESULTS = 8;
	private static final Color TRIGGERED_BG     = new Color(25, 60, 25);
	private static final Color UNTRIGGERED_BG   = ColorScheme.DARKER_GRAY_COLOR;
	private static final Color TRIGGERED_BORDER = new Color(50, 140, 50);
	private static final Color STALE_BG         = new Color(60, 50, 20);
	private static final Color STALE_BORDER     = new Color(180, 140, 40);

	private static final Pattern SHORTHAND_PATTERN =
			Pattern.compile("^([0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)\\s*([kmb])?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern THOUSANDS_PATTERN =
			Pattern.compile("^[0-9]{1,3}(,[0-9]{3})+(\\.[0-9]*)?\\s*[kmb]?$", Pattern.CASE_INSENSITIVE);
	private static final Pattern DURATION_PATTERN =
			Pattern.compile("^([0-9]+\\.?[0-9]*)\\s*([hdw])$", Pattern.CASE_INSENSITIVE);

	public PriceAlertPanel(ConcurrentMap<Integer, ImageIcon> imageCache,
						   Set<Integer> loadingSet,
						   ItemManager itemManager,
						   ImageIcon placeholderIcon)
	{
		this.imageCache      = imageCache;
		this.loadingSet      = loadingSet;
		this.itemManager     = itemManager;
		this.placeholderIcon = placeholderIcon;

		setLayout(new BorderLayout());
		add(createFormPanel(), BorderLayout.NORTH);

		alertListPanel = new JPanel();
		alertListPanel.setLayout(new BoxLayout(alertListPanel, BoxLayout.Y_AXIS));

		JPanel listWrapper = new JPanel(new BorderLayout());
		listWrapper.add(alertListPanel, BorderLayout.NORTH);

		alertScroll = new JScrollPane(listWrapper);
		alertScroll.setBorder(null);
		alertScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
		JScrollBar vsb = alertScroll.getVerticalScrollBar();
		vsb.setPreferredSize(new Dimension(8, 0));
		vsb.setUnitIncrement(16);

		add(alertScroll, BorderLayout.CENTER);
		add(createBottomBar(), BorderLayout.SOUTH);

		// Keep the "time left" text current, but only while the tab is actually on screen;
		// it is rebuilt as soon as it is shown again.
		countdownTimer = new Timer(60_000, e ->
		{
			if (isShowing()) rebuildAlertList();
		});
		countdownTimer.start();
		addHierarchyListener(e ->
		{
			if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()) rebuildAlertList();
		});
	}

	public void stopTimer()
	{
		countdownTimer.stop();
	}

	public void setTracker(PriceAlertTracker tracker)
	{
		this.tracker = tracker;
		rebuildAlertList();
	}

	public void updateMeta(Map<Integer, ItemMeta> meta)
	{
		this.meta = meta;
	}

	/** Switch market. The prices held are for the old one, so they are dropped until the next update. */
	public void setMarket(Market market)
	{
		// Alerts only watch markets with wiki prices
		if (market == null || !market.hasPrices()) return;
		this.market = market;
		this.currentPrices = null;
		rebuildAlertList();
	}

	public void updatePrices(Map<Integer, Long> currentPrices)
	{
		this.currentPrices = currentPrices;
		rebuildAlertList();
	}

	// ── Form ─────────────────────────────────────────────────────────────────

	private JPanel createFormPanel()
	{
		JPanel form = new JPanel();
		form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
		form.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

		JLabel title = new JLabel("Add Price Alert");
		title.setFont(FontManager.getRunescapeBoldFont());
		title.setAlignmentX(Component.LEFT_ALIGNMENT);
		form.add(title);
		form.add(Box.createVerticalStrut(6));

		JLabel searchLabel = new JLabel("Item:");
		searchLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
		form.add(searchLabel);

		searchField = new JTextField();
		searchField.setAlignmentX(Component.LEFT_ALIGNMENT);
		searchField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
		searchField.setToolTipText("Type an item name to search");
		form.add(searchField);

		defaultFieldBorder = searchField.getBorder();
		invalidFieldBorder = FlippingMastermindsPanel.invalidBorderFor(searchField);

		searchResultsPanel = new JPanel();
		searchResultsPanel.setLayout(new BoxLayout(searchResultsPanel, BoxLayout.Y_AXIS));
		searchResultsPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		searchResultsPanel.setVisible(false);
		form.add(searchResultsPanel);

		form.add(Box.createVerticalStrut(6));

		JPanel row = new JPanel(new GridBagLayout());
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		GridBagConstraints lbl = new GridBagConstraints();
		lbl.anchor = GridBagConstraints.WEST;
		lbl.insets = new Insets(2, 0, 2, 4);
		lbl.gridx = 0; lbl.gridy = 0;
		lbl.weightx = 0;

		GridBagConstraints fld = new GridBagConstraints();
		fld.anchor = GridBagConstraints.WEST;
		fld.insets = new Insets(2, 0, 2, 0);
		fld.gridx = 1; fld.gridy = 0;
		fld.fill = GridBagConstraints.HORIZONTAL;
		fld.weightx = 1.0;

		row.add(new JLabel("Target GP:"), lbl);
		targetPriceField = new JTextField();
		targetPriceField.setToolTipText(PRICE_TOOLTIP);
		row.add(targetPriceField, fld);

		lbl.gridy++; fld.gridy++;
		row.add(new JLabel("Condition:"), lbl);
		directionDropdown = new JComboBox<>(PriceAlertTracker.Direction.values());
		row.add(directionDropdown, fld);

		lbl.gridy++; fld.gridy++;
		row.add(new JLabel("Expires:"), lbl);
		expiresField = new JTextField("24h");
		expiresField.setToolTipText("e.g. 12h, 24h, 3d, 7d, 30d");
		row.add(expiresField, fld);

		form.add(row);
		form.add(Box.createVerticalStrut(6));

		addButton = new JButton("+ Add Alert");
		addButton.setAlignmentX(Component.LEFT_ALIGNMENT);
		addButton.setFocusPainted(false);
		addButton.setEnabled(false);
		addButton.addActionListener(e -> onAddAlert());
		form.add(addButton);

		formStatus = new StatusBox();
		form.add(formStatus);

		form.add(Box.createVerticalStrut(6));
		form.add(new JSeparator());
		form.add(Box.createVerticalStrut(6));

		// Discord command input
		JLabel discordLabel = new JLabel("Or paste Discord command:");
		discordLabel.setFont(FontManager.getRunescapeBoldFont());
		discordLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
		form.add(discordLabel);
		form.add(Box.createVerticalStrut(2));

		JLabel discordHint = new JLabel("Get one with /track_price in Discord");
		discordHint.setToolTipText("Use /track_price in the FMM Discord to generate a command");
		discordHint.setFont(FontManager.getRunescapeSmallFont());
		discordHint.setForeground(new Color(130, 130, 150));
		discordHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		form.add(discordHint);
		form.add(Box.createVerticalStrut(4));

		discordCommandField = new JTextField();
		discordCommandField.setAlignmentX(Component.LEFT_ALIGNMENT);
		discordCommandField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));
		discordCommandField.setToolTipText("e.g. /track_price price:346465 movement:Rises To item_id:28834 fs_hours:24");
		form.add(discordCommandField);
		form.add(Box.createVerticalStrut(4));

		JButton parseBtn = new JButton("Parse & Add");
		parseBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
		parseBtn.setFocusPainted(false);
		parseBtn.addActionListener(e -> onParseDiscordCommand());
		form.add(parseBtn);

		form.add(Box.createVerticalStrut(4));
		discordStatus = new StatusBox();
		form.add(discordStatus);

		form.add(Box.createVerticalStrut(4));
		form.add(new JSeparator());

		searchField.getDocument().addDocumentListener(new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e)  { onSearchChanged(); }
			public void removeUpdate(DocumentEvent e)  { onSearchChanged(); }
			public void changedUpdate(DocumentEvent e) { onSearchChanged(); }
		});

		DocumentListener buttonUpdater = new DocumentListener()
		{
			public void insertUpdate(DocumentEvent e)  { updateAddButton(); }
			public void removeUpdate(DocumentEvent e)  { updateAddButton(); }
			public void changedUpdate(DocumentEvent e) { updateAddButton(); }
		};
		targetPriceField.getDocument().addDocumentListener(buttonUpdater);
		expiresField.getDocument().addDocumentListener(buttonUpdater);

		return form;
	}

	private JPanel createBottomBar()
	{
		JPanel bar = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 4));
		bar.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ColorScheme.DARKER_GRAY_HOVER_COLOR));

		JButton clearCompleted = new JButton("Clear Completed");
		clearCompleted.setFocusPainted(false);
		clearCompleted.setToolTipText("Remove all triggered and expired alerts");
		clearCompleted.addActionListener(e -> {
			if (tracker != null)
			{
				tracker.clearCompleted();
				rebuildAlertList();
			}
		});
		bar.add(clearCompleted);

		JButton clearHistory = new JButton("Clear History");
		clearHistory.setFocusPainted(false);
		clearHistory.setToolTipText("Remove all alert history entries");
		clearHistory.addActionListener(e -> {
			if (tracker != null)
			{
				tracker.clearHistory();
				rebuildAlertList();
			}
		});
		bar.add(clearHistory);

		return bar;
	}

	// ── Search ───────────────────────────────────────────────────────────────

	private void onSearchChanged()
	{
		if (suppressSearchListener) return;

		String query = searchField.getText().trim().toLowerCase(Locale.ROOT);

		if (selectedItemId > 0 && !selectedItemName.equalsIgnoreCase(query))
		{
			selectedItemId = -1;
			selectedItemName = "";
		}

		updateAddButton();
		searchResultsPanel.removeAll();

		if (query.length() < 2 || meta == null)
		{
			searchResultsPanel.setVisible(false);
			searchResultsPanel.revalidate();
			return;
		}

		// Best matches first: exact name, then names starting with the search, and so on.
		List<ItemMeta> matches = new ArrayList<>();
		for (ItemMeta im : meta.values())
		{
			if (matchRank(im.name, query) >= 0) matches.add(im);
		}
		matches.sort(Comparator.<ItemMeta>comparingInt(im -> matchRank(im.name, query))
				.thenComparingInt(im -> im.name.length())
				.thenComparing(im -> im.name));
		if (matches.size() > MAX_SEARCH_RESULTS) matches = matches.subList(0, MAX_SEARCH_RESULTS);

		if (matches.isEmpty())
		{
			searchResultsPanel.setVisible(false);
			searchResultsPanel.revalidate();
			return;
		}

		for (ItemMeta im : matches)
		{
			JPanel resultRow = new JPanel(new BorderLayout());
			resultRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
			resultRow.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

			String priceStr = "";
			if (currentPrices != null && currentPrices.containsKey(im.id))
			{
				priceStr = " (" + formatGp(currentPrices.get(im.id)) + ")";
			}
			JLabel nameLabel = new JLabel(im.name + priceStr);
			nameLabel.setFont(FontManager.getRunescapeSmallFont());
			resultRow.add(nameLabel, BorderLayout.CENTER);

			resultRow.addMouseListener(new MouseAdapter()
			{
				@Override
				public void mouseClicked(MouseEvent e)
				{
					selectedItemId = im.id;
					selectedItemName = im.name;
					suppressSearchListener = true;
					searchField.setText(im.name);
					suppressSearchListener = false;
					searchResultsPanel.setVisible(false);
					searchResultsPanel.revalidate();
					updateAddButton();
				}

				@Override
				public void mouseEntered(MouseEvent e)
				{
					resultRow.setBackground(ColorScheme.DARKER_GRAY_HOVER_COLOR);
					resultRow.setOpaque(true);
				}

				@Override
				public void mouseExited(MouseEvent e)
				{
					resultRow.setOpaque(false);
				}
			});

			searchResultsPanel.add(resultRow);
		}

		searchResultsPanel.setVisible(true);
		searchResultsPanel.revalidate();
		searchResultsPanel.repaint();
	}

	/**
	 * How well an item name matches a lower-case search: 0 exact, 1 the name starts with it,
	 * 2 a later word starts with it, 3 it appears mid-word, -1 no match.
	 */
	static int matchRank(String name, String query)
	{
		String n = name.toLowerCase(Locale.ROOT);
		if (n.equals(query)) return 0;
		if (n.startsWith(query)) return 1;
		int i = n.indexOf(query);
		if (i < 0) return -1;
		for (; i >= 0; i = n.indexOf(query, i + 1))
		{
			if (!Character.isLetterOrDigit(n.charAt(i - 1))) return 2;
		}
		return 3;
	}

	// ── Add button / price parsing ───────────────────────────────────────────

	private void updateAddButton()
	{
		boolean hasItem   = selectedItemId > 0;
		String priceError = alertPriceError(targetPriceField.getText());
		boolean hasPrice  = priceError == null;
		boolean hasExpiry = parseDuration(expiresField.getText()) > 0;
		addButton.setEnabled(hasItem && hasPrice && hasExpiry);

		String searchText = searchField.getText().trim();
		searchField.setBorder(!searchText.isEmpty() && !hasItem ? invalidFieldBorder : defaultFieldBorder);

		String priceText = targetPriceField.getText().trim();
		boolean badPrice = !priceText.isEmpty() && !hasPrice;
		targetPriceField.setBorder(badPrice ? invalidFieldBorder : defaultFieldBorder);
		// Say what's wrong with it when hovered
		targetPriceField.setToolTipText(badPrice ? priceError : PRICE_TOOLTIP);

		String expiryText = expiresField.getText().trim();
		expiresField.setBorder(!expiryText.isEmpty() && !hasExpiry ? invalidFieldBorder : defaultFieldBorder);
	}

	private void onAddAlert()
	{
		if (tracker == null || selectedItemId <= 0 || !market.hasPrices()) return;

		long targetPrice = parseShorthandPrice(targetPriceField.getText());
		if (targetPrice <= 0 || targetPrice > MAX_PRICE) return;

		long expiryMs = parseDuration(expiresField.getText());
		if (expiryMs <= 0) return;

		PriceAlertTracker.Direction dir =
				(PriceAlertTracker.Direction) directionDropdown.getSelectedItem();

		if (tracker.hasActiveDuplicate(selectedItemId, targetPrice, dir, market))
		{
			formStatus.show("You already have this alert: " + selectedItemName + " " + movementText(dir)
					+ " " + formatGp(targetPrice) + ".", false);
			return;
		}

		tracker.addAlert(selectedItemId, selectedItemName, targetPrice, dir, expiryMs, market);
		formStatus.setVisible(false);

		suppressSearchListener = true;
		searchField.setText("");
		suppressSearchListener = false;
		targetPriceField.setText("");
		expiresField.setText("24h");
		selectedItemId = -1;
		selectedItemName = "";
		addButton.setEnabled(false);

		rebuildAlertList();
	}

	// ── Discord command parser ───────────────────────────────────────────────

	private void onParseDiscordCommand()
	{
		String raw = discordCommandField.getText().trim();
		if (raw.isEmpty())
		{
			discordStatus.show("Paste a /track_price command from Discord into the box above.", false);
			return;
		}

		DiscordCommand cmd = parseDiscordCommand(raw);
		if (cmd.error != null)
		{
			discordStatus.show(cmd.error, false);
			return;
		}

		// Resolve item
		int resolvedId;
		String resolvedName;

		if (cmd.itemId > 0)
		{
			resolvedId = cmd.itemId;
			resolvedName = meta != null && meta.containsKey(resolvedId) ? meta.get(resolvedId).name : "Item " + resolvedId;
		}
		else if (cmd.itemName != null && !cmd.itemName.isEmpty())
		{
			if (meta == null)
			{
				discordStatus.show("Item names haven't loaded yet. Try again shortly, or use item_id instead.", false);
				return;
			}
			// Only the exact name: a partial one is too likely the wrong item.
			String nameError = itemNameError(meta.values(), cmd.itemName);
			if (nameError != null)
			{
				discordStatus.show(nameError, false);
				return;
			}
			ItemMeta best = bestNameMatch(meta.values(), cmd.itemName);
			resolvedId = best.id;
			resolvedName = best.name;
		}
		else
		{
			discordStatus.show("Couldn't tell which item that is. Add its number, e.g. item_id:4151.", false);
			return;
		}

		if (tracker == null)
		{
			discordStatus.show("Alerts aren't ready yet. Log in and try again.", false);
			return;
		}

		if (tracker.hasActiveDuplicate(resolvedId, cmd.price, cmd.direction, market))
		{
			discordStatus.show("You already have this alert: " + resolvedName + " " + movementText(cmd.direction)
					+ " " + formatGp(cmd.price) + ".", false);
			return;
		}

		tracker.addAlert(resolvedId, resolvedName, cmd.price, cmd.direction, cmd.expiryMs, market);
		discordCommandField.setText("");
		discordStatus.show("Alert added: " + resolvedName + " " + movementText(cmd.direction)
				+ " " + formatGp(cmd.price) + ".", true);
		rebuildAlertList();
	}

	private static String movementText(PriceAlertTracker.Direction dir)
	{
		return dir == PriceAlertTracker.Direction.BELOW ? "falls to" : "rises to";
	}

	/** The highest price an item can have on the GE. */
	static final long MAX_PRICE = Integer.MAX_VALUE;
	/** How long a Discord command's alert lasts when it has no fs_hours. */
	static final long DEFAULT_DISCORD_EXPIRY_MS = 30L * 24 * 60 * 60 * 1000;
	static final double MIN_FS_HOURS = 1;
	static final double MAX_FS_HOURS = 24 * 365;

	/** A parsed /track_price command; error is set, and nothing else is, if it can't be used. */
	static final class DiscordCommand
	{
		String error;
		long price;
		PriceAlertTracker.Direction direction;
		long expiryMs;
		/** 0 if the command has no item_id. */
		int itemId;
		String itemName;

		static DiscordCommand error(String message)
		{
			DiscordCommand c = new DiscordCommand();
			c.error = message;
			return c;
		}
	}

	/**
	 * Parse a /track_price command, e.g. {@code /track_price price:1.5m movement:Rises To item_id:4151 fs_hours:24}.
	 * Doesn't look the item up; that needs the item names.
	 */
	static DiscordCommand parseDiscordCommand(String raw)
	{
		// Strip leading slash-command name if present
		String cmd = raw.trim().replaceFirst("(?i)^/?track_price\\s*", "");

		String priceText = extractPrice(cmd);
		if (priceText == null)
		{
			return DiscordCommand.error("The command has no price. It needs something like price:1.5m.");
		}
		String priceError = alertPriceError(priceText);
		if (priceError != null)
		{
			return DiscordCommand.error("\"price:" + priceText + "\": " + priceError);
		}
		long price = parseShorthandPrice(priceText);

		String movement = extractMovement(cmd);
		if (movement == null)
		{
			return DiscordCommand.error("The command needs movement:Rises To or movement:Falls To.");
		}

		long expiryMs = DEFAULT_DISCORD_EXPIRY_MS;
		String hoursText = extractValue(cmd, "fs_hours");
		if (hoursText != null)
		{
			if (!hoursText.matches("[0-9]+(\\.[0-9]+)?"))
			{
				return DiscordCommand.error("\"fs_hours:" + hoursText + "\" isn't a number of hours, like 24 or 1.5.");
			}
			double hours = Math.max(MIN_FS_HOURS, Math.min(MAX_FS_HOURS, Double.parseDouble(hoursText)));
			expiryMs = Math.round(hours * 60 * 60 * 1000);
		}

		int itemId = 0;
		String idText = extractValue(cmd, "item_id");
		if (idText != null)
		{
			long id = idText.matches("[0-9]{1,10}") ? Long.parseLong(idText) : -1;
			if (id < 1 || id > Integer.MAX_VALUE)
			{
				return DiscordCommand.error("\"item_id:" + idText + "\" isn't an item number, like item_id:4151.");
			}
			itemId = (int) id;
		}

		DiscordCommand out = new DiscordCommand();
		out.price     = price;
		out.direction = "falls".equals(movement) ? PriceAlertTracker.Direction.BELOW : PriceAlertTracker.Direction.ABOVE;
		out.expiryMs  = expiryMs;
		out.itemId    = itemId;
		out.itemName  = extractString(cmd, "item_name");
		return out;
	}

	/** The closest item to a name: exact, then starting with it, and so on, then the shortest name. Null if none. */
	static ItemMeta bestNameMatch(Iterable<ItemMeta> items, String name)
	{
		String lower = name.toLowerCase(Locale.ROOT);
		ItemMeta bestMatch = null;
		int bestRank = Integer.MAX_VALUE;
		for (ItemMeta im : items)
		{
			int rank = matchRank(im.name, lower);
			if (rank < 0) continue;
			if (rank < bestRank || (rank == bestRank && im.name.length() < bestMatch.name.length()))
			{
				bestMatch = im;
				bestRank  = rank;
			}
		}
		return bestMatch;
	}

	/**
	 * Why a Discord item_name can't be used, or null if an item has exactly that name (ignoring
	 * case). Otherwise the closest item is named, to use its exact name or its item_id.
	 */
	static String itemNameError(Iterable<ItemMeta> items, String name)
	{
		ItemMeta best = bestNameMatch(items, name);
		if (best == null)
		{
			return "No item is called \"" + name + "\". Check the name, or use item_id, e.g. item_id:4151.";
		}
		if (matchRank(best.name, name.toLowerCase(Locale.ROOT)) == 0) return null;
		return "No item is called \"" + name + "\". The closest is " + best.name
				+ ". Use its exact name, or item_id:" + best.id + ".";
	}

	/** The text after "key:" up to the next space, or null if the key isn't there. */
	private static String extractValue(String cmd, String key)
	{
		Matcher m = Pattern.compile("(?<![\\w])" + key + ":\\s*(\\S*)", Pattern.CASE_INSENSITIVE).matcher(cmd);
		if (!m.find()) return null;
		// "price: movement:..." has no value; don't take the next key as it.
		return m.group(1).indexOf(':') >= 0 ? "" : m.group(1);
	}

	/**
	 * The price's text, taking a k, m or b after a space as part of it ("price:1.5 m"), or null
	 * if there's no price.
	 */
	private static String extractPrice(String cmd)
	{
		Matcher m = PRICE_VALUE_PATTERN.matcher(cmd);
		if (!m.find()) return null;
		// "price: movement:..." has no value; don't take the next key as it.
		if (m.group(1).indexOf(':') >= 0) return "";
		return m.group(2) == null ? m.group(1) : m.group(1) + m.group(2);
	}

	private static final Pattern PRICE_VALUE_PATTERN =
			Pattern.compile("(?<![\\w])price:\\s*(\\S*)(?:\\s+([kmb])(?=\\s|$))?", Pattern.CASE_INSENSITIVE);

	private static String extractString(String cmd, String key)
	{
		Matcher m = Pattern.compile("(?<![\\w])" + key + ":([^\\s:]+(?:\\s+[^\\s:]+)*?)(?=\\s+\\w+:|$)",
				Pattern.CASE_INSENSITIVE).matcher(cmd);
		if (m.find()) return m.group(1).trim();
		return null;
	}

	private static String extractMovement(String cmd)
	{
		Matcher m = Pattern.compile("movement:\\s*(rises(?:\\s+to)?|falls(?:\\s+to)?)",
				Pattern.CASE_INSENSITIVE).matcher(cmd);
		if (m.find())
		{
			String val = m.group(1).toLowerCase(Locale.ROOT);
			return val.startsWith("falls") ? "falls" : "rises";
		}
		return null;
	}

	/** A price typed in a box: its value in coins, or why it can't be used (then value is -1). */
	static final class ParsedPrice
	{
		final long gp;
		final String error;

		private ParsedPrice(long gp, String error)
		{
			this.gp = gp;
			this.error = error;
		}

		static ParsedPrice error(String message)
		{
			return new ParsedPrice(-1, message);
		}
	}

	private static final String PRICE_TOOLTIP = "<html>e.g. 10k, 10.4m, 1.4b, or 50000<br>"
			+ "Compared with the wiki mid price: the average of the latest<br>"
			+ "insta-buy and insta-sell prices from the last 24 hours</html>";

	static final String PRICE_HELP = "Use a number from 1 to 2,147,483,647, like 346465, 1,234,567, 250k or 1.5m.";

	/**
	 * Read a price such as 346465, 1,234,567, 250k, 1.5m or .5m. A fraction of a coin is never
	 * rounded away: "1.5" or "1.2345k" is an error. Any whole number from 0 up is read; callers
	 * check the range they need.
	 */
	static ParsedPrice readPrice(String input)
	{
		if (input == null || input.trim().isEmpty()) return ParsedPrice.error("There's no price. " + PRICE_HELP);
		String trimmed = input.trim();

		// Thousands separators, e.g. 1,234,567, but not a misplaced comma like 1,5m.
		if (trimmed.indexOf(',') >= 0)
		{
			if (!THOUSANDS_PATTERN.matcher(trimmed).matches()) return ParsedPrice.error("That isn't a price. " + PRICE_HELP);
			trimmed = trimmed.replace(",", "");
		}

		Matcher m = SHORTHAND_PATTERN.matcher(trimmed);
		if (!m.matches()) return ParsedPrice.error("That isn't a price. " + PRICE_HELP);

		BigDecimal num = new BigDecimal(m.group(1).endsWith(".") ? m.group(1) + "0" : m.group(1));
		String suffix = m.group(2);
		if (suffix == null)
		{
			if (num.stripTrailingZeros().scale() > 0)
			{
				return ParsedPrice.error("A price can't have a fraction of a coin. Use whole coins, or add k, m or b, like 1.5m.");
			}
		}
		else
		{
			switch (suffix.toLowerCase(Locale.ROOT))
			{
				case "k": num = num.scaleByPowerOfTen(3); break;
				case "m": num = num.scaleByPowerOfTen(6); break;
				default:  num = num.scaleByPowerOfTen(9); break;
			}
			if (num.stripTrailingZeros().scale() > 0)
			{
				return ParsedPrice.error("That comes to " + num.stripTrailingZeros().toPlainString()
						+ " coins, not a whole number. Use fewer decimal places.");
			}
		}

		// Too big for a long is out of any range a caller accepts
		if (num.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) return new ParsedPrice(Long.MAX_VALUE, null);
		return new ParsedPrice(num.longValueExact(), null);
	}

	/** A price's value in coins, or -1 if it can't be read: see {@link #readPrice}. */
	static long parseShorthandPrice(String input)
	{
		ParsedPrice p = readPrice(input);
		return p.error == null ? p.gp : -1;
	}

	/** Why a price can't be used for an alert, or null if it can. */
	static String alertPriceError(String input)
	{
		ParsedPrice p = readPrice(input);
		if (p.error != null) return p.error;
		if (p.gp < 1 || p.gp > MAX_PRICE) return "That price is out of range. " + PRICE_HELP;
		return null;
	}

	static long parseDuration(String input)
	{
		if (input == null) return -1;
		String trimmed = input.trim();
		if (trimmed.isEmpty()) return -1;

		Matcher m = DURATION_PATTERN.matcher(trimmed);
		if (!m.matches()) return -1;

		double num = Double.parseDouble(m.group(1));
		String unit = m.group(2).toLowerCase(Locale.ROOT);

		switch (unit)
		{
			case "h": return Math.round(num * 60 * 60 * 1000L);
			case "d": return Math.round(num * 24 * 60 * 60 * 1000L);
			case "w": return Math.round(num * 7 * 24 * 60 * 60 * 1000L);
			default:  return -1;
		}
	}

	// ── Alert list ───────────────────────────────────────────────────────────

	void rebuildAlertList()
	{
		alertListPanel.removeAll();
		pendingIcons.clear();

		if (tracker == null || tracker.getAlerts().isEmpty())
		{
			JPanel empty = new JPanel(new GridBagLayout());
			// What to do first, for someone who hasn't set one yet; a set width lets it wrap
			JLabel emptyLabel = new JLabel("<html><div style='text-align:center;width:150px'>"
					+ "<b>No price alerts yet</b><br><br>Pick an item above, give a target price and whether it "
					+ "rises or falls to it, then press + Add Alert. You'll get a chat message and a "
					+ "notification when it gets there.<br><br>Alerts check prices as they refresh, so keep "
					+ "Auto Refresh Prices on in the settings.</div></html>");
			empty.setBorder(BorderFactory.createEmptyBorder(16, 6, 16, 6));
			emptyLabel.setForeground(Color.GRAY);
			empty.add(emptyLabel);
			alertListPanel.add(empty);
		}
		else
		{
			for (PriceAlertTracker.PriceAlert alert : tracker.getAlerts())
			{
				alertListPanel.add(makeAlertRow(alert));
				alertListPanel.add(Box.createVerticalStrut(4));
			}
		}

		// Alert history
		buildHistorySection();

		alertListPanel.revalidate();
		alertListPanel.repaint();
	}

	private JPanel makeAlertRow(PriceAlertTracker.PriceAlert alert)
	{
		Color borderColor = alert.triggered ? TRIGGERED_BORDER
						  : alert.stale     ? STALE_BORDER
						  : ColorScheme.DARK_GRAY_COLOR;
		Color bgColor     = alert.triggered ? TRIGGERED_BG
						  : alert.stale     ? STALE_BG
						  : UNTRIGGERED_BG;

		JPanel row = new JPanel(new BorderLayout(6, 4))
		{
			@Override
			protected void paintComponent(Graphics g)
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
				g2.setColor(getBackground());
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
				g2.setColor(borderColor);
				g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
				g2.dispose();
			}
		};
		row.setOpaque(false);
		row.setBackground(bgColor);
		row.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 90));

		// Item icon on the left
		JLabel iconLabel = new JLabel();
		ImageIcon cached = imageCache.get(alert.itemId);
		iconLabel.setIcon(cached != null ? cached : placeholderIcon);
		if (cached == null)
		{
			pendingIcons.watch(alert.itemId, iconLabel);
			scheduleIconLoad(alert.itemId);
		}
		row.add(iconLabel, BorderLayout.WEST);

		// Text in the center
		JPanel textPanel = new JPanel();
		textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
		textPanel.setOpaque(false);

		String name = alert.itemName;
		if (name.length() > 20) name = name.substring(0, 20) + "...";
		JLabel nameLabel = new JLabel(name);
		nameLabel.setForeground(Color.WHITE);
		nameLabel.setFont(FontManager.getRunescapeBoldFont());
		nameLabel.setToolTipText(alert.itemName);
		textPanel.add(nameLabel);

		// Direction line; the colour tells the two directions apart
		String dirText = alert.direction == PriceAlertTracker.Direction.BELOW
				? "Below " : "Above ";
		boolean hardcore = alert.market() == Market.HARDCORE;
		JLabel condLabel = new JLabel(dirText + formatGp(alert.targetPrice) + (hardcore ? " · Hardcore" : ""));
		if (hardcore) condLabel.setToolTipText("Watches Hardcore world prices");
		condLabel.setForeground(alert.direction == PriceAlertTracker.Direction.BELOW
				? new Color(220, 140, 140) : new Color(140, 200, 140));
		condLabel.setFont(FontManager.getRunescapeSmallFont());
		textPanel.add(condLabel);

		if (alert.triggered)
		{
			JLabel trigLabel = new JLabel("Triggered at " + formatGp(alert.triggeredPrice));
			trigLabel.setForeground(new Color(80, 200, 80));
			trigLabel.setFont(FontManager.getRunescapeBoldFont());
			textPanel.add(trigLabel);
		}
		else if (alert.stale)
		{
			JLabel staleLabel = new JLabel("Expired after " + formatDuration(alert.expiryMs));
			staleLabel.setToolTipText("Never reached the target price within " + formatDuration(alert.expiryMs));
			staleLabel.setForeground(new Color(220, 170, 50));
			staleLabel.setFont(FontManager.getRunescapeBoldFont());
			textPanel.add(staleLabel);
		}
		else
		{
			long elapsed   = System.currentTimeMillis() - alert.createdAt;
			long daysActive = elapsed / (24 * 60 * 60 * 1000L);
			long msLeft     = alert.expiryMs - elapsed;
			long hoursLeft  = msLeft / (60 * 60 * 1000L);
			long minsLeft   = msLeft / (60 * 1000L);
			String ageText = daysActive == 0 ? "today" : daysActive + "d ago";
			String timeLeft;
			if (minsLeft <= 0)        timeLeft = "expiring soon";
			else if (minsLeft < 60)   timeLeft = minsLeft + "m left";
			else if (hoursLeft < 24)  timeLeft = hoursLeft + "h left";
			else                      timeLeft = (hoursLeft / 24) + "d left";

			if (alert.market() == market && currentPrices != null && currentPrices.containsKey(alert.itemId))
			{
				long cur = currentPrices.get(alert.itemId);
				JLabel curLabel = new JLabel("Now " + formatGp(cur) + " · " + timeLeft);
				curLabel.setToolTipText("Current price " + formatGp(cur) + ", set " + ageText + ", " + timeLeft);
				curLabel.setForeground(new Color(140, 140, 140));
				curLabel.setFont(FontManager.getRunescapeSmallFont());
				textPanel.add(curLabel);
			}
			else
			{
				JLabel ageLabel = new JLabel("Set " + ageText + " · " + timeLeft);
				ageLabel.setForeground(new Color(140, 140, 140));
				ageLabel.setFont(FontManager.getRunescapeSmallFont());
				textPanel.add(ageLabel);
			}
		}

		row.add(textPanel, BorderLayout.CENTER);

		// Remove button
		JButton removeBtn = new JButton(new CrossIcon(new Color(180, 80, 80)));
		removeBtn.setFocusPainted(false);
		removeBtn.setContentAreaFilled(false);
		removeBtn.setBorderPainted(false);
		removeBtn.setMargin(new Insets(0, 0, 0, 0));
		removeBtn.setToolTipText("Remove alert");
		removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		removeBtn.setPreferredSize(new Dimension(28, 28));
		removeBtn.addActionListener(e -> {
			tracker.removeAlert(alert);
			rebuildAlertList();
		});
		row.add(removeBtn, BorderLayout.EAST);

		return row;
	}

	// ── Alert history section ───────────────────────────────────────────────

	private void buildHistorySection()
	{
		if (tracker == null) return;

		List<PriceAlertTracker.AlertHistoryEntry> hist = tracker.getHistory();
		if (hist.isEmpty()) return;

		alertListPanel.add(Box.createVerticalStrut(8));
		JLabel header = new JLabel("Alert History");
		header.setFont(FontManager.getRunescapeBoldFont());
		header.setForeground(new Color(180, 180, 180));
		header.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 0));
		// Full-width row like the alert rows, so BoxLayout doesn't push a
		// left-aligned label out to the centre line.
		JPanel headerRow = new JPanel(new BorderLayout());
		headerRow.add(header, BorderLayout.WEST);
		headerRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));
		alertListPanel.add(headerRow);
		alertListPanel.add(Box.createVerticalStrut(4));

		for (PriceAlertTracker.AlertHistoryEntry h : hist)
		{
			JPanel hRow = new JPanel(new BorderLayout(6, 0))
			{
				@Override
				protected void paintComponent(Graphics g)
				{
					Graphics2D g2 = (Graphics2D) g.create();
					g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
					g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
					g2.setColor(getBackground());
					g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
					g2.setColor(ColorScheme.DARK_GRAY_COLOR);
					g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 10, 10);
					g2.dispose();
				}
			};
			hRow.setOpaque(false);
			hRow.setBackground(ColorScheme.DARKER_GRAY_COLOR);
			hRow.setBorder(BorderFactory.createEmptyBorder(6, 10, 6, 10));
			hRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 50));

			JLabel iconLbl = new JLabel();
			ImageIcon cached = imageCache.get(h.itemId);
			iconLbl.setIcon(cached != null ? cached : placeholderIcon);
			if (cached == null)
			{
				pendingIcons.watch(h.itemId, iconLbl);
				scheduleIconLoad(h.itemId);
			}
			hRow.add(iconLbl, BorderLayout.WEST);

			JPanel textPanel = new JPanel();
			textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
			textPanel.setOpaque(false);

			String shortName = h.itemName.length() > 20 ? h.itemName.substring(0, 20) + "..." : h.itemName;
			String dirText = h.direction == PriceAlertTracker.Direction.BELOW ? "Below " : "Above ";
			JLabel nameLine = new JLabel(shortName + " — " + dirText + formatGp(h.targetPrice));
			nameLine.setFont(FontManager.getRunescapeSmallFont());
			nameLine.setForeground(new Color(160, 160, 160));
			nameLine.setToolTipText(h.market() == Market.HARDCORE ? h.itemName + " (Hardcore worlds)" : h.itemName);
			textPanel.add(nameLine);

			boolean triggered = "TRIGGERED".equals(h.outcome);
			String outcomeText = triggered
					? "Hit " + formatGp(h.triggeredPrice)
					: "Expired";
			long ago = (System.currentTimeMillis() - h.completedAt) / (60 * 60 * 1000L);
			String agoText = ago < 1 ? "just now" : ago < 24 ? ago + "h ago" : (ago / 24) + "d ago";
			JLabel outLine = new JLabel(outcomeText + "  ·  " + agoText);
			outLine.setFont(FontManager.getRunescapeSmallFont());
			outLine.setForeground(triggered ? new Color(80, 160, 80) : new Color(180, 140, 50));
			textPanel.add(outLine);

			hRow.add(textPanel, BorderLayout.CENTER);

			JButton removeBtn = new JButton(new CrossIcon(new Color(120, 80, 80)));
			removeBtn.setFocusPainted(false);
			removeBtn.setContentAreaFilled(false);
			removeBtn.setBorderPainted(false);
			removeBtn.setMargin(new Insets(0, 0, 0, 0));
			removeBtn.setToolTipText("Remove from history");
			removeBtn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
			removeBtn.setPreferredSize(new Dimension(24, 24));
			removeBtn.addActionListener(e -> {
				tracker.removeHistoryEntry(h);
				rebuildAlertList();
			});
			hRow.add(removeBtn, BorderLayout.EAST);

			alertListPanel.add(hRow);
			alertListPanel.add(Box.createVerticalStrut(3));
		}
	}

	/** A small painted cross for the remove buttons, so they don't rely on a font having the glyph. */
	private static class CrossIcon implements Icon
	{
		private static final int SIZE = 8;
		private final Color color;

		CrossIcon(Color color)
		{
			this.color = color;
		}

		@Override
		public void paintIcon(Component c, Graphics g, int x, int y)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setColor(color);
			g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
			g2.drawLine(x, y, x + SIZE, y + SIZE);
			g2.drawLine(x + SIZE, y, x, y + SIZE);
			g2.dispose();
		}

		@Override
		public int getIconWidth()
		{
			return SIZE + 1;
		}

		@Override
		public int getIconHeight()
		{
			return SIZE + 1;
		}
	}

	// ── Image loading ────────────────────────────────────────────────────────

	private final PendingIcons pendingIcons = new PendingIcons();

	private void scheduleIconLoad(int itemId)
	{
		FlippingMastermindsPanel.loadIconAsync(itemId, ICON_SIZE,
				imageCache, loadingSet, itemManager, () -> pendingIcons.apply(imageCache));
	}

	// ── Formatting ───────────────────────────────────────────────────────────

	private static String formatGp(long gp)
	{
		return FlippingMastermindsPanel.formatGp(gp);
	}

	private static String formatDuration(long ms)
	{
		long hours = ms / (60 * 60 * 1000L);
		if (hours < 24)  return hours + "h";
		long days = hours / 24;
		if (days < 7)    return days + "d";
		long weeks = days / 7;
		return weeks + "w";
	}

	/**
	 * A message under the Discord command box: a rounded card with a red edge for a problem or a
	 * green one when the alert was added. Its text wraps to the panel's width rather than running
	 * off the side. Hidden until there is something to say.
	 */
	private static final class StatusBox extends JPanel
	{
		private static final Color ERROR = new Color(225, 95, 80);
		private static final Color OK = new Color(90, 200, 110);
		/** The panel's width less the form's and this box's padding, for wrapping the text. */
		private static final int TEXT_WIDTH = PluginPanel.PANEL_WIDTH - 50;

		private final JLabel text = new JLabel();
		private Color edge = ERROR;

		StatusBox()
		{
			super(new BorderLayout());
			setOpaque(false);
			setAlignmentX(Component.LEFT_ALIGNMENT);
			setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 6));
			text.setFont(FontManager.getRunescapeSmallFont());
			add(text, BorderLayout.CENTER);
			setVisible(false);
		}

		void show(String message, boolean ok)
		{
			edge = ok ? OK : ERROR;
			text.setForeground(ok ? OK : new Color(235, 150, 140));
			text.setText("<html><div style='width:" + TEXT_WIDTH + "px'>" + escape(message) + "</div></html>");
			setVisible(true);
			revalidate();
			repaint();
		}

		private static String escape(String s)
		{
			return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		}

		@Override
		public Dimension getMaximumSize()
		{
			return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setColor(ColorScheme.DARKER_GRAY_COLOR);
			g2.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
			g2.setColor(edge);
			g2.fillRoundRect(0, 0, 4, getHeight(), 4, 4);
			g2.dispose();
		}
	}
}
