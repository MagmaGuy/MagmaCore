package com.magmaguy.easyminecraftgoals.internal;

import com.magmaguy.easyminecraftgoals.NMSAdapter;
import com.magmaguy.easyminecraftgoals.NMSManager;
import com.magmaguy.easyminecraftgoals.constants.OverridableWanderPriority;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Lines that show nothing but colours and spaces put up no rows, for everyone or for one viewer, whenever they change. */
class StackedTextBlankLinesTest {
    private final World world = proxy(World.class, (proxy, method, args) -> switch (method.getName()) {
        case "equals" -> proxy == args[0];
        case "hashCode" -> 1;
        default -> throw new UnsupportedOperationException(method.getName());
    });
    private final Player rider = player("Rider"), other = player("Other");
    // The text of every row now up, in the order they went up.
    private final List<String> rows = new ArrayList<>();
    private final StackedText text = new StackedText();
    private Field serverField, adapterField;
    private Object previousServer, previousAdapter;

    @BeforeEach
    void startServer() throws Exception {
        PluginManager plugins = proxy(PluginManager.class, (proxy, method, args) -> {
            if (method.getName().equals("getPlugins")) return new Plugin[0];
            throw new UnsupportedOperationException(method.getName());
        });
        serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        previousServer = serverField.get(null);
        serverField.set(null, proxy(Server.class, (proxy, method, args) -> switch (method.getName()) {
            case "isPrimaryThread" -> true;
            case "getPluginManager" -> plugins;
            default -> throw new UnsupportedOperationException(method.getName());
        }));
        adapterField = NMSManager.class.getDeclaredField("adapter");
        adapterField.setAccessible(true);
        previousAdapter = adapterField.get(null);
        adapterField.set(null, new RowAdapter());
        text.move(new Location(world, 1, 64, 1));
    }

    @AfterEach
    void restoreServer() throws Exception {
        adapterField.set(null, previousAdapter);
        serverField.set(null, previousServer);
    }

    private List<String> shownTo(Player... players) {
        text.syncViewers(List.of(players));
        return List.copyOf(rows);
    }

    @Test
    void colouredSpacesAreNoLines() {
        assertEquals(List.of(), shownTo(rider), "No lines were set yet");
        text.setLines(List.of("§a §l ", "§r"));
        assertEquals(List.of(), shownTo(rider));
        text.setLines(List.of("§aPingu"));
        assertEquals(List.of("§aPingu"), shownTo(rider));
        text.setLines(List.of("§a  "));
        assertEquals(List.of(), shownTo(rider));
    }

    @Test
    void oneLineOfTextKeepsTheBlankOnesAroundIt() {
        text.setLines(List.of("§a ", "Pingu"));
        assertEquals(List.of("§a ", "Pingu"), shownTo(rider));
    }

    @Test
    void aViewersOwnBlankLinesHideOnlyTheirs() {
        text.setLines(List.of("Pingu"));
        text.setLinesFor(rider.getUniqueId(), List.of("§c "));
        assertEquals(List.of("Pingu"), shownTo(rider, other));
        text.setLinesFor(rider.getUniqueId(), null);
        assertEquals(List.of("Pingu", "Pingu"), shownTo(rider, other));
    }

    @Test
    void aViewersOwnTextShowsWhenEveryoneElsesIsBlank() {
        text.setLines(List.of(" "));
        text.setLinesFor(rider.getUniqueId(), List.of("Yours"));
        assertEquals(List.of("Yours"), shownTo(rider, other));
    }

    private Player player(String name) {
        UUID id = new UUID(name.hashCode(), 1);
        return proxy(Player.class, (proxy, method, args) -> switch (method.getName()) {
            case "getUniqueId" -> id;
            case "getName" -> name;
            case "isOnline" -> true;
            case "getWorld" -> world;
            case "equals" -> proxy == args[0];
            case "hashCode" -> id.hashCode();
            default -> throw new UnsupportedOperationException(method.getName());
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    /** Makes text rows that only remember whether they are up. Nothing else native may run. */
    private final class RowAdapter extends NMSAdapter {
        @Override
        public FakeText createFakeText(Location location, FakeTextSettings settings) {
            String[] line = {settings.getText()};
            rows.add(line[0]);
            return proxy(FakeText.class, (proxy, method, args) -> switch (method.getName()) {
                case "getText" -> line[0];
                case "setText" -> {
                    rows.set(rows.indexOf(line[0]), (String) args[0]);
                    line[0] = (String) args[0];
                    yield null;
                }
                case "getLocation" -> location.clone();
                case "remove" -> {
                    rows.remove(line[0]);
                    yield null;
                }
                case "displayTo", "teleport" -> null;
                default -> throw new UnsupportedOperationException(method.getName());
            });
        }

        @Override public float getBodyRotation(Entity entity) { throw new AssertionError(); }
        @Override public void damageWithoutCooldown(LivingEntity target, double amount, Entity source) { throw new AssertionError(); }
        @Override public boolean move(LivingEntity entity, double speed, Location target) { throw new AssertionError(); }
        @Override public AbstractWanderBackToPoint wanderBackToPoint(LivingEntity entity, Location target, double distance,
                int ticks, OverridableWanderPriority priority) { throw new AssertionError(); }
        @Override public boolean setCustomHitbox(Entity entity, float width, float height, boolean fixed) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketArmorStandEntity(Location location) { throw new AssertionError(); }
        @Override public PacketModelEntity createPacketDisplayEntity(Location location) { throw new AssertionError(); }
        @Override public void doNotMove(LivingEntity entity) { throw new AssertionError(); }
        @Override public void setBlockInNativeDataPalette(World world, int x, int y, int z, BlockData data, boolean physics) { throw new AssertionError(); }
        @Override public AbstractPacketBundle createPacketBundle() { throw new AssertionError(); }
    }
}
