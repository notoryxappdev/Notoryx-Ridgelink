# Public preview signing key

This keystore signs only the debug application id `app.ridgelink.debug`.

It is public on purpose. The store password, key password, and alias are all `ridgelink-preview`. Anyone can read this file. It is not a release key, and it must not sign `app.ridgelink`.

The certificate SHA-256 fingerprint is in `FINGERPRINT.txt`. Preview APKs from v0.5.3 onward use this certificate so a later preview can install over the previous one.

Release signing uses a separate keystore that is never committed. See [docs/CI.md](../docs/CI.md).
