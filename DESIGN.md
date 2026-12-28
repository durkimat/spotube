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

## Look and feel

- **One visual language.** New UI follows what is already there: same menus, sheets, chips, bars and spacing. A
  plain system-looking dialog or pop-up in the middle of this app is a bug.
- **Calm Glass** is our theme (inspired by the app mornye, credited in the app): quiet, with glass where it helps.
  Glass areas are listed in `GlassArea` (bars, top bar, menus, side menu, player) and each can be switched off, so
  always check `glassOn(area)` and paint solid otherwise. Glass bends what is behind it.
- Settings are grouped in soft blocks with subtle theme colour.
- Sheets and pop-ups are themed (`SpottyFlySheet`, `DeviceRow`, `playerGlass`), including the queue and lyrics.
- Text is never cut off: shorten the words, or drop the least important item (for example the codec before the
  quality).
- Errors are calm, in place and say what is wrong. Don't throw a raw error across the middle of the screen.
- Progress that needs no input closes itself (for example the connecting message).
- A control that looks connected to something responds to a tap on any part of it.
- Short choices are picked, not typed (the sleep timer is a scrolling wheel in 5 minute steps up to 120).
- A liked song is a heart. No unexplained symbols such as a bare "+".
- All words come from string resources (ours are in `spottyfly_strings.xml`), in plain English. Default country: UK.

## Navigation and layout

- Bottom bar: Home, Radio, Library, Search, with Search on the right. No "Create" tab; creating lives in Library.
- Now playing bar and bottom bar merge into one row as a list scrolls. The merge follows the finger, can stop half
  way, and must not stutter. The collapsed row expands on a tap, and no invisible touch area is left behind.
- The now playing preview grows into the player, with the artwork travelling with it.
- No now playing bar over Settings.
- Music source settings live on the Plugins page, with collapsible sections. Don't repeat them in the side menu.
- Categories live on Search; the listener chooses which also show on Home.
- Radio, podcasts and audiobooks share one area, with a horizontal tuner-style selector.

## Sources and library

- The app joins several sources. The listener sets their order; a later one is used when an earlier one can't
  provide the song, and one slow or broken source must never block the others.
- A downloaded or owned copy is preferred to fetching again. The listener's own HolyArrs library, when set up, is
  asked first.
- Where several sources have a song, the player lets the listener switch between them.
- **Source marks** are small logos. On a list they say where a song is from; on sound they must be the source that
  actually supplied it. If that isn't known, show nothing. Never guess.
- Cloud account content and the listener's own are kept distinct. Liked songs and profile in SpottyFly are the
  listener's own, not a cloud account's (an account may be shared by a household). Account favourites can be seen.
- Copying a cloud playlist makes a local one that no longer syncs. Local playlists hold songs from any source and
  don't require downloading.
- Songs are songs, albums are albums, playlists are playlists: a single saved song must not create a mostly empty
  album.
- One profile per app.
- Recommendations come from ListenBrainz ("For you"), so they reflect the listener, not a shared account.

## Downloads and offline

- Downloading is only about having the audio offline; it changes nothing else about a list.
- If one source can't supply a song, try the others, including streams delivered in pieces.
- Missing songs stay visible as missing, can be retried or left out, and don't retry for ever.
- Management happens inside the normal Library and list screens, not a separate manager that looks different.
- Downloaded lists can be checked for new songs by pulling down.
- Everything that can work without a connection does. A downloaded song starts at once and asks nobody.
- Listens made offline are sent later with the time they were heard.

## Playing and casting

- A new song choice must replace the old one, and the screen must never claim to play something it isn't.
- Cast to AirPlay, DLNA, Google Cast and Music Assistant. Ask each device what formats it takes, transcode where
  needed, start at the best quality and step down quietly on errors.
- Phone volume buttons control the speaker, with fine steps at low volume and a quiet start.
- Lyrics work for every way of playing, including casting and local files.
- Switching source while casting must not play on the phone in between.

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
- Removed: the spectrum analyser.
- Parked until the owner raises them: a richer visual effects engine, a fuller comparison with mornye, audio
  through Music Assistant.
- Nothing is submitted to the Spotube project without the owner reading it first and saying so.
