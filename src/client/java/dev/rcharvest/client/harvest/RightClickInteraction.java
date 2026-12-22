package dev.rcharvest.client.harvest;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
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
	private static final Class<?>[] USE_PARAMETERS = {
			BlockState.class, Level.class, BlockPos.class, Player.class, InteractionHand.class, BlockHitResult.class
	};
	private static final int DECLARES_USE = 1;

	private static final ClassValue<Integer> DECLARED_USE_METHODS = new ClassValue<Integer>() {
		@Override
		protected Integer computeValue(Class<?> type) {
			int flags = 0;

			try {
				for (Method method : type.getDeclaredMethods()) {
					if (Modifier.isStatic(method.getModifiers())
							|| method.getReturnType() != InteractionResult.class) {
						continue;
					}

					Class<?>[] parameters = method.getParameterTypes();
					if (Arrays.equals(parameters, USE_PARAMETERS)) {
						flags |= DECLARES_USE;
					}
				}
			} catch (LinkageError | SecurityException exception) {
				// If the class cannot be inspected, assume it is interactive and leave it alone.
				return DECLARES_USE;
			}

			return flags;
		}
	};

	private RightClickInteraction() {
	}

	/**
	 * Whether the block's class hierarchy below {@code allowedBase} overrides the
	 * block-use method. The base class itself is ignored because several vanilla crop
	 * bases define harmless bone-meal handling there.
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
