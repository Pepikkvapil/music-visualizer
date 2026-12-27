package music.visualizer.client;

import net.fabricmc.api.ClientModInitializer;
import music.visualizer.client.render.CircleRenderer;

public class MusicVisualizerClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        VisualizerSettings.initialize();
        CircleRenderer.initialize();
        VisualizerScreen.initialize();
    }
}
