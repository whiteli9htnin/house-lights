# House Lights

A phone app and web page for permanent house lights that run on WLED controllers. It works for any house: on first run it finds the controllers on the Wi-Fi and asks you to name each zone.

- `lights.htm` - the whole app in one file. It is also served from each controller at `/lights.htm`; `?widget` gives the Home Assistant dashboard card.
- `android/` - a small WebView wrapper that bundles `lights.htm` and updates itself from this repo's GitHub Releases.
- `release.sh 1.12 "What changed"` - builds, signs, copies to the controllers and publishes a release.

Each controller keeps a small `/house.json` with its zone name and, optionally, a drawing of the house
(`{"v":1, "name":"Front", "shape":{"runs":[...], "body":[...], "holes":[...], "label":[x,y]}}`, points from 0 to 1;
`"ha":true` means Home Assistant runs the calendar). Without a drawing the app shows a simple house.

Design follows the "Liquid Glass Dark" style guide.

The signing key is not in this repo. It stays on the build PC (`~/android-tools`); without it, updates can't be installed over the existing app.

## Away from home

`relay/relay.py` runs on the home PC (Windows task "House Lights relay", from a copy in
`%USERPROFILE%\HouseLightsRelay`). Tailscale Funnel publishes it at `https://<pc>.ts.net/lights`:

    tailscale funnel --bg --set-path /lights http://127.0.0.1:8734

It only forwards the app's own controller paths, and every request needs the secret key in
`relay.key` (created on first run, never committed). The relay address and key go in
`remote.json` on each controller; the app reads that file while on home Wi-Fi, then switches
to the relay by itself whenever the controllers can't be reached directly.


### Private links (iPhones, or anyone without the Android app)

The relay also serves the app itself at `https://<pc>.ts.net/lights/app`. A private link is that address plus
`#k=<key>`; open it in Safari and use Share > Add to Home Screen. Each person gets their own key in
`guest-keys.json` (`{"name": "key"}`) next to the relay. Delete their line to cut the link off; it takes effect
right away. The file is never committed. `release.sh` updates the served page.
