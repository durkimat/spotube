# SpottyFly design parameters

Read this before changing anything the listener sees or hears. It records what the owner has asked for and why, so
that a new contributor (person or agent) doesn't start from nothing. `SPOTTYFLY.md` covers merging with Spotube and
what must keep working; `AGENTS.md` covers the codebase.

**Keeping it true:** when the owner decides something, add it here in the same commit. When a decision changes,
replace the old line.

## Before you build

- Look for what already exists. Most screens have a SpottyFly version (`composeApp/.../spottyfly/SpottyFly*.kt`);
  extend it rather than writing a second one, and never offer the same function in two places.
- Read the git log for the area, and the earlier attempts if this is a bug that came back.
- For anything new that the listener will see, propose it (a mock-up or a few options) and let the owner choose.
- Say what was checked and what wasn't. The owner tests on their own Android phone and reports back.

## Checking a screen

Do this for every new or changed screen, menu, sheet or field, before saying it is done:

1. Read the rules in this file that touch it, and check each one.
2. Look at it on a narrow phone, in dark and light, as someone who has never seen it: is it plain what can be tapped
   and where to type?
3. Compare it with the nearest existing screen that does the same job.
4. Say what was looked at and what wasn't.

## Looking into a fault

- **Run checks** (on the Logs screen) tries each music service, playback source and lyrics as they are set up, and
  gives a text to share. It only reads. The owner chose real song and playlist names in it: counts alone say too
  little. It is separate from the log, and leaves the phone only when shared. Errors in it are redacted like the log.
- Playback sources the app doesn't know are named but not checked.
- The log says when a library read starts and ends, with counts only. A playlist is read no further than 5,000 songs.

## Look and feel

- **One visual language.** New UI follows what is already there: same menus, sheets, chips, bars and spacing. A
  plain system-looking dialog or pop-up in the middle of this app is a bug.
- **Calm Glass** is our theme (inspired by the app mornye, credited in the app): quiet, with glass where it helps.
  Glass areas are listed in `GlassArea` (bars, top bar, menus, side menu, player) and each can be switched off, so
  always check `glassOn(area)` and paint solid otherwise. Glass bends what is behind it.
- Settings are grouped in soft blocks with subtle theme colour.
- **Choosing one of several in settings** uses the app's own selector (`SelectionSettingCard`): a button showing the
  choice, which opens the standard menu with a tick on the chosen one and, where needed, a muted line of explanation
  under each name. The whole row opens it. Never a hand-made list of text.
- **Check every new or changed screen, menu and sheet in dark and light** before saying it is done.
- Sheets and pop-ups are themed (`SpottyFlySheet`, `DeviceRow`, `playerGlass`), including the queue and lyrics.
- Anything that slides up from the foot of the screen is swiped down to close, and also closes on a tap outside
  or Back. Use `SpottyFlySheet` or the app's modal sheet, never a dialog drawn to look like one.
- The side menu slides in from the left and is swiped back that way.
- Text is never cut off: shorten the words, or drop the least important item (for example the codec before the
  quality).
- What is already on screen stays when fetching more fails.
- A song's picture is its album's, or else its own: a row or tile is never left blank while either exists.
- Errors are calm, in place and say what is wrong. Don't throw a raw error across the middle of the screen.
- A service that only needs signing in to, or isn't there, is said plainly with a button to do it, never as the
  service's error (`SpottyFlyError`).
- Progress that needs no input closes itself (for example the connecting message).
- A control that looks connected to something responds to a tap on any part of it.
- Something to type into looks like a box before it is touched (`SpottyFlyEntry` on a service's page), never a row
  of text that turns into one when tapped. Keys and passwords are hidden as they are typed. A key that has to be
  fetched from a website comes with the steps and a button that opens the page.
- Short choices are picked, not typed (the sleep timer is a scrolling wheel in 5 minute steps up to 120).
- A liked song is a heart, and so is saving an album, playlist or artist, and following a podcast. No unexplained symbols such as a bare "+".
- Spotube is named only where it is credited. There is no switch back to its layout and no search for its themes.
- Screens taken from Spotube wear our icons and say SpottyFly: every two-tone icon of theirs has one of ours in
  `SpottyFlyIcons.replacing`, so a new one of theirs needs adding there after a merge.
- All words come from string resources (ours are in `spottyfly_strings.xml`), in plain English. Default country: UK.

## The same on every screen

Library is the style to copy: it is the one that was worked on until it was right. Build new screens from the pieces
in `SpottyFlyPage.kt`, not from new ones.

- One header: picture (or back), the title, then icons (`SpottyFlyTopBar`), at the same height everywhere, Settings
  included.
- Main tabs are large and solid (`SpottyFlyTabs`); choices within a tab are small and outlined (`SpottyFlySubChip` in
  `SpottyFlyFilters`). Both stay put under the header while the list scrolls beneath.
- Search is a magnifier in the header that opens a field under it, not a box that is always there.
- Radio has one search term, kept while moving between Live radio, Podcasts and Audiobooks, as Library's is between
  its tabs. Inside an open podcast the search is its own.
- Something that does a job (play all, add songs, remove download) is a button with an icon (`SpottyFlyAction`), so it
  is never mistaken for a tab that is selected.
- One size of section heading (`SpottyFlySectionTitle`).
- Rows have 64 dp pictures, stations included, and their marks are icons, never text characters.
- Controls are in the theme colour: sliders, and the chosen one of a set of buttons.
- A page about one thing is laid out like a playlist page: back, the picture (round for an artist), the name, a line
  with the source's mark, one row of buttons, then the rows with no card around them. That is artists (of a service or
  the phone), phone albums and playlists, podcasts and audiobooks.
- "Add songs" opens Search, for Local and Cloud playlists alike.

## Refreshing

- Every screen that shows something read from a service or the web refreshes when pulled down: Home, Library,
  playlist, album, Liked Songs, account likes and artist pages, Search categories, radio, podcasts, audiobooks and
  their episode or chapter pages. Screens that show only what is on the phone don't offer it.
- A pull on anything of the account's asks the services again (`rememberSpottyFlyReread`): the copy of the library
  kept on the phone is only read every few hours, and reloading it alone shows nothing new.

## Menus

- The same thing has the same words and the same order everywhere. For a song: Play next, Add to queue, Start a radio,
  Liked Songs, Add to playlist, Remove from this playlist, Download, HolyArrs copy, Go to artist, Go to album, Share.
- A row that plays a song has a ··· of its own; playlists, albums and artists open their menu with a long press.
- A long press on a song in a playlist or album selects it.
- There is no blacklist: the owner saw no use for it.
- Library sort orders are "Recently played", "Library order" and "A to Z".

## Navigation and layout

- Bottom bar: Home, Radio, Library, Search, with Search on the right. No "Create" tab; creating lives in Library.
- Now playing bar and bottom bar merge into one row as a list scrolls. The merge follows the finger, can stop half
  way, and must not stutter. The collapsed row expands on a tap, and no invisible touch area is left behind.
- The now playing preview grows into the player, with the artwork travelling with it.
- No now playing bar over Settings.
- The queue opens at the song playing.
- The Plugins page has two tabs. **Services**: everything that can be configured, each listed once with its logo, those
  set up first, then "Not in use"; a tap opens its page. **Order**: only what is put in order or switched on and off,
  in folding lists with their explanations behind an i. Nothing is in both, and there is no third list.
- The welcome pages and the tutorial show those same two tabs, so a new user learns the page they will use.
- Music source settings live on the Plugins page. Don't repeat them in the side menu.
- A source's settings hold only what sets it up. What it is doing (requests, progress) belongs in Library.
- Every source is shown the same way: logo, one place under Services, details page, badge, and rows in
  the source lists. That goes for HolyArrs too, though it is built in and not a plugin.
- Setting up a source that needs a key comes with instructions for getting one.
- Categories are browsed on Search, and added to Home in its Edit mode.
- Radio, podcasts and audiobooks share one area, with a horizontal tuner-style selector.

## Home

Agreed section by section after build 97 and built in build 98. Home should depend on particular
sources and plugins as little as possible, and look the same as they are switched on and off.

- The tiles at the top stay, eight of them: the ones the listener pins, then free places filled with what they play
  most often (recent ones until there is enough to count). One pin: what is pinned in Library shows here.
- "Recently played" stays: everything the listener chose to play, in one row: playlists, albums, Liked Songs, single
  songs, stations, podcasts and books. A list is one tile, not one per song. "See all" shows the same items further
  back, not the song history (which stays in Library).
- "For you" holds only what isn't elsewhere on Home: "Not heard lately" and "More like …" an artist played a lot, made
  on the phone, plus ListenBrainz's weekly mixes when there are any. With nothing to offer, the section doesn't appear:
  no sign-in note and no Options button (sign-in belongs on the Plugins page).
- A category row on Home is remembered by its name, not as one service's. It combines what every source that is on
  has under that name, without repeats, and is hidden while none has it.
- Editing Home is where every section is switched on or off and put in order, and categories added. Holding a section's title offers Hide and Move. Categories are added to Home only there, no longer from Search.
- Every row has "See all".
- To look at after Home: Search, which leaves out playlists, audiobooks and radio.
- The services' rows are combined into sections, agreed after build 98 showed about 36 of them: "For you" (their
  mixes, with those above), "Featured", "New", "Charts and trending", "Moods and occasions", "Radio and similar" and
  "Other" (off to start). Which section a row starts in goes by its name; rows Home has its own of (recently played,
  jump back in, forgotten favourites) and video rows are left out. A section takes a thing from each of its rows in
  turn, without repeats, shows the marks of the services feeding it, and "See all" lists each row under its own name.
  It replaces the single "Suggestions from your services" block and the "only my mixes" switch.
- In Edit Home a section shows a small preview and "N rows feed this / Change", which lists its rows to tick. A row is
  dragged into any other such section, and the listener can add sections of their own ("New section"). A move or an
  untick is remembered by service and name (by the unchanging start of names like "More like …"). Mock-up:
  home-groups.png.
- A song on Home carries the mark of the service that sent it.
- Editing happens on Home itself: "Edit" top right, opposite the picture, becomes "Done". Sections keep their real
  content (the services' ones as a small preview), so the listener can judge them, under a bar with a drag handle, any
  source marks and a switch; a hidden one says "Hidden" and is
  greyed with a dashed border. The now playing bar is out of the way. Mock-up: home-edit.png, style 2a.
- While editing, hidden sections show their real content too (fetched only then), and a section with nothing to show
  still appears, with a line saying why.
- Dragging towards the top or bottom scrolls the page: slowly at first, faster only nearer the edge, with a modest
  top speed.
- Offline the layout stays the same: tiles and Recently played grey out what isn't downloaded, "For you" offers only
  what downloads can fill, and categories and the services' sections are hidden.

## Search

Agreed after build 99 and built in build 100.

- The Search tab is the universal search: songs, artists, albums, playlists, radio stations, podcasts and audiobooks,
  as filters in one row. Library's and Radio's searches stay, as narrower ones, built from the same result rows and
  menus, so that the main search is never missing what a local one finds.
- It asks every service that is on, without repeats, each result marked with its source. New answers go below what is
  already being looked at.
- A result several services have shows all their marks. "All" takes from each service in turn, so that the quickest
  doesn't fill it. The first answers show after 0.8 s; a slow source mustn't hold up its own results for pictures.
- "All" has a best match, then a few of each kind under a heading with "See all"; the listener's own playlists and
  downloads come first, as "Yours".
- Downloads are searchable offline, categories are combined across services, "Users" is dropped, and recent searches
  show only while the box is empty.
- A local search ends with 'Search everywhere for "…"', which opens Search with the words filled in.

## Equaliser

- Boosts must not distort. "Automatic headroom" (on to start) lowers the level by the curve's largest boost, and says
  by how much; peaks are held under full scale by a limiter rather than bent. The owner should never have to pull the
  overall level down by hand to get a clean sound.

## Services, sign-ins and keys

- **All configuration of an outside service lives on the Plugins page.** User names, passwords, server addresses,
  tokens and API keys are entered there and nowhere else: not on the screen that uses the service, and not in the
  side menu or general Settings.
- This applies to services built into the app as much as to real plugins. A built-in one is presented like a plugin,
  as HolyArrs is (`BuiltInPlugins.kt`, `SpottyFlyRecommended.kt`).
- Each is listed under Services, saying what it is for. A new kind of service is a new row there, not a new section.
- The screen that uses a service shows its content. When it isn't set up, it may say so and lead to the Plugins
  page, but it has no sign-in form of its own.
- Secrets are never logged or shown back, and are kept no longer than needed (Audiobookshelf's password isn't kept).
  New ones must be covered by backup and restore.

## Reaching HolyArrs away from home

- Built into the app with Tailscale's own library: no Tailscale app, no VPN, and it carries only SpottyFly's requests
  to HolyArrs. It has its own page among the plugins, with our own mark, so
  that other things at home can use it later; HolyArrs' page only says which way it is being reached.
- It knows when the phone is at home: HolyArrs is tried directly first, again on every change of network, and
  Tailscale rests while that works. The panel says which way it is.
- One auth key can serve the family. It is used once and not kept, never built into the app, and an access token is
  refused. The phone's place on the network is not backed up, so a new phone types a key again.

## Status lights

- Every source on the Plugins page has a light and words for it, on its row under Services and at the top of its own
  page. A new source isn't finished until it has both. Never the colour alone.
- Green "Working": it has answered. Amber: partly working, or busy. Red: unusable (sign-in or key refused, or it
  can't be reached). Grey "Not set up" or "Switched off". A hollow ring: set up and not heard from yet.
- The words replace "Signed in": being signed in is not the same as working.
- A source's page says what is wrong in plain words, what to do about it, when it was checked, and has "Test again".
- It is judged from real use (library reads, songs played), Run checks, and a small read-only test of each set-up
  source when the Plugins page is opened, at most once an hour. No polling in the background.
- With no connection nothing is blamed: the last result stays.
- Sources are tested side by side: one that hangs must not hold up the other lights.
- The three colours are fixed. They don't follow the accent.

## Setting-up pages

- Once a source is set up, its page shows what is saved ("Saved" for a key or password, never the value), not the
  boxes that took it. "Change" brings the boxes back; signing out or removing the key is also there.
- Boxes are shown only when there is nothing saved, or after "Change".

## Plugins that come with the app

- Setting up should take as little as possible, so plugins are included in the app rather than fetched. Jellyfin and
  Music Assistant come switched off: listed under "Not in use" with "Set up", taking no job and contacting nothing
  until then.
- ListenBrainz and MusicBrainz are one plugin, our own copy (durkimat/spotube-plugin-listenbrainz), included the same
  way. Searching MusicBrainz needs no account; listens, mixes and song radio need the ListenBrainz token. Its search
  asks for every typed word, so that the recording itself comes before covers. An older ListenBrainz plugin is left
  as it is: it isn't removed by itself.
- Signing in to ListenBrainz is our own panel, like HolyArrs', not the plugin's web page: the owner found the page
  badly out of theme.
- A song radio is mostly other artists: no more than 5 of its songs are by the one it started from, and the next
  source is asked when that leaves too few. Endless playback isn't limited.
- Screens taken from Spotube wear our line icons at our sizes: the owner noticed the queue's two small filled ones.
- Our short messages near the foot of the screen ("Finding similar songs…") wear the theme's colours and font.
- "Song radio" on the Order tab says who suggests songs for "Start a radio" and endless playback: the music service
  first, then ListenBrainz, to start with. The next is asked only when too few come back. It shows only with
  ListenBrainz signed in beside another music service.
- YouTube Music is included too, our cleaned copy (durkimat/spotube-plugin-youtube-music), switched off until set
  up. NewPipe YouTube and it stay separate entries, each saying plainly what it is for.
- A plugin that comes with the app is switched on or off, never removed. Switched off it stays listed under
  "Not in use" with a grey light, does nothing and keeps its sign-in.
- Included as published (all AGPL), to keep setting up simple: SoundCloud and SoundCloud Audio (artemkaVG), CN
  Metadata, Last.fm and Spicy Lyrics, also those not set up. Lossless Sources isn't included.
- A row says what a source is for: "Library and search", "Playback", "Lyrics", "Scrobbling". Never just "Music".
- There is no "Discover plugins": we pick them by hand. Any other can still be added by its address or from a file.
- With no music plugin, Liked Songs and Search still work, on what is on the phone, and say how to get more.

## The Spotify plugin

- SpottyFly comes with its own copy of it, so it needn't be added by hand (`SpottyFlyBundled.kt`,
  `files/spotify.smplug`, source in durkimat/spotube-plugin-spotify). An older copy is updated in place, keeping
  the sign-in.
- The bundled copy has no logo of its own: it wears our green S.
- At each release, check whether the original has fixed removal. Once it has, go back to theirs.

## Source logos

- Every playlist, album, artist and audiobook carries its source's logo wherever it is shown: rows, grid tiles,
  Home, search results and the top of its page. Free audiobooks are marked as LibriVox (our own open book).
- Marks are icons (a pin for pinned, a heart for Liked Songs), never emoji or text characters.
- **Every source has a logo**, built-in ones and ones added later included. Adding a source isn't finished until it
  has one.
- The same logo is used everywhere the source appears: the Plugins page, song and list
  marks, the player, and the Source badges settings.
- The listener can replace any source's mark with their own PNG in **Source badges** (and reset it), so every source
  must be listed there.
- A recommended plugin shows its logo before it is added too: a copy of the plugin's own `logo.png` (`Recommended.logo`).
- A plugin ships `logo.png`; a built-in service has a drawable returned by `builtInPluginLogo`. Marks are drawn by
  `SpottyFlySourceBadge`: square art that still reads at about 14 dp, shown in a circle.
- A letter in a circle is only a fallback for a plugin that ships no logo, not a design for a source we add.
- Use a service's own artwork only if we have the right to. Otherwise draw our own mark (Spotify's is our green "S"
  in a ring, on black).
- The listener's own things carry the SpottyFly note; files on the phone carry a phone mark.

## DJ (beta)

Built in build 101; changed after each try. The owner wants it to feel like a DJ in a special place, not a playlist,
and to have fun with it; in time to mix like one (beats, intros, blends).

- It must be funny, with plenty of variety in what is said and in the ideas for what to play, and it pokes fun at its
  own robotic voice. It should stay creative: don't narrow it to what has been played before.
- It runs on the phone and works with no connection. An outside service is only an addition to what is built in
  (asking it for songs, and Fresh lines), never instead. Speaking is always done on the phone.
- The built-in lines are written by hand: pieces combined at random, none repeated until many others have been said.
- **Fresh lines** (owner, build 110): with the AI DJ set up, its service also writes what is said at each change of
  song, once per set, so the DJ isn't saying the same things. A switch on the AI DJ page, on as soon as there is a
  key. Gentle humour. The request forbids swearing, anything sexual, insults and touchy subjects, and states of fact
  about songs and artists; neither service's own filters promise that (Gemini's are off by default). The phone also
  checks every line and says a built-in one instead of any that is unfit, late or missing. It never waits.
- **One playing screen** (owner, build 110, layout A of dj-now-playing.png): the DJ lives in the usual Now Playing
  screen. The studio takes the cover's place, so that lyrics, queue, speakers and the song's menu are where they
  always are, in dark and light. The DJ's name, the set's theme and its progress replace the header.
- **The studio** (mock-up dj-screen-2): a square holding the cover of what is playing, sharp enough to tell what it
  is and blurred only under the bars of the spectrum analyser, which follows what is being heard (each frame is shown
  when the player reaches it, with nothing for the listener to adjust), and the DJ at the decks. Records carry the
  covers. When the song changes the DJ digs a record out, holds it up, gives it a wave, puts it on and dances. The
  studio itself is dark whatever the theme; the rest of the screen follows the theme. "DJ" on Home opens the
  player with the DJ in it; shutting the player keeps the DJ playing.
- **It doesn't play until asked** (owner, 1 Jan): the DJ says hello, asks how you are and what you're in the mood
  for, and waits. Under the studio are the ask box (with the AI DJ set up) and quick choices: Chilled, Lively,
  Bedtime (AI only) and Surprise me. Whatever was already playing carries on meanwhile.
- **No settings on the playing screen.** A tap on the DJ brings up a sheet: ask for something, steer the set, "Change
  DJ" and "Stop the DJ". Changing DJ is configuration, so it is never a row of choices on the screen itself.
- **The family:** ten insects, each with its own shape, face, clothes, lines and way of speaking: The Fly (resident,
  in the accent colour), Honey, Ronnie Sting, Zip, Glo, Dot, Flutter, Mothilda, Hamish and Pip. They are original
  drawings (`SpottyFlyDjCast.kt`) and must look clearly different from one another.
- **Passing visits:** while the DJ is on and its studio is shut, it now and then flies across whatever is on screen.
  The flight is smooth and never the same pattern twice, brief, minutes apart, takes no touches, stays away while
  the keyboard is up, and can be switched off.
- **Setting the mood:** Older, Newer, Livelier, Chilled and More like this hold until tapped again; "Not this one"
  skips and never plays it again; "Surprise me" starts a fresh set. The DJ answers each aloud, and says so when it
  can't tell (no release dates, or songs not yet timed).
- What the DJ says is never printed.
- Its other choices are in Settings, Playback: who is on, talking "Every song" or "Every four songs", and passing
  visits.
- Songs blend into each other while it is on (the app's crossfade, 6 s at the least). Beat matching is not built:
  tempo and beats are measured for it (`beats.rs`), and the two-player crossfade is not exact enough to mix to.
- It never queues or announces a song that no source can play: each set is checked first.
- The voice is the phone's own text-to-speech, preferring one that works offline. It speaks only from the phone.
- A DJ can have a voice of its own instead, downloaded when wanted and run on the phone (build 108, Hamish first: a
  man from Fife, speaker p284 of the VCTK voice, livelier than the man from Perth tried in 108, "och" with the sound
  of "loch", and a clear pause between sentences). The owner picked it by ear; small (int8) versions of a voice had audible artefacts, so
  the full one is used. The row that offers it is in the DJ's sheet and under Settings, Playback.
- A downloaded voice unused for two days is cleared away. The one the chosen DJ speaks with always stays.
- Pace matters most to being understood (owner, 1 Jan). No sentence is much quicker than the phone's own normal
  speech, those with a song or artist name or a spelled out word go slower, and there is a short breath between
  sentences (`SpottyFlyPace.kt`).
- The Fly sounds like an insect, in the manner of Pinky and Perky, not a child: spoken slowly, then played half as
  fast again with a wingbeat in it (`SpottyFlyBuzz.kt`).

## Asking the DJ (AI DJ)

Built in build 106, so that "songs for the shower" means a set that suits the occasion and the listener, not songs
with "shower" in their names.

- The listener chooses the service (Google Gemini or Anthropic Claude) and uses their own key. Nothing is built in.
  It is a service on the Plugins page like any other, with our own mark.
- The page stays clean: no paragraphs of terms. What is sent and each service's rules are behind "Privacy and
  terms", with a link to the full terms.
- What is sent: the request, the time of day, up to 60 songs of theirs, and a birth year only if given. Asking for more
  adds the songs that request has had. For Fresh
  lines, the songs either side of each change and the last few lines said. No names or account details.
- Asked for songs, the service only names them. Each is found on the listener's own sources and checked like any other before it
  plays; the first ones start while the rest are still being found.
- **The request comes first** (owner, 1 Jan). The listener's songs only show their taste and are not a quota: none
  is picked unless it suits, except when they ask for their favourites or songs they know. The old "8 of 12 from
  favourites" filled a bedtime set with rock. Compared on Gemini before changing.
- A request holds until they ask for something else: as the set runs low the DJ asks for more of it, saying what it
  has had. Its own ideas are only the fallback.
- The quick, cheap model of each service stays: speed matters more here.
- The Ask box is also under the studio as the DJ says hello, and in the DJ's sheet. Without a key the DJ works as before, with a line saying where to set it up.

## Only the song asked for

- A source's search answers with something even when it hasn't got the song. A result plays only if it names the
  song and one of its artists, and isn't a mashup, cover, karaoke or the like; otherwise the next source is asked, and
  the song is skipped if none has it. Silence is better than the wrong audio: the owner kept hearing a French radio
  programme in place of a Passenger song.
- A match the listener picks from the alternatives is played as picked.
- **SoundCloud** (owner, 2 Jan): anyone can upload there, and it matched a Justin Timberlake song to someone's
  copy. By default it only supplies a song from the artist's own account; a switch on SoundCloud Audio's page turns
  that off. Tried on 30 songs: 20 got something before, nearly all fan uploads, and 2 do now. A "verified account and
  right length" rule was tried too and still let a cover through.

## Audiobooks and podcasts

Agreed in three stages: listening controls and chapters; syncing progress and podcasts with the listener's
Audiobookshelf server; then bookmarks, listening stats, automatic episode downloads and marking finished.

- Their player fits on one screen: the speakers button shares the row with speed, sleep (a moon with z's, the time
  once it is running) and chapters or episodes.
- They get their own player in the same style as the music one: skip back and forward by seconds, chapters (also
  inside one large file), time left, speed, sleep timer and a ··· sheet. No shuffle, like, lyrics or queue.
- It is Calm Glass like the rest, with the theme colour marking what matters: play, time left, a changed speed,
  a running sleep timer and the current chapter.
- Speed is remembered for each book and podcast. Music always plays at normal speed.
- Coming back rewinds a little, more after a longer break. This can be switched off.
- The sleep timer has no shake to add time: the owner decided against it.

## Podcasts and audiobooks: finding and downloading

- Podcasts has four pages, as small choices: Following, Continue, Downloaded, Discover (what is popular, overall and by
  topic, from every directory switched on). Audiobooks has the same without Following. All four must fit across a narrow phone.
- Podcast Discover takes Apple's UK chart and Podcast Index's trending list (English; it has no country) in turn,
  without repeats. It shows 100, then "Load more"; the place in the list is kept on coming back from a podcast.
- Free book search finds each typed word anywhere in the title or author (the Internet Archive's copies of
  LibriVox), the most downloaded first.
- Audiobooks does the same for the free lists (popular, by topic and search, up to 500) and for the Audiobookshelf
  library (every book, however many).
- Podcast search gives two lists: "Podcasts" (matched by the directories on name and author; five, then "Show
  all"), then "Episodes" (matched on their names and descriptions, those with the words in the name first, with the
  matching words shown otherwise). Downloaded episodes are searched too, with no connection needed. Neither
  directory searches what is said in an episode.
- Every podcast in a list or grid has an i button: what it is about (from its own feed, read when asked), how many
  episodes, the latest date, Open and Follow. Podcast search results are a list only, with no grid button.
- Lists of podcasts, books and stations offer Library's list or grid button and share its setting. Episodes and
  chapters stay lists. The tuning dial is unchanged.
- Every episode in a feed is listed, under fold headings by series (by year when a long feed numbers none), newest
  or oldest first. An i button shows what the feed says about an episode; the header's search looks through an open
  podcast's episodes.
- Downloading and removing work on an episode, a series or a whole podcast or book. More than five at once is asked
  about first, with the number and rough size; removing more than one is too. Downloading a lot can be stopped.
- The download space limit counts music, podcasts and books together.
- A followed podcast can download its latest 1, 3, 5, 10 or 20 by itself (off to start). "Remove older ones" is on by
  default, so that it can't fill the phone unseen; it only ever removes what was downloaded that way, never one part
  way through or one chosen by hand. What the listener removes isn't fetched again. Nothing else downloads or deletes
  by itself.

## Podcast feeds

- A podcast the directory doesn't have is added by its feed address, under Podcasts on the Plugins page, and then
  sits with the followed ones. Only the address's server is shown back: the rest can hold a subscriber's key.

Podcast directories (Apple Podcasts, Podcast Index) are shown like plugins: a row each with a switch under
Podcasts, a page of their own, and a place under Services. Their marks are ours, not the services' logos.
Podcast Index takes the listener's own key: its terms forbid one built into open source. Never ship one.

## Live radio

- The player shows the song a station says it is playing. Actions (heart, add to playlist, download) appear only for
  a sure match, with the station's own words shown. Unsure means the station's name, its words and a search.
- The heart puts a song in an own playlist, "Liked on radio", not Liked Songs, because a match can be wrong. It can be
  moved to Liked Songs, removed, or changed to another song ("Which song was it?"), which corrects the lists.
- A radio song goes to ListenBrainz only when the listener likes it, adds it to a playlist or downloads it: once per
  hearing, dated when heard. Never just for being heard, which would misrepresent their taste.
- A live station has no length, so no progress bar anywhere.
- Changing station sounds like turning an old radio's dial, as in films: a second and a half at the least, with the
  old station fading out under it and the new one fading up from it. It is made by the app, not a recording, can be
  switched off under Settings > Playback, and plays only when the sound is coming from the phone.
- The small player shows the station's picture, else the recognised song's artwork, else the music note.
- The tuning dial is labelled: "Favourites", or "Popular stations" until there are some.
- The radio player fits on one screen: its picture shrinks so that no control needs scrolling to.
- A heart belongs to the name it sits beside. Beside a station's name (small player, top of the radio player) it
  keeps the station among your stations, as in the station list; beside a song it likes the song.
- The controls are previous station, stop, next station, "Heard earlier" and "Sleep".
- BBC streams carry no song text, so, as PhoneGuard does, the BBC's own player service is asked which song is on,
  every 45 seconds while a BBC station plays. The owner asked for it. The service is undocumented and may change.

## Listening history

- One list by day of songs heard for half a minute or more, from the radio too (only recognised songs). Podcasts and
  audiobooks are left out. Kept on the phone for a year, included in the backup, sent nowhere.
- Filters: All, Music, Radio, Liked. A radio entry has a radio mark in the theme colour and the station's name.
- Tapping a song plays that song through the sources in their usual order, not the station.
- It is a button in Library.

## Sources and library

- The app joins several sources. The listener sets their order; a later one is used when an earlier one can't
  provide the song, and one slow or broken source must never block the others.
- A downloaded or owned copy is preferred to fetching again. The listener's own HolyArrs library, when set up, is
  asked first, until the listener drags it elsewhere. A song it has is used whatever its quality (with Data saver, a
  large file only when nobody else has the song). A song it hasn't got plays from the others with no wait. One picked
  from HolyArrs' own list tries there first wherever it is in the order.
- HolyArrs is asked for an album only when the listener shows they want to keep it: a like, a saved album, or a
  download (for a playlist, only the songs nobody else could supply). Never just because something was played.
- HolyArrs' library is a household's, so it is only joined to the listener's own when they switch it on under
  Library sources. It always has its own button in Library.
- Where several sources have a song, the player lets the listener switch between them.
- **Source marks** are small logos. On a list they say where a song is from; on sound they must be the source that
  actually supplied it. If that isn't known, show nothing. Never guess.
- Cloud account content and the listener's own are kept distinct. Liked songs and profile in SpottyFly are the
  listener's own, not a cloud account's (an account may be shared by a household). Account favourites can be seen.
- The signed-in account's own playlists can be changed from SpottyFly: songs added and removed, renamed, deleted.
  Albums, artists and others' playlists can be taken out of the account's library. Deleting and taking out are
  asked twice. Songs the service doesn't have are left out, and it says how many. Other people's playlists are
  never changed.
- Copying a cloud playlist makes a local one that doesn't sync unless it is turned on. Local playlists hold songs from any source and
  don't require downloading.
- Songs are songs, albums are albums, playlists are playlists: a single saved song must not create a mostly empty
  album.
- One profile per app. Until the listener chooses a picture, theirs is the SpottyFly note in soft tints of the chosen
  accent colour, the whole insect centred in the circle: it is where the app's identity shows inside the app.
- "For you" comes from the listener's own listening (this phone and ListenBrainz), so it reflects them, not a shared
  account.
- Playlist, album, Liked Songs and own-playlist pages have one row of buttons under the name: save heart
  (albums) or Add songs (own playlists), download, search, ··· on the left; shuffle and play on the right.
  It is `SpottyFlyListRow`. There is one ··· and everything else is in it (play next, add to queue, add to
  playlist, sort, save a copy, edit, remove download, get HolyArrs copy): no second menu or row of pills.
  Anything added by menu that shows no other change says so in a snackbar.
- The row above the songs appears only while searching or selecting. Opening the search brings its box to the
  top, so that the keyboard doesn't cover what is found.
- The library has one search term, kept while moving between Playlists, Albums, Artists, Songs and Folders.

## Playlist sync

- A playlist made here is "Local" with the sync button off. Turning it on makes a playlist on the service, or joins
  one already there; one with exactly the same name is offered first ("Merge with it"). Merging keeps both lots of songs.
- A synced one is "Cloud", listed once. The account's own playlists are "Cloud" with the button already on.
  Followed playlists of other people have no button.
- It goes both ways: songs added or removed, and the name. It happens after a change, on opening the playlist, on a
  pull and on "Sync now". The order of songs isn't synced.
- Stopping leaves both playlists as they are (for an account's own, a Local copy is made). Deleting one never deletes
  the other: a playlist gone from the service just stops syncing.
- Songs the service doesn't have stay in the playlist here, and the sync panel lists them.
- One service per playlist: the one signed in to for browsing. Its plugin's name is what the screen says.

## HolyArrs copies of downloads

- A request that has arrived opens its album with a tap, and leaves the Requested list a week after arriving.
- A download that HolyArrs already holds in clearly better quality (lossless for lossy, or half as much again in bit
  rate) is replaced by itself, playlists and albums saved before included. Only certain matches, on Wi-Fi, keeping the
  old file until the new one has arrived, and never the song playing. It pauses when the phone is nearly full.
- With download quality on Data saver nothing is swapped by itself, only when asked for by hand.
- One switch on HolyArrs' page turns that off. Library > HolyArrs says how many were replaced and what space it took.
  No other screens, badges or pop-ups.
- Get HolyArrs copy does it by hand for a song, album or playlist, and may ask HolyArrs for what it lacks. A playlist
  asks for more albums only this way, after saying how many.
- A lossless copy that would be converted on arrival counts only for what it becomes (320 or 128 kbps). A converted
  file can be fetched again as it was once download quality is Lossless.

## Download quality and space

- Download quality is Data saver (128), High (320 kbps, the usual) or Lossless. 320 so that a 320 kbps library is
  never made smaller. These are rules for downloads only: listening has its own settings, and podcasts, audiobooks
  and the listener's own files are never converted.
- Below Lossless, one three-way choice says what to do with a song that only comes in lossless, from any source:
  convert it on the phone (the usual), keep it lossless, or don't take it from there. It is judged on the file that
  arrives, not on what the source says. Only lossless files are ever converted, to AAC (M4A). A conversion that fails
  keeps the original, and the original goes only once the new file is saved.
- A ready copy of the right size is preferred to converting one from the same source.
- Lossless downloads already there are converted only when the listener presses the button, which says how many and
  what it frees, and asks first.
- Downloads may take up to the listener's limit (none by default) and never the last 1 GB of the phone. Beyond that
  new downloads wait, with a short line saying so. Nothing is ever deleted to make room.
- Don't repeat a setting's chosen value on its row.

## Downloads and offline

- Downloading is only about having the audio offline; it changes nothing else about a list.
- If one source can't supply a song, try the others, including streams delivered in pieces.
- YouTube Music's "Listen together" stations can only be played in its own app, so that row isn't shown (our copy of
  the plugin leaves it out). Don't show what can only be played as a lookalike.
- Missing songs stay visible as missing, can be retried or left out, and don't retry for ever.
- Management happens inside the normal Library and list screens, not a separate manager that looks different.
- Downloaded lists can be checked for new songs by pulling down.
- Everything that can work without a connection does. A downloaded song starts at once and asks nobody.
- Listens made offline are sent later with the time they were heard.

## Playing and casting

- A list page's play button plays, pauses and resumes what it started. A request to play from anywhere else
  may resume, but never pauses.
- A new song choice must replace the old one, and the screen must never claim to play something it isn't.
- On AirPlay the old song plays on until the new one is ready, rather than leaving a silence; the new one shows as
  loading meanwhile. If it can't be played, the queue goes back to the song still playing and a line says so.
- A speaker that has dropped out is connected to again by pressing play, and the song goes on from where it was:
  there's no need to disconnect and choose it again.
- Cast to AirPlay, DLNA, Google Cast and Music Assistant. Ask each device what formats it takes, transcode where
  needed, start at the best quality and step down quietly on errors.
- "This phone" in the speakers sheet plays wherever Android sends sound (car, headphones, speaker). There is no
  separate "Automatic", and the phone's speaker can't be forced: that silenced the car (owner, 2 Jan).
- Phone volume buttons control the speaker, with fine steps at low volume and a quiet start.
- Lyrics work for every way of playing, including casting and local files.
- Scrolled by hand, the lyrics go back to following three seconds after the finger is lifted and the list is still,
  wherever it was left. A ticket advert that came with the words is taken out, and the foot of the lyrics names
  where they came from.
- While casting, the phone shows the song in a media notification with its picture and controls, so that the shade,
  lock screen and a maker's dock have something to show.
- Switching source while casting must not play on the phone in between.
- Moving between the phone and a speaker, or from one speaker to another, carries on from the same place. Coming
  back to the phone, it goes on playing if the speaker was.

## Setup, backup and updates

- Setup should be easy: the needed plugin repositories are included.
- One full backup of everything except the music, with no password, also covered by Android's own backup.
- An update never loses the theme, settings, playlists, downloads or history.
- We have our own updater; see `SPOTTYFLY.md` for what of Spotube's is deliberately left out.

## Identity

- Name: SpottyFly. Icon: a music note with two eyes and two wings, tilted slightly clockwise, in soft tints of the
  chosen accent colour. Green is the default.
- Original artwork only. Don't use another service's name, logo, icons or fonts as our own, or anything close
  enough to be mistaken for them.
- The settings page credits the open source projects we build on, Spotube first, each with a link.

## Ruled out or parked

- No downloading of songs from paid streaming services without the right to them, and no add-ons built for that.
- The spectrum analyser was removed from the music player (build 38); it is only in the DJ's studio.
- Parked until the owner raises them: a richer visual effects engine, a fuller comparison with mornye, audio
  through Music Assistant.
- Ruled out: Spotify Connect speakers through Spotify's Web API. It would only play Spotify's own songs, and their
  developer policy is against apps that join several sources.
- Nothing is submitted to the Spotube project without the owner reading it first and saying so.
