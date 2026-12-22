package dev.rcharvest.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.annotations.SerializedName;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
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
	public static final String MOD_ID = "rcharvest";
	public static final String FILE_NAME = "rcharvest.json";
	private static final Logger LOGGER = Logger.getLogger("rcharvest/config");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);

	private static RcHarvestConfig instance = new RcHarvestConfig();
	private static List<Setting<?>> settings;

	public enum Mode {
		@SerializedName("synced")
		SYNCED("synced"),
		@SerializedName("desync")
		DESYNC("desync");

		private final String id;

		Mode(String id) {
			this.id = id;
		}

		public String id() {
			return id;
		}

		public static Mode parse(String value) {
			if (value != null) {
				String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
				for (Mode mode : values()) {
					if (mode.id.equals(normalized) || mode.name().equalsIgnoreCase(normalized)) {
						return mode;
					}
				}
			}

			return SYNCED;
		}

		@Override
		public String toString() {
			return id;
		}
	}

	public boolean enabled = true;
	public boolean sneakToBypass = true;
	public boolean replantFromDrops = true;
	public boolean preferFortuneTool = true;
	public boolean protectNearlyBrokenTools = true;
	public boolean useOffhandSeeds = true;
	public boolean deferToServerHarvestMods = true;
	public boolean showActionBarMessages = true;
	public Mode mode = Mode.SYNCED;
	public int actionIntervalTicks = 1;
	public int timingJitterTicks = 1;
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
				loaded.protectNearlyBrokenTools = readBoolean(
						json, "protectNearlyBrokenTools", loaded.protectNearlyBrokenTools);
				loaded.useOffhandSeeds = readBoolean(json, "useOffhandSeeds", loaded.useOffhandSeeds);
				loaded.deferToServerHarvestMods = readBoolean(
						json, "deferToServerHarvestMods", loaded.deferToServerHarvestMods);
				loaded.showActionBarMessages = readBoolean(
						json, "showActionBarMessages", loaded.showActionBarMessages);
				loaded.mode = Mode.parse(readString(json, "mode", loaded.mode.id()));
				loaded.actionIntervalTicks = readInt(json, "actionIntervalTicks", loaded.actionIntervalTicks);
				loaded.timingJitterTicks = readInt(json, "timingJitterTicks", loaded.timingJitterTicks);
				loaded.dropWaitTicks = readInt(json, "dropWaitTicks", loaded.dropWaitTicks);
				loaded.normalize();
				instance = loaded;
			}
		} catch (Exception exception) {
			LOGGER.log(Level.WARNING, "Could not read " + PATH + "; using defaults", exception);
		}

		instance.normalize();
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

	private static String readString(JsonObject json, String key, String fallback) {
		JsonElement element = json.get(key);
		if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
			return fallback;
		}

		return element.getAsString();
	}

	public void normalize() {
		actionIntervalTicks = clamp(actionIntervalTicks, 1, 10);
		timingJitterTicks = clamp(timingJitterTicks, 0, 5);
		dropWaitTicks = clamp(dropWaitTicks, 10, 200);
		if (mode == null) {
			mode = Mode.SYNCED;
		}
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	public static void save() {
		try {
			saveChecked();
		} catch (IOException exception) {
			LOGGER.log(Level.WARNING, "Could not write " + PATH, exception);
		}
	}

	public static void saveChecked() throws IOException {
		instance.normalize();
		Files.createDirectories(PATH.getParent());
		try (Writer writer = Files.newBufferedWriter(PATH)) {
			GSON.toJson(instance, writer);
		}
	}

	public static void setEnabled(boolean enabled) {
		instance.enabled = enabled;
		save();
	}

	public static void resetToDefaults() {
		RcHarvestConfig defaults = new RcHarvestConfig();
		instance.enabled = defaults.enabled;
		instance.sneakToBypass = defaults.sneakToBypass;
		instance.replantFromDrops = defaults.replantFromDrops;
		instance.preferFortuneTool = defaults.preferFortuneTool;
		instance.protectNearlyBrokenTools = defaults.protectNearlyBrokenTools;
		instance.useOffhandSeeds = defaults.useOffhandSeeds;
		instance.deferToServerHarvestMods = defaults.deferToServerHarvestMods;
		instance.showActionBarMessages = defaults.showActionBarMessages;
		instance.mode = defaults.mode;
		instance.actionIntervalTicks = defaults.actionIntervalTicks;
		instance.timingJitterTicks = defaults.timingJitterTicks;
		instance.dropWaitTicks = defaults.dropWaitTicks;
		save();
	}

	/**
	 * Metadata for optional config screens. Kept free of external mod imports so the
	 * core config always works without a config-screen mod installed.
	 */
	public static List<Setting<?>> settings() {
		if (settings == null) {
			List<Setting<?>> list = new ArrayList<Setting<?>>();
			list.add(booleanSetting("general", "enabled", () -> get().enabled, value -> get().enabled = value, true));
			list.add(new Setting<Mode>(
					"general",
					"mode",
					Mode.class,
					() -> get().mode,
					value -> get().mode = value,
					Mode.SYNCED,
					value -> value != null,
					"synced or desync",
					Collections.unmodifiableSet(EnumSet.allOf(Mode.class))));
			list.add(booleanSetting(
					"general", "sneakToBypass", () -> get().sneakToBypass, value -> get().sneakToBypass = value, true));
			list.add(booleanSetting(
					"general", "replantFromDrops", () -> get().replantFromDrops, value -> get().replantFromDrops = value, true));
			list.add(booleanSetting(
					"general", "preferFortuneTool", () -> get().preferFortuneTool, value -> get().preferFortuneTool = value, true));
			list.add(booleanSetting(
					"general",
					"protectNearlyBrokenTools",
					() -> get().protectNearlyBrokenTools,
					value -> get().protectNearlyBrokenTools = value,
					true));
			list.add(booleanSetting(
					"general", "useOffhandSeeds", () -> get().useOffhandSeeds, value -> get().useOffhandSeeds = value, true));
			list.add(booleanSetting(
					"general",
					"showActionBarMessages",
					() -> get().showActionBarMessages,
					value -> get().showActionBarMessages = value,
					true));
			list.add(intSetting(
					"timing",
					"actionIntervalTicks",
					() -> get().actionIntervalTicks,
					value -> get().actionIntervalTicks = value,
					1,
					1,
					10));
			list.add(intSetting(
					"timing",
					"timingJitterTicks",
					() -> get().timingJitterTicks,
					value -> get().timingJitterTicks = value,
					1,
					0,
					5));
			list.add(intSetting(
					"timing",
					"dropWaitTicks",
					() -> get().dropWaitTicks,
					value -> get().dropWaitTicks = value,
					60,
					10,
					200));
			list.add(booleanSetting(
					"compatibility",
					"deferToServerHarvestMods",
					() -> get().deferToServerHarvestMods,
					value -> get().deferToServerHarvestMods = value,
					true));
			settings = Collections.unmodifiableList(list);
		}

		return settings;
	}

	private static Setting<Boolean> booleanSetting(
			String section,
			String key,
			Supplier<Boolean> getter,
			Consumer<Boolean> setter,
			boolean defaultValue
	) {
		return new Setting<Boolean>(
				section,
				key,
				Boolean.class,
				getter,
				setter,
				defaultValue,
				value -> value != null,
				"true or false",
				Collections.<Boolean>emptySet());
	}

	private static Setting<Integer> intSetting(
			String section,
			String key,
			Supplier<Integer> getter,
			Consumer<Integer> setter,
			int defaultValue,
			int min,
			int max
	) {
		return new Setting<Integer>(
				section,
				key,
				Integer.class,
				getter,
				setter,
				defaultValue,
				value -> value != null && value >= min && value <= max,
				min + "-" + max + " ticks",
				Collections.<Integer>emptySet());
	}

	public static final class Setting<T extends Comparable<T>> {
		private final String section;
		private final String key;
		private final Class<T> type;
		private final Supplier<T> getter;
		private final Consumer<T> setter;
		private final T defaultValue;
		private final Predicate<T> validator;
		private final String hint;
		private final Set<T> allowedValues;

		private Setting(
				String section,
				String key,
				Class<T> type,
				Supplier<T> getter,
				Consumer<T> setter,
				T defaultValue,
				Predicate<T> validator,
				String hint,
				Set<T> allowedValues
		) {
			this.section = section;
			this.key = key;
			this.type = type;
			this.getter = getter;
			this.setter = setter;
			this.defaultValue = defaultValue;
			this.validator = validator;
			this.hint = hint;
			this.allowedValues = allowedValues;
		}

		public String section() {
			return section;
		}

		public String key() {
			return key;
		}

		public Class<T> type() {
			return type;
		}

		public T get() {
			return getter.get();
		}

		public void set(T value) {
			if (!isValid(value)) {
				throw new IllegalArgumentException("Invalid value for " + key + ": " + value);
			}

			setter.accept(value);
		}

		public boolean isValidObject(Object value) {
			if (value == null || !type.isInstance(value)) {
				return false;
			}

			return isValidObjectTyped(value);
		}

		@SuppressWarnings("unchecked")
		private boolean isValidObjectTyped(Object value) {
			return isValid((T) value);
		}

		public void setObject(Object value) {
			if (!isValidObject(value)) {
				throw new IllegalArgumentException("Invalid value for " + key + ": " + value);
			}

			setObjectTyped(value);
		}

		@SuppressWarnings("unchecked")
		private void setObjectTyped(Object value) {
			setter.accept((T) value);
		}

		public boolean isValid(T value) {
			if (value == null) {
				return false;
			}

			if (!allowedValues.isEmpty()) {
				return allowedValues.contains(value);
			}

			return validator.test(value);
		}

		public T defaultValue() {
			return defaultValue;
		}

		public String hint() {
			return hint;
		}

		public Set<T> allowedValues() {
			return allowedValues;
		}

		public String translationKey() {
			return "rcharvest.config." + key;
		}

		public String tooltipKey() {
			return "rcharvest.config." + key + ".tooltip";
		}
	}
}
