[![Flipping Masterminds](https://i.postimg.cc/L5837SRr/watermark.png)](https://postimg.cc/Vr2tr3JR)

# Flipping Masterminds

A RuneLite plugin for flipping and merching on the Grand Exchange: a profit tracker for every flip you make, a market scanner that finds margins worth your time, and tools right inside the GE to set better offers faster. Built for Merchers by the Merchers.

<p align="center">
  <img src="docs/images/profit-desk.png" width="242" alt="Profit tab, Desk view">
  <img src="docs/images/market-ge-slots.png" width="242" alt="Market tab, GE slots">
</p>

## What's new in 4.0

- **Profit tracker**: every flip tracked as it trades, with your profit, return, win rate, ranks and themes. It stays on your computer.
- **Flipping Utilities import**: bring your whole history across.
- **Recommended**: a sort that finds margins worth flipping on items busy enough to fill them.
- **GE slots view**: your own offers under each item, with how far you've overcut or undercut the market.
- **GE tools**: Overcut / Undercut text on your slots, slot timers and graphs, tax and profit in the examine text, price and quantity chips, and Market items in the GE search.
- **Fix sales with no buy**, **Undo** for deletes, and a **What's new** scroll beside the wiki button.

---

## Contents

- [Profit tracking](#profit-tracking)
- [Market](#market)
- [Grand Exchange tools](#grand-exchange-tools)
- [Extended GE trade history](#extended-ge-trade-history)
- [Price alerts](#price-alerts)
- [Buy limit tracking](#buy-limit-tracking)
- [Importing from Flipping Utilities](#importing-from-flipping-utilities)
- [Game modes](#game-modes)
- [Settings](#settings)
- [Your data](#your-data)

---

## Profit tracking

The **Profit** tab works out what you make from your flips, after GE tax. Trades are recorded as they fill, not when you collect them, and each sale is matched to the items you bought most recently. Your flips are saved on your computer and never sent anywhere.

<p align="center">
  <img src="docs/images/profit-desk.png" width="242" alt="Desk">
  <img src="docs/images/profit-flips.png" width="242" alt="Flips">
</p>

### The headline

- **One profit figure** for the period you pick: Session, Today, Week, Month, All or Custom. It shows the number of flips, your return and the dates covered, so a screenshot says exactly what it is.
- **Custom** opens a timeline of every day you've flipped, each a bar of that day's profit. Drag the handles to set the range.
- **A profit curve** shows the profit adding up flip by flip.
- **Per flip**, **Win rate**, **In stock** and **Long-term if sold** sit underneath. The eye hides or shows them.
- **Session** starts when RuneLite opens; **Reset** starts a new one.

### Desk, Flips and Activity

- **Desk** breaks the period down by time horizon (scalps, day trades, swings, positions and long holds), each with its profit, win rate and return. Below it are a five-week profit calendar and your best and worst plays. Click a horizon to list its flips.
- **Flips** lists completed flips, 50 to a page, under day headers. Open one for its average buy and sell, profit each, profit per hour held, totals, GE tax and timing. **By item** adds them up into one card per item.
- **Activity** lists what's waiting for a match: buys not yet sold, sales whose buy wasn't found, and your **long-term holds** with what they'd make if sold now.
- **Search items** and **Sort by** work across all three lists.

### Fixing and linking

<p align="center"><img src="docs/images/fix-window.png" width="380" alt="Fix a sale"></p>

- **Fix** a sale with no buy: enter what you paid each and see the profit as you type, or match it to stock one of your other characters holds.
- **Link** puts a transformation together as one flip, such as uncut gems bought and cut gems sold, potions decanted, or a set broken into its pieces. Add any other costs, such as a decanting fee, and they come off the profit. Linked flips get a badge and a name that says what they are.
- **GE history matching**: open **History** at the Grand Exchange and the plugin fills in sales that had no recorded buy, adds trades made away from RuneLite (such as on mobile) and brings in unsold purchases.
- **Undo**: deletes happen straight away, with an **Undo** bar at the bottom for 8 seconds.

### Long-term holds

Open a buy in Activity and press **Keep long-term** to set that stock aside. Flips of the same item leave it alone until your flipping stock runs out, and a flip sold from it is marked with a small clock. A buy that isn't sold within 7 days leaves the tracker unless it's kept long-term.

### Several accounts

- Choose whose flips to show: any of your accounts, or all of them together.
- **Stock moved between accounts**: buy on your alts, move the items to your main and sell them there. A sale with no stock left on the account selling takes it from your other accounts, and the flip says which accounts the stock came from. This works even with several RuneLite clients open.
- **Wipe** deletes one account's record in the game mode shown, after you type its name to confirm.

### Ranks

Your ranks sit under the title: a **play rank** for your biggest single flips, and a **profit rank** for your total profit logged. Hover a badge for your progress to the next rank.

| Play rank  | Colour | Needs                                        |
|------------|--------|----------------------------------------------|
| Exit Liq   | Brown  | Everyone starts here                         |
| Mercher    | Blue   | 20M profit from one flip                     |
| Elite      | Orange | 100M profit from one flip                    |
| Midas      | Yellow | One flip of 500M and three more of 100M      |
| Mastermind | Green  | One flip of 3B and three more of 500M        |

| Profit rank | Colour | Needs                    |
|-------------|--------|--------------------------|
| Pennies     | Brown  | Under 500M total profit  |
| Trader      | Blue   | 500M total profit        |
| Broker      | Orange | 2B total profit          |
| Tycoon      | Yellow | 5B total profit          |
| Magnate     | Green  | 10B total profit         |
| Mogul       | Pink   | 50B total profit         |
| Kingpin     | Black  | 100B total profit        |

Flips of the same item held at the same moment count as one play, so four buys sold together count as one big flip.

### Themes

Rank up to unlock new looks for the Profit tab; you'll see each one when you earn it. A few special themes come from codes shared in the Flipping Masterminds Discord: type one under **Theme Code** in the settings. Codes are checked on your computer, and only a scrambled form of them is in the plugin.

---

## Market

Browse items by price movement over any time range, or by the margin you can flip them for.

| Filter      | What it does                                                                 |
|-------------|------------------------------------------------------------------------------|
| Range       | Day, Week, Month or Year                                                     |
| Sort by     | Top Performers, Underperformers, Highest Margin, Highest Margin %, Margin x Buy Limit or Recommended |
| Price       | Only items between these GE prices                                           |
| Min volume  | Only items with at least this many trades in the last 24 hours               |
| Min margin  | Only items that make at least this much each after GE tax                    |

Prices accept shorthand such as `10k`, `1.5m` or `2b`.

### Item cards

Each card shows the price now and its change, the buy and sell prices with when each last traded, the volume and the **margin after GE tax**. Hover any figure for its exact value.

- **Trade times are coloured by how fresh they are for that item.** Ten minutes without a trade is normal for a Twisted bow but a long time for Nature runes, so the plugin works out how often each item usually trades. Green is fresh, then yellow, orange and red.
- **Margins** only show when both prices traded recently, so old trades don't make an item look better than it is. Hover one for the tax and the profit from a full buy limit.
- **Price graphs**: the graph button turns a card into a chart of its insta-buy and insta-sell prices over the range. Hover it for the prices at any moment.
- **Favourites**: star items, then press the star by the search box to list only them.
- **Pause** holds the list still while you read it; prices keep updating in the background.

### Recommended

Picks out margins worth flipping on items busy enough to fill them, within your filters, and changes as the market moves. Not every player sees the same list, and if nothing in your filters is worth it, the list says so rather than padding it out.

### GE slots view

<p align="center"><img src="docs/images/market-ge-slots.png" width="242" alt="GE slots view"></p>

The eight-box button beside the search lists only the items in your GE slots. Under each item's wiki figures is your own offer:

- the price you set, and how far it is over or under the market: **Overcut by** or **Undercut by**, green when that's good for you, red when it isn't
- how much has filled, and when it last traded
- what it would make: a buy sold at the latest insta-buy price, or a sale against what that stock cost you

The arrow at the bottom of a card's buttons **folds** it to one line per offer, so more fit on a page.

---

## Grand Exchange tools

### Offer slots

<img src="docs/images/ge-slots.png" width="600" alt="GE offer slots with Overcut text, timers and graphs">

- **Highlights**: open offers are green when competitive, yellow at the latest wiki price and red when outside the market.
- **Overcut / Undercut text** over the progress bar says how far your price is from the market, e.g. "Overcut by 1.2M".
- **Slot timer**: a small stopwatch fills as time passes since the offer last traded, and empties when it trades again. How fast it fills depends on how often the item usually trades, so a full red stopwatch on a busy item is a sign to check your price.
- **Slot graph**: hover the graph symbol for the item's last 24 hours with your price on it, and how much of the day it would have filled.
- **Full values**: exact amounts (130,311,121) instead of 130.3M.

### Setting up an offer

<img src="docs/images/ge-offer.png" width="600" alt="Setting up an offer with wiki prices, break-even, limit and profit">

- **Wiki prices, tax and profit** replace the item's examine text: the latest insta-buy and insta-sell, the break-even price, the GE tax and your profit after tax. On a buy you also see your buy limit left.
- **Chips** beside the price and quantity prompt: click one to type the wiki price, your last buy or sell, the break-even price, or the buy limit left.
- **Market items in the GE search**: the Flipping Masterminds logo at the top left of the item search lists the items on your Market page as the results, so you can pick one without typing. It sits clear of Quest Helper's button.

---

## Extended GE trade history

<img src="docs/images/ge-history.png" width="600" alt="GE trade history with older trades saved by Flipping Masterminds">

The game only keeps your most recent trades. Flipping Masterminds saves older ones and shows them right below the game's own list.

- **Search** by item name, total value (`>100m`, `1m-5m`), price each (`each>1m`), a flip number from the Profit tab (`#123`), or a mix (`whip >1m`)
- **Buy / Sell filters**, **trade age** (`21h ago`) and **hover details** with today's wiki price
- Up to 10,000 older trades kept per account, each game mode kept apart

---

## Price alerts

<p align="center"><img src="docs/images/alerts.png" width="242" alt="Alerts tab"></p>

- Set a target price, a direction (above or below) and an expiry, with shorthand like `1.5m` and `3d`
- Alerts show in chat, in the Alerts tab and, if you like, as a desktop notification
- Paste `/track_price` commands from the FMM Discord bot to add alerts straight away

---

## Buy limit tracking

<p align="center"><img src="docs/images/buy-limits.png" width="242" alt="Buy limits tab"></p>

- Shows how much of each 4-hour buy limit you've used, with a countdown to the reset
- Tracked per account: view one account or all at once
- Chat (and optional desktop) notification when a limit resets
- Buys that fill while you're logged out are counted at your next login

---

## Importing from Flipping Utilities

Bring your Flipping Utilities history into the Profit tab:

1. Tick **Import from Flipping Utilities** under **Import** in the settings.
2. Copy your character files (e.g. `Woox.json`) from `.runelite/plugin-data/flipping-utilities` into the folder the window shows (**Copy folder path** helps), then press **Continue**.
3. Choose which FMM account each file goes into, and tick **Hardcore** for Hardcore characters.
4. Say how much of the unsold stock you still hold as long-term investments; the rest comes in as flipping stock.
5. Press **Import**.

Profits come out the same as Flipping Utilities showed them, with GE tax worked out for the date of each sale. Recipe flips come in as linked flips. Each account is backed up before it's replaced, and the files are only read, never changed.

---

## Game modes

Normal worlds, Hardcore worlds, and worlds with their own Grand Exchange (Leagues, Deadman, Beta and so on) are each tracked separately: profit, GE history, buy limits and slot timers. The plugin uses the wiki's Hardcore prices on Hardcore worlds; the **Game Mode** setting follows your world, or you can pick one. The wiki has no prices for Leagues or Deadman, so those worlds show only your own prices.

---

## Settings

All settings are in the RuneLite configuration panel, under Flipping Masterminds.

| Section          | Setting                        | Default | What it does                                                     |
|------------------|--------------------------------|---------|------------------------------------------------------------------|
| Account          | GE Monitoring (Discord Alerts) | Off     | Alerts about your GE offers on Discord; needs an API token       |
| Account          | API Token                      | (empty) | Links GE Monitoring to your Discord; only used while it is on    |
| Account          | Game Mode                      | Auto    | Whose prices and flips are shown; Auto follows your world        |
| Market Panel     | Auto Refresh Prices            | On      | Fetch the latest prices every minute                             |
| Market Panel     | Show Item Icons                | On      | Item icon on each card                                           |
| Market Panel     | Show Current Price             | On      | Price now under the name                                         |
| Market Panel     | Show Price Change              | On      | Price change over the range                                      |
| Market Panel     | Show Buy and Sell Prices       | On      | Buy and sell prices and when each last traded                    |
| Market Panel     | Show Volume                    | On      | Volume over the range                                            |
| Market Panel     | Show Margin                    | On      | Margin after GE tax                                              |
| Market Panel     | Show Wiki Link                 | On      | Button that opens the item on the wiki prices site               |
| Profit Tracker   | Track Flip Profit              | On      | Record trades and show profit in the Profit tab                  |
| Profit Tracker   | Show Ranks                     | On      | Your play and profit ranks                                       |
| Profit Tracker   | Theme                          | Default | Colour theme for the Profit tab                                  |
| Profit Tracker   | Theme Code                     | (empty) | A code from the Discord that unlocks a special theme             |
| Profit Tracker   | Theme Animations               | On      | Let themes with movement move; off holds them still              |
| Grand Exchange   | Offer Slot Highlights          | On      | Colour open offers by how competitive they are                   |
| Grand Exchange   | Latest Prices in Examine Text  | On      | Wiki prices on the offer setup and status screens                |
| Grand Exchange   | Full Values on Offer Slots     | On      | Exact amounts instead of 130.3M                                  |
| Grand Exchange   | Offer Slot Timers              | On      | Stopwatch on each open offer                                     |
| Grand Exchange   | Overcut / Undercut Text        | On      | How far each open offer is from the market                       |
| Grand Exchange   | Offer Slot Graphs              | On      | 24-hour graph with your offer on it                              |
| Grand Exchange   | Tax and Profit in Examine Text | On      | Tax, break-even and profit in place of the examine text          |
| Grand Exchange   | Offer Setup Chips              | On      | Clickable prices and buy limit left in the GE prompt             |
| Grand Exchange   | Market Items in GE Search      | On      | Logo in the GE item search that lists your Market page           |
| GE Trade History | Extended History               | On      | Save older trades and show them in the history                   |
| GE Trade History | Extra Rows to Keep             | 500     | How many older trades to keep (up to 10,000)                     |
| GE Trade History | Show Trade Age                 | On      | How long ago each trade was                                      |
| GE Trade History | Trade Details on Hover         | On      | Time, price each and today's price on hover                      |
| Notifications    | Price Alerts                   | On      | Desktop notification for price alerts                            |
| Notifications    | Buy Limit Resets               | Off     | Desktop notification when a buy limit resets                     |
| Import           | Import from Flipping Utilities | Off     | Tick to import (unticks itself)                                  |

---

## Your data

- **Profit tracking and trade history never leave your computer.** They're saved per account in `.runelite/plugin-data/flipping-masterminds/`, named with the character's name, e.g. `flips-Woox-1234567890.json`. A name change is picked up automatically.
- **GE monitoring** gives you alerts about your GE offers on Discord. It is optional and off by default. If you turn on **GE Monitoring** and add an API token (run `/generate_api_token` in the FMM Discord), the plugin sends snapshots of your open GE slots and tracked buy limits to the Flipping Masterminds API (`api.flippingmasterminds.net`): your character name, RuneLite account hash, slots (item, price, quantities, state) and buy limit quantities. The server also sees your IP address. Snapshots are sent at login, when you turn it on or set the token, and when a slot changes, and only from normal worlds. With the setting off or no token, nothing is sent.
- **Prices** come from the [OSRS Wiki Prices API](https://prices.runescape.wiki/osrs/). Only items are asked for, never your offers. Item icons come from the game via RuneLite.

---

## Links

- **Discord:** [discord.gg/VnsS2PP4Vt](https://discord.gg/VnsS2PP4Vt)
- **GitHub:** [github.com/ca-gray/Flipping-Masterminds](https://github.com/ca-gray/Flipping-Masterminds)

## License

Licensed under the BSD 2-Clause License.
