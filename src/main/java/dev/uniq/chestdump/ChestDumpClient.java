package dev.uniq.chestdump;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds a <b>Dump</b> button to every chest screen. Open a chest, press the button, and the player
 * turns toward the nearest fire or lava block and every stack in the chest is thrown that way in a
 * single tick.
 *
 * <p>The dump uses ordinary container click packets, so it works on servers as well as in
 * singleplayer.
 */
public final class ChestDumpClient implements ClientModInitializer {
	public static final String MOD_ID = "chestdump";
	private static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final int CHEST_GUI_WIDTH = 176;
	private static final int CHEST_GUI_BASE_HEIGHT = 114;
	private static final int BUTTON_WIDTH = 62;
	private static final int BUTTON_HEIGHT = 16;

	private static ChestDumpConfig config;

	/** The chest screen whose button was pressed; cleared when that screen closes or the dump finishes. */
	private static Screen dumpScreen;

	/**
	 * 0 = idle, 1 = button was just pressed (look for fire/lava and aim at it), 2 = aimed this tick
	 * and waiting one tick for the player's rotation packet to go out before throwing.
	 */
	private static int dumpStage;

	@Override
	public void onInitializeClient() {
		config = ChestDumpConfig.load();

		ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) ->
				addDumpButton(screen, scaledWidth, scaledHeight));
		ClientTickEvents.END_CLIENT_TICK.register(ChestDumpClient::onEndTick);

		LOGGER.info("Chest Dump loaded.");
	}

	private static void addDumpButton(Screen screen, int scaledWidth, int scaledHeight) {
		if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
			return;
		}
		if (!(containerScreen.getMenu() instanceof ChestMenu menu)) {
			return;
		}

		int guiHeight = CHEST_GUI_BASE_HEIGHT + menu.getRowCount() * 18;
		int left = (scaledWidth - CHEST_GUI_WIDTH) / 2;
		int top = (scaledHeight - guiHeight) / 2;

		Button button = Button.builder(Component.translatable("button.chestdump.dump"), clicked -> beginDump(screen))
				.bounds(left + CHEST_GUI_WIDTH - BUTTON_WIDTH - 4, top + 2, BUTTON_WIDTH, BUTTON_HEIGHT)
				.tooltip(Tooltip.create(Component.translatable("tooltip.chestdump.dump")))
				.build();

		Screens.getWidgets(screen).add(button);
	}

	/** Called from the button. All the work happens on the following client ticks. */
	private static void beginDump(Screen screen) {
		if (screen != Minecraft.getInstance().gui.screen()) {
			return;
		}
		if (dumpScreen == screen) {
			return; // Already handling a press for this screen.
		}
		dumpScreen = screen;
		dumpStage = 1;
	}

	private static void onEndTick(Minecraft mc) {
		if (dumpScreen == null) {
			return;
		}

		// The player closed the chest (or another screen replaced it).
		if (mc.gui.screen() != dumpScreen) {
			finishDump();
			return;
		}

		if (!(dumpScreen instanceof AbstractContainerScreen<?> containerScreen)
				|| !(containerScreen.getMenu() instanceof ChestMenu menu)) {
			finishDump();
			return;
		}

		LocalPlayer player = mc.player;
		if (player == null || mc.gameMode == null) {
			return;
		}
		if (player.containerMenu != menu) {
			return;
		}
		if (!hasItems(menu)) {
			finishDump();
			return;
		}

		if (dumpStage == 1) {
			BlockPos target = findNearestBurnBlock(mc, player);
			if (target != null) {
				aimAt(player, target);
				dumpStage = 2;
				return; // Next tick the player's rotation packet is sent, then the throw clicks follow.
			}
			// No fire or lava in range: throw in the current direction.
		}

		dumpAll(mc, menu, player);
		finishDump();
	}

	/** Throws every stack in the chest in this single tick. */
	private static void dumpAll(Minecraft mc, ChestMenu menu, LocalPlayer player) {
		int chestSlots = menu.getRowCount() * 9;
		for (int slot = 0; slot < chestSlots; slot++) {
			if (!menu.getSlot(slot).getItem().isEmpty()) {
				// Button 1 is "throw whole stack", exactly like Ctrl+Q over the slot.
				mc.gameMode.handleContainerInput(menu.containerId, slot, 1, ContainerInput.THROW, player);
			}
		}
	}

	private static boolean hasItems(ChestMenu menu) {
		int chestSlots = menu.getRowCount() * 9;
		for (int slot = 0; slot < chestSlots; slot++) {
			if (!menu.getSlot(slot).getItem().isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/** Finds the closest fire or lava block to the player within the configured radius. */
	private static BlockPos findNearestBurnBlock(Minecraft mc, LocalPlayer player) {
		if (mc.level == null) {
			return null;
		}

		int radius = Math.max(1, Math.min(config.burnSearchRadius, 64));
		int radiusSq = radius * radius;
		BlockPos center = player.blockPosition();
		Vec3 eye = player.getEyePosition();

		BlockPos best = null;
		double bestDistSq = Double.MAX_VALUE;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int dx = -radius; dx <= radius; dx++) {
			for (int dy = -radius; dy <= radius; dy++) {
				for (int dz = -radius; dz <= radius; dz++) {
					if (dx * dx + dy * dy + dz * dz > radiusSq) {
						continue;
					}
					pos.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
					if (!mc.level.hasChunkAt(pos)) {
						continue;
					}
					BlockState state = mc.level.getBlockState(pos);
					if (!isBurnBlock(state)) {
						continue;
					}

					double tx = pos.getX() + 0.5 - eye.x;
					double ty = pos.getY() + 0.5 - eye.y;
					double tz = pos.getZ() + 0.5 - eye.z;
					double distSq = tx * tx + ty * ty + tz * tz;
					if (distSq < bestDistSq) {
						bestDistSq = distSq;
						best = pos.immutable();
					}
				}
			}
		}

		return best;
	}

	private static boolean isBurnBlock(BlockState state) {
		return state.getBlock() instanceof BaseFireBlock || state.is(Blocks.LAVA);
	}

	/** Turns the player's view (and therefore the direction items are thrown) toward the target. */
	private static void aimAt(LocalPlayer player, BlockPos target) {
		Vec3 eye = player.getEyePosition();
		double dx = target.getX() + 0.5 - eye.x;
		double dy = target.getY() + 0.5 - eye.y;
		double dz = target.getZ() + 0.5 - eye.z;

		float yaw = Mth.wrapDegrees((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0));
		float pitch = Mth.wrapDegrees((float) (-Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)))));

		player.setYRot(yaw);
		player.setXRot(pitch);
		player.yRotO = yaw;
		player.xRotO = pitch;
		player.setYHeadRot(yaw);
		player.yHeadRotO = yaw;
		player.setYBodyRot(yaw);
		player.yBodyRotO = yaw;
	}

	private static void finishDump() {
		dumpScreen = null;
		dumpStage = 0;
	}
}
