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

## Fix high ping and lag on Android games

**PingForge is a free, open-source Android gaming network optimizer** for
people with really bad ms: how to reduce ping in mobile games, fix ping
spikes, lower jitter and packet loss, find the fastest DNS for gaming, and
test bufferbloat, all measured on your own connection. Cara menurunkan
ping game Android dan mengatasi ping tinggi Mobile Legends tanpa root,
dengan bukti pengukuran, bukan janji aplikasi penurun ping biasa.

**[Download the latest APK](https://github.com/Avapage/pingforge/releases/latest)**
· [Website](https://avapage.github.io/pingforge/)
· [Terms of Use](TERMS.md) · [Privacy](PRIVACY.md)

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

## v1.2: upgrades that actually drop spikes

- **Match Firewall.** Opt-in match mode: your game (Mobile Legends, PUBG
  Mobile, Free Fire, COD Mobile, Honor of Kings, Wild Rift and regional
  variants) bypasses the tunnel completely at zero added ms, while every
  other app's IPv4 background traffic is paused and counted, killing
  self-inflicted bufferbloat from updates and cloud backups mid-match.
  Honest trades are stated in the app: push notifications wait, IPv6
  background traffic is not paused, the game bypasses DNS optimization in
  this mode, and captive-portal Wi-Fi suspends the firewall automatically.
- **Edge Race.** Resolvers raced by lookup time plus latency to the edge
  IP they actually hand back, because EDNS Client Subnet can route a
  Jakarta player to Singapore or Tokyo depending on resolver.
- **Serve-stale DNS cache, hedged queries, DoT fallback.** Expired
  answers served instantly while refreshing in background; a parallel
  query fires if the active resolver is silent for 25 ms; DNS-over-TLS
  fallback when carriers block or intercept UDP 53. Optional AAAA
  suppression for networks with broken IPv6 peering.
- **Adaptive keepalive probing.** The heartbeat probes for the longest
  interval that keeps the radio awake, skips when real traffic already
  moved, and pauses with the screen off.
- **UDP/STUN game-packet probe.** Real UDP jitter and burst loss, the way
  MOBA and FPS netcode feels it, not just TCP 443.
- **Wi-Fi channel advisor, band-flap detection, pre-match check.** Exact
  least-crowded 2.4 GHz channel from a live scan, Black Box alerts when
  your phone bounces between bands, and a READY or WAIT verdict before
  you queue ranked.

- **Automatic updates.** The app checks GitHub Releases on launch and
  downloads new versions in the background, then asks for the one install
  tap Android mandates for sideloaded apps. Toggle and manual check live
  in the Boost tab.

## PingForge vs typical game booster apps

| Feature | Typical booster | PingForge |
| --- | --- | --- |
| How it claims to work | Magic optimize button, fake progress bar | Measured diagnosis plus a real DNS intervention, every action logged |
| VPN | Routes all traffic through a distant server, adds ms | DNS only, game traffic never enters the tunnel |
| Ads and tracking | Ads, accounts, analytics | None. Open source, MIT |
| Proof | Before/after numbers it invents | Before/after proof, Black Box spikes, ISP Receipt |
| Always-on optimization | One tap, then nothing | Re-races and hot-swaps resolvers every minute, survives reboot |
| Terms and approvals | Buried or missing | First-launch terms gate, approvals panel with live status |

## FAQ: high ping, lag, jitter, packet loss, fastest DNS

**Does PingForge actually lower my ping?** It lowers DNS delay and
prevents radio-sleep spikes; it cannot shorten the physical distance to a
far game server, and it says so in the app.

**Why is my ping high when my internet speed is fast?** Bandwidth and
latency are different. Distance, jitter, packet loss or bufferbloat
usually cause high ping on fast connections. The Lag Autopsy tells you
which one is yours.

**What is the fastest DNS for gaming on Android?** It depends on your
line, so PingForge races 9 resolvers (Cloudflare, Google, Quad9, AdGuard,
NextDNS, Control D, OpenDNS, CleanBrowsing, AliDNS) from your connection
and applies the measured winner, re-checking every minute. DNS tercepat
untuk game Android adalah yang terukur tercepat di jaringanmu.

**Wi-Fi or mobile data: which gives lower ping?** Whichever has less
jitter and loss on your line. Duel Mode measures both back to back.
2.4 GHz vs 5 GHz gaming ping is usually a jitter story, and the Autopsy
flags a crowded 2.4 GHz band automatically.

**What is bufferbloat?** Your router queues packets instead of dropping
them, inflating latency when someone streams or uploads. PingForge
measures idle vs loaded latency and grades the delta in ms.

**How do I check packet loss on Android?** Run the live monitor: loss
percentage, jitter, spikes and a grade, with every lost packet
timestamped in the Black Box.

**Does it need root? Is the VPN safe?** No root. The tunnel handles DNS
only, game traffic never enters it, and we operate no servers. See
[TERMS.md](TERMS.md) and [PRIVACY.md](PRIVACY.md).

## License

MIT. See [LICENSE](LICENSE).
