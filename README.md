# OBD Junkie

R34-style live engine gauges and OBD-II diagnostics for Android, as their own app. This is the gauge panel of
the MFD Theme car home screen, split out so it runs on its own, full screen, on any Android phone, tablet or
head unit (Android 7 or newer). It installs next to MFD Theme and keeps its own settings.

Kotlin + Jetpack Compose. After installing, it shows up as **OBD Junkie**. It uses the same package id as the
earlier OBD Gauges build, so installing it over OBD Gauges updates it in place and keeps your gauges, colors and adapter.

## Landscape and portrait
The app follows the device: turn it and the layout changes (Android's auto-rotate / rotation lock is respected).
- **Landscape (16:9 head units, tablets, phones on their side):** the original layout. Each gauge is one row:
  name, icon, bar, reading. The buttons run along the bottom with the status on the right.
- **Portrait (9:16 phones held upright):** each gauge becomes a tile: icon, name and a large reading on top,
  and the bar across the full screen width underneath. The status sits on its own line above the buttons,
  which fill two rows of thumb-sized keys.
- **Customize Gauges** shows each gauge with its icon, name, the range its bar covers (e.g. "0 to 8000 rpm") and
  the tick box. Landscape keeps the 2-column grid; portrait is one list, one gauge per row, and all 17 standard
  gauges fit without scrolling on a 20:9 phone.
- **OBD DIAG in portrait** shows a check engine banner (ON / OFF in large type, and how many stored, pending and
  permanent codes were found), each code as a card with its full meaning, and SCAN CODES / CLEAR CODES at the
  bottom where the thumb reaches.
- The layout picks itself from the shape of the window, so split screen and foldables work too.
- Readings that would be too wide for their cell (narrow screens, large font setting) shrink to fit.

Buttons along the bottom: **CONNECT / DISCONNECT**, CUSTOMIZE, OBD DIAG, **DIGIT. DASH** (landscape only), °C/°F and **COLOR**, which picks the
color scheme (BLUE, RED, RRT4, VIOLET, GREEN, ORANGE, PS1, same colors as the theme).

## Car recognition
When the app connects, it asks the car for its VIN (OBD mode 09, PID 02) and shows the car's name in the status
line (`HONDA S2000` instead of `CONNECTED`) and at the top of OBD DIAG, with the VIN.
- **Make** comes from the VIN's first three characters (world manufacturer code), from a built-in table: works
  offline for all common makes. A few models are known offline too (Honda S2000, Mazda 6).
- **Model** ("BMW 4 Series", "Mazda 6") comes from NHTSA's free online VIN decoder the first time the car is
  seen, then it's saved, so it also works without internet afterwards. It knows every car sold in the US; cars
  built only for Europe or Japan sometimes come back with just the make.
- **NAME** on OBD DIAG lets you name the car yourself. That's needed for cars that don't report a VIN (common
  before about 2005), and the name is then saved for that adapter. A name you give always wins.
- Trouble-code look-ups search with the car's name.

## Adapters
Any ELM327-compatible OBD-II adapter:
- **Classic Bluetooth** (pair in Android settings first, PIN 1234 or 0000): ELM327 clones, Vgate iCar 2,
  OBDLink MX+, Veepeak.
- **Bluetooth LE** (don't pair; tap *Scan* in the picker): vLinker BT4.0, Vgate iCar Pro BLE, OBDLink CX,
  Veepeak BLE. The serial channel is found automatically.
- **Wi-Fi**: Vgate iCar Wi-Fi, ELM327 Wi-Fi clones. Join the adapter's Wi-Fi in Android settings (stay connected
  when Android says there's no internet), then pick *Wi-Fi adapter* and confirm the address (usually
  192.168.0.10:35000). Remembered and auto-connected like a Bluetooth one.

## DIGIT. DASH (landscape only)
Full-screen replicas of real instrument clusters with live needles. The **DIGIT. DASH** button appears only in
landscape, and the dash keeps the screen in landscape while it's open. **BACK** (top right) returns to the gauge
rows. The dash you picked is remembered.

**CHOOSE** (top left) shows every dash full screen, one per page: **swipe left** for the next one. **SELECT**
(top right) switches to the dash on screen, **X** closes without changing anything. New dashes appear there
automatically.

Both dashes have a working **odometer** in their ODO window, in km, read from the car (PID 01 A6, every 5 seconds
while a dash is open). Only newer cars report it (roughly 2019 on); without it the window shows `------`.

### TRD Toyota Altezza RS200
| Dial | Reading (PID) | Scale |
|---|---|---|
| Speedometer (left) | Speed (01 0D), shown in mph | 0 to 180 mph |
| Rev counter (centre) | RPM (01 0C) | 0 to 10 000 rpm |
| Top small dial, oil can | Oil temperature (01 5C) | L = 50 °C, middle = 100 °C, H = 150 °C |
| Right small dial, voltmeter | Battery voltage (01 42) | 0 V bottom, 9 V at 9 o'clock, 18 V top |
| Bottom small dial, water | Coolant temperature (01 05) | C = 50 °C, middle = 90 °C, H = 130 °C (red above 120 °C) |
| Fuel gauge (right) | Fuel level (01 2F) | E = 0 %, F = 100 % |
| ODO | Odometer (01 A6) | km, lit over the LCD's six digit cells |

### NISMO Skyline R34 GTR
| Dial | Reading (PID) | Scale |
|---|---|---|
| Water temperature (left) | Coolant temperature (01 05) | C = 50 °C, normal mark = 90 °C, short mark = 110 °C, H = 120 °C |
| Rev counter | RPM (01 0C) | 0 to 11 000 rpm |
| Oil pressure (window under the rev counter) | none in standard OBD-II | 0 to 8 kg/cm², rests at 0 (see below) |
| Speedometer | Speed (01 0D) | 0 to 320 km/h |
| ODO (under the speedometer) | Odometer (01 A6) | km |
| Fuel gauge (right) | Fuel level (01 2F) | E, 1/4, 1/2, 3/4, F by the marks on the dial |

### HONDA S2000
A bar-graph cluster with no needles, shown as just its instruments (no housing, buttons or warning lights),
scaled up to fill the screen width. Everything starts switched off: the bar segments are very dark orange,
the speed display shows dim "888", and the warning lights are off. Whole segments light up with the readings.

| Part | Reading (PID) | Scale |
|---|---|---|
| Rev bar | RPM (01 0C) | one segment per 100 rpm: 80 orange to 8000, 10 red to 9000, the thin last one past 9000 |
| Speed | Speed (01 0D) | km/h, on the display's own 7-segment digits |
| Water temperature bar | Coolant temperature (01 05) | 20 segments: none at 50 °C, half at 90 °C (normal), all at 130 °C |
| Fuel bar | Fuel level (01 2F) | 37 segments, E to F |
| Odometer | Odometer (01 A6) | km; `------` if the car doesn't report it |
| TRIP A | from the speed readings | km driven while connected since the app started (0.0 to 999.9); demo shows 169.8 |
| Clock | the phone's clock | follows the phone's 12/24-hour setting |

- Standard OBD-II has no oil pressure reading. On the Altezza the oil-can dial shows oil temperature instead;
  on the R34 the dial is marked in kg/cm², so its needle rests at 0. Cars that don't report oil temperature leave
  the Altezza's needle at L.
- Needles glide to each reading with a little spring, like real gauges. While a dash is open, only its readings
  are asked from the car, so the needles update faster. With no connection they follow the demo.
- To add a dash: put the cluster picture without needles and a preview in `res/drawable-nodpi`, add it to
  `DigitalDash` in `DigitDash.kt`, list its needles (pivot, length, calibration) in `needlesOf` and its odometer
  window in `odometerOf`. Bar-graph dashes like the S2000 use lit-bar pictures and segment boundaries instead
  (`S2000Dash.kt`, with positions in the generated `S2000Data.kt`).

## Connecting, and demo mode
One button handles the connection, and the gauges never sit empty:
- **Not connected = demo.** Whenever the app isn't reading the car, the gauges play the demo animation and
  the status line starts with DEMO. The button says **CONNECT**.
- **CONNECT** leaves demo and connects to the OBD adapter you used last time. The first time (no adapter
  remembered yet) it opens the adapter list. **Long-press CONNECT** to pick a different adapter.
- While it connects, the button says **CONNECTING...** and the demo keeps playing. Tap it to cancel.
- Once the car answers, the demo stops, live readings appear and the button becomes **DISCONNECT**.
- **DISCONNECT** drops the link and goes back to demo. The app doesn't reconnect by itself until you tap
  CONNECT again or restart the app.
- If the link drops on its own (ignition off, adapter unplugged), the gauges go back to demo and the app
  keeps trying the adapter, as described under Auto-connect.

## Live gauges (OBD-II)
- Reads the car through a Bluetooth ELM327 OBD-II adapter. Both kinds work: classic Bluetooth adapters
  (pair them in Android settings with PIN 1234 or 0000) and Bluetooth LE adapters such as Vgate vLinker or
  iCar Pro BLE (don't pair these in settings; tap CONNECT, then "Scan for BLE adapter").
- Shows up to 6 linear bar gauges in the R34 GT-R style, picked from 17 readings (more with ADD MORE):

  | Gauge | PID | Range / note |
  |---|---|---|
  | VOLTAGE | 01 42 | Battery voltage, 9 to 16 V |
  | SPEED | 01 0D | 0 to 240 km/h |
  | RPM | 01 0C | 0 to 8000 |
  | OIL-TEMP | 01 5C | Many Mazda ECUs don't report it, so it may show --- |
  | W-TEMP | 01 05 | Coolant temperature |
  | ACCEL | 01 11 | Accelerator pedal, 0 to 100 % |
  | INT-TEMP | 01 0F | Intake air temperature |
  | COM-EVA | 01 2E | Commanded evaporative purge, 0 to 100 % (off by default) |
  | OXYGEN | 01 34 | Oxygen sensor 1 wide-range current in mA, bar from -2 to +2 (off by default) |
  | INT-PRESS | 01 0B | Intake manifold absolute pressure, 0 to 110 kPa (off by default) |
  | MAF AIR | 01 10 | Mass air flow, 0 to 160 g/s (off by default) |
  | FUEL-LVL | 01 2F | Fuel level, 0 to 100 % (off by default) |
  | TIMING | 01 0E | Ignition timing advance, -10 to 50 ° (off by default) |
  | LOAD | 01 04 | Calculated engine load, 0 to 100 % (off by default) |
  | BARO | 01 33 | Barometric pressure, 70 to 110 kPa (off by default) |
  | FUEL-TRIM | 01 06 | Short-term fuel trim bank 1, -25 to +25 % (off by default) |
  | CAT-TEMP | 01 3C | Catalyst temperature bank 1, 0 to 900 °C (off by default) |

- **ADD MORE** (next to BACK on Customize Gauges) asks the connected car which standard readings it supports and adds the ones the app knows but doesn't list yet (fuel trims, O2 sensor voltages, throttle and pedal positions, fuel rate, ambient temperature and more). They're saved, switched off, with names short enough to stay clear of the tick box.
- Customize Gauges shows 2 columns and 7 rows at a time in landscape, one column in portrait; with more gauges it scrolls, with a scrollbar on the right.

- **Auto-connect:** after you pick your adapter once with CONNECT, it's remembered. Every time the app starts, the head unit wakes up, or the connection drops, the gauges look for that adapter every 3 seconds and reconnect by themselves. If the head unit's OBD Bluetooth is off after sleep, the app turns it on itself, so you don't need to open the head unit's Bluetooth app first. If the adapter stops answering for 5 seconds (for example after the head unit slept), the app drops the dead link and reconnects. The status shows DEMO - TURNING BLUETOOTH ON, DEMO - CONNECTING, DEMO - WAITING FOR ADAPTER or CONNECTED, and the demo plays until the car answers. DISCONNECT stops it until the next start or the next CONNECT.
- **CUSTOMIZE** lets you choose which gauges are shown. Your choice is remembered, and at least one gauge always
  stays on.
- The last button switches between °C and °F.
- **Fast refresh:** RPM, speed and accelerator are read every round, in one request when the adapter allows it, and shown the moment they arrive. Temperatures and voltage change slowly, so they are read about once a second. The bars and numbers glide between readings.
- Add or change gauges in `Gauges.all` in `Obd.kt`. Any standard PID works.

## Make-specific readings
Besides the standard OBD-II readings every car answers, some makes report more through their own read requests
(service 22, asked from one control module). ADD MORE in CUSTOMIZE tries the ones known for the recognised make
and adds only those the car answers with a believable value. These are read-only requests; the app never
writes anything to the car. They need a CAN car (11-bit, most cars from about 2008, the Mazda 6 from 2002).

| Make | Reading | Module | Request | Notes |
|---|---|---|---|---|
| Mazda | ATF-TEMP (automatic gearbox fluid, °C) | 7E1 / 7E0 | 22 1E1C, 22 17B3 or 22 11BD | The address depends on the generation; the first that answers is kept |
| Mazda | TYRE 1 to TYRE 4 (bar) | 720 | 22 2A05 to 22 2A08 | Newer Mazdas with tyre pressure sensors in the wheels |

Customize shows the make in front of the range ("Mazda: 20 to 130 °C"). Honda (S2000 included) only answers
the standard readings through these adapters, so it has none yet.

## OBD diagnostics (trouble codes)
- **OBD DIAG** opens the diagnostic page. **BACK** returns to the gauges.
- **SCAN CODES** reads stored, pending and permanent trouble codes and whether the check engine light is on,
  and shows what each code means. Tap a code to look it up online.
- **CLEAR CODES** (it asks first) clears the codes and turns off the check engine light. Do this only with the
  engine off and the ignition on, and only after the fault is fixed.

## Build the APK on GitHub (no Android Studio needed)
1. Upload everything in this folder to a new GitHub repository, including the `.github` folder.
2. Open the **Actions** tab, pick **Build APK** and click **Run workflow**. It also runs on every push.
3. When it finishes, open the run and download the `OBDJunkie-debug-apk` artifact. Unzip it to get `OBDJunkie-debug.apk`.

You can also open the folder in Android Studio (Koala or newer) and run it from there.

## First-time setup
1. Install the APK and open **OBD Junkie**.
2. Tap CONNECT, allow Bluetooth (or location on Android 11 and older) and pick your OBD-II adapter.
   After that, CONNECT goes straight to it.

## App icon
A glowing gauge (amber scale, red line, crimson needle) over an OBD-II plug outline, on dark carbon. It's an
adaptive icon (`mipmap-anydpi-v26`, separate background and foreground layers), so launchers can crop it to their
own shape (circle, squircle, rounded square), with plain square and round versions for Android 7.

## Font
All text uses Utendo (`assets/fonts/app_font.ttf`, © LyonsType). Replace that file to change the font, or
delete it to use the system font.

## Files
- `Obd.kt` gauge list (`Gauges.all`, `Gauges.catalog`) and the ELM327 client
- `Transport.kt` classic Bluetooth and Bluetooth LE serial links
- `MfdViewModel.kt` connection, auto-connect, polling, demo, saved choices
- `MfdScreen.kt` gauge rows (landscape), gauge tiles (portrait) and buttons; `GaugeApp.kt` pages and the adapter / color pickers
- `CustomizeScreen.kt`, `DiagScreen.kt`, `Dtc.kt` Customize Gauges and trouble codes
- `DigitDash.kt` DIGIT. DASH: the dashes, their needles and calibration, CHOOSE; pictures in `res/drawable-nodpi`
- `Scheme.kt` color schemes
