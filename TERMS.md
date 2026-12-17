# PingForge Terms of Use and Privacy

Version 1, effective 2026-12-17. The same text is shown in the app before
first use, and the app asks again if the terms change materially.

## 1. What PingForge does

PingForge measures your connection (ping, jitter, packet loss, DNS speed,
bufferbloat, route), diagnoses why your ms is bad, and, only when you tap
Activate Boost and approve the Android VPN consent dialog, actively
optimizes DNS for every app on the phone.

## 2. The DNS Boost VPN, plainly

Boost uses Android's VPN interface for DNS only. System DNS and apps with
hardcoded DNS servers have their DNS queries intercepted inside the phone
and forwarded to the fastest public resolver measured on your connection.
Your game traffic, browsing, and all other traffic never enter the tunnel
and are not routed through any server of ours. We operate no servers. The
only parties who see your DNS queries are the public resolver you end up
using (for example Cloudflare or Google), exactly as if you had set that
resolver yourself. Upstream DNS forwarding is plain UDP, so your ISP can
still see that DNS queries exist. If you set a strict Private DNS hostname
in Android settings, Android bypasses Boost DNS and the app will warn you.

## 3. Live optimization

While Boost is on, PingForge re-measures resolvers about once a minute and
on network changes, hot-swaps to a faster resolver when one wins
repeatedly, caches DNS answers for up to 30 seconds, warms the cache for
common hosts, and keeps the mobile radio awake with a small ping
heartbeat. Every action is written to the optimization feed in the app.
Boost can be always-on: it restarts after reboot if you left it enabled,
and Android's own Always-on VPN setting can enforce it.

## 4. Other actions Boost may take, each behind its own approval

Do Not Disturb control (only if you grant notification policy access; your
previous setting is restored when Boost stops), pausing automatic account
sync while gaming (restored when Boost stops), wake lock and low-latency
Wi-Fi lock, and a live-ping notification. Location permission is optional
and only lets Android reveal your Wi-Fi name. Deny any approval and the
rest still works.

## 5. Data usage and battery

The bufferbloat test transfers about 33 MB. DNS races, ping monitors, and
keepalives use small amounts of data. Always-on Boost uses some battery.
Nothing is collected, tracked, or sent to us. History and settings stay on
your phone. The ISP Receipt only leaves the phone if you copy or share it.

## 6. No guarantee

PingForge cannot beat the speed of light, fix a congested ISP, or
guarantee lower ping. Measurements are estimates from your device. You use
the app at your own risk. To the maximum extent permitted by law, the
authors are not liable for any damages from using it. The software is open
source under the MIT License, provided as is without warranty.

## 7. Acceptance

By checking the box and tapping Accept in the app, you agree to these
terms. You can stop Boost and revoke every approval at any time in Android
settings.
