# Music Visualizer

Put a glowing visualizer above your jukebox, build a listening room, or watch your favorite track ripple across a lake. Music Visualizer reacts to the Spotify desktop app on your PC. Bass kicks send waves out from the ring, and the dots inside move with the music.

**Windows only.** Requires Minecraft Java 26.4, Fabric Loader 0.20.1 or newer, Fabric API, Java 25, and the Spotify desktop app on the same PC. For this alpha, Windows 11 is recommended. The Spotify web player is unsupported.

## Your music, your world

Point at an existing block and run `/visualizer create`. The visualizer stays at that location. You can use it in singleplayer or multiplayer without installing anything on the server. Only you see it. Other players won't hear your music or see your track information through the mod.

## Make it yours

- Switch between a flowing dot ring, waveform, spectrum bars, and double ring.
- Match the colors to album artwork, pick a solid color, or use a rainbow gradient.
- Display the song title, artist, album cover, elapsed time, and progress ring.
- Adjust sensitivity, size, height, brightness, and opacity. Lock the visualizer to a wall or let it face the camera.
- Save presets, copy settings between anchors, and give each location its own look.
- Try optional bloom, beat shockwaves, floating dust, light spill, and reflections on still water and vertical glass walls.

## Getting started

1. Install Fabric Loader for Minecraft 26.4. Put Fabric API and the Music Visualizer JAR in your client’s `mods` folder.
2. Start a song in Spotify on the same PC.
3. Join a world, aim at a block, and run `/visualizer create`.
4. Right-click that block to customize the visualizer. Choose **This anchor** for local changes, then press **Save**. Shift-right-click to use the block normally.
5. If quiet music barely moves the ring, enable **Auto sensitivity** under **Playback** or increase **Intensity** under **Main**.

## Commands

| Command | Action |
| --- | --- |
| `/visualizer create` | Anchor a visualizer to the block you're looking at |
| `/visualizer gui` | Open global settings |
| `/visualizer list` | List anchors in this dimension |
| `/visualizer edit 1` | Edit anchor 1 |
| `/visualizer move 1` | Move anchor 1 to the block you're looking at |
| `/visualizer remove 1` | Remove anchor 1 and its local settings |
| `/visualizer hide` and `/visualizer show` | Hide or restore visualizers for this session |

Use the number from `/visualizer list` in place of 1.

## Compatibility and limitations

Iris and Sodium are optional. Reflections and light spill are experimental. Enable them under **Lighting**. They fade out between 32 and 40 blocks. Glass reflections support vertical walls made of full glass blocks. Lighting is visual only and doesn't affect mob spawning.

This alpha uses a separate settings folder at `config/music-visualizer-test`. If you used the old custom-block build, back up your world before switching. Old visualizer blocks don't automatically become anchors.

**Photosensitivity warning:** Flashing colors, bright bloom, and rapid pulses can occur. Choose a solid color and disable shockwaves and bloom for a calmer display.

## How Spotify integration works

The mod uses Windows process audio capture to analyze Spotify locally. It runs a bundled PowerShell helper in the background to read Windows media-session information, including track details and album artwork. No Spotify login inside Minecraft is required. The mod does not stream music to other players.

This is an unofficial community project, independent of Spotify and NCS.
