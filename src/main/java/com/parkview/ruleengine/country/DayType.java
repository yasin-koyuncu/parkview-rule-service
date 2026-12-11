package com.parkview.ruleengine.country;

/**
 * What kind of day a date is for parking rules. The names are the ones of the Swedish time signs (T6): the black figures are
 * {@link #WEEKDAY}, the figures in brackets {@link #DAY_BEFORE_HOLIDAY} (a Saturday, or a weekday before a holiday), the red ones {@link #HOLIDAY}.
 */
public enum DayType {
    WEEKDAY,
    DAY_BEFORE_HOLIDAY,
    HOLIDAY
}
