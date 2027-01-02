# SpottyFly and Spotube

SpottyFly is a fork of [Spotube](https://github.com/team-spotube/spotube) (AGPL-3.0). We keep merging their releases,
soon after each one, so the differences stay small.

## Before merging a release

1. Read their changelog and commit list against "What we have built" below. Git only reports clashes where both sides
   changed the same lines: the same feature built in separate files arrives without a word.
2. Raise every overlap before merging, with a recommendation.
3. Merge on a branch, run the whole test suite, then try the list under "Must keep working".

## Which version to keep

| The overlap is | Keep |
| --- | --- |
| A choice made on purpose here (see "Deliberately different") | Ours |
| Something you see or use | The owner decides, with a recommendation |
| Behind the scenes and equally good | Theirs, so that later merges clash less |

Never keep two of the same thing, unless each does something the other can't.

## Deliberately different

- Our screens, navigation and theme.
- On a phone our interface is the only one: no switch back to theirs (wide screens still show theirs).
- Their name is shown only as a credit. A new string or label of theirs that a listener sees says SpottyFly
  (English; their translations are left as they are).
- No GitHub search for their themes (`THEME_DISCOVERY_OFFERED`).
- No blacklist (`BLACKLIST_OFFERED` in `BlacklistRepository`): their screens that offer it need the same check.
- A long press on a song row is noticed by `spottyFlyLongPress`, as the row's tile takes its own taps.
- Renaming an account playlist uses our sheet (`SpottyFlyManage.kt`): theirs would also set who can see it.
- No "Discover plugins" (`DISCOVERY_OFFERED`). Included plugins have a switch, not Remove
  (`PluginManagerStates.Data.off`, `setPluginEnabled`): new code that lists plugins to put to work uses `.on`.
- Our updater. Their app-update pop-up and donation reminder are not shown (About still links to their author).
- No route to file a report on Spotube's project (`CAN_REPORT_ISSUES`): it would send this fork's bugs to them.
- Saved logs hide the names of servers outside the home network (`hideServers`).
- Backup: our own file without a password, and Android's backup limited to settings, plugins and lists.
- Startup reads the settings file directly (`Database.settingsAtStartup`): waiting on DataStore sometimes hung.
- The library has one search for all its tabs (`LibraryState`); theirs keeps one per tab.
- A list page has one row of buttons and one menu (`SpottyFlyListRow.kt`). `TrackList` hands it its search,
  sorting and bulk actions (`LocalSpottyFlyListTools`) and shows its own row only while searching or selecting:
  a new bulk action of theirs needs adding to that menu.
- `TrackList`'s bulk menu has the same order as our other menus, and adds through our playlist sheet
  (`SpottyFlyAddSongs`). Pull to refresh wraps their playlist, album, Liked Songs (`CollectionView`) and artist pages
  (`SpottyFlyPagePull`).
- Offline mode reports "no connection" to the whole app (`SpottyFlyNetworkMonitor`), so their recovery obeys it.
- A downloaded song plays from its file without asking any source: the proxy's protocol and prefetch
  requests (`isDownloaded`) and their `TrackPreloader` skip downloads. Check new pre-fetching for the same.

## What we have built

- Offline library: download whole playlists and albums, offline mode, missing songs with retry limits.
- One library across several sources, source badges, own playlists, liked songs and profile.
- DJ (`SpottyFlyDj*.kt`, `AndroidSpottyFlyVoice.kt`): runs of songs from history, likes and downloads, with written
  lines spoken by the phone. Lines are in `spottyfly_dj_strings.xml`; `DjLines` takes a plain map, so lines from
  elsewhere can be added to it. Hooks: `SpottyFlyHome`, `Modules.android.kt`, the manifest's `queries` for
  text-to-speech, `AudioPlayerInterface.setDuck`; endless playback is held off while it is on.
  The studio's analyser is fed by the main player only (`SpottyFlySpectrum`; hook in `EqualizerAudioProcessor`,
  `analysed = true` in `AudioPlayer.android.kt`).
  The studio takes the cover's place in `SpottyFlyPlayerBody`; `SpottyFlyUi.openPlayer` opens the player (hook in
  `CompactPlayerOverlay`, `AppShell.kt`), and `SpottyFlyDjAround` (`App.kt`) handles visits and closing. It asks
  their `CrossfadeService` for a blend through `atLeast` (`SpottyFlyBlend`).
- The DJ's own voices (`SpottyFlyVoicePack.kt`, `FileVoicePacks.kt`, `AndroidSpottyFlyOwnVoice.kt`): a Piper voice
  run by sherpa-onnx 1.12 (2.0 can't read it). `voice/fetch.sh` must be run before the Android app can be built;
  only arm64 is included, other phones keep their own voice. The voice is `hamish-voice.zip`, an asset of the
  `test-108` release (never delete it; its checksum is in `AndroidSpottyFlyVoiceDownload.kt`): the model, English
  pronunciation data with "och" added (`voice/och.md`) and its notice.
- Asking the DJ (`SpottyFlyAi.kt`, `SpottyFlyAiScreen.kt`, `SpottyFlyDj.request`): a hosted model with the
  listener's key turns a request into song names. `AI_DJ_PLUGIN`, never in `BUILT_IN_PLUGINS`; hooks in
  `PluginScreen` and `PluginCard`. Its key is in `spottyfly/aidj.json`, in the backup.
- Fresh lines (`SpottyFlyDjFresh.kt`): the AI service writes the DJ's links, checked on the phone, with the
  built-in lines as the fallback.
- Search results must name the song (`SpottyFlyMatch.kt`). Hook: `StreamingUrlRepository.resolveUncached`.
  `forgetUncheckedSongs` once drops cached songs that backup sources supplied before this.
- SoundCloud's artists-only rule (`isFromTheRightUploader`, `SpottyFlyMatch.kt`). Hooks:
  `StreamingUrlRepository` (cached and searched matches), `AlternativeTracksRepository.selectAlternative` (a pick is
  marked with confidence 1), `Modules.kt`, `PluginScreen`.
- Tempo and beat detection (`rust/beats.rs`), added to their track analysis (`audio_analysis.rs`, `AudioAnalysis`,
  `TRACK_ANALYSIS_VERSION` 3: keep it above theirs after a merge).
- Home, Search categories, "For you" mixes from ListenBrainz and from what was heard here.
- Universal search (`SpottyFlySearchScreen.kt`, `SpottyFlySearcher.kt`, `SpottyFlyPodcastResults.kt`), in place of
  their Search screen's body. Hooks: `SearchScreen`, `SearchScreenViewModel.rememberSearch`, the "Search everywhere"
  footer in `SpottyFlyLibrary.kt`; their Search route has no wrapper of ours in `SpottyFlyEntries.kt`. A search type
  of theirs needs adding here.
- Songs sent by another service are remembered (`SpottyFlyForeign.song`), so that liking or listing one never asks
  the service being browsed, which would fail. Hooks: the `queued` lookups in `Modules.kt`, and `lookUp`/`ownSongs`
  in `SavedTracksRepository` and `LibraryRepository`, which also catch a failed lookup.
- Equaliser headroom and peak limiter: changes to their `Equalizer.kt`, `EqualizerDsp.kt`, `dsp.rs`,
  `EqualizerViewModel` and `EqualizerSheet`.
- Home arranged by the listener (`SpottyFlyHome*.kt`, `SpottyFlyPlayed.kt`, `SpottyFlyForeign.kt`). What was chosen is
  noted by `SpottyFlyOfflineQueue` (`chosen`): a queue loaded some other way needs `SpottyFlyChoices.skipNext` when it
  isn't a choice. Things from a service other than the one browsed are opened on that service: hooks in
  `PlaylistRepository`, `AlbumRepository`, `ArtistRepository` and `spottyFlyListSource`. Their `HomeScreenViewModel` is no
  longer what our Home shows. `AppShell` hides the now playing bar while Home is edited. The services' rows are sorted
  into sections by their English names (`usualSection` in `SpottyFlyHomeLayout.kt`); a new name goes to "Other".
- Radio, podcasts and audiobooks (Audiobookshelf). Audiobookshelf is set up on the Plugins page as
  `AUDIOBOOKSHELF_PLUGIN` (never in `BUILT_IN_PLUGINS`), listed under Audiobooks (`SpottyFlyShelfScreen.kt`).
- Podcast directories and feeds added by address (`SpottyFlyPodcastSources.kt`, `SpottyFlyPodcastIndex.kt`). Hooks: `BuiltInPlugins`, `PluginCard`, `PluginScreen`. Hook: `DefaultAbilityPluginList`.
- Spoken listening (`SpottyFlySpoken.kt`, `SpottyFlySpokenPlayer.kt`): chapters, skips, speed per book, rewind on
  resume, sleep to the end of a chapter, fade out. Hooks: the sleep timer in `PlayerOptionsViewModel`
  (`SpottyFlySleepExtras`) and `SpottyFlyPlayerBody`.
- Live radio's song (`SpottyFlyOnAir.kt`, `SpottyFlyRadioPlayer.kt`): the stream's ICY text, matched to the
  listener's sources. Hooks: `AudioPlayerInterface.streamTextFlow` (Android's `onMetadata`), `SpottyFlyPlayerBody`,
  and `SearchScreen` ("Search for this text").
- Listening history (`SpottyFlyHistory.kt`, `SpottyFlyHistoryScreen.kt`) and "Liked on radio"
  (`SpottyFlyRadioKeeps.kt`). A radio song is scrobbled only when kept.
- Tuning noise between stations (`SpottyFlyTuner.kt`; Android plays it, elsewhere it is silent). Hooks:
  `AudioPlayerInterface.setDuck` (`AudioPlayer.kt`, `AudioPlayer.android.kt`), and `PlaybackSection`'s list.
- Their `SelectionSettingCard` also takes a line under each choice, a short button name and a menu title, and its
  whole row opens the menu.
- One header, tabs, headings and action buttons for our screens (`SpottyFlyPage.kt`). Hook: `ThemesPanel` draws its
  refresh and add buttons with our icons under SpottyFly.
- The queue opens at the song playing (`PlayerQueueContent` and its view model).
- Casting to speakers (AirPlay, DLNA, Cast, Music Assistant), widgets.
- HolyArrs (`SpottyFlyHolyArrs*.kt`): the listener's own library is a music source that isn't a plugin (`SpottyFlySupplier`
  with no plugin), first until moved, and liked songs, saved albums and failed downloads are requested from it. Shown
  among the plugins as `HOLYARRS_PLUGIN`; never add that to `BUILT_IN_PLUGINS`. Hooks: `StreamingUrlRepository.askOwned`,
  `LibraryRepository.albumsSavedNow`, and `awaited` in the downloader.
  Its library is shown in Library > HolyArrs from `SpottyFlyCollection.shelf`, and joined to the listener's own
  only when switched on under Library sources (`placeHolyArrs`, `libraryOrder`). Requests: Library > Albums > Requested. Ids
  there start with `holyarrs:` and must never be sent to a service (`ofHolyArrs`, checked in the repositories).
  A song picked from its list whose cached copy came from elsewhere is fetched again once HolyArrs can supply it
  (`isCachedElsewhere`). HolyArrs names only FLAC, MP3 and M4A; other kinds are told by their file names, or failing that by their first bytes (`sniffedType`).
- Downloads replaced by better HolyArrs copies (`SpottyFlyUpgrade.kt`, `SpottyFlyUpgradeUi.kt`). Hooks:
  `DownloadManager.replaceDownload`, `DownloadedTracks.moved`, and `SpottyFlyTrackSheet` in `TrackOptions.kt`.
  Downloads saved through Android's media library are deleted through it (`SpottyFlyDevice.deleteContent`).
- Download quality, lossless files and space (`SpottyFlyLossless.kt`, `SpottyFlySpace.kt`, `SpottyFlyDataChoices.kt`,
  `AndroidSpottyFlyConverter.kt`). Hooks: `DownloadManager` (`shrink`, `mayStart`, `resume`, `shrinkDownload`),
  `DownloadedTracks` (`converted`, `totalBytes`) and `StreamingUrlRepository.resolveByLevel`.
- Playlist sync (`SpottyFlySync*.kt`, `SyncLink` in `SpottyFlyPlaylists.kt`): own playlists kept in step with the
  account's through the plugin API, read page by page by position (a plugin may stop early). Hooks:
  `CollectionView` (`LocalSpottyFlyReload`), and the playlist route in `SpottyFlyEntries.kt`.
- Artist and phone pages laid out like our playlist page (`SpottyFlyCollections.kt`). Hooks: `LocalCollectionScreen`
  returns early to ours, `ArtistScreen` swaps their header card and shelves, and `TrackList` draws no card and uses
  64 dp pictures. Anything they add to those screens needs adding to ours.
- The Plugins page is two tabs (`SpottyFlyServices.kt`, and `DefaultAbilityPluginList` with `orderOnly`); the welcome page
  and the tutorial use the same tabs. Theirs is left only for wide screens. A new section of theirs on that page
  needs placing in a tab.
- Bundled plugins (`SpottyFlyBundled.kt`): a patched copy of the Spotify one, and our Jellyfin and Music Assistant
  ones, which take no job until set up (`takeVacantJobs` in `PluginManager`); theirs are installed by hand. Also
  our copy of the MusicBrainz + ListenBrainz one (`listenbrainz.smplug`, `BRAINZ_ID`), and of the YouTube Music
  one (`youtube_music.smplug`).
- ListenBrainz signs in on our panel (`SpottyFlyBrainzSignIn.kt`). Hooks: `PluginViewModel.login` and
  `MetadataAuthViewModel.login`; a new way into a plugin's sign-in needs the same.
- Song radio from the service, ListenBrainz or both (`SpottyFlySuggestions.kt`). Hooks: endless playback in
  `DeviceAudioPlayerQueue`, and the list in `DefaultAbilityPluginList`.
- A signed-in plugin still says so after being switched away from (`SpottyFlyBackupServices`; hook in
  `PluginViewModel.pluginAuthFlow`).
- With no music plugin, Liked Songs and Search work from the phone (`MetadataPluginGuard(optional = true)` in
  `NavigationModule`, `SearchRepository.onPhone`, `SavedTracksViewModel`).
- Lyrics sources and saved lyrics, equaliser, sleep timer. The equaliser also shapes AirPlay, whose sound the
  phone decodes itself (`SpottyFlyCastEqualizer.kt`, fed by `AudioPlayer.android.kt`'s `setEqualizer`).
- Tailscale, for reaching HolyArrs from anywhere (`TAILSCALE_PLUGIN`, never in `BUILT_IN_PLUGINS`; hooks in
  `PluginScreen`, `PluginCard`, `DefaultAbilityPluginList`; `tailnet/`, `SpottyFlyTailnet.kt`, `AndroidSpottyFlyTailnet.kt`).
  `tailnet/build.sh` must be run before the Android app can be built. `HttpClientFactory.createProxied` and packed
  native libraries (`useLegacyPackaging`) are for it.
- Full backup and restore.
- Plugin checks (`SpottyFlyChecks.kt`, `SpottyFlyChecksSheet.kt`). Hook: an action in `LogViewerScreen`'s
  `logActions`. A change to their plugin interfaces needs the same change here.

- Status lights (`SpottyFlyHealth.kt`, `SpottyFlyHealthUi.kt`; the small test is `SpottyFlyChecks.test`). Fed by
  `SpottyFlySources.note`, `SpottyFlyCollection.read` and the checks. Hook: `SpottyFlyStatusCard` in
  `PluginInfoDialog`.

- Casting's own media notification (`SpottyFlyCastNotification.kt`), apart from the volume buttons' session.
- A joined song's length is written into its header (`Mp4Duration.kt`). Hooks: `SegmentJoiner`, `HlsWholeSong` and the
  cache hit in `StreamProxy`.
- Lyrics resume following after a hand scroll (`LyricsView.kt`, theirs, changed).
- Home keeps what it shows when fetching more fails or the scroll cancels it (`HomeScreenViewModel.loadMoreData`,
  theirs, changed).

## Must keep working

- A DJ with a downloaded voice falls back to the phone's voice if it is missing or fails.
- A song cast over AirPlay shows its full length, and its words follow past the first ten seconds.
- Repeat one repeats while casting.
- Sound goes to the car or headphones unless a listener picked another device: the phone's own speaker is never
  forced, nor picked again from a saved choice (`isForcedSpeaker` in `AudioOutputService`, theirs, changed).
- Updating keeps an included plugin's sign-in and whether it is switched off. Switching one off never leaves
  nothing able to play.

- A song heard with no connection is scrobbled once back online, with the time it was heard
  (`SpottyFlyListens`, which `ScrobbleManager` hands each listen to).
- Upgrading over the last build keeps theme, playlists, downloads and history.
- The app gets past its opening screen on many cold starts in a row.
- Streaming, skipping, radio.
- A station that names its song shows it; hearing one never scrobbles it.
- A book or episode is taken up where it was left, also after reopening the app, and the music after it plays at
  normal speed.
- An AirPlay song that can't be played leaves the one before playing, and the screen names that one.
- Play after an AirPlay, DLNA or Cast speaker has dropped out reconnects and carries on.
- A list page's play button pauses and resumes its own queue, also after a restart and while casting. Spotube's
  `CollectionPlaybackHelper` returns early for the queued list; ours resumes there (`resumeQueued`).
- With the Offline mode switch on, and in airplane mode: downloaded songs play, others are skipped, nothing hangs.
- Back up, uninstall, restore (synced playlists keep their link).
- A sync that can't read the service, or finds its playlist empty, removes nothing.
- Shairport Sync is sent the original AirPlay, not AirPlay 2 (it wants timing we don't send).
- A downloaded song starts at once when the phone is online but the server can't be reached.
- A download's source mark is the source that fetched it, or nothing: never a guess.
- A replacement that fails, or is cut short, leaves the old download playing.
- A conversion that fails, or is cut short, leaves the lossless file as it was. A lossy file is never converted.
- With HolyArrs set up but out of reach, songs start as fast as without it, and nothing is asked for just by playing.
- A saved log has no passwords and no server names.
- A release's page holds `spottyfly.apk` under that name: the updater looks for it there, without GitHub's API.
- With Tailscale joined, HolyArrs is asked directly first, and over Tailscale only when that fails.
- Plugins load: their definitions (`plugin_interfaces`) stay the same as Spotube's.
- Home's sections, their order, the rows moved or unticked and what was played are kept over an update and a backup.
- A plugin is only called inside `PluginService.use`, with no change of thread inside it (`withScope` goes outside).
  The other way about is a native crash.
