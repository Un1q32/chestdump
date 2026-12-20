package dev.uniq.chestdump;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Small JSON config at {@code config/chestdump.json}. */
public final class ChestDumpConfig {
	private static final Logger LOGGER = LoggerFactory.getLogger(ChestDumpClient.MOD_ID);
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("chestdump.json");

	/** How far, in blocks, to look for a fire or lava block to aim the dump at. */
	public int burnSearchRadius = 32;

	public static ChestDumpConfig load() {
		ChestDumpConfig config = new ChestDumpConfig();

		if (Files.exists(PATH)) {
			try {
				ChestDumpConfig loaded = GSON.fromJson(Files.readString(PATH), ChestDumpConfig.class);
				if (loaded != null) {
					config = loaded;
				}
			} catch (Exception e) {
				LOGGER.warn("Could not read {}, using defaults.", PATH, e);
			}
		}

		config.clamp();
		config.save();
		return config;
	}

	public void save() {
		try {
			Files.createDirectories(PATH.getParent());
			Files.writeString(PATH, GSON.toJson(this));
		} catch (IOException e) {
			LOGGER.warn("Could not write {}.", PATH, e);
		}
	}

	private void clamp() {
		burnSearchRadius = Math.max(1, Math.min(burnSearchRadius, 64));
	}
}
