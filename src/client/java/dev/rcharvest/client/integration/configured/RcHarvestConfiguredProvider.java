package dev.rcharvest.client.integration.configured;

import com.mrcrayfish.configured.api.ActionResult;
import com.mrcrayfish.configured.api.ConfigType;
import com.mrcrayfish.configured.api.IConfigEntry;
import com.mrcrayfish.configured.api.IConfigValue;
import com.mrcrayfish.configured.api.IModConfig;
import com.mrcrayfish.configured.api.IModConfigProvider;
import com.mrcrayfish.configured.api.ModContext;
import com.mrcrayfish.configured.api.ValueEntry;
import dev.rcharvest.client.RcHarvestConfig;
import dev.rcharvest.client.RcHarvestConfig.Setting;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Optional Configured screen for the JSON config.
 *
 * <p>Configured reads {@code custom.configured.providers} from {@code fabric.mod.json} and
 * instantiates this class only when Configured is installed. The core config and the rest
 * of the mod have no Configured imports and work normally without it.</p>
 */
public final class RcHarvestConfiguredProvider implements IModConfigProvider {
	@Override
	public Set<IModConfig> getConfigurationsForMod(ModContext context) {
		if (!RcHarvestConfig.MOD_ID.equals(context.modId())) {
			return Set.of();
		}

		return Set.of(new RcHarvestModConfig());
	}

	private static final class RcHarvestModConfig implements IModConfig {
		@Override
		public ConfigType getType() {
			return ConfigType.CLIENT;
		}

		@Override
		public String getFileName() {
			return RcHarvestConfig.FILE_NAME;
		}

		@Override
		public String getModId() {
			return RcHarvestConfig.MOD_ID;
		}

		@Override
		public IConfigEntry createRootEntry() {
			// Pick up hand edits made since the config screen was last opened.
			RcHarvestConfig.load();
			Map<String, List<IConfigEntry>> sections = new LinkedHashMap<>();
			for (Setting<?> setting : RcHarvestConfig.settings()) {
				sections.computeIfAbsent(setting.section(), key -> new ArrayList<>())
						.add(new ValueEntry(new SettingValue<>(setting)));
			}

			List<IConfigEntry> sectionEntries = new ArrayList<>();
			for (Map.Entry<String, List<IConfigEntry>> entry : sections.entrySet()) {
				sectionEntries.add(new SectionEntry(entry.getKey(), entry.getValue()));
			}

			return new RootEntry(sectionEntries);
		}

		@Override
		public ActionResult update(IConfigEntry root) {
			Map<Setting<?>, Object> changes = new LinkedHashMap<>();
			collectChanges(root, changes);
			if (changes.isEmpty()) {
				return ActionResult.success();
			}

			for (Map.Entry<Setting<?>, Object> change : changes.entrySet()) {
				if (!change.getKey().isValidObject(change.getValue())) {
					return ActionResult.fail(Component.literal(
							"Invalid value for " + change.getKey().key() + ": " + change.getValue()));
				}
			}

			Map<Setting<?>, Object> previous = new LinkedHashMap<>();
			for (Map.Entry<Setting<?>, Object> change : changes.entrySet()) {
				previous.put(change.getKey(), change.getKey().get());
				try {
					change.getKey().setObject(change.getValue());
				} catch (IllegalArgumentException exception) {
					rollback(previous);
					return ActionResult.fail(Component.literal(
							"Invalid value for " + change.getKey().key() + ": " + exception.getMessage()));
				}
			}

			try {
				RcHarvestConfig.saveChecked();
			} catch (IOException exception) {
				rollback(previous);
				return ActionResult.fail(Component.literal(
						"Could not save " + RcHarvestConfig.FILE_NAME + ": " + exception.getMessage()));
			}

			return ActionResult.success();
		}

		@Override
		public boolean isChanged() {
			return false;
		}

		@Override
		public Optional<Runnable> restoreDefaultsTask() {
			return Optional.of(RcHarvestConfig::resetToDefaults);
		}

		@Override
		public ActionResult canPlayerEdit(@Nullable Player player) {
			return player == null || player.isLocalPlayer() ? ActionResult.success() : ActionResult.fail();
		}
	}

	private static void collectChanges(IConfigEntry entry, Map<Setting<?>, Object> changes) {
		if (entry.isLeaf()) {
			IConfigValue<?> value = entry.getValue();
			if (value instanceof SettingValue<?> holder && holder.isChanged()) {
				changes.put(holder.setting, holder.get());
			}
			return;
		}

		for (IConfigEntry child : entry.getChildren()) {
			collectChanges(child, changes);
		}
	}

	@SuppressWarnings({"rawtypes", "unchecked"})
	private static void rollback(Map<Setting<?>, Object> previous) {
		for (Map.Entry<Setting<?>, Object> entry : previous.entrySet()) {
			((Setting) entry.getKey()).setObject(entry.getValue());
		}
	}

	/** Temporary editable holder used by Configured until the player presses Save. */
	private static final class SettingValue<T extends Comparable<T>> implements IConfigValue<T> {
		private final Setting<T> setting;
		private final T initialValue;
		private T value;

		private SettingValue(Setting<T> setting) {
			this.setting = setting;
			this.initialValue = setting.get();
			this.value = this.initialValue;
		}

		@Override
		public T get() {
			return this.value;
		}

		@Override
		public T getDefault() {
			return this.setting.defaultValue();
		}

		@Override
		public void set(T value) {
			this.value = value;
		}

		@Override
		public boolean isValid(T candidate) {
			return this.setting.isValid(candidate);
		}

		@Override
		public boolean isDefault() {
			return Objects.equals(this.value, this.getDefault());
		}

		@Override
		public boolean isChanged() {
			return !Objects.equals(this.value, this.initialValue);
		}

		@Override
		public void restore() {
			this.value = this.getDefault();
		}

		@Override
		public @Nullable Component getComment() {
			return Component.translatable(this.setting.tooltipKey());
		}

		@Override
		public @Nullable String getTranslationKey() {
			return this.setting.translationKey();
		}

		@Override
		public @Nullable Component getValidationHint() {
			return Component.literal(this.setting.hint());
		}

		@Override
		public String getName() {
			return this.setting.key();
		}

		@Override
		public void cleanCache() {
			// Values are read directly from RcHarvestConfig; there is no cache to clear.
		}

		@Override
		public boolean requiresWorldRestart() {
			return false;
		}

		@Override
		public boolean requiresGameRestart() {
			return false;
		}
	}

	private static final class RootEntry implements IConfigEntry {
		private final List<IConfigEntry> children;

		private RootEntry(List<IConfigEntry> children) {
			this.children = List.copyOf(children);
		}

		@Override
		public List<IConfigEntry> getChildren() {
			return this.children;
		}

		@Override
		public boolean isRoot() {
			return true;
		}

		@Override
		public boolean isLeaf() {
			return false;
		}

		@Override
		public @Nullable IConfigValue<?> getValue() {
			return null;
		}

		@Override
		public String getEntryName() {
			return "root";
		}

		@Override
		public @Nullable Component getTooltip() {
			return null;
		}

		@Override
		public @Nullable String getTranslationKey() {
			return null;
		}
	}

	private static final class SectionEntry implements IConfigEntry {
		private final String name;
		private final List<IConfigEntry> children;

		private SectionEntry(String name, List<IConfigEntry> children) {
			this.name = name;
			this.children = List.copyOf(children);
		}

		@Override
		public List<IConfigEntry> getChildren() {
			return this.children;
		}

		@Override
		public boolean isRoot() {
			return false;
		}

		@Override
		public boolean isLeaf() {
			return false;
		}

		@Override
		public @Nullable IConfigValue<?> getValue() {
			return null;
		}

		@Override
		public String getEntryName() {
			return this.name;
		}

		@Override
		public @Nullable Component getTooltip() {
			return Component.translatable("rcharvest.config.section." + this.name + ".tooltip");
		}

		@Override
		public @Nullable String getTranslationKey() {
			return "rcharvest.config.section." + this.name;
		}
	}
}
