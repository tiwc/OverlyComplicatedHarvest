package dev.rcharvest.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
	@Accessor("rightClickDelay")
	int rcharvest$getRightClickDelay();

	@Accessor("rightClickDelay")
	void rcharvest$setRightClickDelay(int delay);
}
