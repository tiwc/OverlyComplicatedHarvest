package dev.och.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
	@Accessor("rightClickDelay")
	int och$getRightClickDelay();

	@Accessor("rightClickDelay")
	void och$setRightClickDelay(int delay);
}
