package com.magmaguy.easyminecraftgoals.v26;

import net.minecraft.world.item.component.Consumable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;

/**
 * Rebuilds a consumable with a different duration while preserving its other values.
 * Minecraft 26.4 made the record's sound optional, so its canonical constructor differs
 * between 26.x servers; copying by record component fits each of them.
 */
final class ConsumableCopy {
    private static final ConsumableCopy INSTANCE = resolve(Consumable.class);

    private final Constructor<?> constructor;
    private final Method[] accessors;
    private final int secondsIndex;

    private ConsumableCopy(Constructor<?> constructor, Method[] accessors, int secondsIndex) {
        this.constructor = constructor;
        this.accessors = accessors;
        this.secondsIndex = secondsIndex;
    }

    static Consumable withSeconds(Consumable original, float seconds) {
        return (Consumable) INSTANCE.copy(original, seconds);
    }

    Object copy(Object original, float seconds) {
        try {
            Object[] values = new Object[accessors.length];
            for (int index = 0; index < values.length; index++) {
                values[index] = index == secondsIndex ? (Object) seconds : accessors[index].invoke(original);
            }
            return constructor.newInstance(values);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Unable to rebuild the consumable component", failure);
        }
    }

    /** Visible for tests, which supply records shaped like each server's. */
    static ConsumableCopy resolve(Class<?> consumableType) {
        RecordComponent[] components = consumableType.getRecordComponents();
        if (components == null) throw new IllegalStateException(consumableType + " is not a record");
        Method[] accessors = new Method[components.length];
        Class<?>[] types = new Class<?>[components.length];
        int secondsIndex = -1;
        for (int index = 0; index < components.length; index++) {
            accessors[index] = components[index].getAccessor();
            types[index] = components[index].getType();
            if (components[index].getName().equals("consumeSeconds") && types[index] == float.class) secondsIndex = index;
        }
        if (secondsIndex == -1) throw new IllegalStateException(consumableType + " has no float consumeSeconds component");
        try {
            return new ConsumableCopy(consumableType.getDeclaredConstructor(types), accessors, secondsIndex);
        } catch (NoSuchMethodException failure) {
            throw new IllegalStateException("Unable to resolve the consumable component constructor", failure);
        }
    }
}
