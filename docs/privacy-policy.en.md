# Privacy Policy

Last updated: January 2, 2027 ([日本語](privacy-policy.md))

This is the same text as in the app (Settings → Privacy → Privacy policy).

## About this app

Trode ("this app") automatically records the places you visit and your trips, and turns them into a daily timeline. It has no ads. Usage information is sent only if you agreed on the first screen (see "What is sent out" below). The operator doesn't create accounts for you or collect your locations or timeline.

## What is saved on your device

- Locations (latitude, longitude, accuracy, speed, altitude, the number and signal strength of satellites used, etc.) and movement such as walking or riding (physical activity)
- Stays, trips and places created from them (names, addresses, venue names, estimates of home and work)
- Your edits (stays, travel modes, place names, edit history)
- Notes and tags for visits, trips, days and places (included in backups; not included in outside connections, exports or problem reports)
- Marks for what you checked (stays, trips and candidates you marked "correct", "none of the current candidates" or "put off for now", and days you checked all at once. "Correct" and "none of the current candidates" are used on your device to choose places from then on. They are kept with the kind, time range, place and travel mode. Included in backups, not in outside connections or exports)
- Checks of the railways you rode (your answers "this line is correct", "not this line" and "not by rail". Used on your device to choose lines from then on. The lines you rode are found on your device with railway data included in the app and aren't sent out)
- That you read the explanation of "Ask your history" (your questions aren't saved and disappear when you close the screen)
- Stays, trips and routes from an imported Google Timeline (only if you import one. The file is read on your device and isn't kept. You can delete everything imported in Settings → Backup and data → "Import timeline")
- Edits to photo assignments when showing photos is on (the photos themselves aren't copied)
- Values from this device's step sensor (only while recording. To show steps in trip details and to help detect travel modes and stays. Steps from connected watches, pedometers or health apps aren't read)
- Values from this device's air pressure sensor (only while recording. To check changes in height and tell apart, for example, a shop upstairs and waiting downstairs)
- The times this device was connected to a car with Android Auto (only while recording. To tell that a trip was by car. Which car it was isn't known or kept. Not included in outside connections or exports). While connected, the kind of power supply, the device's thermal level and the battery temperature are also checked to decide whether to measure location frequently, and the values at each change are kept in the diagnostic information
- The identifiers, signal strength and frequency of Wi-Fi access points seen during stays, and the identifier, frequency, connection time and disconnection time of the Wi-Fi you were connected to (you can turn this off in settings. To tell apart shops in the same building, to avoid splitting stays because of location errors, and to use disconnection as a sign of leaving. Names (SSIDs) aren't kept. You can delete them in Settings → Recording and sensors. Not included in backups or device transfer)
- Diagnostic information (recording start and stop, device startup, reasons the app closed, battery level, battery-related state (Battery Saver, app restrictions by the system, sleep), crash logs)
- FSQ OS Places data added in Settings → Region data (venue names and coordinates published by Foursquare. Used to find venue names on your device; the coordinates searched aren't sent out. Not included in backups)
- Your answer about sharing usage information and, if you agreed, an ID for measurement and usage information not yet sent (not included in backups or device transfer). Announcements and settings received from Firebase while you agree (not included in backups, but may be included in device transfer)
- Webhook sending history (time, kind and result of the last 10. Deleted when you change the destination URL)

These are saved only on your device and aren't sent out, except for "What is sent out" below.

## What is sent out

- Custom maps: saving a style URL requests the style from that server. Viewing a custom map requests resources such as tiles for the displayed area and fonts from its providers and any referenced servers. Imported local PMTiles files stay on the device. Mapbox Studio maps are loaded from Mapbox with the access token you set, when you add them and each time they are shown.
- Unless you select a custom map, trip movies request map tiles from OpenFreeMap for the areas shown (no closer than about 150 km across). Routes and videos are processed on your device.
- Showing maps: the map of the area shown is loaded from the Geospatial Information Authority of Japan (OpenFreeMap if you started using the app outside Japan, or if the map includes places or routes outside Japan), or from OpenFreeMap or Mapbox if you chose them in settings (the access token you set is also sent to Mapbox)
- Addresses: addresses of places you stayed are looked up with Android's geocoder (a Google service). For places that were only imported, addresses are looked up only when you tap "Look up address" on the import screen or in the place details
- Getting location and physical activity: uses location and activity recognition in Google Play services
- Where OpenStreetMap (Overpass API) requests are sent: normally to the public server of FOSSGIS (Germany). Only when it can't be used, for example because it is busy, they are sent to backup public servers of the same kind (Private.coffee in Austria and OSMF Japan in Japan)
- Region data (only when you choose to download it): data for the country or region you chose is received from GitHub or Google Play, depending on where you got the app. Your location and records aren't sent
- Venue names (only if you read the explanation, agreed, and changed the search source to the OpenPOI API or OpenStreetMap, or turned on "Use OpenStreetMap in countries without data"): the coordinates of places you stayed are sent to the chosen OpenPOI API or OpenStreetMap (Overpass API) to find the names of nearby shops and stations. The default, FSQ OS Places, searches on your device and doesn't send coordinates (the country of a place is also found on your device with border data included in the app). Coordinates of places that look like your home and places where you spend long nights aren't sent
- Train or car, and routes taken (only if turned on in settings; off by default): for "Car/Train" trips on days you open, points chosen about every 150 m along the route are sent to OpenStreetMap (Overpass API) to find nearby railways and roads. Points within 400 m of the start and end of a trip, and times, aren't sent. Points that were sent can't be taken back. Fitting a train route to the railway is done on your device with the railway shapes received, and nothing more is sent for it. Trips between the same places are estimated on your device from your edits and earlier results, and sections with enough evidence that were checked recently aren't sent
- Venue candidates: in "Nearby venues" on the place editing screen, the coordinates of that place and the range you chose are sent to the OpenPOI API, Wikipedia or OpenStreetMap (Overpass API) that you select on the screen (FSQ OS Places searches on your device and sends nothing). For places with an automatic venue name they are sent when you open the screen, and otherwise only when you tap "Find nearby venues". Before sending for the first time, you are asked to agree for each search source
- Ask your history (only if you tapped "OK" in the explanation shown the first time; available in Japanese): usage statistics such as device model, app, processing time and amount of text are sent to Google (ML Kit). Your question, and place names and types when no matching place is found, are read by Gemini Nano on your device; questions, records and answers aren't sent. If Gemini Nano isn't on your device, it is received from Google when you tap "Download"
- Searching venue names yourself: only when you tap search in "Search with Open Places" on the place editing screen (the first time, after you agree), the center coordinates of that place and the category you chose are sent to the Open Places API
- Images of places: Wikidata IDs of well-known venues and chain brands are sent to Wikidata and Wikimedia Commons to load photos and logos. On the Places tab, names of Japanese municipalities you visited (for example, 岐阜市) are sent to Japanese Wikipedia to load their images (no coordinates are sent in either case)
- Outside connections (only if you set them up): the daily timeline, list of places and recording status are sent to the destination you specified (Webhook). Places that were only imported are included only when you tap "Send past records"
- Automatic backup to Dropbox (only if connected): the items you chose (full backup, daily timeline JSON) are sent to the app's own folder in your Dropbox
- Automatic updates (only in builds made with an update source): when checking for and downloading updates, the requests go to the update server (with your access token only if you entered one). The app version, device information, locations, places and timeline aren't sent
- Problem reports (only when you create and send one): records of the period you chose (a DB including locations, places, edits, marks for what you checked, checks of railways and times connected to Android Auto, the timeline JSON, the reasons for stay results, similarity values of Wi-Fi during stays, and the number of connections and disconnections; access point identifiers aren't included), detection and display settings, device and recording status, crash logs and app logs, as selected by you, are put into one zip and sent by the email or other app you choose. The app never sends it by itself
- Usage information (only if you agreed on the first screen): the screens you open and the kinds and results of features you use, how far you got in the setup guide, ranges of the length of recording gaps, trips edited and stays without names, the kinds of reasons for gaps, the kind of travel mode before an edit, the speed of startup and screens, the speed and success of requests to the public services used for venue names and images (up to the host name), CPU and memory use, app launches and time used, app version, device model, OS version, language, approximate region (estimated by Google from the IP address), and a random ID used only by this app are sent to Firebase (Google Analytics, Performance Monitoring, etc.). While you agree, announcements from the developer and settings that reduce problems (such as pausing requests to outside services) are received from Firebase. Locations, place names, addresses, the timeline, search words, questions and notes aren't sent, and nothing is used for ads. Nothing is sent before you answer or after you decline. You can stop at any time in Settings → Privacy → "Share usage information", and stopping deletes unsent information and the measurement ID from your device (what was already sent isn't deleted)
- Crash reports (only if you agreed): when the app crashes or stops responding, the details of the error, the battery-related state at the time (Battery Saver, app restrictions by the system, sleep), app version, device model, OS version and a random ID used only by this app are sent to Firebase Crashlytics (Google). If you also agreed to share usage information, the screens opened and the kinds of features used just before are added. Locations, places and the timeline aren't sent, and any coordinates, URLs and tokens in the error text are removed before sending
- Diagnosis of recording gaps (only if you agreed to this in addition to crash reports): when recording is interrupted for 30 minutes or more (except when recording is off or the app was updated), the reason, the length, the battery-related state at the start, and the recording events around it with their times (recording start and stop, device startup, reasons the app closed, settings that stop recording, Battery Saver and sleep changes) are sent to Firebase Crashlytics (Google). For crashes, the recording events just before are added too. Locations, places and the timeline aren't sent, nor are gaps from before you agreed

## How permissions are used

- Location (including "Allow all the time"): for recording. While recording is on, location is collected even when the app is closed or not in use. "Allow all the time" is needed to resume recording after the device restarts
- Physical activity: to detect walking, riding and so on, and to read this device's step sensor
- Reading Wi-Fi status and scanning (you can turn this off in settings): to record access points seen during stays and changes in the connected Wi-Fi, used to choose places and detect leaving
- Notifications: to show that recording is on and to tell you when it may be interrupted
- Photos (only if turned on in settings): to place photos on the timeline by the time they were taken. The location in photos isn't read
- Biometrics (only if you turn on "Lock the app"): to check that it's you when the app opens. Your device does the check, and your fingerprint and face data never reach this app
- Installing apps (only if you use automatic updates): to install new versions of this app. No other apps are installed

## Backup

Files created with "Backup and restore" contain your records and settings (not Webhook destinations and secrets or the Mapbox token). They aren't encrypted. You choose where they are saved, and this app never sends them anywhere by itself. If you connect to Dropbox, they are sent only to the app's own folder in your Dropbox (Apps/Trode); other files aren't seen. Dropbox authorization is kept only on your device. Nothing is included in Android's cloud backup. When you move to a new device with device-to-device transfer, your records and settings are moved (not Webhook destinations and secrets, the Mapbox token, Dropbox authorization, the automatic backup location, Wi-Fi records, the app lock setting, or your consent to share usage information and crash reports).

## Delete

You can delete records by place (place details) or all at once (Settings → Backup and data → Delete data → "Delete all records on this device"). Uninstalling the app deletes all records on your device. Data already sent to outside connections or Dropbox isn't deleted there (you can delete files in Dropbox yourself).

## Contact

Report problems or ask questions in the Issues of the repository (GitHub) where this app is published.

## Changes

When this policy changes, this text is updated in the app and the repository. Last updated: January 2, 2027
