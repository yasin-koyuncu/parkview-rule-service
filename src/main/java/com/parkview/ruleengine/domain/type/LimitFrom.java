package com.parkview.ruleengine.domain.type;

/**
 * From when the stay limit of a rule is counted (ADR 0044): {@link #ARRIVAL} from the start of the parking session, {@link #WINDOW_START}
 * from the later of the session start and the start of the rule window the observation is in (a car that arrived before the window opened
 * gets the whole limit from the opening).
 */
public enum LimitFrom {
    ARRIVAL,
    WINDOW_START;

    /** Reads the column value; null, blank or unknown means {@link #ARRIVAL}, the behaviour of every rule before the column existed. */
    public static LimitFrom parse(String value) {
        if (value == null) {
            return ARRIVAL;
        }
        try {
            return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return ARRIVAL;
        }
    }
}
