package logfilter;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.glfw.GLFW;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.*;
import java.util.List;

public class LogFilterClient implements ClientModInitializer {
    private boolean wasDown;

    @Override
    public void onInitializeClient() {
        // Raw GLFW instead of KeyBinding: that API changed in 1.21.9, this works on all 1.21.x
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            boolean down = GLFW.glfwGetKey(GLFW.glfwGetCurrentContext(), GLFW.GLFW_KEY_F8) == GLFW.GLFW_PRESS;
            if (down && !wasDown) export();
            wasDown = down;
        });
    }

    private void export() {
        var log = LoggerFactory.getLogger("logfilter");
        var loader = FabricLoader.getInstance();
        Path config = loader.getConfigDir().resolve("logfilter.txt");
        Path logs = loader.getGameDir().resolve("logs");
        try {
            if (Files.notExists(config)) Files.writeString(config, "sodium\n");
            List<String> words = Files.readAllLines(config).stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            Filter.clean(logs.resolve("latest.log"), words);
            log.info("latest.log cleaned");
        } catch (IOException e) {
            log.error("Could not clean latest.log", e);
        }
    }
}
