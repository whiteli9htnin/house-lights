# House Lights

A phone app and web page for the WLED permanent lights on the house (Front of House + Back Patio controllers).

- `lights.htm` - the whole app in one file. It is also served from each controller at `/lights.htm`; `?widget` gives the Home Assistant dashboard card.
- `android/` - a small WebView wrapper that bundles `lights.htm` and updates itself from this repo's GitHub Releases.
- `release.sh 1.12 "What changed"` - builds, signs, copies to the controllers and publishes a release.

Design follows the "Liquid Glass Dark" style guide.

The signing key is not in this repo. It stays on the build PC (`~/android-tools`); without it, updates can't be installed over the existing app.
