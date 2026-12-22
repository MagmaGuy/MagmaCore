package com.magmaguy.magmacore.scripting.tables;

import com.magmaguy.magmacore.MagmaCore;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import com.magmaguy.magmacore.util.ChatColorConverter;
import org.luaj.vm2.LuaTable;
import org.luaj.vm2.LuaValue;

import static com.magmaguy.magmacore.scripting.tables.LuaTableSupport.memberName;

public class LuaLivingEntityTable {

    public static LuaTable build(LivingEntity entity) {
        LuaTable table = LuaEntityTable.build(entity);
        if (entity == null) return table;

        LuaTableSupport.lazyField(table, "health", () -> LuaValue.valueOf(entity.getHealth()));
        LuaTableSupport.lazyField(table, "maximum_health", () -> LuaValue.valueOf(entity.getMaxHealth()));
        LuaTableSupport.lazyField(table, "name", () -> {
            String n = entity.getName();
            return n != null ? LuaValue.valueOf(n) : LuaValue.NIL;
        });
        LuaTableSupport.lazyField(table, "is_alive", () -> LuaValue.valueOf(!entity.isDead()));

        table.set(memberName("set_ai"), LuaTableSupport.tableMethod(table, args -> {
            entity.setAI(args.checkboolean(1));
            return LuaValue.NIL;
        }));
        table.set(memberName("set_owner"), LuaTableSupport.tableMethod(table, args -> {
            if (!(entity instanceof org.bukkit.entity.Tameable tameable)) return LuaValue.FALSE;
            Player owner = Bukkit.getPlayer(java.util.UUID.fromString(args.checkjstring(1)));
            if (owner == null) return LuaValue.FALSE;
            tameable.setOwner(owner);
            if (entity instanceof org.bukkit.entity.Wolf wolf) wolf.setAngry(false);
            return LuaValue.TRUE;
        }));

        table.set(memberName("damage"), LuaTableSupport.tableMethod(table, args -> {
            entity.damage(args.checkdouble(1));
            return LuaValue.NIL;
        }));

        table.set(memberName("push"), LuaTableSupport.tableMethod(table, args -> {
            entity.setVelocity(entity.getVelocity().add(
                new Vector(args.checkdouble(1), args.checkdouble(2), args.checkdouble(3))));
            return LuaValue.NIL;
        }));

        table.set(memberName("set_facing"), LuaTableSupport.tableMethod(table, args -> {
            entity.teleport(entity.getLocation().setDirection(
                new Vector(args.checkdouble(1), args.checkdouble(2), args.checkdouble(3))));
            return LuaValue.NIL;
        }));

        table.set(memberName("has_potion_effect"), LuaTableSupport.tableMethod(table, args -> {
            PotionEffectType type = PotionEffectType.getByName(args.checkjstring(1));
            return LuaValue.valueOf(type != null && entity.hasPotionEffect(type));
        }));
        table.set(memberName("add_potion_effect"), LuaTableSupport.tableMethod(table, args -> {
            PotionEffectType type = PotionEffectType.getByName(args.checkjstring(1));
            if (type != null)
                entity.addPotionEffect(new PotionEffect(type, args.checkint(2), args.checkint(3)));
            return LuaValue.NIL;
        }));

        table.set(memberName("remove_potion_effect"), LuaTableSupport.tableMethod(table, args -> {
            PotionEffectType type = PotionEffectType.getByName(args.checkjstring(1));
            if (type != null) entity.removePotionEffect(type);
            return LuaValue.NIL;
        }));

        // get_scale() -> current entity scale (defaults to 1.0 on servers without GENERIC_SCALE)
        table.set(memberName("get_scale"), LuaTableSupport.tableMethod(table, args -> {
            org.bukkit.attribute.AttributeInstance attr = resolveScaleAttribute(entity);
            return LuaValue.valueOf(attr != null ? attr.getValue() : 1.0);
        }));

        // set_scale(value) -> sets entity scale via the generic.scale attribute (no-op on <1.20.5)
        table.set(memberName("set_scale"), LuaTableSupport.tableMethod(table, args -> {
            org.bukkit.attribute.AttributeInstance attr = resolveScaleAttribute(entity);
            if (attr != null) attr.setBaseValue(args.checkdouble(1));
            return LuaValue.NIL;
        }));

        if (entity instanceof Player player) {
            table.set(memberName("chat"), LuaTableSupport.tableMethod(table, args -> {
                player.chat(ChatColorConverter.convert(args.checkjstring(1)));
                return LuaValue.NIL;
            }));
            table.set(memberName("send_message"), LuaTableSupport.tableMethod(table, args -> {
                player.sendMessage(ChatColorConverter.convert(args.checkjstring(1)));
                return LuaValue.NIL;
            }));

            table.set(memberName("get_held_item"), LuaTableSupport.tableMethod(table, args -> {
                ItemStack item = player.getInventory().getItemInMainHand();
                if (item.getType() == Material.AIR || item.getAmount() <= 0) return LuaValue.NIL;
                LuaTable itemTable = new LuaTable();
                itemTable.set("type", item.getType().name());
                itemTable.set("amount", item.getAmount());
                itemTable.set("display_name", item.getItemMeta() != null && item.getItemMeta().hasDisplayName()
                        ? item.getItemMeta().getDisplayName()
                        : item.getType().name());
                return itemTable;
            }));

            table.set(memberName("consume_held_item"), LuaTableSupport.tableMethod(table, args -> {
                int amount = args.narg() >= 1 && !args.arg(1).isnil() ? args.checkint(1) : 1;
                Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                    ItemStack item = player.getInventory().getItemInMainHand();
                    if (item.getType() == Material.AIR) return;
                    int newAmount = item.getAmount() - amount;
                    if (newAmount <= 0)
                        player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
                    else
                        item.setAmount(newAmount);
                });
                return LuaValue.NIL;
            }));

            table.set(memberName("has_item"), LuaTableSupport.tableMethod(table, args -> {
                String materialName = args.checkjstring(1);
                int amount = args.narg() >= 2 && !args.arg(2).isnil() ? args.checkint(2) : 1;
                Material material = Material.matchMaterial(materialName);
                if (material == null) return LuaValue.FALSE;
                return LuaValue.valueOf(player.getInventory().contains(material, amount));
            }));

            table.set(memberName("game_mode"), LuaValue.valueOf(player.getGameMode().name().toLowerCase()));

            // get_target_entity(range) -> entity table or nil
            table.set(memberName("get_target_entity"), LuaTableSupport.tableMethod(table, args -> {
                double range = args.optdouble(1, 50);
                org.bukkit.Location eyeLoc = player.getEyeLocation();
                RayTraceResult result = player.getWorld().rayTrace(
                        eyeLoc, eyeLoc.getDirection(), range,
                        FluidCollisionMode.NEVER, true, 0.5,
                        e -> !e.equals(player));
                if (result == null || result.getHitEntity() == null) return LuaValue.NIL;
                Entity hitEntity = result.getHitEntity();
                if (hitEntity instanceof LivingEntity le) return LuaLivingEntityTable.build(le);
                return LuaEntityTable.build(hitEntity);
            }));

            // get_eye_location() -> location table
            table.set(memberName("get_eye_location"), LuaTableSupport.tableMethod(table, args -> {
                return LuaTableSupport.locationToTable(player.getEyeLocation());
            }));

            // get_look_direction() -> {x, y, z}
            table.set(memberName("get_look_direction"), LuaTableSupport.tableMethod(table, args -> {
                return LuaTableSupport.vectorToTable(player.getEyeLocation().getDirection());
            }));

            // send_block_change(x, y, z, material, [ticks]) — sends a fake block to this player only
            // If ticks is provided, auto-resets to the real block after that duration.
            table.set(memberName("send_block_change"), LuaTableSupport.tableMethod(table, args -> {
                int x = args.checkint(1);
                int y = args.checkint(2);
                int z = args.checkint(3);
                String materialName = args.checkjstring(4).toUpperCase(java.util.Locale.ROOT);
                int ticks = args.narg() >= 5 && !args.arg(5).isnil() ? args.checkint(5) : -1;
                org.bukkit.Material material = org.bukkit.Material.matchMaterial(materialName);
                if (material == null || !material.isBlock()) return LuaValue.FALSE;
                org.bukkit.Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                    org.bukkit.Location loc = new org.bukkit.Location(player.getWorld(), x, y, z);
                    player.sendBlockChange(loc, material.createBlockData());
                    if (ticks > 0) {
                        Bukkit.getScheduler().runTaskLater(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                            org.bukkit.block.Block real = player.getWorld().getBlockAt(x, y, z);
                            player.sendBlockChange(loc, real.getBlockData());
                        }, ticks);
                    }
                });
                return LuaValue.TRUE;
            }));

            // reset_block(x, y, z) — resets a fake block back to the real block for this player
            table.set(memberName("reset_block"), LuaTableSupport.tableMethod(table, args -> {
                int x = args.checkint(1);
                int y = args.checkint(2);
                int z = args.checkint(3);
                org.bukkit.Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                    org.bukkit.block.Block real = player.getWorld().getBlockAt(x, y, z);
                    player.sendBlockChange(new org.bukkit.Location(player.getWorld(), x, y, z), real.getBlockData());
                });
                return LuaValue.TRUE;
            }));

            // sleep(x, y, z) — makes the player enter a bed sleep animation at the given location
            // Places a real bed block, sleeps the player, and monitors until they stop sleeping to clean up
            table.set(memberName("sleep"), LuaTableSupport.tableMethod(table, args -> {
                double x = args.checkdouble(1);
                double y = args.checkdouble(2);
                double z = args.checkdouble(3);
                Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                    org.bukkit.Location bedLoc = new org.bukkit.Location(player.getWorld(), (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
                    org.bukkit.block.Block block = bedLoc.getBlock();
                    org.bukkit.block.data.BlockData originalData = block.getBlockData().clone();

                    // Place a bed facing the player's direction
                    block.setType(org.bukkit.Material.WHITE_BED, false);
                    if (block.getBlockData() instanceof org.bukkit.block.data.type.Bed bedData) {
                        // Match bed facing to the direction from bed toward the player
                        org.bukkit.util.Vector toPlayer = player.getLocation().toVector()
                                .subtract(bedLoc.toVector()).setY(0).normalize();
                        float angle = (float) Math.toDegrees(Math.atan2(-toPlayer.getX(), toPlayer.getZ()));
                        if (angle < 0) angle += 360;
                        if (angle >= 315 || angle < 45) bedData.setFacing(org.bukkit.block.BlockFace.SOUTH);
                        else if (angle < 135) bedData.setFacing(org.bukkit.block.BlockFace.WEST);
                        else if (angle < 225) bedData.setFacing(org.bukkit.block.BlockFace.NORTH);
                        else bedData.setFacing(org.bukkit.block.BlockFace.EAST);
                        block.setBlockData(bedData, false);
                    }

                    try {
                        player.sleep(bedLoc, true);
                    } catch (Exception ignored) {}

                    // Poll every 10 ticks — restore the block once the player stops sleeping
                    org.bukkit.scheduler.BukkitTask[] cleanupTask = new org.bukkit.scheduler.BukkitTask[1];
                    cleanupTask[0] = Bukkit.getScheduler().runTaskTimer(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                        if (!player.isSleeping() || !player.isOnline()) {
                            block.setBlockData(originalData, false);
                            cleanupTask[0].cancel();
                        }
                    }, 20L, 10L);
                });
                return LuaValue.NIL;
            }));

            // wake_up() — wakes the player up if they are sleeping
            table.set(memberName("wake_up"), LuaTableSupport.tableMethod(table, args -> {
                Bukkit.getScheduler().runTask(MagmaCore.getInstance().getRequestingPlugin(), () -> {
                    if (player.isSleeping()) {
                        player.wakeup(true);
                    }
                });
                return LuaValue.NIL;
            }));

            LuaPlayerUITable.addTo(table, player);
        }

        return table;
    }

    /**
     * Resolves the generic.scale attribute instance for an entity, or null if the
     * server version does not expose it (pre-1.20.5).
     */
    private static org.bukkit.attribute.AttributeInstance resolveScaleAttribute(LivingEntity entity) {
        // Attribute registry key changed across versions:
        //   1.20.5 – 1.20.6:  minecraft:generic.scale
        //   1.21+:            minecraft:scale
        // Try both so the binding works on every supported server.
        try {
            org.bukkit.attribute.Attribute attribute = org.bukkit.Registry.ATTRIBUTE.get(
                    org.bukkit.NamespacedKey.minecraft("scale"));
            if (attribute == null) {
                attribute = org.bukkit.Registry.ATTRIBUTE.get(
                        org.bukkit.NamespacedKey.minecraft("generic.scale"));
            }
            if (attribute == null) return null;
            return entity.getAttribute(attribute);
        } catch (Throwable ignored) {
            return null;
        }
    }
}
