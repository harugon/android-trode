<p align="center">
  <img src="docs/brand/hero.svg" width="100%" alt="Trode. Your day, in tracks. Footprints walk toward the upper right across a bright pink background">
</p>

# Trode

**English** | [日本語](README.ja.md)

**Your day, in tracks.**

An automatic location timeline for Android. Trode records where you go and where you stay, and turns each day into a map and a timeline. It's a Google Timeline alternative with no server to set up, and you can fix what it gets wrong.

**[Download the APK](https://github.com/harugon/android-trode/releases/latest)** · Android 15 or later · Google Play services required

<p align="center">
  <img src="docs/images/store-timeline-en.webp" width="19%" alt="Your day becomes a map. Routes and stops, turned into a timeline. Made-up data">
  <img src="docs/images/store-route-en.webp" width="19%" alt="See the whole trip. Distance and travel time, right on the map. Made-up data">
  <img src="docs/images/store-replay-en.webp" width="19%" alt="Drive that road again. Replay your trip from the driver’s view. Made-up data">
  <img src="docs/images/store-cinema-en.webp" width="19%" alt="Your trip, as a movie. Look back on it from above in Cinema mode. Made-up data">
  <img src="docs/images/store-municipalities-en.webp" width="19%" alt="Color in the towns you visit. Every place you stopped at or passed through. Made-up data">
</p>

<p align="center">
  <img src="docs/images/timeline-light-en.webp" width="260" alt="Timeline in the light theme, showing a made-up day">
  <img src="docs/images/timeline-dark-en.webp" width="260" alt="Timeline in the dark theme, showing a made-up day">
</p>

- **Records automatically**: Tells apart walking, running, cycling, car and train rides, flights and boat trips, and the places where you stay. On days when the country or time zone changes, entries show the country name and local time. When you confirm or correct a railway line or a place, Trode uses your answer the next time it chooses. Each travel mode has its own color and kind of track, such as shoe soles, line thickness and rails.
- **Easy to correct**: Change the travel mode, or the time, place and boundaries of a stay, at any time. Your corrections are kept even when a day is analyzed again.
- **Look back**: Replay a day, see daily, weekly, monthly and yearly stats and a year in review, and color in the countries you visited. For Japan, you can also color in municipalities and the railways you rode. Asking about your history in everyday words works only in Japanese.
- **Take your data with you**: Export to GPX, CSV or JSON, back up and restore, send data to your own server with [webhooks](docs/webhook.md) (in Japanese), and import your Google Maps Timeline.
- **Keep it to yourself**: You can have the app ask for your fingerprint, face or screen lock when it opens. This is off by default and doesn't encrypt your records.

<p align="center">
  <img src="docs/images/edit-menu-en.webp" width="260" alt="Edit stay: choose whether to fix the place, fix the time, or add a note or photos. A made-up day">
  <img src="docs/images/edit-time-en.webp" width="260" alt="Change time: check the new length and the sections before and after it before saving. A made-up day">
  <img src="docs/images/edit-join-en.webp" width="260" alt="Join stays: choose the section to join and the place to keep. A made-up day">
</p>

> Trode is under development. Data formats and screens may change.

Found a bug, or a trip it got wrong? [Open an issue](https://github.com/harugon/android-trode/issues). Issues are public, so please leave out places and times you don't want others to see.

## Privacy

Your locations, places and timeline are stored on your device and are not sent to the developer. There is no developer server.
The app does contact external services to show maps and look up addresses, and for features you turn on, such as venue search sources, webhooks and Dropbox.
The [privacy policy](docs/privacy-policy.en.md) lists everything that is sent, where it goes and when.

An app built from this repository as is contains **no** analytics or crash reporting. They are included only if you provide a destination under [Optional settings](#optional-settings), and even then nothing is sent until you agree.
The APKs on GitHub Releases do include them, and send nothing until you agree.

## Requirements

- Android 15 (API 35) or later
- Google Play services, used for location and activity recognition
- The app is in English and Japanese. Devices set to any other language show English, and you can change it under the app's language in your device settings. "Ask your history" is available only in Japanese

## Trip movie

**Trip movie**, at the top right of **Stats**, turns a year or any other period of travel into a video of lines growing across a map. It is separate from the one-day replay in the timeline.

1. It opens with a movie of this year, or of last year during January. You can also choose "This month", "7 days" or your own dates.
2. Choose an aspect ratio (1:1, 9:16 or 16:9), play it to check, then tap **Export MP4**. The video is saved to Movies/Trode on your device (1080 × 1080, 1080 × 1920 or 1920 × 1080, 30 fps, no audio). You can share it once it is saved.

You choose only the period and the aspect ratio. Everything else is automatic.

- **Camera**: Starts with the whole area, moves in to the current position, follows your travels, and pulls back out at the end. Because the video is meant to be shared, it never zooms in closer than about 150 km across the short side of the screen.
- **Pacing**: Spends more time on trips through places that are new to you, and fast-forwards repeated routes such as a commute. The length depends on the number of trips: 15, 30 or 60 seconds, plus a view of the whole area at each end.
- **Place name at the top left**: The country. In Japan, it shows the prefecture for periods longer than a month, and the municipality as well for shorter ones.
- **List at the end**: The countries you visited (prefectures in Japan) and how many times. Leaving your home prefecture and coming back counts as one journey, and a place counts once per journey however often you stop there. Stays shorter than 30 minutes, places you only passed through, and your home prefecture are not included.
- **What is hidden**: Lines within 500 m of your home and work, whether you saved them or the app estimated them, are not shown or counted in the distance. Gaps in the recording are not joined with a line.
- **Map**: Uses OpenFreeMap in a dark color scheme made for the video. If it can't be loaded, the movie is drawn with the border data built into the app.

Check the dates, place names and routes before you share a video.

## Custom maps

Go to **Settings → Map and display → Map style → Add custom map**, choose a type, and enter a name and the attribution. To try it out, choose **Style JSON** and tap **Use Trode Midnight template** for a dark blue map that uses OpenFreeMap tiles.

- **Mapbox Studio**: Just paste the style URL (`mapbox://styles/…`) from **Share** in Studio. The map is loaded from Mapbox each time with your own public token (`pk.`), which you set on the same screen. You don't need to enter a name or attribution. Draft URLs and styles based on Mapbox Standard can't be used. These maps can't be used for trip movies either.
- **Style JSON**: Paste MapLibre Style Spec v8 JSON, or enter an HTTPS URL that returns it directly. The URL is loaded once, when you save (up to 2 MiB, no redirects). Everything the style refers to must use an absolute HTTPS URL. The style can also set the colors and text of multiple layers.
- **XYZ** and **MVT**: Enter an HTTPS URL containing `{z}/{x}/{y}`, for 256 px image tiles (XYZ) or vector tiles (MVT). For MVT, specify one source layer to show.
- **PMTiles**: Copies a v3 file (PNG, JPEG, WebP or MVT) from your device into the app. For MVT, specify one source layer. The original file is not changed.

Place names and visit numbers are drawn over the map in a font that the style uses. With XYZ, MVT, PMTiles and styles that specify no font, only the markers are shown.

Choose a saved map separately for **App map** and **Trip movie**. Tap it again to go back to the built-in map. A custom map chosen for the app map takes priority over automatic dark mode. For trip movies, you can choose only maps for which you have confirmed that use in videos is allowed. Map services have different terms for video use, logos and attribution, so use only maps whose terms you can meet.

Saved styles and copied files are not included in backups or device-to-device transfer. Removing a map also deletes its copy in the app. Use URLs meant for public use, and don't include secret keys. The hosts shown in the app are those written directly in the style. Tile definitions and other files may refer to further providers.

## Build

You need JDK 17 and the Android SDK. No keys or tokens are required.

```bash
./gradlew :app:assembleDebug         # Debug build
./gradlew :app:testDebugUnitTest     # Unit tests (test names are in Japanese, so use a UTF-8 locale such as LANG=C.UTF-8)
```

### Optional settings

Set these in `local.properties`, which is not tracked by Git, or as environment variables. If you leave one out, that feature just doesn't appear in the app.

| `local.properties` | Environment variable | Used for |
|---|---|---|
| `dropbox.appKey` | `DROPBOX_APP_KEY` | Automatic backup to Dropbox (app key; the secret is not used) |
| `openplaces.api.key` | `OPEN_PLACES_API_KEY` | Venue search with Open Places |
| `support.email` | `TRODE_SUPPORT_EMAIL` | Address for problem reports |
| `update.baseUrl` | `TRODE_UPDATE_BASE_URL` | Updates from inside the app |
| Add `app/google-services.json` | | Analytics and crash reporting (Firebase; each only for people who agree) |

To use Mapbox maps, enter your own public token (`pk.`) in the app's settings.

### Signing a release build

Create your own signing key, and **never commit it to the repository**. Provide it with `release.storeFile`, `release.storePassword`, `release.keyAlias` and `release.keyPassword` in `local.properties`, or with the GitHub secrets listed in [release.yml](.github/workflows/release.yml). Without them, the APK is unsigned.
Each change merged into `main` publishes an APK signed with the same key to GitHub Releases. Builds made with an update URL can install new versions from inside the app. The steps are in [docs/release.md](docs/release.md) (in Japanese).

```bash
keytool -genkeypair -v -keystore ~/trode-release.jks -alias trode -keyalg RSA -keysize 4096 -validity 10000
```

If you lose the key, you can no longer update apps that are already installed. Keep copies in more than one place.

## Learn more

These documents are in Japanese.

| | |
|---|---|
| [docs/internals.md](docs/internals.md) | How recording, detection, storage and the screens work, and why |
| [docs/brand/](docs/brand/README.md) | Brand guide: name, logo, icon, colors and tracks, with the SVG files |
| [docs/ui-guidelines.md](docs/ui-guidelines.md) | Guidelines for colors, tracks, text and components |
| [docs/webhook.md](docs/webhook.md) | What webhooks send |
| [server/](server/README.md) | Sample server that receives webhooks and makes the data readable over MCP |
| [tools/](tools) | Tools for building the map, railway and venue data, and for viewing GPS recordings |

Built with Kotlin, Jetpack Compose (Material 3 Expressive), Hilt, Room, WorkManager, MapLibre Native, Jetpack Glance, the Activity Recognition API and ML Kit GenAI (Gemini Nano on the device).

## Data and software used

The data, fonts and images included in the app, with their sources and licenses, are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

Copyright 2026 harugon

Trode's source code is available under the [Apache License 2.0](LICENSE). The included data, fonts and images are under their own licenses ([THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)).
