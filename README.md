# SoundCircle

An Android app that lets one phone share audio, music, video and photos with a group, and keeps everyone in sync. Each person listens on their own Bluetooth earphones.

## The problem it works around

Most phones can stream Bluetooth audio to **only one** headset at a time (A2DP is one-to-one). SoundCircle uses two ways around that:

| Path | How it works | Works on |
|---|---|---|
| **Wi-Fi relay** (main path) | The host phone streams to the listeners' phones over Wi-Fi or the host's hotspot. Each listener plays the stream on their own Bluetooth earphones. A shared clock keeps everyone together. | Any Android 10+ phone and any Bluetooth earphones |
| **Auracast / LE Audio broadcast** | The host phone broadcasts over Bluetooth LE Audio, and any number of LE Audio earbuds tune in directly, with no app on the listener side. | Android 13+ phones that support LE Audio broadcast, and LE Audio earbuds |

**Auracast limitation:** Android only lets system apps start an Auracast broadcast. The broadcast API is `@SystemApi`, so no store app can call it. SoundCircle checks whether the phone supports it (`BluetoothAdapter.isLeAudioBroadcastSourceSupported`) and shows when a broadcast is active. It also links to Bluetooth settings, where the user turns on **Audio sharing** (Pixel, Android 16) or **Auracast** (Samsung). After that, everything the host plays in SoundCircle goes to every tuned-in earbud. You can use both paths at once: Auracast earbuds listen to the host directly, and everyone else joins over Wi-Fi.

## What the host can share

| Source | How it's sent | Sync method |
|---|---|---|
| **Phone audio**: any app's sound (Spotify, YouTube, games) | Live 48 kHz stereo PCM captured with `AudioPlaybackCapture`. Android requires the screen-capture consent dialog for this, but no video is recorded. | Each 20 ms chunk is timestamped on the host clock. Listeners play it 300 ms later and drop or pad chunks to stay on time. |
| **Microphone**: tour guide, presenter | Live 48 kHz mono PCM | Same as above |
| **Music file** | The host serves the file over a small built-in HTTP server. Listeners stream it with ExoPlayer. | The host sends its play position once a second. Listeners correct drift by changing speed slightly (up to ±4%) or, for large gaps, by seeking. |
| **Video** | Same as music, with the picture shown on every phone | Same as music |
| **Photos** | The host picks several photos and steps through them. Each listener's screen follows. | Item change |

Some apps block audio capture (often DRM video apps). Their sound stays silent for listeners. This is an Android rule.

## Listener features
- Finds circles on the network automatically (mDNS / NSD), or joins with a code (`IP:port`)
- Volume control for each listener
- **Earphone delay** slider (−300 to +500 ms) to line up earbuds that are slower or faster than average
- Shows which output the phone is playing to (for example "Galaxy Buds2 Pro") and reports it to the host
- Reconnects automatically after Wi-Fi drops
- Keeps playing in the background (foreground service)

## Project layout

```
app/src/main/java/com/soundcircle/
├── net/            Wire protocol, clock sync, sync math, HTTP media server, mDNS discovery
│   ├── Protocol.kt         [type u8][len i32][payload] frames, JSON control + binary audio
│   ├── ClockSync.kt        NTP-style offset estimate (uses the lowest round-trip sample)
│   ├── Sync.kt             Pure drift-correction rules (unit-tested)
│   ├── MediaHttpServer.kt  Range-capable HTTP server for picked files
│   └── Discovery.kt        NSD advertise / browse
├── host/           HostSession (sockets, ExoPlayer, capture), HostService, PcmCapture
├── listener/       ListenerSession, LivePlayer (scheduled AudioTrack), ListenerService
├── bt/             AudioOutputs: active route, Bluetooth devices, Auracast support
└── ui/             Jetpack Compose screens: Home, Join, Host, Listener
```

### Protocol
Listeners connect to the host over TCP. Frame types:
- Listener → host: `HELLO`, `STATUS`, `PING`
- Host → listener: `WELCOME`, `PONG`, `AUDIO_FORMAT`, `AUDIO`, `MEDIA`, `BYE`

The host answers `PING` immediately on the reader thread, not from the audio queue, so the round-trip time measures the network and not a backlog. Each listener has a bounded send queue. If a listener's Wi-Fi is slow, its audio chunks are dropped instead of building up delay, and control messages always get through.

## Build

Requirements: JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk (~4 MB)
```

```bash
./gradlew testDebugUnitTest      # protocol, clock sync, drift logic, HTTP range serving
```

```bash
./gradlew lintDebug
```

The release build is signed with the local debug key so it can be installed for testing. Set up a real signing config before publishing.

## Try it
1. Install the APK on two or more Android phones (Android 10 or newer) on the same Wi-Fi. Or turn on a hotspot on the host phone and connect the others to it.
2. Pair each phone with its own Bluetooth earphones.
3. On the host phone: **Start a circle** → choose **Music file**, **Video**, **Photos**, **Phone audio** or **Microphone**.
4. On every other phone: **Join a circle** → tap the circle.

## Known limitations / next steps
- **Bandwidth:** live audio is uncompressed PCM, about 1.5 Mbit/s per listener (about 0.75 Mbit/s for the mic). That's fine on home Wi-Fi for roughly 10 listeners. The next step is Opus encoding (`MediaCodec`, Android 10+).
- **Live audio delay:** listeners hear live audio about 0.3 s after the host. The app being captured can't be delayed, so the host hears it first. Files and video are fully in sync, because every phone, including the host, plays to the same clock.
- **Bluetooth latency:** this varies between earbud models. The timestamp from `AudioTrack.getTimestamp` covers most of it on recent Android versions, and the Earphone delay slider handles the rest.
- **Security:** traffic is unencrypted and has no PIN, so anyone on the same network can join. Add a join PIN and TLS before using this on public networks.
- **iOS:** not included. iOS apps can't capture other apps' audio, so an iOS version could only be a listener.
