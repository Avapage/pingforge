# PingForge

[![Build APK](https://github.com/Avapage/pingforge/actions/workflows/build.yml/badge.svg)](https://github.com/Avapage/pingforge/actions/workflows/build.yml)
[![Release APK](https://github.com/Avapage/pingforge/actions/workflows/release.yml/badge.svg)](https://github.com/Avapage/pingforge/actions/workflows/release.yml)
[![Latest release](https://img.shields.io/github/v/release/Avapage/pingforge?style=flat-square&color=00E5A0)](https://github.com/Avapage/pingforge/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Avapage/pingforge/total?style=flat-square&color=00E5A0)](https://github.com/Avapage/pingforge/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg?style=flat-square)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android-3DDC84?style=flat-square&logo=android&logoColor=white)](#install)
[![Min SDK](https://img.shields.io/badge/Min%20SDK-29%20(Android%2010)-blue?style=flat-square)](#install)
[![Target SDK](https://img.shields.io/badge/Target%20SDK-36-blue?style=flat-square)](#build)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](#build)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](#build)
[![Stars](https://img.shields.io/github/stars/Avapage/pingforge?style=flat-square&color=FFC24B)](https://github.com/Avapage/pingforge/stargazers)
[![Forks](https://img.shields.io/github/forks/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge/network/members)
[![Issues](https://img.shields.io/github/issues/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge/issues)
[![Last commit](https://img.shields.io/github/last-commit/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge/commits/main)
[![Repo size](https://img.shields.io/github/repo-size/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge)
[![Code size](https://img.shields.io/github/languages/code-size/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge)
[![Top language](https://img.shields.io/github/languages/top/Avapage/pingforge?style=flat-square)](https://github.com/Avapage/pingforge)
[![PRs welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg?style=flat-square)](#build)
[![No ads](https://img.shields.io/badge/Ads-none-red?style=flat-square)](#the-honest-part)
[![No tracking](https://img.shields.io/badge/Tracking-none-red?style=flat-square)](PRIVACY.md)
[![Fake VPN](https://img.shields.io/badge/Fake%20VPN-none%2C%20DNS%20only-orange?style=flat-square)](#what-makes-it-different)

**The anti-booster.** Every "game booster" app on the Play Store promises to
lower your ping with a magic button, a fake VPN tunnel, and a progress bar
that says "Optimizing... 87%". PingForge does the opposite: it shows you
exactly why your ms is bad, proves which fix actually works on your line,
and never claims anything physics will not allow.

No ads. No accounts. No fake VPN. No "RAM cleaner". Open source, MIT.

## What makes it different

- **Boost: always on, live optimizing.** One tap plus the Android VPN
  approval, and PingForge actually intervenes: a DNS-only VPN intercepts
  DNS for every app (including hardcoded 8.8.8.8), forwards to the fastest
  resolver measured on your line, caches answers for 30 seconds, re-races
  resolvers every minute and on network changes, hot-swaps when a faster
  resolver wins three checks in a row, watchdog-falls-back if the current
  resolver dies, keeps the mobile radio awake with an adaptive heartbeat,
  turns on Do Not Disturb, and pauses background sync. Game traffic never
  enters the tunnel, so gameplay gets zero added ms. It restarts after
  reboot, works with Android's Always-on VPN setting, and every action is
  written to a live optimization feed. Before/after proof is shown in the
  app. Terms of Use and every approval are explicit: first-launch terms
  gate, approvals panel with live status, [TERMS.md](TERMS.md) and
  [PRIVACY.md](PRIVACY.md) in the repo.

- **Lag Autopsy.** Not generic tips. A ranked list of causes (pure distance,
  jitter storm, packet loss, bufferbloat, crowded 2.4 GHz, weak signal, VPN
  detour, battery saver throttling) each with the measured evidence and a
  confidence score. Steady 180 ms is geography. Swinging 40 to 300 ms is
  interference. The cure is different, so the diagnosis has to be.
- **Duel Mode.** Stop guessing Wi-Fi vs mobile data. Measure A, switch
  connection, measure B, same target, winner declared by score. Also works
  for 2.4 vs 5 GHz, VPN on vs off, peak hour vs late night, before vs after
  restarting the router. One variable per duel.
- **Black Box spike recorder.** Every spike over 150 ms and every lost
  packet, timestamped, while the live oscilloscope runs. Averages lie,
  spikes are what kill you in game.
- **Bufferbloat test.** Why your ping explodes when someone else in the
  house streams: latency idle vs while download and upload are saturated,
  with a grade and the actual delta in ms.
- **ISP Receipt.** One tap generates an evidence report (timestamps, avg,
  jitter, loss, spikes, bufferbloat, signal) you can copy or share straight
  to your ISP or landlord. Numbers, no feelings.
- **Genre readiness.** MOBA, FPS, battle royale, racing/fighting each get a
  READY / PLAYABLE / SUFFERING verdict from your real stats. The same
  connection can be fine for MLBB and unplayable for Valorant.
- **Play Window.** Your own session history learns which hour your
  connection is actually good, instead of trusting anyone's marketing.
- **Game Mode that is honest about what it does.** A foreground service
  holding a radio/NAT keepalive every 2 seconds so the mobile radio never
  sleeps mid-game (the wake-up penalty is real ms on the first packet of
  every burst), a wake lock, and live ping in your notification. The
  low-latency Wi-Fi lock is included with its real limit stated in the app:
  Android only honours it while PingForge itself is on screen.
- **DNS Race with honest framing.** Real UDP queries to 9 resolvers
  (Cloudflare, Google, Quad9, AdGuard, NextDNS, Control D, OpenDNS,
  CleanBrowsing, AliDNS), median of 3 rounds, winner applied as encrypted
  Private DNS with one tap. The app says plainly: DNS speed fixes lookups
  and stops ISP interception, it does not lower in-game ping.
- **Route trace.** Hop by hop, so you can see whether the jump is your
  router, your ISP, or the ocean.

Region targets (Jakarta, Singapore, Hong Kong, Tokyo, Mumbai, Sydney, US
West, EU Frankfurt) are measured with TCP 443 connect timing against cloud
region endpoints and labelled as region proxies, because those endpoints
may not answer ICMP. Nearest-edge targets use real ICMP ping.

## Install

Download the APK from the [latest release](../../releases) and install it.
Android may ask once for permission to install from this source. Requires
Android 10 (API 29) or newer.

Permissions, and why: internet and network state (the whole point), Wi-Fi
state (signal, band), wake lock and foreground service (Game Mode),
notifications (live ping), location (only so Android will reveal your Wi-Fi
name; deny it and everything else still works), battery optimization
exemption (optional, so Game Mode is not throttled).

## Build

```bash
./gradlew :app:testReleaseUnitTest :app:assembleRelease
```

Kotlin + Jetpack Compose, minSdk 29, targetSdk 36. CI builds and tests
every push; pushing a `v*` tag publishes a release APK. Release signing
uses CI secrets when present and falls back to debug signing on forks, so
anyone can build an installable APK.

## The honest part

No app can beat the speed of light. Jakarta to Singapore is roughly 15 to
25 ms of pure travel, Tokyo 60 to 80, US West 170+. If your ping is high
and steady, pick a closer region. If it spikes, PingForge will show you
where, and Duel Mode will prove which fix worked. That is the whole
product: measure, autopsy, fix, prove it.

## License

MIT. See [LICENSE](LICENSE).
