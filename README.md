# Sol Watch

An unofficial Android companion for the browser game **Sol** (solthegame.com). It watches your own company through the game's
documented, read-only API and tells you what needs attention: alerts, a calendar of what is coming up, a history of past alerts,
a plan checker and kit planner for new colonies, an Intel page on other companies and fleets, a live map, and an emblem builder
for drawing game emblems.

* It only **reads** your own data, using an API key you create in the game (Settings, Account, API keys). It never plays for you
  and never takes an action in the game.
* The key stays on your phone. Nothing is sent anywhere except to the game's API, plus a check of this project's GitHub page for
  updates (you can turn that off in Settings). See [PRIVACY.md](PRIVACY.md).
* The **map** is a web page shown inside the app. It never sees your key: the app fetches the map data itself and passes the page
  only that data. The map needs your key and an internet connection, and starts live every time.
* **Emblems** you draw or save, and the logo's own custom colours, stay on your phone and go into the backup file you can export
  from Settings. Colours other than Classic are for your company logo only.
* It keeps within the game's rate limit. It is not made, endorsed or supported by the game's team.

Current version: **0.6.0**. Android 7.0 (API 24) or newer.

## Install

Download the APK from the project's Releases page and open it on your phone (Android will ask you to allow installs from your
browser or file manager). Then open Settings in the app and paste your API key.

## Build it yourself

You need Android Studio (its bundled JDK is enough). From this folder:

    ./gradlew :app:testDebugUnitTest      # run the tests
    ./gradlew :app:assembleDebug          # build a debug APK

A release build is signed with your own keystore: create `keystore.properties` (it is git-ignored) with `storeFile`, `storePassword`,
`keyAlias` and `keyPassword`, then run `./gradlew :app:assembleRelease`.

## Feedback

Bugs and ideas are welcome: open an issue on this page, or message **Joman-Nomos Conglomerate** in the game.

## Notes

* The plan checker works out power draw, crew and similar figures from the game's published rules. They are estimates, not figures
  the game gives, and the app says so. Check them in the game before you build.
* Game data and names belong to the game and its players.

Licence: MIT, see [LICENSE](LICENSE).
