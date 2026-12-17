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
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Adds a <b>Dump</b> button to every chest screen. Open a chest, press the button, and every stack
 * in the chest is thrown onto the ground in front of the player.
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

	private static final int EMPTY_TICKS_TO_FINISH = 2;
	private static final int MAX_CLICKS_PER_DUMP = 600;

	private static ChestDumpConfig config;

	/** The chest screen whose button was pressed; the dump loop runs while this screen is open. */
	private static Screen dumpScreen;
	private static int emptyTicks;
	private static int clicksThisDump;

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

	/** Called from the button. The actual throwing happens over the next few client ticks. */
	private static void beginDump(Screen screen) {
		if (screen != Minecraft.getInstance().gui.screen()) {
			return;
		}
		dumpScreen = screen;
		emptyTicks = 0;
		clicksThisDump = 0;
	}

	private static void onEndTick(Minecraft mc) {
		if (dumpScreen == null) {
			return;
		}

		// The player closed the chest (or another screen replaced it) before it was empty.
		if (mc.gui.screen() != dumpScreen) {
			finishDump();
			return;
		}

		if (!(dumpScreen instanceof AbstractContainerScreen<?> containerScreen)
				|| !(containerScreen.getMenu() instanceof ChestMenu menu)) {
			finishDump();
			return;
		}

		dumpTick(mc, menu);
	}

	private static void dumpTick(Minecraft mc, ChestMenu menu) {
		LocalPlayer player = mc.player;
		if (player == null || mc.gameMode == null) {
			return;
		}
		if (player.containerMenu != menu) {
			return;
		}

		int chestSlots = menu.getRowCount() * 9;
		int clicks = 0;
		for (int slot = 0; slot < chestSlots && clicks < config.dropsPerTick; slot++) {
			if (!menu.getSlot(slot).getItem().isEmpty()) {
				// Button 1 is "throw whole stack", exactly like Ctrl+Q over the slot.
				mc.gameMode.handleContainerInput(menu.containerId, slot, 1, ContainerInput.THROW, player);
				clicks++;
			}
		}

		if (clicks > 0) {
			emptyTicks = 0;
			clicksThisDump += clicks;
			if (clicksThisDump >= MAX_CLICKS_PER_DUMP) {
				finishDump();
			}
			return;
		}

		if (++emptyTicks < EMPTY_TICKS_TO_FINISH) {
			return;
		}
		finishDump();
	}

	private static void finishDump() {
		dumpScreen = null;
		emptyTicks = 0;
		clicksThisDump = 0;
	}
}
