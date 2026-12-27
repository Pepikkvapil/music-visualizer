# Music Visualizer

Music Visualizer is a client-side Fabric mod by [Pepikkvapil](https://github.com/Pepikkvapil). Anchor a visualizer to a block and watch it react to music playing in the Spotify desktop app on your PC.

## Getting started

Use Minecraft Java 26.4, Java 25, Fabric Loader 0.20.1 or later, and Fabric API. Spotify audio capture requires Windows. Windows 11 is recommended.

1. Put Fabric API and the Music Visualizer mod JAR in your client’s `mods` folder.
2. Play music in Spotify Desktop. The web player is unsupported.
3. Look at a block and run `/visualizer create`.
4. Right-click the block to customize it. Shift-right-click uses the underlying block.

Only you see your visualizers. No server installation is needed. The mod analyzes Spotify audio locally and runs a bundled PowerShell helper to read Windows media information and album artwork.

## Customization

Choose a dot ring, waveform, spectrum bars, or double ring. Adjust sensitivity and colors, show track information, or save settings as a preset. Water and glass reflections and light spill are experimental. Enable them under **Lighting**.

Use `/visualizer list` to find anchor numbers, then `/visualizer edit 1`, `/visualizer move 1`, or `/visualizer remove 1`. Use `/visualizer hide` and `/visualizer show` to toggle visibility.

## Build from source

With JDK 25 installed, run these commands in PowerShell from the repository root.

```powershell
.\gradlew.bat build
.\gradlew.bat runClient
```

The first command builds the mod in `build/libs`. Use the JAR without the `-sources` suffix. The second command starts a development client.

## Reporting issues

[Open an issue](https://github.com/Pepikkvapil/music-visualizer/issues) with your mod version, Windows version, reproduction steps, and any shader pack or rendering mods in use.

## License

Music Visualizer is available under the [MIT License](LICENSE). The original [CC0 release](https://github.com/Pepikkvapil/music-visualizer/tree/571ee8c906364cc03bb565957f76d3c6e36f24fb) remains available under its original terms. Third-party materials retain their own licenses.
