package dev.rcharvest.client.harvest;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Detects blocks that define their own right-click behaviour, such as sweet berry
 * bushes or modded crops that hand out produce when used.
 *
 * <p>Those blocks must never be broken by this mod: a normal right-click already
 * harvests or otherwise serves the player, often without removing the plant. The check
 * is deliberately conservative and runs before any crop family is considered.</p>
 *
 * <p>Methods are matched by their erased parameter and return types rather than by
 * name, so the check keeps working after Fabric remaps Minecraft to intermediary
 * names in production.</p>
 */
public final class RightClickInteraction {
	private static final Class<?>[] USE_WITHOUT_ITEM_PARAMETERS = {
			BlockState.class, Level.class, BlockPos.class, Player.class, BlockHitResult.class
	};
	private static final Class<?>[] USE_ITEM_ON_PARAMETERS = {
			ItemStack.class, BlockState.class, Level.class, BlockPos.class, Player.class,
			InteractionHand.class, BlockHitResult.class
	};
	private static final int DECLARES_USE_WITHOUT_ITEM = 1;
	private static final int DECLARES_USE_ITEM_ON = 2;

	private static final ClassValue<Integer> DECLARED_USE_METHODS = new ClassValue<>() {
		@Override
		protected Integer computeValue(Class<?> type) {
			int flags = 0;

			try {
				for (Method method : type.getDeclaredMethods()) {
					Class<?> returnType = method.getReturnType();
					if (Modifier.isStatic(method.getModifiers())
							|| (returnType != InteractionResult.class && returnType != ItemInteractionResult.class)) {
						continue;
					}

					Class<?>[] parameters = method.getParameterTypes();
					if (Arrays.equals(parameters, USE_WITHOUT_ITEM_PARAMETERS)) {
						flags |= DECLARES_USE_WITHOUT_ITEM;
					} else if (Arrays.equals(parameters, USE_ITEM_ON_PARAMETERS)) {
						flags |= DECLARES_USE_ITEM_ON;
					}
				}
			} catch (LinkageError | SecurityException exception) {
				// If the class cannot be inspected, assume it is interactive and leave it alone.
				return DECLARES_USE_WITHOUT_ITEM | DECLARES_USE_ITEM_ON;
			}

			return flags;
		}
	};

	private RightClickInteraction() {
	}

	/**
	 * Whether the block's class hierarchy below {@code allowedBase} overrides a block-use
	 * method. The base class itself is ignored because several vanilla crop bases define
	 * harmless bone-meal handling there.
	 */
	public static boolean hasCustomUse(Block block, Class<?> allowedBase) {
		for (Class<?> type = block.getClass(); type != null && type != allowedBase; type = type.getSuperclass()) {
			if (DECLARED_USE_METHODS.get(type) != 0) {
				return true;
			}

			if (type == BlockBehaviour.class) {
				break;
			}
		}

		return false;
	}
}
