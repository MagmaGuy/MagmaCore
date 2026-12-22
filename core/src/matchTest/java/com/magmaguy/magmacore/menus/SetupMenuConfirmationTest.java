package com.magmaguy.magmacore.menus;

import com.magmaguy.magmacore.MagmaCore;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** An installed pack says "confirmation required", so no menu may disable it on the first click. */
class SetupMenuConfirmationTest {
    private static final int FIRST_PACK = 9, CANCEL = 20, CONFIRM = 24;
    private final List<String> calls = new ArrayList<>();
    private ServerMock server;
    private PluginMock plugin;
    private PlayerMock admin;

    @BeforeEach
    void startServer() throws ReflectiveOperationException {
        resetMagmaCore();
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        plugin = MockBukkit.createMockPlugin("SetupMenuTest");
        MagmaCore.createInstance(plugin);
        server.getPluginManager().registerEvents(new SetupMenu.SetupMenuListeners(), plugin);
        admin = server.addPlayer("Admin");
    }

    @AfterEach
    void stopServer() throws ReflectiveOperationException {
        SetupMenu.setupMenus.clear();
        try {
            MagmaCore.shutdown(plugin);
        } finally {
            resetMagmaCore();
            MockBukkit.unmock();
        }
    }

    private static void resetMagmaCore() throws ReflectiveOperationException {
        Field instance = MagmaCore.class.getDeclaredField("instance");
        instance.setAccessible(true);
        instance.set(null, null);
    }

    private void open(ContentPackage pack) {
        MenuButton info = new MenuButton(new ItemStack(Material.BOOK)) {
            @Override
            public void onClick(Player player) {
            }
        };
        new SetupMenu(plugin, admin, info, List.of(pack), List.of(), "Setup menu");
    }

    private void click(int slot) {
        server.getPluginManager().callEvent(new InventoryClickEvent(admin.getOpenInventory(),
                InventoryType.SlotType.CONTAINER, slot, ClickType.LEFT, InventoryAction.PICKUP_ALL));
        server.getScheduler().performTicks(1);
    }

    @Test
    void anInstalledPackIsDisabledOnlyAfterConfirming() {
        open(new Pack(ContentPackage.ContentState.INSTALLED, true));
        click(FIRST_PACK);
        assertEquals(List.of(), calls);
        click(CONFIRM);
        assertEquals(List.of("uninstall"), calls);
    }

    @Test
    void cancellingGoesBackToThePacks() {
        open(new Pack(ContentPackage.ContentState.INSTALLED, true));
        click(FIRST_PACK);
        click(CANCEL);
        click(CONFIRM);
        assertEquals(List.of(), calls);
        assertNotNull(admin.getOpenInventory().getTopInventory().getItem(FIRST_PACK));
    }

    @Test
    void otherPacksStillActOnTheFirstClick() {
        open(new Pack(ContentPackage.ContentState.NOT_INSTALLED, true));
        click(FIRST_PACK);
        assertEquals(List.of("install"), calls);
    }

    @Test
    void aPackWithoutASwitchNeedsNoConfirmation() {
        open(new Pack(ContentPackage.ContentState.INSTALLED, false));
        click(FIRST_PACK);
        assertEquals(List.of("uninstall"), calls);
    }

    private final class Pack extends ContentPackage {
        private final ContentState state;
        private final boolean canDisable;

        private Pack(ContentState state, boolean canDisable) {
            this.state = state;
            this.canDisable = canDisable;
        }

        private ItemStack icon() {
            ItemStack icon = new ItemStack(Material.LIME_DYE);
            var meta = icon.getItemMeta();
            meta.setDisplayName("Pack");
            icon.setItemMeta(meta);
            return icon;
        }

        @Override protected ItemStack getInstalledItemStack() { return icon(); }
        @Override protected ItemStack getPartiallyInstalledItemStack() { return icon(); }
        @Override protected ItemStack getNotInstalledItemStack() { return icon(); }
        @Override protected ItemStack getNotDownloadedItemStack() { return icon(); }
        @Override protected ItemStack getNeedsAccessItemStack() { return icon(); }
        @Override protected ItemStack getOutOfDateUpdatableItemStack() { return icon(); }
        @Override protected ItemStack getOutOfDateNoAccessItemStack() { return icon(); }
        @Override protected void doInstall(Player player) { calls.add("install"); }
        @Override protected void doUninstall(Player player) { calls.add("uninstall"); }
        @Override protected void doDownload(Player player) { calls.add("download"); }
        @Override protected void doShowAccessInfo(Player player) { calls.add("access"); }
        @Override protected boolean canDisable() { return canDisable; }
        @Override protected ContentState getContentState() { return state; }
    }
}
