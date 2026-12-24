# OperFile

Simple file transfer between devices over a local network, built with Java.

> ⚠️ **Early development.** Not ready for daily use. Transfers are not encrypted, so use test files only.

## Current features
- Send a file over TCP (console)
- Accept or reject before receiving
- Device discovery over UDP (separate test program)

## Planned
- Transfer between devices with discovery built in
- Desktop app (JavaFX) and Android app
- Pairing and encryption
- First-time pairing by scanning a QR code shown on the desktop app

1. Run `Receiver`.
2. Run `Sender` with the arguments `127.0.0.1 test.txt`.
3. Type `y` in the `Receiver` console to accept.