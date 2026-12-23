package com.gavinhsmith.evoker;

import java.util.Arrays;

/** An immutable class that is just its fields: equal when they are equal (what a record is, which Java 8 lacks). */
abstract class Value {
    /** Every field, in declaration order. */
    abstract Object[] values();

    @Override
    public final boolean equals(Object o) {
        return o != null && o.getClass() == getClass() && Arrays.equals(values(), ((Value) o).values());
    }

    @Override
    public final int hashCode() {
        return Arrays.hashCode(values());
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + Arrays.toString(values());
    }
}
