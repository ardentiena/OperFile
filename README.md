# OperFile

Simple file transfer between devices over a local network, built with Java.

> ⚠️ **Early development.** Transfers use TLS between paired devices, but this has not been security reviewed. Do not use it for sensitive files.

## Current features
- Send a file over TCP (console)
- Accept or reject before receiving
- Device discovery over UDP (separate test program)
- Desktop app (JavaFX) and Android app
- Device discovery in both directions
- QR pairing and mutual TLS