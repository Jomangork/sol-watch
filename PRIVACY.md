# Privacy

Sol Watch runs entirely on your phone.

* **Your game key** is stored on your phone, encrypted, in the app's private storage. It is sent only to the game's API
  (solthegame.com) as a read-only request header. It is never sent to the developers or to any other server.
* **What the app reads** from the game: your own company's data (alerts, calendar, industry, research and so on), as far as your
  key allows. The app only makes read (GET) requests.
* **What the app stores** on your phone: your settings, a history of alerts, plan settings, your saved emblems and your logo's custom colours. Nothing is uploaded. The
  backup file you can export includes the emblems and colours; it never contains your key.
* **The map** runs in a web view inside the app. It is given the map data only, never your key; the page ships inside the app. The map and Intel read the game's API with your key like the rest of the app; they use nothing else.
* **Update check:** the app asks this project's GitHub page whether a newer release exists, at most twice a day. You can turn this
  off in Settings. No personal data is sent beyond what any web request carries (your network address).
* **No analytics, no ads, no accounts.**

Uninstalling the app removes everything it stored.
