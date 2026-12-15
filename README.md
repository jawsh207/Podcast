# Podcast

An open-source podcast app for Android 16 and later, licensed under Apache 2.0.
It follows the shared look and motion of [Clock](https://github.com/jawsh207/Clock),
[Siphon](https://github.com/jawsh207/Siphon) and [Pluck](https://github.com/jawsh207/Pluck):
Material 3 Expressive, wallpaper colours, Google Sans Flex, a shared search pill with a settings
shortcut, grouped cards, a four-item short navigation bar, spring screen transitions, predictive
back and a player that shrinks into the mini player.

## Features

- **Home (Discovery)**: top podcasts and 16 browse topics, with one-tap subscribe buttons. Saved lists appear first while fresh data loads.
- **Search**: find shows by name, host or topic. Paste an RSS feed link to add it directly.
- **Subscriptions**: follow and unfollow shows, with a refresh button for all feeds.
- **Show pages**: show art, author, description, category and a full episode list.
- **Episodes**: continue listening where you stopped, plus the newest episodes from your shows.
- **Downloads**: download episodes for offline listening, watch progress, cancel or remove them.
- **Playback**: background playback with a media notification, a mini player, play/pause, a seek
  bar, skip back and forward, playback speed (1x to 2x), and mark played/unplayed. Drag Now
  playing down on its top bar or artwork to shrink it into the mini player's artwork; release
  early and it springs back.
- **Settings**: grouped rows with icons, choices in radio dialogs and a title that collapses into
  the top bar: light, dark or system theme; skip lengths; playback speed; play/stream button on
  episode cards; Wi-Fi-only downloads; refresh when the app opens; background updates (off, every
  6 hours, every 12 hours or every day).
- **Offline data**: saved discovery lists, show pages, subscriptions, episodes, progress and downloads survive restarts.

## Screens

| Home | Subscriptions | Episodes | Downloads |
| --- | --- | --- | --- |
| Top shows and topics | Followed shows | Continue listening and latest | Offline episodes and progress |

The search pill opens **Search**; the gear opens **Settings**. Tapping an episode opens **Now
playing** without starting playback. Now playing rises over the screen it came from; pull down on
its top bar or artwork, tap the down arrow, or use back to shrink it onto the mini player's
artwork. The mini player sits above the bottom bar on Home and at the bottom of every other
screen: artwork, title, show, play/pause and a thin progress line. Tapping the bar reopens Now
playing. Screens slide and fade on springs, and predictive back shrinks the screen being dragged.
Episodes have a download button by default; **Settings → Play button on episode cards** swaps it
for a play/stream button that starts playback and opens Now playing.

## Screenshots

Taken on an Android 16 emulator with live directory data.

| Home | Show | Now playing |
| --- | --- | --- |
| ![Home with top shows](docs/screenshots/home.png) | ![Show page and episode list](docs/screenshots/show.png) | ![Now playing screen](docs/screenshots/player.png) |

| Mini player | Downloads | Settings |
| --- | --- | --- |
| ![Episode list with mini player](docs/screenshots/mini-player.png) | ![Downloads tab](docs/screenshots/downloads.png) | ![Settings screen with grouped rows](docs/screenshots/settings.png) |

## Cached data and updates

Home lists and opened show pages are saved on the phone. The app shows saved data first, then
refreshes it. Feeds are merged by episode id: new episodes are added, updated episodes replace
older copies, and saved episodes that a feed no longer lists stay in the cache (up to 200 per show).

- **Refresh when app opens** (on by default): after the saved data appears, the app updates the
top shows and subscribed feeds.
- **Background updates** (off by default): schedules a periodic refresh with WorkManager when a
network is available. Choices are every 6 hours, every 12 hours or every day.

## How it gets podcasts

- Show search, top charts and feed lookup use Apple's public Podcasts directory endpoints
  (`itunes.apple.com` and `rss.marketingtools.apple.com`). No API key is needed.
- Episodes are read directly from each show's public RSS feed, including the iTunes namespace.
- No account, analytics or proprietary SDK is included.

## Requirements

- Android 16 (API 36) or later on the phone.
- JDK 17 or later for building. Android Studio or the command line works.

## Build

Debug APK:

```
./gradlew :app:assembleDebug
```

Release APK (R8-optimized; uses the debug key when no release key is configured):

```
./gradlew :app:assembleRelease
```

The APKs are in `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.
`compileSdk` is 37 because Material 3 Expressive 1.5 requires it; the app installs on Android 16.

### Release signing

Create `keystore.properties` in the project root. It is ignored by git.

```
storeFile=release-signing/podcast.jks
storePassword=your-store-password
keyAlias=podcast
keyPassword=your-key-password
```

Without this file the release build is signed with the debug key, so it still installs for testing.

## Permissions

| Permission | Why |
| --- | --- |
| Internet, network state | Load shows, feeds and episodes |
| Notifications | Playback controls and download alerts; asked on first start |
| Foreground service (media playback) | Keep audio playing when the app is in the background |
| Wake lock | Keep playback running with the screen off |

No storage permission is needed: downloads go in the app's own external files folder.

## Code map

- `data/PodcastApi.kt`, `DirectoryParser.kt`: directory search, top charts and lookup.
- `data/FeedParser.kt`: RSS and iTunes episode parsing, dates, durations and HTML cleanup.
- `data/CacheMerge.kt`: merges fresh feeds with saved episodes and show details.
- `data/PodcastStore.kt`: DataStore persistence for discovery lists, show pages, subscriptions, episodes, progress and settings.
- `data/PodcastRepository.kt`: caching, subscriptions, progress, and Android DownloadManager downloads.
- `work/BackgroundRefresh.kt`: WorkManager background refresh worker and scheduler.
- `playback/PlaybackService.kt`, `PlaybackController.kt`: Media3 ExoPlayer service and UI control.
- `ui/PodcastViewModel.kt`: app state and actions.
- `ui/theme/Theme.kt`, `ui/components/`: theme, search pill, bottom bar, shared cards, grouped list rows and the mini player with its artwork anchor.
- `ui/home`, `ui/subscriptions`, `ui/episodes`, `ui/downloads`: the four tabs.
- `ui/PodcastApp.kt`: back stack, spring screen transitions, predictive back and the player overlay.
- `ui/search`, `ui/show`, `ui/player`, `ui/settings`: the screens above the tabs; Now playing handles its shrink-into-mini drag and down-arrow animation.

## Tests

```
./gradlew :app:testDebugUnitTest
```

Unit tests cover RSS parsing, directory JSON parsing, duration/date parsing, HTML cleanup,
formatting and cache merging.

## Credits and license

Copyright 2026 Podcast contributors.

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
The theme, search pill, bottom bar, grouped-list shapes and settings patterns are adapted from
[Clock](https://github.com/jawsh207/Clock), Copyright 2026 jawsh207, Apache 2.0.
The shared layout, motion and shrink-to-mini interaction also follow
[Siphon](https://github.com/jawsh207/Siphon) and [Pluck](https://github.com/jawsh207/Pluck) as
design references. Those projects are licensed GPL-3.0; no source code from them is included here.
Google Sans Flex is included under the SIL Open Font License 1.1.
See **Settings → Licenses** in the app for the full texts.
