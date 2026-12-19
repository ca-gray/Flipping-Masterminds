[![Flipping Masterminds](https://i.postimg.cc/L5837SRr/watermark.png)](https://postimg.cc/Vr2tr3JR)

# Flipping Masterminds Plugin

A RuneLite plugin that gives you a real-time, filterable view of item price movements across the OSRS Grand Exchange. Built for Merchers by the Merchers.

[![Plugin Overview](https://i.postimg.cc/8c2BYxyb/image.png)](https://postimg.cc/H8tycv1J)
---

**What's new**: the scroll beside the OSRS Wiki button at the top of the side panel opens a short list of what's new in this version. After an update it carries a red dot, and the chat says once at login that there's something new, until you open it. A first install starts with it read.

## Features

### Market View

Browse items ranked by price movement over any time window, or by the margin you can flip them for. Switch between **Top Performers** (rising) and **Underperformers** (falling) to spot opportunities from either side of the market, or sort by margin to find flips.

**Filters** apply instantly as you type or select:

| Filter      | Description                                                  |
|-------------|--------------------------------------------------------------|
| Time Range  | Day / Week / Month / Year                                    |
| Sort By     | Top Performers, Underperformers, Highest Margin, Highest Margin %, Margin x Buy Limit or Recommended |
| Min Price   | Exclude items below this GE price (default 50)               |
| Max Price   | Exclude items above this GE price (empty for no limit)       |
| Min 24h Vol | Exclude items with fewer trades in the last 24 hours (default 100) |
| Min Margin  | Exclude items that make less than this per item after GE tax (empty for any) |

Price, volume and margin filters accept shorthand such as `10k`, `1.5m` or `2b`. A field outlined in red can't be used (not a number, or the minimum is above the maximum).

**Search** for items by name in the box at the top of the Market tab; the small x inside it on the right clears it in one click. While you set up a buy or sell offer, the search fills with that item's name so its card is the one shown, as long as the Market tab is open and not showing only favourites or GE slots; when the offer is placed or the screen closed, the search goes back to what it was (unless you changed it meanwhile). **Favourites**: star any item with the star under its wiki button, then press the star beside the search box to list only your favourites (they are saved with your settings). **GE slots**: the eight-box button beside it lists only the items in your GE slots right now, including finished offers not yet collected, and follows the slots as they change. Under each item's wiki figures it also shows your own offer (one for each slot holding the item): the side and price you set, how far it is over or under the latest wiki price on its side (**Overcut by** or **Undercut by**, green when that's good for you and red when it isn't, or **At market**), a bar and count of how many have filled (or that it's done or cancelled and waiting to be collected), when it last traded (or was placed, if nothing has yet) coloured by how long that is for the item, and what it would make: for a buy, sold at the latest insta-buy price after tax; for a sale still going, its price after tax against what that stock cost you in the Profit tab. Each figure is shown per item and for the whole offer. The arrow at the bottom of a card's buttons folds it down to its name and one short line per offer, such as "Buying 1.46M · Overcut 11K · 3/10" (the comparison goes on a second line if it doesn't fit), so more fit on a page; the arrow on a folded card opens it again. Folded cards stay folded until RuneLite closes. While searching or showing favourites or GE slots, every matching item is listed whatever the filters below say; the sort still orders them.

**Pause**: the light red pause button (two bars) beside Refresh holds the Market list as it is, so it stops reordering every minute while you read it. Prices are still fetched in the background, so price alerts, the GE wiki lines and the Profit tab stay current, and the line under the buttons says when newer prices arrived. Refresh still updates the list once while paused. It then turns into a green play button: press it to show the newest prices. It always starts unpaused when RuneLite opens.

**Price graphs**: the graph button under the star turns that card into a graph of the item's average sell (insta-buy) and buy (insta-sell) prices over the chosen time range (24h, 7d, 30d or 1y), with the highest and lowest price at the side; move the mouse over it to see the prices at that moment. The button becomes a small card icon: press it to go back to the figures. Graphs come from the OSRS Wiki's timeseries endpoint and are only fetched when you open one. Up to 10 are kept in memory (opening an 11th closes the oldest), and each is forgotten when the wiki's next data point is due, so opening it again after that shows fresh prices.

Each item row can show the item icon, the current price, the price change, the buy and sell prices with the time each last traded, the volume, the margin and a wiki link. The name sits at the top of each row with **Price now** and the change over the range (captioned "24h change", "7d change" and so on) underneath it, with the figures in a small grid underneath: buy, sell and margin, then under buy and sell the time each price last traded, next to the volume. Hovering any figure gives its exact value or what it means in one line. A figure that isn't known for an item shows a dash, so every row has the same shape; hover the dash to see why.

The trade times are coloured by how fresh they are **for that item**, since ten minutes without a trade is normal for a Twisted bow but a long time for Nature runes. The plugin estimates how long the item usually goes between trades on one side of the market: its 24-hour volume divided by a typical trade of a quarter of its buy limit gives the trades a day, half of them buys and half sells. A price is then green within 3 of those gaps (but always for at least 2 minutes and at most 30), yellow within 10 (5 to 60 minutes), orange within 30 (15 to 120 minutes) and red after that. Hover a time to see how long ago it was and how often the item usually trades. Every one of these can be turned on or off under **Market Panel** in the plugin settings.

**Margins** are what one item makes when bought at the latest insta-sell price and sold at the latest insta-buy price, with the 2% GE tax taken off (capped at 5M per item, none under 50 gp or on exempt items). Each row shows the margin and its return, and hovering it shows the buy and sell prices, the tax and the profit from a full buy limit. A margin is only shown when both prices traded in the last 2 hours, so old trades don't make an item look better than it is. **Margin x Buy Limit** ranks items by what one 4-hour buy limit would make.

**Recommended** lists margins worth flipping on markets busy enough to fill them, within your price, volume and margin filters. Each item is judged on what one player could make in one 4-hour buy limit: the smaller of its buy limit and 10% of what it trades in 4 hours, times its margin. To be listed, an item needs:
- a margin after tax, with both its buy and sell price traded recently for that item
- to trade at least about once an hour
- a margin no more than 25% of its price, as a wider one is usually a stale or bait price
- at least 100K expected from one buy limit

The rest are ranked by that expected profit, counting for less as prices get older, when the margin is over 10%, when the price has moved more than 10% in a day, and a little when the return on the gp tied up is under 2%. So that players aren't all sent to the same items, the order is shuffled a little (each score moves by at most a quarter) by a random number made once for you and kept in your settings; it stays the same for 4 hours, then changes with the next buy limit. Nothing is padded in: if nothing within your filters passes, the list says so.

---

### Price Alerts

Set alerts to be notified when an item's price crosses a target. Alerts trigger as in-game chat messages and are shown in the Alerts tab.

- Search items by name and set a target GP, direction (above/below), and expiry
- Alerts compare against the wiki mid price: the average of the latest insta-buy and insta-sell prices from the last 24 hours
- Shorthand price input supported (e.g. `10k`, `1.5m`, `2.1b`)
- Duration input supported (e.g. `12h`, `3d`, `1w`)
- Paste `/track_price` commands from the FMM Discord bot to add alerts directly. Prices can be written like 346465, 1,234,567, 250k, 1.5m or .5m; a fraction of a coin is refused rather than rounded. `fs_hours` can be like 24 or 1.5 (1 hour to 1 year). `item_name` must be the item's exact name (otherwise the closest match is suggested), or use `item_id`. The same alert can't be added twice
- Alerts are checked against the prices fetched by **Auto Refresh Prices**, so keep it on for alerts to fire
- Alert history tracks triggered and expired alerts

[![Alerts Tab](https://i.postimg.cc/9XbBtNt7/image.png)](https://postimg.cc/py98PCSW)
---

### Buy Limit Tracking

Automatically tracks your 4-hour GE buy limit windows. When you buy items on the GE, the plugin records quantities and shows how much of each item's limit you have used, with a countdown until it resets.

- Tracked separately for each account, with a dropdown to view the current account, all accounts at once, or any single account
- In-game chat notification when a buy limit window expires. Limits that reset while you were on another account are announced when you switch back
- Buys that filled while you were logged out are counted when you next log in, and their 4-hour window is timed from that login, because the game doesn't say when they filled
- Each game mode with its own Grand Exchange keeps its own buy limits: Hardcore worlds are listed as "Name (Hardcore worlds)", and Leagues, Deadman and similar worlds under their own RuneLite profile

[![Buy_limit_overview](https://i.postimg.cc/jjYNrz4R/image.png)](https://postimg.cc/WdStGqyy)
---

### Profit Tracking

The **Profit** tab, the first one the panel opens on, works out what you make from your flips, after GE tax. Items are recorded as they trade, not when you collect them, so stock taken out of an offer that is still buying (and sold) is tracked straight away. Each offer makes one stock entry or one flip however many times it fills, and each sale is matched to the items you bought most recently.

- **Accounts**: choose whose flips to show, any of your accounts that has flipped in the game mode shown, or all of them together. Trades are booked to the world they were made on, and every game mode with its own Grand Exchange is kept apart: normal worlds, Hardcore worlds, and each League, Deadman, Beta and similar world. Which game mode's flips are shown comes from the **Game Mode** setting: **Auto** (the default) shows the world you're on, or were last on when logged out, Leagues and Deadman included; **OSRS** or **Hardcore Worlds** always shows that one. The same setting picks which prices are used. Every account's flips and stock can be changed from here, whichever account you are logged in to
- **Stock moved between accounts**: buy on your GE alts, move the items to your main and sell them there. When a sale finds no stock left on the account selling, it takes the rest from the same item bought on your other accounts in that game mode: flipping stock first (oldest purchase first), and long-term holds only once that is gone. The whole flip, and its profit, goes to the account that sold, and opening it says which accounts the stock was bought on. The other accounts drop those items from their Activity the next time they load or check their stock, so this works even with several RuneLite clients open at once. Flips already recorded are never changed, and sales filled in from the GE history only use the selling account's own stock. Stock on an alt still leaves tracking after 7 days unless it is kept long-term, so move it before then or keep it long-term
- **One headline profit** for the period you pick (Session, Today, Week, Month, All or Custom; it opens on Session), with the number of flips and your return
- **Session** shows when the session started and how long it has run. **Reset** starts a new session from now. Stock held isn't shown for a session
- **Custom** opens a timeline of every day you have flipped, each drawn as a bar of that day's profit or loss. Drag either handle to set the start or end of the range, drag between them to move the whole range, or click the timeline to bring the nearer handle there. A range that starts at the left end also counts your oldest flips, the ones kept only as totals, so the full range matches All
- **A profit curve** under it, showing the profit adding up flip by flip over the period
- **Themes** restyle the whole Profit tab in a rank colour: a deep background in that colour with a glow across the top, cards in a lighter shade edged in it, and every button, chosen period, list, line, the headings in a card's details and the title in it (the default theme's headings are a soft gold). Profit stays green, loss red and rank badges keep their colours, so the figures read the same in every theme. Each colour unlocks when you reach a rank of that colour on either ladder, and each theme is named after its ranks: Exit Liq/Pennies (brown, open to everyone), Mercher/Trader (blue), Elite/Broker (orange), Midas/Tycoon (yellow), Mastermind/Magnate (green), Mogul (pink) and Kingpin (black with gold). Kingpin's theme is dressed in gold foil so it stands well apart from the default: the selected period and view are solid gold, cards are framed like an engraved certificate (a bright gold rim, a fine gold line just inside it and gold corner brackets), single gold coins and platinum tokens drift slowly down the whole tab, over the cards too (partly see-through, so the cards still read), with a gentle sway, a random mix that changes each time one falls, the gold glow reaches further down the tab, and the title is gold with a glint of light crossing it every few seconds. The falling coins only move while the tab is on screen, and only the small patch round each coin is redrawn as it moves, so the tab isn't redrawn over and over. **Supreme** (red and black), **Snowfall** (icy blue and white on a winter navy, with gentle snow falling behind the header) and **Rainbow** (near-black and soft white, with the colours of the rainbow round every card's glowing outline) aren't unlocked by a rank: get their codes from the Flipping Masterminds Discord and type one under **Theme Code** in the Profit Tracker settings (case, spaces and dashes don't matter). The chat says whether the code worked. A correct code is remembered, so you can clear the box and enter the next one. The code is checked on your computer and nothing is sent anywhere; the plugin keeps only a scrambled form of it, so it can't be read from the source. Pick one under **Theme** in the Profit Tracker settings; one you haven't unlocked yet shows the default, and the tab says which rank unlocks it. Turn off **Theme Animations** in the same settings to hold the falling coins, the snow and the gold glints still
- Your **ranks** sit under the title and the headline card names the dates it covers, so a screenshot of the tab shows exactly what it is (see below)
- **Desk** shows that period by time horizon, from scalps and day trades through swings and positions to long holds, each with its profit, win rate and return. Below is a five-week profit calendar with each week's total, then your best and worst plays. Click a horizon to list its flips
- **GE history matching**: open **History** at the Grand Exchange and the plugin fills in sales that had no recorded buy, adds trades made away from RuneLite and brings unsold purchases into Activity
- **Per flip / Win rate** for that period, and **In stock** for what you have tied up in items, and **Long-term if sold** for what your long-term holds would make at the latest wiki price. The eye at the end of the line above them hides or shows all four, and it stays that way after a restart
- **Flips** lists the completed flips of that period, laid out like the By item cards: the profit large under the name, with its return beside it. Open a card for **Prices** (average buy, average sell and average profit each, as a flip can be several trades, and the profit per hour held), **Totals** (total cost, sold for and GE tax) and **Timing** (quantity, when it was bought and sold, and how long it was held). A sale still waiting for its buy is in Activity instead
- **Activity** lists what is waiting for a match. At the top, **Long-term holds**: one card per item, with what it would make if sold now. Click the header to fold the section away (it stays folded after a restart). Below, every buy and sale still waiting for its match, one card per GE offer, newest first under day headers:
  - a **buy** card has a green edge and the Grand Exchange's Buy icon on the corner of the item's icon. It shows the item (how many are left on its icon), what it cost in total, and underneath the price each and how long ago, e.g. "1,180 each · 30m ago". It stays until it sells, when it becomes a flip
  - a **sell** card has a red edge and the Grand Exchange's Sell icon, with what it sold for, and the price each and how long ago. It becomes a flip once the GE history finds its buy, or you **Fix** it or **Link** it to a buy
  - nothing in Activity counts towards profit until it becomes a flip
- **Fix** (on an opened sale with no buy) opens a small window with two ways to make it a flip:
  - **Enter what it cost**: type the price you paid each (such as 5000, 5k or 1.5m). It shows the profit after tax as you type; **Save cost** makes it a flip, and its card then says you entered the cost. When it was bought stays unknown
  - **Came from another character**: lists your other characters that hold tracked stock of the item, bought before the sale and not already used by another sale, with how many, the price each and the profit it would make. **Use** matches the sale to that character's stock, oldest first; the stock comes off their Activity at once and off their own record the next time they log in. If they hold fewer than were sold, the rest stays in Activity to fix. When none of them holds any, it says so
- **Link** (on an opened buy, sale or long-term hold card) puts together a transformation, such as uncut gems bought and the cut gems sold, or potions decanted. It opens a window with three columns:
  - **Buy**: the buys that went in. Long-term holds can go in too, and use their oldest stock first
  - **Sell**: the sales that came out
  - **Additional costs**: anything else it cost, one row each with what it was for and how much (100k, 2.5m or 25,000), such as a decanting fee. These come off the profit
  - add more with **Add buy** and **Add sale**, or press **Link** on another card while the window is open. Everything in one link has to be from the same character
  - each item has a box for how many of it were used; it starts at all of them, and whatever isn't used stays in Activity
  - the bottom shows the cost, what it sold for, the GE tax, the other costs and the profit, and the name it will be listed under
  - **Merge** makes it one flip and takes what was used out of Activity. A merge can't be undone, but the flip can be deleted like any other
- A **linked flip** is marked by the badge on its icon, and has a flip number like any other, so searching **#123** in GE History shows every buy and sale it was made of. Opening it lists each buy, sale and cost under their own headings, then its totals and timing. Its name and icon follow the kind of transformation:
  - a **breakdown** (one item bought, several sold, such as an armour set into its pieces) is named and pictured as the item bought, with a badge of four arrows pointing out to its corners, like an expand button
  - a **combination** (several bought, one sold) is pictured as the item made, with a badge of four arrows pointing in to its middle, like a shrink button
  - anything else, such as uncut rubies into rubies, is pictured as the item made with a small icon of what went in on its corner
  - when it sold several items (and isn't a breakdown), doses of one potion drop the dose ("Prayer potion"), items sharing their first two words keep those ("Black d'hide"), and anything else is the biggest sale and how many more ("Diamond + 2 more")
- **By item** (the button beside Sort by in Flips) adds the flips up into one card per item; the button then reads **By flip**, which lists them one by one again. It stays on By item, even after restarting RuneLite, until you click **By flip** (the Profit tab itself always opens on Desk and This session). Each card is kept plain for sharing: the name, with the total profit large under it and its return beside that (such as "+8.6% return": the profit as a share of what was spent), the same for an item and for linked flips. Linked flips get their own card per name, so a breakdown isn't hidden inside one of its pieces; the badge on the icon marks them. Sort by highest profit, biggest loss, most flips or most recent. Click a card for its details in two groups: **Prices** (average buy, average sell, average profit each, and profit per hour held: the profit of the flips whose hold time is known, over the hours they were held in all) and **Volume** (how many were bought and how many sold, and average hold). Bought and sold each count only within the chosen period, so they can differ: Bought takes every buy made in the period, sold since or still waiting in Activity. A linked card shows **Totals** (total cost, sold for, other costs and profit per hour held) in place of Prices, and no bought or sold. Then come **Show all flips** (the one-by-one list cut down to that card, with **< Back** above it to return to the items where you were, until you leave that list another way, and **Show all** to bring back every item) and **Delete all** (every flip of that card in the period, which can be undone from the bar at the bottom). A time horizon opened from the Desk applies to By item too
- **Flips** shows 50 at a time. The arrows under the list go to the previous or next page (wrapping round at either end) without moving you back to the top, and it says which flips you are looking at, e.g. "Flips 51-100 of 312". It goes back to the first page when you change the period, sort, account or view
- **Search items**, above Sort by, finds items by name in Flips, By item and Activity. It narrows the list only; the headline still covers the whole period
- **Sort by** orders either list: most recent, highest profit, biggest loss or best return for flips; most recent (the default), largest value or oldest for Activity
- **Long-term holds**: open a buy card in Activity and press **Keep long-term** to set that offer's stock aside; it moves to Long-term holds at the top. Open a long-term hold and press **Back to flipping** to undo it. Flips of the same item then leave that stock alone, and it is only sold from once your flipping stock runs out
- **7 days in Activity**: a buy not sold within a week leaves the tracker unless you keep it long-term, and a sale whose buy isn't found (and isn't given a cost) within a week leaves too. No profit or loss is counted for either
- A flip sold out of a long-term hold has a small orange clock after its name (hover it to see what it means), and its details start with "Sold from your long-term hold", so it stands apart from quick flips
- Click a card to open it: a flip adds what the top of the card doesn't show: the exact quantity, total cost, what it sold for, profit each and when it was bought and sold (and how long it was held, for a long-term sale), with **Delete flip** at the bottom. A buy shows what it cost and the break-even price, with **Keep long-term** and **Delete** (that offer only, nothing counted for it). A long-term hold has **Back to flipping** and **Delete**. A sale with no buy has **Fix** and **Delete**. Buys, sales and long-term holds also have **Link**. Click again to close it
- **Undo**: a delete happens straight away, and a bar at the bottom of the tab says what went, with **Undo** to put it back. It stays for 8 seconds (holding still while the mouse is over it), or until the next delete. Undo puts back exactly what was deleted; trades made in the meantime still count. **Wipe** still asks first
- Prices come only from your GE trades, plus any other costs you add to a linked flip
- Each game mode's trades are tracked separately. **Long-term if sold** isn't shown for game modes the wiki has no prices for
- **Wipe**, beside the account list, deletes the shown account's whole profit record in the game mode shown: its flips, held stock and archived total. You type the account's name to confirm (or WIPE if it has none saved). Trades already read from the GE stay marked as read, so they don't come back. Log that account out of any other RuneLite first, or that client writes its copy back

**Ranks** are worked out from every flip on all of your accounts in the game mode you are on, and shown as badges under the Profit Tracker title, your play rank and then your profit rank. The top rank of each, Mastermind and Kingpin, has a gold edge, and Kingpin is lit gold from above with a glint of light that sweeps across it every few seconds. Hover a badge to see your progress to the next rank. Each flip is one investment, and counts towards one requirement only. Flips of the same item on the same account that were all held at the same moment (each bought before it and sold after it) count as one flip, so four of an item bought over a few days and sold together count as one big play. The moment holding the most profit is taken first, and each flip goes into one play only; losses held alongside count against it.

| Play rank  | Colour | Needs                                                  |
|------------|--------|--------------------------------------------------------|
| Exit Liq   | Brown  | Everyone starts here, until a flip makes 20M           |
| Mercher    | Blue   | 20M profit from one flip                               |
| Elite      | Orange | 100M profit from one flip                              |
| Midas      | Yellow | One flip of 500M profit and three more of 100M         |
| Mastermind | Green  | One flip of 3B profit and three more of 500M           |

| Profit rank | Colour | Needs                  |
|-------------|--------|------------------------|
| Pennies     | Brown  | Under 500M total profit logged |
| Trader      | Blue   | 500M total profit logged |
| Broker      | Orange | 2B total profit logged   |
| Tycoon      | Yellow | 5B total profit logged   |
| Magnate     | Green  | 10B total profit logged  |
| Mogul       | Pink   | 50B total profit logged  |
| Kingpin     | Black  | 100B total profit logged |

Trades are recorded while RuneLite is running with the plugin enabled; anything an offer traded while it was off is picked up when you next log in. Your flips are saved on your computer and are never sent anywhere.

---

### Importing from Flipping Utilities

Bring your Flipping Utilities profit history into the Profit tab:

1. Tick **Import from Flipping Utilities** under **Import** at the bottom of the settings. It unticks itself.
2. A window explains the steps. RuneLite only lets FMM open its own folder, so copy your character files (e.g. `Woox.json`) from `.runelite/plugin-data/flipping-utilities`, open FMM's import folder (`.runelite/plugin-data/flipping-masterminds/flipping-utilities-import`; **Copy folder path** copies it to paste into your file explorer), paste them there and press **Continue**.
3. A window lists each character file with its Flipping Utilities flips, its unsold stock, and what FMM has now for the account it goes into. Untick any file you don't want. **Import into** picks the FMM account for each file: any of your saved accounts, or **New**, which keeps it under its name until that character first logs in. It starts on the account with that name, or the one that had it before a name change. Files sent to the same account are combined, with a trade in both counted once, and imported together. Tick **Hardcore** for characters that play on Hardcore worlds, as Flipping Utilities doesn't record that; for the same reason, Leagues or Deadman trades in a file count as normal-world trades. Files that aren't a character's (such as Flipping Utilities' settings) are listed with why they were left out.
4. **Next** opens the **Unsold stock** step, listing every unsold item from the import: the character, the item, how many are unsold, the average cost each and in total, and when they were bought. Search by name, and sort by highest value, highest quantity, name, or oldest or newest buy. Flipping Utilities can't tell whether these are still in your bank (they may have been sold on mobile, used or moved), so type how many of each you still hold as a long-term investment, or press **All** on its row; the oldest buys count first. The rest comes in as normal flipping stock and stays in Activity for 7 days from the import, where you can still sell it or mark it long-term. **Back** returns to the table without losing your numbers.
5. **Import** replaces all FMM progress for those accounts in that game mode (flips, unsold stock and long-term holds) and shows a progress bar. Other accounts and the other game mode are untouched.

How it works:
- Buys and sales are paired the way Flipping Utilities pairs them, the first items bought with the first sold, so the profit matches what Flipping Utilities showed you. Items sold beyond what was bought (loot, for example) can't be given a profit and are left out, as in Flipping Utilities. FMM's own tracking from then on still sells your newest stock first.
- GE tax is worked out for the day of each sale: none before 9 December 2021, 1% until 29 May 2025, 2% since, with the items exempt at the time.
- Recipe flips (such as herbs made into unfinished potions) come in as linked flips, with the items that went in, those that came out and any other cost, the same as ones you make with **Link**.
- An offer Flipping Utilities saved twice is counted once.
- A file sent to **New** is listed under its name in the Profit tab and joins its real account the first time that character logs in. Several files joining the same account add up; they don't replace each other.
- Each replaced account is backed up first as `flips-<name>-<account>.json.before-fu-import` in FMM's data folder. Importing again never overwrites an earlier backup: later ones get the time added to the name.
- The files are only read, never changed. If one was copied while Flipping Utilities was saving it, its `.backup.json` copy is used instead when it's there.
- You can import while logged in. Trades you make while it runs are kept, and the GE history won't add the imported trades a second time.
- It stays on your computer; nothing is sent anywhere.

### GE Price Overlay

Highlights your open GE offer slots (still buying or selling) based on how your offer price compares to the latest wiki prices:

| Colour | Meaning                                             |
|--------|-----------------------------------------------------|
| Green  | Your offer is competitive (at or better than market) |
| Yellow | Your offer exactly matches the latest wiki price     |
| Red    | Your offer is outside the current market range       |

Over the slot's progress bar, small text says how far your price is from that wiki price: **Overcut by** when your price is above it and **Undercut by** when it's below, such as "Overcut by 1.2M" or "Undercut by 12,345", or **At market** when it matches. The text takes the slot's colour, so a buy overcut by 1.2M is green (you're ahead, and could likely pay a little less), while a sale overcut by 1.2M is red (someone is selling for less). Turn it off with **Overcut / Undercut Text** in the Grand Exchange settings; the highlights stay.

The highlight also appears on the confirm button when setting up a new offer.

[![Ge slot colours](https://i.postimg.cc/L6fLQCjC/image.png)](https://postimg.cc/bsyZsRCk)

#### Offer setup help

While the GE asks for a price or a quantity, clickable chips appear either side of the chatbox prompt, clear of the number you type. Click one to type it in, then press Enter as usual:

- **Price:** the wiki's latest insta-sell and insta-buy prices (the one that suits the offer first), your last buy and last sell of the item, and for a sale the break-even price that gets back what it cost after tax
- **Quantity:** for a buy, what's left of the 4-hour buy limit

The chips can be turned off under Grand Exchange in the settings (**Offer Setup Chips**).

#### Market items in the GE search

While the GE asks which item to buy, the Flipping Masterminds logo shows at the top left of the chatbox (Quest Helper's button sits at the top right, so both fit). Click it and the search results become the items on the Market tab's page, in the same order, with your search, filters, sort and favourites or GE slots view as they are there. Click one to buy it without typing its name. Type anything, or click the logo again, to search as usual. Turn it off with **Market Items in GE Search** in the Grand Exchange settings.

#### Offer slot timer

Each open offer shows a small stopwatch beside the game's own **Buy** or **Sell** title (left of it, or right if there isn't the room). It fills clockwise from twelve as time passes, with a white hand showing how far it has got, since the offer last traded, or since it was placed if nothing has traded yet, and empties again whenever it trades. It is always the same size, so it doesn't jump about.

How fast it fills depends on the item: it is full once the wait would make a price stale for that item, 30 of its usual gaps between trades (15 minutes for the busiest items, up to 2 hours for rare ones). Its colour is the same as the trade times in the Market tab: green within 3 usual gaps (2 to 30 minutes), yellow within 10 (5 to 60), orange until it is full, red once it is. A red, full stopwatch on a busy item usually means the offer price is no longer competitive. Hover the stopwatch for how long ago the offer last traded, how often the item usually trades, and how long until it is full if nothing trades (a full stopwatch is a sign to check your price). Timers are saved per account; an offer that traded while you were logged out restarts from when you log back in.

On the right of the title, each open offer also has the same graph symbol as the Market tab's cards. Hover it for the item's last 24 hours beside the GE window, with your offer on it:

- the insta-buy (orange) and insta-sell (blue) prices, with the spread between them shaded and faint bars for how many traded
- your price as a dashed line, with a tag on the price scale saying what it is, and a ring where you placed the offer (an arrow at the left if you placed it more than 24 hours ago)
- a strip under the graph, lit green for the stretches of the day your price would have filled, and **Would have filled 55% of the last 24h** under it
- how your price compares with the latest trade on your side, in green if it's ahead (a buy at or above it, a sale at or below it) and orange if it's behind

The prices come from the OSRS Wiki, the same as the Market tab's graphs; only the item is asked for, never your offer. An item's graph is fetched the first time you hover it, and kept until the wiki's next 5-minute point is due.

---

### GE Latest Prices

The plugin adds the latest wiki insta-buy (INB) and insta-sell (INS) price under the item's description, both on the GE offer setup screen and on the status screen of an offer you have already placed. This works alongside RuneLite's built-in Grand Exchange plugin without conflict.

With **Tax and Profit in Examine Text** on (the default), the item's examine text in that box is replaced by up to four lines:

- the wiki INB/INS prices
- **Break-even**: on a buy, "Break-even at offer price" is the lowest sale price that gets back what you pay after tax; on a sale, "Break-even at your cost" is the lowest price that gets back what the items cost you
- **Tax**: the GE tax in total and per item, e.g. "Tax: 32,970 (1,099 each)". On the buy setup screen this line is the buy limit instead, e.g. "Limit: 40/70 left, resets 2h 13m" (no timer while nothing has been bought in the window)
- **Profit**: the profit after tax in total and per item, green or red

For a sale, break-even and profit are measured against what the items cost you, so they show only when the plugin has your buy recorded. On a placed sale that is still selling, the lines cover the whole offer as "Profit if sold": what has sold at the price it fetched (using the profit the Profit tab recorded for it) and the rest at the offer's price. Once it has sold, or is cancelled, they cover what actually sold, as "Profit". For a buy, the profit is if sold at the wiki's insta-buy price; the status screen of a placed buy also shows the tax at that price. If the box is too short for every line, break-even is left out first, then the wiki prices. They replace everything else in that box, including the game's "Convenience fee: 2%" line and the line RuneLite's own Grand Exchange plugin adds, and the game's small tax info button over the box is hidden so it doesn't cover them.

[![GE Lastest](https://i.postimg.cc/CM2sQnXS/image.png)](https://postimg.cc/hh9mJvK5)
---

### Extended GE Trade History

The in-game GE trade history only keeps your most recent trades. Flipping Masterminds saves older ones and shows them directly below the game's own list, in the same style, with a divider marking where the saved trades begin.

- **Search** with the magnifying glass in the history window: item names, total value (`>100m`, `<5k`, `1m-5m`), price per item (`each>1m`), a flip from the Profit tab by its number (`#123`, shown in grey beside **Delete flip** on an opened flip card: that item's trades from when it was bought until an hour after it sold), or a mix (`whip >1m`)
- **Buy / Sell filters** next to the search to show only buys or only sells
- **Trade age** under Bought/Sold, e.g. `30m ago`, `21h ago`, `10d ago`
- **Hover details**: exact date and time, price per item, and today's wiki price with the change since the trade

[![image.png](https://i.postimg.cc/bJ4xc7F0/image.png)](https://postimg.cc/dkmkGxFD)

Trades are saved locally per account in `.runelite/plugin-data/flipping-masterminds/`, one file per account, so another account you log into never sees them. Each game mode with its own Grand Exchange (normal worlds, Hardcore, Leagues, Deadman, Beta and so on) keeps its own history, and the window, search and hover show only the trades of the kind of world you're on. History saved before game modes were kept apart belongs to normal worlds. Up to 10,000 older trades can be kept per account (**Extra Rows to Keep**, 500 by default, about 1 MB at the most). The newest 2,000 are shown in the history window, as every row shown is built when the window opens; all of them are used by the Profit tab. Trades made outside RuneLite (e.g. mobile) are picked up from the game's list the next time you open the history in RuneLite. Trade times are when you collected the trade in RuneLite, and are only shown when known.

---

### Hardcore Worlds

The plugin uses the wiki's separate Hardcore world prices when you play on a Hardcore world. With **Game Mode** set to **Auto** (the default) it follows the world you last logged in to; choose **OSRS** or **Hardcore Worlds** to set it yourself. The setting also picks whose flips the Profit tab shows. While Hardcore prices are in use the plugin's gold icons turn red and the panel says "Hardcore world prices".

Price alerts belong to the game mode they were set in, and only watch that mode's prices.

### Leagues, Deadman and other worlds

Worlds with a Grand Exchange of their own, such as Leagues, Deadman, Beta and Quest Speedrunning worlds, are tracked as game modes of their own: profit, GE history, buy limits and slot timers are kept apart from the main game. The wiki has no prices for them, so on those worlds the slot highlights, slot graphs, wiki price lines and wiki price chips are hidden; your own last buy, last sell and break-even still show. Price alerts can only be set for normal or Hardcore worlds, and with **Game Mode** on **Auto** the Market tab keeps the last normal or Hardcore prices you used.

---

## Settings

All settings are in the RuneLite plugin configuration panel (wrench icon next to the plugin name), grouped into sections.

| Section          | Setting                       | Default | Description                                                     |
|------------------|-------------------------------|---------|-----------------------------------------------------------------|
| Account          | API Token                     | (empty) | Your Flipping Masterminds API token for GE monitoring           |
| Account          | Game Mode                     | Auto    | OSRS or Hardcore world prices and Profit tab; Auto follows your world |
| Market Panel     | Auto Refresh Prices           | On      | Automatically fetch the latest prices every minute              |
| Market Panel     | Show Item Icons               | On      | Show the item icon on each item row                             |
| Market Panel     | Show Current Price            | On      | Show the current price under the item name                      |
| Market Panel     | Show Price Change             | On      | Show the price move over the time range, in %                   |
| Market Panel     | Show Buy and Sell Prices      | On      | Show where to buy and sell, and when each last traded, coloured |
| Market Panel     | Show Volume                   | On      | Show the trade volume over the time range                       |
| Market Panel     | Show Margin                   | On      | Show the margin after GE tax                                    |
| Market Panel     | Show Wiki Link                | On      | Show a button that opens the item on the wiki prices site       |
| Profit Tracker   | Track Flip Profit             | On      | Record GE trades as they fill and show profit in the Profit tab |
| Profit Tracker   | Show Ranks                    | On      | Show your play and profit ranks on the Profit tab               |
| Profit Tracker   | Theme                         | Default | A colour theme for the Profit tab, unlocked by your ranks       |
| Profit Tracker   | Theme Code                    | (empty) | A code from the Discord that unlocks Supreme, Snowfall or Rainbow |
| Profit Tracker   | Theme Animations              | On      | Let Kingpin's coins and glints and Snowfall's snow move; off holds them still |
| Grand Exchange   | Offer Slot Highlights         | On      | Highlight GE offer slots by price competitiveness               |
| Grand Exchange   | Latest Prices in Examine Text | On      | Show latest wiki INB/INS price on the offer setup and offer status screens |
| Grand Exchange   | Full Values on Offer Slots    | On      | Show exact amounts (130,311,121) instead of shortened (130.3M)  |
| Grand Exchange   | Offer Slot Timers             | On      | A stopwatch on each open offer that fills until it trades again |
| Grand Exchange   | Overcut / Undercut Text       | On      | How far each open offer's price is from the latest wiki price   |
| Grand Exchange   | Offer Slot Graphs             | On      | A graph symbol on each open offer; hover it for the 24h graph with your offer plotted |
| Grand Exchange   | Tax and Profit in Examine Text | On     | Wiki prices, tax, break-even and profit in place of the examine text |
| Grand Exchange   | Offer Setup Chips             | On      | Clickable prices and buy limit left in the GE number prompt     |
| Grand Exchange   | Market Items in GE Search     | On      | A logo in the GE item search that lists the Market page's items as the results |
| GE Trade History | Extended History              | On      | Save older trades and show them below the in-game history       |
| GE Trade History | Extra Rows to Keep            | 500     | How many older trades to keep (max 10,000; the newest 2,000 are shown in the history window) |
| GE Trade History | Show Trade Age                | On      | Show how long ago each trade happened                           |
| GE Trade History | Trade Details on Hover        | On      | Show time, price per item and today's price when hovering a row |
| GE Trade History | Commas in Totals              | On      | Put commas back in the total prices (1,234,567 rather than 1234567) |
| Notifications    | Price Alerts                  | On      | Desktop notification when a price alert triggers or expires     |
| Notifications    | Buy Limit Resets              | Off     | Desktop notification when a buy limit window resets             |
| Import           | Import from Flipping Utilities | Off    | Tick to import your Flipping Utilities profit history (unticks itself) |

---

## GE Monitoring

If you provide an API token in settings, the plugin sends snapshots of your open GE slots to the Flipping Masterminds API (`api.flippingmasterminds.net`):

- **On login** -- a snapshot is sent a few seconds after you log in
- **On setting a token** -- a snapshot is sent straight away
- **On slot change** -- any GE offer change triggers a debounced update

Snapshots are only sent from normal worlds, never from Hardcore, Leagues, Deadman or other worlds with a Grand Exchange of their own. Each snapshot contains your character name, RuneLite account hash, your GE slots (item, price, quantities, state) and your tracked buy limit quantities.

> GE monitoring requires a valid API token. If no token is set, or once it is cleared, no data is sent to the Flipping Masterminds API. Run `/generate_api_token` in the FMM Discord to get your token.

Your extended trade history and your profit tracking are never sent anywhere; they stay in `.runelite/plugin-data/flipping-masterminds/` on your computer.

Each account has its own files there, named with the character's name and RuneLite's account number, e.g. `flips-Woox-1234567890.json` (profit) and `ge-history-Woox-1234567890.json` (trade history). The account number is what ties a file to its account, so if you change your name the files take the new name the next time they're saved after you log in (the profit file at login, the trade history when you next collect a trade or open the history), and nothing is lost. The profit file also keeps the character's former names. Files from older versions (`flips-1234567890.json`) are renamed the same way.

---

## Data Sources

- Prices, volumes and item names from the [OSRS Wiki Prices API](https://prices.runescape.wiki/osrs/), including its Hardcore world prices
- Item icons from the game cache via RuneLite

---

## Links

- **Discord:** [discord.gg/VnsS2PP4Vt](https://discord.gg/VnsS2PP4Vt)
- **GitHub:** [github.com/ca-gray/Flipping-Masterminds](https://github.com/ca-gray/Flipping-Masterminds)

---

## License

Licensed under the BSD 2-Clause License.
