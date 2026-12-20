# ClearSight

A heads-up display for Even Realities G2 glasses that learns what matters to you.

ClearSight runs inside the Even app, so Conversate, Translate, Teleprompt, Navigate, Even AI and QuickList all keep working. It adds a home screen that ranks what deserves your eyes right now, holds the rest for a better moment, and gets sharper every time you open something or put it aside.

![Home screen on the lens](docs/lens-home.png)

## How it works

There are two parts, and both update themselves.

- **The phone app** (Android, this repo's `app/`) reads your notifications and calendar, decides what to show, learns from what you do, and keeps everything on the phone. It runs a small server on `127.0.0.1:8738` that only this phone can reach.
- **The glasses app** (`glasses/`) draws the screens on the G2. The phone app carries it inside and serves it, so a phone update also updates the glasses. The same build is packaged as an `.ehpk` for installing through Even Hub.

Every push to `main` builds both, runs the tests and publishes a release. The phone app checks for new releases and installs them when you tap Update.

## On the lens

| Screen | What it does | Controls |
| --- | --- | --- |
| Home | Time, your next calendar event, the top three things for you, how many are held, and the mode | Swipe to move, tap to open, hold to tune, double-tap to exit |
| Pop-up | Something new that clears the bar, with the reason it was shown | Tap: got it. Double-tap: hold. Hold: tune. No reaction in 20 s counts as ignored |
| Held | What waited, offered by itself when a meeting or a drive ends | Tap to open, hold to tune, double-tap to go back |
| Tune | More or less like this, always let through, can wait, only after 6 PM, never while driving, pin, never show | Tap to choose |

![A pop-up](docs/lens-popup.png)

## How it learns

- **What it watches:** what you open (on the glasses or by tapping the notification on the phone), what you put aside or swipe away, and what you ignore. Each item is described by its app, the person and its words, plus the mode you were in.
- **How it decides:** a small model gives each item a score. Calls, alarms and direct messages start higher; promotions start lower. Each mode has its own bar: Home 50%, Desk 55%, Workbench 60%, Meeting 80%. While driving, only your always list gets through.
- **How you steer it:** hold on anything on the lens, or use the phone app's Today list ("Should have shown" or "Could have waited"). Rules you set always win. When it spots a strong pattern, it offers it under What matters, and nothing becomes a rule until you keep it.

Modes: Auto uses your calendar (Meeting from five minutes before an event until it ends) and 8 to 5 on weekdays for Desk, Home otherwise. Pick Workbench or Driving by hand, on the phone or from the home screen's Mode row.

## Setting it up

1. Install the latest `ClearSight-v1.0.N.apk` from Releases on your Android phone. Later versions install from inside the app.
2. In the app's Setup tab, turn on Read notifications, Calendar and Pairing prompts.
3. In the Even app, turn on Developer Mode and tap Scan QR. Scan this code from a computer screen; it opens the glasses app from ClearSight on the same phone:

   ![QR code for http://127.0.0.1:8738/](docs/open-on-glasses-qr.png)

4. Your phone asks whether the glasses may connect. Tap Allow.

To install through Even Hub instead, upload the release's `.ehpk` in the Even Hub developer portal (Builds, Private builds) and install it from the Even app. It talks to the phone app the same way.

## Privacy

Everything stays on the phone: notifications, what ClearSight learned and your rules. The server listens on `127.0.0.1` only, refuses requests addressed to any other host name, and answers data requests only with the token you approved when pairing. Nothing is backed up to the cloud.

## Developing

```bash
# Glasses app
cd glasses
npm ci
npm test            # layout limits and the controller, against a stand-in phone
npm run build
npm run mock        # a stand-in phone app on 127.0.0.1:8738
npx evenhub-simulator http://127.0.0.1:8738/

# Phone app (needs the Android SDK)
gradle testDebugUnitTest lintDebug assembleRelease
```

The brain (`app/src/main/java/com/jondude/clearsight/brain/`) is plain Kotlin with unit tests in `app/src/test/`.
