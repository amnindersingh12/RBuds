# RBuds

An unofficial Android app for ROSESELSA Ceramics Ultra earbuds: battery, volume, noise control, equaliser, find,
a home screen widget, a Quick Settings tile, low battery alerts and a battery pop-up.

It has no internet access and no background service. With the app closed it only wakes when Android says that
the earbuds connected, disconnected or changed charge, and only if a widget, alert or the pop-up is on.

Tested with simulated earbuds on simulated Android 10, 15 and 17. **Not yet confirmed on real earbuds.**

| Listen | Sound | Device | Light, in your phone's colours |
|---|---|---|---|
| <img src="docs/listen.png" width="200" alt="Listen tab: battery, volume and noise control"> | <img src="docs/sound.png" width="200" alt="Sound tab: a ten-band equaliser you drag"> | <img src="docs/device.png" width="200" alt="Device tab: theme, find my earbuds, alerts"> | <img src="docs/light.png" width="200" alt="Listen tab in the light theme"> |

The home screen widget:

<img src="docs/widget.png" width="360" alt="Widget with left, right and case battery and a noise control button">

These pictures come from the simulated tests.

Not made, approved or supported by ROSESELSA. ROSESELSA, ROSE Technics, ROSELINK and Ceramics Ultra belong
to their owners and are named here only to say what the app works with. Use it at your own risk.

## Build

You need a JDK and the Android SDK. There are no other libraries.

    BT=$ANDROID_HOME/build-tools/35.0.1 JAR=$ANDROID_HOME/platforms/android-35/android.jar ./build.sh

That leaves an unsigned app. To install it, make your own key once, outside this folder:

    keytool -genkeypair -keystore ~/my-app-key.keystore -alias app -keyalg RSA -keysize 2048 -validity 10000

Then build with `KEY` set to that file and `KEY_PASS` to its password. Never commit a key.

## Where things are

| File | What it does |
|---|---|
| `Proto` | message format |
| `Link` | the connection, one job at a time |
| `Buds` | last known state, alerts, pop-up |
| `MainActivity` | the three tabs |
| `Look` | colours: AMOLED, Phone, Pink |
| `BudView`, `EqView`, `Seg` | custom drawing |
| `NoiseTile`, `BudsWidget`, `BudsReceiver` | everything outside the app |

`test/ProtoTest` runs in every build. `test/simulated` holds Robolectric 4.18 tests, run by hand.

## Licence

Copyright (C) 2026 the contributors to this project.

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General
Public License as published by the Free Software Foundation, either version 3 of the License, or (at your
option) any later version. It comes with no warranty. See [LICENSE](LICENSE).

Facts about the earbuds' messages come from two MIT-licensed projects, credited in
[THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES).
