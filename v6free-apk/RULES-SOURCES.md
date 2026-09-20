# Ad filtering rule sources

The module bundles immutable rule-set snapshots so startup and runtime do not
depend on GitHub availability. Update this file whenever a snapshot changes.

## Snapshots

### geosite category-ads-all

- Source: https://github.com/SagerNet/sing-geosite
- File: `geosite-category-ads-all.srs`
- Upstream revision: `ab92d95e7ca0d4592b71c712ea6c0728c9beeee4`
- SHA-256: `D2D51C2E8DF3C2B1391136F78CA2C8F69220346D20895B524A587F6FACE77508`

### AdBlock Filters for sing-box

- Source: https://github.com/217heidai/adblockfilters
- Upstream revision: `ee5507305b427bf71bec1be48dfd634bdd81251a`
- Source file: `rules/adblocksingbox.srs`
- Bundled file: `adblockfilters.srs`
- SHA-256: `BE47A078B0D0585D5A36693C0BD94EA5F44CCAC9C52946F3D62EB5F4C79A0A57`
- Notes: merged AdGuard, EasyList, Chinese ad lists and DNS blocklists;
  regenerated every eight hours upstream.

### anti-AD

- Source: https://github.com/privacy-protection-tools/anti-AD
- Upstream revision: `c619957105fbf50f061b5e0b5747cf7dc0ba95f7`
- Source file: `anti-ad-sing-box.srs` from the project's published files
- Bundled file: `anti-ad.srs`
- SHA-256: `3E5270033A33F62F6D9B01FC5BBD1A0940ABD11AA3B944AA5E2684210632B6C3`
- Notes: Chinese-region ad and tracking coverage.

## Runtime behavior

- DNS requests matching any bundled rule set return `NXDOMAIN`.
- Connections whose sniffed domain matches a bundled rule set are rejected.
- Campus authentication, private networks and user direct-domain rules run before
  the connection-rejection rule; advertising domains are rejected before the
  ordinary domestic direct-route decision.
