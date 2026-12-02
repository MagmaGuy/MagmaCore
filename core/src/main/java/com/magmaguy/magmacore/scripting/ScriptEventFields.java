package com.magmaguy.magmacore.scripting;

import org.luaj.vm2.LuaTable;

/**
 * An event that gives its script more than cancellation. {@link ScriptInstance} builds {@code context.event} with
 * {@code is_cancelled}, {@code cancel} and {@code uncancel} for a cancellable event and the event's player; an event
 * implementing this adds its own fields and methods to that table, such as a hit's damage.
 */
public interface ScriptEventFields {
    /** Adds this event's fields to {@code context.event}, once, when a script first reads it. */
    void fill(LuaTable event);
}
