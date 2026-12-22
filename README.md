# Piggy's Anti-Crasher mod

A simple mod whose goal is to catch `io.netty.handler.codec.DecoderException: Failed to decode packet` exceptions and dump data to disk.

## Requirements
* Minecraft 26.1 / 26.2 / 26.3
* Fabric Loader
* [Fabric API](https://modrinth.com/mod/fabric-api)

## Features
* Currently supports Minecraft 26.1, 26.2 and 26.3.
* Client side only.
* Intercepts and dumps the `io.netty.handler.codec.DecoderException` packets into your game instance, at `debug/packets/<timestamp>.json`.
* Reports in chat that the exception occurred and some details to find the source.
* The entity coordinates in that chat message are clickable and run `/tp x y z` to take you there (needs permission to use `/tp`).
* Attempts to dissect the packet's details / data. This is best-effort and may not work for all invalid packets received. Raw NBT bytes of the packet are always available, base64 encoded.
* Ignores the packet after dumping it, allowing you to stay ingame to "fix the issue".

## Known limits
* The packet dissect is best-effort and may be unavailable for parsing some invalid packets. The common cases for my use case are handled, mostly related to invalid items. Wrong parsing may occur. Use the raw bytes to verify.

## Downloads
See GitHub's Releases.

## Screenshots / samples

[Dump sample](samples/2026-08-22_12.20.15-527-sample.json)

![Screenshot Ingame](samples/ingame.png)

## Local build
* Get Java JDK 25. Using one from [adoptium's releases.](https://adoptium.net/temurin/releases)
* `gradlew build` / `gradlew runClient` should get you running. Jar outputs are in `build/libs/`

## AI Notice

This was mostly made with Anthropic's Claude Code, and well tested with some cases I had on hand. May fit or not your use cases.