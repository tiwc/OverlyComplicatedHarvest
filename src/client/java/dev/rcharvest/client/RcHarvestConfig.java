package dev.rcharvest.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Small JSON config. It deliberately lives outside of the game's options file so that
 * changing Minecraft versions can never wipe it.
 *
 * <p>Uses {@code java.util.logging} instead of SLF4J because vanilla 1.16 does not put
 * an SLF4J implementation on the classpath.</p>
 */
public final class RcHarvestConfig {
	private static final Logger LOGGER = Logger.getLogger("rcharvest/config");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("rcharvest.json");

	private static RcHarvestConfig instance = new RcHarvestConfig();

	public boolean enabled = true;
	public boolean sneakToBypass = true;
	public boolean replantFromDrops = true;
	public boolean preferFortuneTool = true;
	public boolean deferToServerHarvestMods = true;
	public int dropWaitTicks = 60;

	private RcHarvestConfig() {
	}

	public static RcHarvestConfig get() {
		return instance;
	}

	@SuppressWarnings("deprecation")
	public static void load() {
		if (!Files.exists(PATH)) {
			save();
			return;
		}

		try (Reader reader = Files.newBufferedReader(PATH)) {
			JsonElement parsed = new JsonParser().parse(reader);
			if (parsed != null && parsed.isJsonObject()) {
				JsonObject json = parsed.getAsJsonObject();
				// Start from fresh defaults so fields added in later versions keep their
				// intended default when loading an older config file.
				RcHarvestConfig loaded = new RcHarvestConfig();
				loaded.enabled = readBoolean(json, "enabled", loaded.enabled);
				loaded.sneakToBypass = readBoolean(json, "sneakToBypass", loaded.sneakToBypass);
				loaded.replantFromDrops = readBoolean(json, "replantFromDrops", loaded.replantFromDrops);
				loaded.preferFortuneTool = readBoolean(json, "preferFortuneTool", loaded.preferFortuneTool);
				loaded.deferToServerHarvestMods = readBoolean(
						json, "deferToServerHarvestMods", loaded.deferToServerHarvestMods);
				loaded.dropWaitTicks = readInt(json, "dropWaitTicks", loaded.dropWaitTicks);
				instance = loaded;
			}
		} catch (Exception exception) {
			LOGGER.log(Level.WARNING, "Could not read " + PATH + "; using defaults", exception);
		}

		instance.dropWaitTicks = Math.max(10, Math.min(200, instance.dropWaitTicks));
	}

	private static boolean readBoolean(JsonObject json, String key, boolean fallback) {
		JsonElement element = json.get(key);
		if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
			return fallback;
		}

		return element.getAsBoolean();
	}

	private static int readInt(JsonObject json, String key, int fallback) {
		JsonElement element = json.get(key);
		if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
			return fallback;
		}

		return element.getAsInt();
	}

	public static void save() {
		try {
			Files.createDirectories(PATH.getParent());
			try (Writer writer = Files.newBufferedWriter(PATH)) {
				GSON.toJson(instance, writer);
			}
		} catch (IOException exception) {
			LOGGER.log(Level.WARNING, "Could not write " + PATH, exception);
		}
	}

	public static void setEnabled(boolean enabled) {
		instance.enabled = enabled;
		save();
	}
}
