# Dashie for Android — Changelog

What changed in each release of the Dashie Android app (family dashboard and Home Assistant kiosk), newest first. Dates are when the build first went out as a sideload download. Google Play and the Amazon Appstore can take a few days longer to get the same version.

## 1.1.12 — 2026-12-10

### Added
- Home Assistant: the tablet now reports its battery temperature, so the Dashie integration can show it as a sensor. This needs the Dashie integration 1.6.5 or later, then a Home Assistant restart.

### Fixed
- Cards that use the microphone, like SIP/intercom call cards, can use it again. Note that Android only lets a page use the microphone when Home Assistant is opened over https. (#22)
- The fullscreen button on cards like webrtc-camera, and on video controls, now works. (#26)
- Turning Periodic Refresh off now also stops the daily scheduled refresh. (#27)
- The Weather & Time screensaver no longer slowly uses up memory each time it turns on. (#23)
- When Music Assistant can't be reached, Dashie now retries less and less often instead of every 5 seconds. "Recently played" stops checking while the music player is off. (#24)
- The camera server now shows your tablet's real home network address. Before, some devices (such as ChromeOS-based displays) showed an address that didn't work.

## 1.1.11 — 2026-12-01

### Fixed
- Update notifications work again on tablets that have been running for a long time. Before, a device that had already seen one update could miss later ones.

## 1.1.10 — 2026-12-01

### Added
- Light/Dark Mode schedule: switch between light and dark automatically at set times. It's set up like Sleep / Wake, under Display > Screen Management.
- Change today's theme from the sidebar menu or from Settings > Theme. Holiday themes now have their own screen under Display.
- Add a birthday to a family member (Family > Edit member) so the birthday theme can greet them by name on their birthday.
- Animation Level now has a "Still" option for still pictures instead of moving animations. Handy on TVs.
- Sports: each team you follow has its own screen. You can show or hide its games on your calendar, remove it, and see final scores. There's also a new switch for the sports widget, and "Arrive early" can now be set per calendar for games and practices.
- Voice: a new "Simple Cloud" preset at the top of Voice & AI Setup.
- Home Assistant: a new per-tablet "Show HA Dashboard" setting.

### Fixed
- If the dashboard reloads while the screensaver is on, Dashie now checks it actually redrew. You no longer wake the tablet to a black screen. (#16)
- Photos: the widget picks up the photo the screensaver was showing. Back/forward in full screen follow the right order. Switching photo source from the widget menu no longer shows the old source's photos.
- The weather card and widget now show today's high/low, not tomorrow's. Tapping the top of the weather widget opens the weather page.

### Changed
- New launcher icons, and sidebar icons redrawn at one consistent line weight (new Weather icon).
- The "local folder" photo source has been removed. Any device still using it switches to the default source automatically.

## 1.1.9 — 2026-10-19

### Added
- Optional beep when the wake word is heard, so you know Dashie is listening without looking at the screen. Off by default. (#19)
- Voice: Gemini is now the default cloud voice. With the Dashie Home Assistant integration, voice can use your household's own Gemini key, and a small "Voice key error" notice appears if that key stops working.

### Fixed
- An automatic page refresh no longer brings back a sidebar you hid, and your saved zoom applies right away instead of after a second. (#21)
- Battery Optimization is no longer offered on TVs and other devices without a battery. (#21)
- Restart App no longer leaves you on the Android home screen on newer Android versions. (#11)
- Home Assistant discovery now finds new Home Assistant installs that use port 80.
- The Music Assistant address now finds an address that responds, and fixes itself if that address changes.
- "Brightness" wake mode is no longer offered on devices with no light or proximity sensor.
- Stability and reliability fixes, including a Control Center crash and memory that built up over long uptimes.

## 1.1.8 — 2026-10-09

### Added
- New holiday themes in the theme picker: Thanksgiving, Hanukkah, New Year, Valentine's Day, St. Patrick's Day, and Birthday colors.
- Updated Halloween and Christmas themes. Their animations now move over the clock, weather and photo cards too.
- Home Assistant: Bluetooth for HA. The tablet can pick up nearby Bluetooth devices and sensors and pass them to Home Assistant through the Dashie integration. It has its own settings page and a "Connections & Battery" card in Control Center.
- Voice wake: the screen can wake up when someone speaks nearby (based on sound level). It also dismisses a running screensaver.
- New Header Text setting: Event & holiday, Family name only, or your own custom text.
- New Advanced > Permissions page that shows every permission Dashie uses, each with a one-tap fix.

### Fixed
- The screen now stays on while a camera feed is showing, and a dimmed screen wakes when a camera pop-up appears. (#17)
- The Home Assistant header and sidebar stay hidden after Home Assistant redraws the page. (#9)
- "Hey Dashie" keeps listening after an Android 14 tablet goes idle. If the microphone isn't allowed, Control Center now shows it in red with a tap to fix.
- Dashie Cloud photos are now kept on the tablet instead of being downloaded again on every pass.

### Changed
- On a Home Assistant tablet, Account now says no Dashie account is needed for Home Assistant. You can still start a free trial from Account > Dashie Plan.

## 1.1.7 — 2026-10-01

### Added
- Video Format setting for camera feeds (Auto, RTSP or MJPEG). Turning camera audio on or off no longer changes how the video streams.
- The first time you follow a sports team, Dashie offers to turn on game-day themes.

### Fixed
- Voice: when you ask Home Assistant a question like "is the office light on?", Dashie now says Home Assistant's answer.
- The Home Assistant header stays hidden on newer Home Assistant versions, even after the page redraws.
- The Dashie sidebar no longer disappears until a force close.
- Kiosk mode now loads on devices with older Android WebView versions.
- The forecast card shows solid, not see-through, on the dim screensaver.
- "Preview a sports team" on the Theme page works again.

### Changed
- Faster startup: Dashie no longer downloads the whole dashboard again on every launch.
- Forecast Card Style moved to Screensaver settings and now works in every screensaver mode. The Theme page is reorganized, with the family theme picker at the top.
- Better default text size and calendar hours for each device type. The Sidebar Icon Size setting was removed.

## 1.1.6 — 2026-09-25

### Fixed
- Home Assistant: the left sidebar hides correctly again on Home Assistant 2026.6 and newer.
- Home Assistant: taps in the Home Assistant sidebar work on newer Home Assistant versions, and quick taps on tabs are no longer ignored.
- Mouse clicks on the Dashie sidebar no longer also click Home Assistant underneath (for example on a Fire TV with a mouse).
- Switching from the widget view to kiosk mode no longer leaves weather and photo cards on screen.
- Voice timers ("set a 2-minute timer") now start in both full and kiosk/Home Assistant mode.
- Tapping Family Home Address no longer crashes the app.
- The local API's "set start URL" command now actually changes the start URL.

### Changed
- Voice: the Hybrid voice setup can use Home Assistant for speech-to-text and text-to-speech.
