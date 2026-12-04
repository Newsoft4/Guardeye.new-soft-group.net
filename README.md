# Guard Eye · guardeye.new-soft-group.net

Guard Eye (formerly GuardFraud247) is a phone security app that blocks known remote-control apps, warns the
owner the moment anything tries to see or steer the phone, and gets a scammed owner to the bank's fraud line
in four taps. Developed by Newsoft International Ltd, United Kingdom (company number 11564121); marketed by
Newsoft Plc, Abuja, Nigeria.

| Folder | What it is |
| --- | --- |
| `/` (`index.html`, `demo.html`, `img/`, `video/`, `CNAME`) | The public website, served by GitHub Pages at **https://guardeye.new-soft-group.net** |
| `android/` | The Android app source (pushed by the developer; see `android/README.md`) |
| `.github/workflows/build-apk.yml` | Builds the signed `guardeye.apk` (direct install) and `guardeye.aab` (Google Play) on every `v*` tag and publishes them under Releases |
| `brand/` | Icon, launcher foreground, animated eye, Play feature graphic |
| `play-store/` | Google Play Console submission pack and screenshots |
| `tools/` | `rename_to_guardeye.py` (renames the old source tree), the logo generator |

## Download

The website's "Download the APK" button points at
`https://github.com/Newsoft4/Guardeye.new-soft-group.net/releases/latest/download/guardeye.apk`,
which always resolves to the newest release.

## Publishing the website (one-time)

1. Settings → Pages → Source: *Deploy from a branch* → Branch `main`, folder `/ (root)`.
2. At the DNS provider for new-soft-group.net add `CNAME  guardeye  →  newsoft4.github.io`.
3. Back in Settings → Pages, confirm the custom domain `guardeye.new-soft-group.net` and tick *Enforce HTTPS*
   once the certificate is issued (a few minutes after DNS resolves).

The organisation portal (sign-in, access codes, administrator panel) stays on the Flask server at
new-soft-group.net; the site here links to it.
