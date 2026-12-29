# Podcast

An open-source podcast app for Android 16 and later, licensed under Apache 2.0.
It follows the shared look and motion of [Siphon](https://github.com/jawsh207/Siphon) and [Pluck](https://github.com/jawsh207/Pluck):
Material 3 Expressive, wallpaper colours, Google Sans Flex, a shared search pill with a settings
shortcut, grouped cards, a three-item short navigation bar, spring screen transitions, predictive
back and a player that shrinks into the mini player.

## Screenshots

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200" alt="Home"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200" alt="Now playing"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200" alt="A show">

<img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200" alt="Playback settings for a show"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="200" alt="Home in dark mode"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200" alt="Settings">

Taken on an emulator with made-up shows and original covers, by the Screenshots workflow. It puts new ones
on the `screenshots` branch, to be looked over before they're copied here.

## Features

- **Home**: carry on where you stopped, see new episodes and open the shows you follow. Until you
  follow something, it says there's nothing yet. Pull down to refresh.
- **Explore**: well-known shows, then rows for 16 topics, each with a full list.
- **Library**: downloads, recently played episodes and every show you follow.
- **Import and export**: bring your subscriptions over from another podcast app with an OPML file, or
  save yours as one, in Settings.
- **Search**: find shows by name or host, with past searches. Paste an RSS feed link to add it directly.
- **Episode pages**: notes, progress and buttons, without disturbing what's playing.
- **Show pages**: the newest episodes, and all the older ones when you ask for them.
- **Each show its own way**: under Playback on a show's page, give it its own speed and skip a set
  number of seconds of every episode's intro and outro.
- **Queue**: drag episodes into order. It's still there after the app or phone restarts, and a headset's
  play button picks it up again. The X on the mini player stops playback and clears it, with Undo.
- **Chapters**: from the show's feed or inside its MP3s. Tap one in the player to jump to it.
- **New-episode notifications**, if you turn them on.
- **Home-screen widget**: what's playing, with play and skip buttons.
- **Playback**: background playback, a sleep timer (minutes or end of episode), speed (1x
  to 2x), skipping silence, and skip lengths that also apply to the notification and headset buttons. Drag Now
  playing down to shrink it into the mini player, and the mini player up to open it.
- **Downloads**: offline listening, on Wi-Fi only if you like. New episodes can download by themselves,
  for every show or the ones you choose, and go away once they're played.
- **Podcast links**: opens `feed://` and `podcast://` links, and feed or show links shared from other apps.
- **Backup**: save your shows, progress, history, queue and settings to one file, and restore it on
  another phone. Keep the file to yourself if you follow private feeds: their links are in it.
- **Settings**: theme, skip lengths, speed, skip silence, refresh when the app opens, background updates (off,
  every 6 or 12 hours, or every day).

## Screens

| Home | Explore | Library |
| --- | --- | --- |
| Continue listening, your shows, new episodes | Well-known shows, then topics | Downloads, history, followed shows |

The search pill opens **Search**; the gear opens **Settings**. Tapping an episode opens its page;
its play button plays it, and its menu queues, downloads or marks it. The mini player sits at the
bottom of every screen except Settings.

## Where podcasts come from

- The directory is [Podcast Index](https://podcastindex.org), an open, independent index. Apple's
  and Google's directories are not used.
- **Nothing needs a key.** Search uses Podcast Index's keyless search.
- **The lists of well-known shows** on Explore are made by this project from open data. Once a week
  `charts.yml` takes the shows from Podcast Index's public database, orders them by how often
  people read their English Wikipedia articles in the last 30 days (found through Wikidata), and publishes the result
  on the `charts` branch. The app downloads that one file from GitHub. It shows what people are
  curious about, not how many listen, and only covers shows with an article.
- Each topic starts with its well-known shows and is filled up by searching for its name.
- Episodes are read directly from each show's own RSS feed. A feed that hasn't changed isn't
  downloaded again.
- No account, analytics or proprietary SDK is included.

## What's kept on the phone

The library is a set of small files in the app's private storage: one for progress, one per show
for its episodes (up to 200 each), and a few for the rest. Followed shows are kept, along with the
25 unfollowed ones opened most recently.

Android's backup includes the library and settings, but not downloaded audio.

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
The app id is `app.listen.podcast` (`app.listen.podcast.dev` for debug builds, which install beside it).
`compileSdk` is 37 because Material 3 Expressive 1.5 requires it; the app installs on Android 16.

### Release signing

To sign on your own computer, create `keystore.properties` in the project root. It is ignored by git.

```
storeFile=release-signing/podcast.jks
storePassword=your-store-password
keyAlias=podcast
keyPassword=your-key-password
```

Without this file the release build is signed with the debug key, so it still installs for testing.

## Releases

GitHub builds, checks and publishes them. It needs the signing key once, as repository secrets
(**Settings → Secrets and variables → Actions**):

| Secret | What it is |
| --- | --- |
| `KEYSTORE_BASE64` | The key file as text, from `base64 -w0 podcast.jks` |
| `KEYSTORE_PASSWORD` | The key file's password |
| `KEY_ALIAS` | The key's name inside the file, such as `podcast` |
| `KEY_PASSWORD` | Only if the key has a password of its own |

To make a key: `keytool -genkeypair -keystore podcast.jks -alias podcast -keyalg RSA -keysize 4096 -validity 10000`.
**Keep a copy of the file and its password somewhere safe.** Android only accepts updates signed with
the same key, so without it nobody can update the app.

To release a version, do one of these:

- Add its notes to `main` as `release-notes/vX.Y.Z.md`.
- With the notes in `release-notes/drafts/` or `release-notes/`, open **Actions → Build → Run
  workflow** and type the version.

The run tests the app, signs it, uses that APK on an emulator, and only then creates the tag and the
release page. If it fails, nothing is published; fix it and push, or run it again.

## Zapstore

`zapstore.yaml` is the listing for [Zapstore](https://zapstore.dev), the Nostr app store: the text, the
pictures above, and where releases come from (each GitHub release's signed APK and notes).

To publish, from a phone or computer:

1. Once: in a signer app that holds your Nostr key, such as Amber, make a bunker connection. Add its
   `bunker://` link as a repository secret named `SIGN_WITH`.
2. After each release: open **Actions → Zapstore publish → Run workflow**, type your `npub` and run it.
   Keep the signer open: approve the connection within three minutes, then each signature.

The first run also claims the app, which ties the release key to your Nostr key. A claim lasts about two
years. If a run says to run it again, nothing was sent: just start another. Tick **Test run** to check everything without sending anything.

## Permissions

| Permission | Why |
| --- | --- |
| Internet, network state | Load shows, feeds and episodes |
| Foreground service (media playback) | Keep audio playing when the app is in the background |
| Wake lock | Keep playback running with the screen off |
| Notifications | New episodes. Only asked for when you turn them on |

Android shows the playback and download notifications itself. No storage permission is needed:
downloads go in the app's own external files folder.

## Code map

- `data/PodcastApi.kt`, `DirectoryParser.kt`, `Topics.kt`: the Podcast Index directory and feed requests.
- `data/FeedParser.kt`: streaming RSS and Atom parsing, dates, durations and HTML cleanup.
- `data/OpmlParser.kt`, `OpmlWriter.kt`: subscription lists from and for other podcast apps.
- `data/Links.kt`: finds the feed behind a link from another app.
- `data/Backup.kt`: the backup file.
- `data/Chapters.kt`, `playback/AudioChapters.kt`: chapters from feeds and from audio files.
- `data/LibraryRules.kt`, `CacheMerge.kt`: how the library changes, as plain tested functions.
- `data/LibraryFiles.kt`, `StoreJson.kt`, `PodcastStore.kt`: saving the library and settings.
- `data/Downloads.kt`: offline episodes through Android's DownloadManager.
- `data/PodcastRepository.kt`: one entry point to all of the above.
- `work/`: background refresh of followed shows, and notifications about new episodes.
- `widget/`: the home-screen widget.
- `playback/`: the Media3 service (which also saves progress), the UI's connection to it, and the sleep timer.
- `ui/PodcastApp.kt`, `Navigation.kt`: tabs, back stack, transitions and the player overlay.
- `ui/PodcastViewModel.kt`: app state and actions.
- `ui/home`, `ui/explore`, `ui/library`: the three tabs and the lists behind them.
- `ui/show`, `ui/episode`, `ui/player`, `ui/search`, `ui/settings`: the screens above the tabs.
- `ui/components/`, `ui/theme/`: shared rows, cards, bars and the theme.

## Tests

```
./gradlew :app:testDebugUnitTest
```

Unit tests cover feed and directory parsing, links, dates, durations, formatting, and saving and
changing the library. GitHub Actions runs them and builds both variants on every push; the debug
APK is attached to each run.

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
