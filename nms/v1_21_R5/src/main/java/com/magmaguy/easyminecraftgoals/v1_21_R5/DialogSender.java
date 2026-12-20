package com.magmaguy.easyminecraftgoals.v1_21_R5;

import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import net.minecraft.core.HolderLookup;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.server.dialog.Dialog;
import org.bukkit.entity.Player;

import java.util.function.BiConsumer;

/** Sends a dynamic dialog privately. A null payload clears it, including on Paper 1.21.6. */
public final class DialogSender implements BiConsumer<Player, JsonObject> {
    @Override
    public void accept(Player player, JsonObject json) {
        var handle = ((org.bukkit.craftbukkit.v1_21_R5.entity.CraftPlayer) player).getHandle();
        if (json == null) {
            handle.connection.send(ClientboundClearDialogPacket.INSTANCE);
            return;
        }
        HolderLookup.Provider registries = handle.registryAccess();
        var dialog = Dialog.CODEC.parse(registries.createSerializationContext(JsonOps.INSTANCE), json).getOrThrow();
        handle.openDialog(dialog);
    }
}
